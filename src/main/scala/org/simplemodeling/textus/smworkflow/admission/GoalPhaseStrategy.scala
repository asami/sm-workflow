package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeRun as F

/** One native, revision-bound Phase design. A requested model is never an
  * observation of who returned the design. No provider response grants scope.
  * @since   Dec. 11, 2026
  * @version Dec. 10, 2026
  */
private[smworkflow] object GoalPhaseStrategy {
  final case class Step(identity: String, outputs: Vector[String], ownedPaths: Vector[String],
    dependencies: Vector[String], criteria: Vector[String], architecture: Vector[String],
    validation: Vector[String], risks: Vector[String])
  final case class Design(steps: Vector[Step], criteria: Vector[String],
    integration: Vector[String], closureChecks: Vector[String])
  final case class Binding(session: String, plan: O.Plan, base: O.Snapshot)
  final case class Observation(provider: String, model: String, metadata: Map[String, String])
  final case class Attempt(binding: Binding, sourceRevision: String, request: String,
    work: String, requestedDesigner: String, disposition: String,
    design: Option[Design] = None, observedDesigner: Option[Observation] = None,
    reason: Option[String] = None, evidence: Map[String, String] = Map.empty,
    callerChoice: Option[WorkflowAiDispatch.CallerChoice] = None, callerClaim: Option[Claim] = None,
    stepBinding: Option[GoalPhaseStepStrategy.Binding] = None, stepDesign: Option[GoalPhaseStepStrategy.Design] = None)
  final case class Claim(caller: String, participant: String, pendingRevision: String)
  given Encoder[Claim] = deriveEncoder
  given Decoder[Claim] = deriveDecoder
  /** Trusted host bridge, separate from the caller-supplied observation. A
    * configured name or an unverified JSON receipt never implements this port. */
  trait CallerReceiptSource {
    def observeC(attempt: Attempt, raw: Json, core: ActionCall.Core): Consequence[Option[Attempt]]
  }
  /** Reads exclusively through the host Resource budget and roots. The
    * authenticated claimant owns this caller-observed evidence; it is not a
    * provider signature and configured model names are never observations. */
  final class NormalCallerReceiptSource extends CallerReceiptSource {
    def observeC(attempt: Attempt, raw: Json, core: ActionCall.Core): Consequence[Option[Attempt]] = for {
      claim <- attempt.callerClaim.map(Consequence.success).getOrElse(F.invalid("Phase receipt requires its live claim"))
      _ <- GoalPhaseParticipantAdmission.admitC(claim.participant, core.executionContext)
      pointer <- raw.as[CallerResource].left.map(_.message).fold(F.invalid, Consequence.success)
      _ <- if (pointer.schema == "sm-workflow.phase-design-caller-resource.v1" &&
        pointer.sha256.matches("[0-9a-f]{64}")) Consequence.unit else F.invalid("Invalid Phase caller resource binding")
      reference <- org.goldenport.cncf.resource.ResourceReference.parseC(pointer.resource).flatMap {
        case file: org.goldenport.cncf.resource.ResourceReference.Url if file.scheme == "file" => Consequence.success(file)
        case _ => F.invalid("Phase caller evidence requires a configured file Resource")
      }
      text <- WorkflowArtifactBudget.readTextC(core, reference)
      _ <- if (text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 512 * 1024 &&
        sha256(text) == pointer.sha256) Consequence.unit else F.invalid("Phase caller evidence digest or bound mismatch")
      document <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).fold(e => F.invalid(e.message), Consequence.success)
      _ <- if (document.hcursor.get[String]("schema").toOption.contains("sm-workflow.phase-design-caller-capture.v1"))
        Consequence.unit else F.invalid("Phase caller evidence is not an adapter capture")
      identity = document.hcursor.downField("claimIdentity")
      _ <- if (identity.get[String]("sessionId").toOption.contains(attempt.binding.session) &&
        identity.get[String]("strategyReference").toOption.contains(attempt.request) &&
        identity.get[String]("attemptIdentity").toOption.contains(attempt.work) &&
        identity.get[String]("claimRevision").toOption.contains((BigInt(claim.pendingRevision) + 1).toString))
        Consequence.unit else F.invalid("Phase caller capture crosses its claim identity")
      receipt <- document.hcursor.downField("state").as[CallerEvidence].left.map(_.message).fold(F.invalid, Consequence.success)
      expectedClaim = (BigInt(claim.pendingRevision) + 1).toString
      _ <- if (receipt.schema == "sm-workflow.phase-design-caller-evidence.v1" &&
        receipt.provenance == "project-caller-observed" && receipt.adapter == "goal-phase-dispatch.phase-design.v1" &&
        receipt.sessionId == attempt.binding.session && receipt.strategyReference == attempt.request &&
        receipt.attemptIdentity == attempt.work && receipt.sourceRevision == attempt.sourceRevision &&
        receipt.pendingRevision == claim.pendingRevision && receipt.claimRevision == expectedClaim &&
        receipt.callerIdentity == claim.caller && receipt.participantIdentity == claim.participant)
        Consequence.unit else F.invalid("Phase caller evidence crosses its exact retained claim")
      observed <- _caller_result_c(attempt, receipt.observation)
      evidence = observed.evidence ++ Map("caller_resource" -> pointer.resource, "caller_resource_sha256" -> pointer.sha256,
        "provenance" -> receipt.provenance, "claim_revision" -> receipt.claimRevision)
      result = observed.copy(evidence = evidence, observedDesigner = observed.observedDesigner.map(value =>
        value.copy(metadata = value.metadata ++ Map("provenance" -> receipt.provenance,
          "caller_resource" -> pointer.resource, "caller_resource_sha256" -> pointer.sha256))))
    } yield Some(result)
  }
  final case class CallerResource(schema: String, resource: String, sha256: String)
  final case class CallerEvidence(schema: String, provenance: String, adapter: String,
    sessionId: String, strategyReference: String, attemptIdentity: String, sourceRevision: String,
    pendingRevision: String, claimRevision: String, callerIdentity: String, participantIdentity: String,
    observation: Json)
  given Decoder[CallerResource] = deriveDecoder
  given Encoder[CallerResource] = deriveEncoder
  given Decoder[CallerEvidence] = deriveDecoder
  given Encoder[CallerEvidence] = deriveEncoder
  def sha256(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)).map(byte => f"${byte & 0xff}%02x").mkString

  final case class Saved(record: InstanceRecord, value: Attempt)
  given Encoder[Step] = deriveEncoder
  given Decoder[Step] = deriveDecoder
  given Encoder[Design] = deriveEncoder
  given Decoder[Design] = deriveDecoder
  given Encoder[Binding] = deriveEncoder
  given Decoder[Binding] = deriveDecoder
  given Encoder[Observation] = deriveEncoder
  given Decoder[Observation] = deriveDecoder
  given Encoder[Attempt] = deriveEncoder
  given Decoder[Attempt] = deriveDecoder

  val intentCause = "ordered-phase-strategy:intent"
  val resultCause = "ordered-phase-strategy:result"
  def isCause(cause: String): Boolean = cause == intentCause || cause == resultCause

  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "GoalPhaseStrategyAttempt"
    def encode(value: Attempt): Json = value.asJson
    def decode(value: Json): Either[String, Attempt] = value.as[Attempt].left.map(_.message)
  }
  private def _reference(source: InstanceRecord, result: Boolean): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(source.identity.value + ":phase-strategy:" + source.revision.value +
      (if (result) ":result" else ":intent"), "1")
  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty
  private def _texts(values: Vector[String]): Boolean = values != null && values.nonEmpty && values.forall(_text)
  def criteria(plan: O.Plan): Vector[String] = plan.effectiveAcceptance.map(_.conditions.map(_.identity))
    .orElse(plan.acceptance.map(_.conditions.map(_.identity))).getOrElse(Vector.empty)

  /** Coverage is checked against the complete adopted plan, including optional
    * criteria. Shared files require an ordered dependency, not silent ownership.
    */
  def validateBindingC(binding: Binding): Consequence[Unit] = {
    val plan = binding.plan
    val ids = plan.steps.map(_.identity)
    val ordered = plan.steps.zipWithIndex.forall { case (step, index) =>
      step.dependencies.distinct == step.dependencies && step.dependencies.forall(ids.take(index).contains)
    }
    // Dependencies refer only to preceding Steps. Materialize each closure once;
    // dense valid Plans must never enumerate all paths through the DAG.
    val ancestors = if (!ordered) Map.empty[String, Set[String]] else
      plan.steps.foldLeft(Map.empty[String, Set[String]]) { (known, step) =>
        known.updated(step.identity, step.dependencies.foldLeft(Set.empty[String]) { (all, parent) =>
          all ++ known(parent) + parent
        })
      }
    val conflicts = plan.steps.indices.exists { left => (left + 1 until plan.steps.size).exists { right =>
      val earlier = plan.steps(left)
      val later = plan.steps(right)
      earlier.ownedPaths.exists(a => later.ownedPaths.exists(b => a == b || a.startsWith(b + "/") || b.startsWith(a + "/"))) &&
        !ancestors.getOrElse(later.identity, Set.empty)(earlier.identity)
    }}
    val valid = _text(binding.session) && binding.base != null &&
      Vector(binding.base.head, binding.base.tree).forall(value => value != null && value.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) &&
      ids.nonEmpty && ids.distinct == ids && ordered &&
      !conflicts
    O.validatePlanC(plan).flatMap(_ => if (valid) Consequence.unit
      else F.invalid("Phase strategy input has conflicting scope or dependencies"))
  }

  def validateC(binding: Binding, design: Design): Consequence[Unit] = validateBindingC(binding).flatMap { _ =>
    val plan = binding.plan
    val valid = design != null && design.steps != null && design.steps.map(_.identity) == plan.steps.map(_.identity) &&
      design.criteria == criteria(plan) && _texts(design.integration) && design.closureChecks == plan.phaseChecks &&
      design.steps.zip(plan.steps).forall { case (strategy, step) =>
        strategy.ownedPaths == step.ownedPaths && strategy.dependencies == step.dependencies &&
          strategy.criteria != null && strategy.criteria.distinct == strategy.criteria &&
          strategy.criteria.forall(criteria(plan).contains) && strategy.validation == step.checks &&
          _texts(strategy.outputs) && _texts(strategy.architecture) && _texts(strategy.risks)
      } && design.steps.flatMap(_.criteria).toSet == criteria(plan).toSet
    if (valid) Consequence.unit else F.invalid("Phase strategy does not cover the adopted scope, dependency order, criteria and checks")
  }
  def adopted(value: Attempt, binding: Binding): Boolean = value.stepBinding.isEmpty && value.stepDesign.isEmpty &&
    value.binding == binding && value.disposition == "adopted" && value.design.exists(validateC(binding, _).isSuccess) && attributed(value)

  def attributed(value: Attempt): Boolean = value.observedDesigner.exists(observation => _text(observation.provider) && _text(observation.model) &&
      observation.metadata.get("ai.execution.provider").contains(observation.provider) &&
      (WorkflowAiDispatch.phaseReceiptValid(observation.metadata, value.request, value.work, Some(observation.model)) ||
        callerAdopted(value, observation)))

  private val _string = Record.dataAuto("type" -> "string")
  private val _strings = Record.dataAuto("type" -> "array", "items" -> _string)
  private def _object(fields: Vector[(String, Record)]): Record = Record.dataAuto("type" -> "object",
    "additionalProperties" -> false, "required" -> fields.map(_._1),
    "properties" -> Record.dataAuto(fields*))
  private val _step_schema = _object(Vector("identity" -> _string, "outputs" -> _strings,
    "ownedPaths" -> _strings, "dependencies" -> _strings, "criteria" -> _strings,
    "architecture" -> _strings, "validation" -> _strings, "risks" -> _strings))
  private val _schema = _object(Vector("steps" -> Record.dataAuto("type" -> "array", "items" -> _step_schema),
    "criteria" -> _strings, "integration" -> _strings, "closureChecks" -> _strings))

  def intent(binding: Binding, revision: String): Attempt = Attempt(binding, revision,
    binding.session + ":phase-strategy:" + revision + ":request",
    binding.session + ":phase-strategy:" + revision, "gpt-6-astra", "pending")

  def stepIntent(binding: Binding, step: GoalPhaseStepStrategy.Binding, revision: String): Attempt =
    intent(binding, revision).copy(requestedDesigner = GoalPhaseStepStrategy.requestedDesigner(step), stepBinding = Some(step))

  private def admitted(value: Attempt): Boolean = value.stepBinding.fold(adopted(value, value.binding))(
    GoalPhaseStepStrategy.adopted(value, _))
  private def schema(value: Attempt): Record = if (value.stepBinding.nonEmpty) GoalPhaseStepStrategy.schema else _schema
  private def workKind(value: Attempt): WorkflowAiThinkingPolicy.WorkKind =
    if (value.stepBinding.exists(GoalPhaseStepStrategy.requestedDesigner(_) == "gpt-6-sol"))
      WorkflowAiThinkingPolicy.WorkKind.TaskInstructionGeneration else WorkflowAiThinkingPolicy.WorkKind.StrategicDesign
  private def selectionFacts(value: Attempt): Map[String, String] = value.stepBinding.map(binding => Map(
    "strategy.selection.reason" -> GoalPhaseStepStrategy.selectionReason(binding),
    "strategy.requested.designer" -> value.requestedDesigner)).getOrElse(Map.empty)
  private def subject(value: Attempt): String = if (value.stepBinding.nonEmpty)
    "Design the immediate Step from its adopted Phase, current base and accepted predecessor outputs" else
    "Design the complete adopted Phase before implementation"
  private def designInputJson(value: Attempt): Json = value.stepBinding.fold(value.binding.asJson)(_.asJson)
  private def acceptDesign(value: Attempt, raw: Json): Option[Attempt] = value.stepBinding match {
    case Some(binding) => raw.as[GoalPhaseStepStrategy.Design].toOption.filter(GoalPhaseStepStrategy.validateC(binding, _).isSuccess)
      .map(design => value.copy(stepDesign = Some(design), design = None))
    case None => raw.as[Design].toOption.filter(validateC(value.binding, _).isSuccess).map(design => value.copy(design = Some(design)))
  }

  /** Persisted intent precedes this inference-only dispatch. No retry or
    * alternate executor is manufactured when the shared dispatcher declines.
    */
  private def _execute(value: Attempt, core: ActionCall.Core): Attempt = {
    val selection = WorkflowAiDispatch.selectTypedRunner(core)
    selection match {
      case Left(reason) => value.copy(disposition = "unavailable", reason = Some(reason.wire), evidence = Map("send_state" -> "not-sent"))
      case Right((_, false)) => value.copy(disposition = "unavailable",
        reason = Some("phase-strategy-requires-attributable-phase-routing"), evidence = Map("send_state" -> "not-sent"))
      case Right((runner, true)) =>
        val scope = WorkflowAiDispatch.Scope(value.request, workKind(value),
          subject(value), Some(value.stepBinding.map(_.base.tree).getOrElse(value.binding.base.tree)),
          criteria(value.binding.plan), Vector(value.binding.plan.identity + "@" + value.binding.plan.revision),
          if (value.stepBinding.nonEmpty) "GoalPhaseStepStrategy" else "GoalPhaseStrategy")
        val work = WorkflowAiDispatch.GenericWork(scope, value.work, schema(value), None, "deep-thinking",
          86400000L, 0L, 65536, WorkflowAiDispatch.reviewMaximumBytes,
          requestedModel = Some(value.requestedDesigner),
          phaseRoutingCapability = Some(WorkflowAiDispatch.phaseRoutingCapability),
          workKind = Some(workKind(value)), verifiedFreeOnly = true)
        val prompt = (if (value.stepBinding.nonEmpty) "Design the immediate Step using the supplied typed binding. Return sourceAnchors within ownedPaths, invariants, approach, expectedBehavior, evidenceNeeds, testTargets equal to Step checks, reviewQuestions and repairPolicy. Use accepted predecessor outputs; do not claim execution, change scope or use tools.\n" + designInputJson(value).noSpaces
          else "Design one Phase strategy using only the supplied adopted plan and base. " +
          "Preserve ordered Step identities, exact ownedPaths, dependencies and checks (validation). " +
          "Cover every acceptance identity in criteria and at least one Step. Give concrete outputs, architecture, risks and integration. " +
          "closureChecks must equal phaseChecks. Do not claim execution, change scope, or use tools.\n" + value.binding.asJson.noSpaces)
        WorkflowAiDispatch.dispatchRetainedC(runner, work, () => Consequence.success(prompt), core)(using core.executionContext) match {
          case Consequence.Success(outcome) =>
            val metadata = outcome.metadata
            val observation = for {
              model <- outcome.model.map(_.wire)
              provider <- metadata.get("ai.execution.provider")
              if WorkflowAiDispatch.phaseReceiptValid(metadata, value.request, value.work, Some(model))
            } yield Observation(provider, model, metadata)
            val designed = outcome.record.toJsonStringC.toOption.flatMap(io.circe.parser.parse(_).toOption)
              .flatMap(acceptDesign(value, _))
            if (outcome.disposition == WorkflowAiDispatch.Disposition.ApiCompleted && observation.nonEmpty && designed.nonEmpty)
              designed.get.copy(disposition = "adopted", observedDesigner = observation, evidence = metadata ++ selectionFacts(value))
            else {
              val noSend = value.stepBinding.nonEmpty && outcome.disposition == WorkflowAiDispatch.Disposition.Unavailable &&
                emptyBoundRoutes(metadata, value.request, value.work)
              value.copy(disposition = outcome.disposition.wire, observedDesigner = observation,
                reason = Some(outcome.reason.map(_.wire).getOrElse("phase-strategy-result-not-admitted")),
                evidence = metadata ++ selectionFacts(value) ++ (if (noSend)
                  Map("send_state" -> "not-sent", "no_send_provenance" -> "bound-empty-route-attempts") else Map.empty))
            }
          case Consequence.Failure(conclusion) => value.copy(disposition = "uncertain", reason = Some(conclusion.toString))
        }
    }
  }

  private def _save_c(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
      source: InstanceRecord, value: Attempt, result: Boolean): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(source, result), source,
      source.revision, F.history(source, "phase.Implementation", if (result) resultCause else intentCause),
      TypedValue(_codec.typeIdentity, value)), pure)(using core.executionContext)
  } yield Saved(saved.receipt.next, value)

  def retainC(storage: WorkflowComponentStorage, current: InstanceRecord, source: InstanceRecord,
      result: Boolean, core: ActionCall.Core): Consequence[Saved] = for {
    adapter <- storage.bindMechanicalC(F.advanceOperation, _codec)
    saved <- adapter.loadRetainedC(_reference(source, result))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Phase strategy native receipt is missing")))
    next <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, source, saved.receipt.next,
      if (result) resultCause else intentCause)
  } yield Saved(next, saved.receipt.payload.value)

  private def emptyBoundRoutes(metadata: Map[String, String], request: String, work: String): Boolean =
    metadata.get("ai.task.route_attempts").flatMap(io.circe.parser.parse(_).toOption).exists { raw =>
      val cursor = raw.hcursor
      cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
        cursor.get[String]("request_id").contains(request) && cursor.get[String]("work_identity").contains(work) &&
        cursor.downField("active_attempt_id").focus.contains(Json.Null) &&
        cursor.get[Vector[Json]]("attempts").toOption.contains(Vector.empty)
    }

  /** Selection refusals and an explicitly empty, bound route envelope prove no send.
    * An API refusal without that envelope never authorizes a replacement. */
  def conclusivelyUnsent(value: Attempt): Boolean = value.disposition == "unavailable" &&
    (value.evidence == Map("send_state" -> "not-sent") ||
      value.stepBinding.nonEmpty && value.evidence.get("no_send_provenance").contains("bound-empty-route-attempts") &&
        value.evidence.get("send_state").contains("not-sent") && emptyBoundRoutes(value.evidence, value.request, value.work) ||
      // The original selection-refusal branch persisted no metadata. These
      // exact native reasons originate before dispatch, unlike API decline.
      value.evidence.isEmpty && value.reason.exists(reason =>
        WorkflowAiDispatch.RunnerRefusal.values.exists(_.wire == reason) ||
          reason == "phase-strategy-requires-attributable-phase-routing")) &&
    value.callerChoice.isEmpty && value.callerClaim.isEmpty

  private def callerAdopted(value: Attempt, observation: Observation): Boolean =
    value.callerChoice.exists(choice => choice.decision.transport == "codex" && choice.decision.model == observation.model) &&
      value.callerClaim.exists(claim => observation.metadata.get("caller").contains(claim.caller) &&
        observation.metadata.get("participant").contains(claim.participant)) &&
      observation.provider == "codex" && observation.metadata.get("phase_strategy_request").contains(value.request) &&
      observation.metadata.get("phase_strategy_work").contains(value.work) &&
      observation.metadata.get("execution_id").exists(_text) &&
      observation.metadata.get("receipt_source").exists(_text)

  /** Replay checks every append-only transition; a caller observation never
    * replaces an API attempt or an unresolved previous caller claim. */
  def follows(prior: Attempt, next: Attempt): Boolean = {
    val same = next.copy(disposition = prior.disposition, design = prior.design,
      observedDesigner = prior.observedDesigner, stepDesign = prior.stepDesign, reason = prior.reason, evidence = prior.evidence,
      callerChoice = prior.callerChoice, callerClaim = prior.callerClaim) == prior
    same && (prior.disposition match {
      case "pending" => next.callerClaim.isEmpty && (next.callerChoice.isEmpty || next.disposition == "caller-ready")
      case "caller-ready" => next.disposition == "caller-claimed" && next.callerChoice == prior.callerChoice &&
        next.callerClaim.nonEmpty && next.design.isEmpty && next.stepDesign.isEmpty && next.observedDesigner.isEmpty
      case "caller-claimed" => next.callerChoice == prior.callerChoice && next.callerClaim == prior.callerClaim &&
        Set("adopted", "unavailable", "uncertain")(next.disposition)
      case _ => false
    })
  }

  private def _caller_choice_c(value: Attempt, declaration: F.Declaration, core: ActionCall.Core):
      Consequence[Option[WorkflowAiDispatch.CallerChoice]] = declaration.executionOrigin match {
    case Some(origin) if declaration.logicalOrigin.forall(_ == origin.current.contextIdentity) =>
      val profile = origin.current.profile
      if (profile.provider != "codex") Consequence.success(None)
      else {
        val scope = WorkflowAiDispatch.Scope(value.request, workKind(value),
          subject(value), Some(value.stepBinding.map(_.base.tree).getOrElse(value.binding.base.tree)), criteria(value.binding.plan),
          Vector(value.binding.plan.identity + "@" + value.binding.plan.revision),
          if (value.stepBinding.nonEmpty) "GoalPhaseStepStrategy" else "GoalPhaseStrategy")
        val work = WorkflowAiDispatch.GenericWork(scope, value.work, schema(value), None, "deep-thinking", 60000L, 0L,
          65536, WorkflowAiDispatch.reviewMaximumBytes, workKind = Some(workKind(value)))
        val authorized = WorkflowAiDispatch.Decision("codex", "hardest", profile.model,
          profile.controls.getOrElse("effort", "xhigh"), "Configured Phase caller design", Some("deep-thinking"))
        WorkflowAiDispatch.resolveCallerLocalC(core, work, authorized)(decision =>
          decision.transport == "codex" && decision.model == profile.model).map(Some(_))
      }
    case _ => Consequence.success(None)
  }

  def claimC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, pending: Saved,
      input: org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimInput):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimResult] = for {
    _ <- GoalPhaseParticipantAdmission.admitC(session.participantIdentity, core.executionContext)
    _ <- if (session.current == pending.record && pending.value.disposition == "caller-ready" &&
      pending.value.callerChoice.nonEmpty && pending.value.callerClaim.isEmpty &&
      input.sessionId == pending.value.binding.session && input.strategyReference == pending.value.request &&
      input.attemptIdentity == pending.value.work && input.sourceRevision == pending.value.sourceRevision &&
      input.pendingRevision == pending.record.revision.value.toString &&
      declaration.executionOrigin.exists(origin => origin.current.contextIdentity == input.callerIdentity &&
        origin.current.profile.provider == "codex" &&
        pending.value.callerChoice.exists(_.decision.model == origin.current.profile.model)) &&
      declaration.logicalOrigin.forall(_ == input.callerIdentity)) Consequence.unit
      else F.invalid("Phase design claim crosses its exact unclaimed caller intent")
    schemaJson <- schema(pending.value).toJsonStringC.flatMap(encoded => io.circe.parser.parse(encoded)
      .fold(error => F.invalid(error.message), Consequence.success))
    choice <- pending.value.callerChoice.map(Consequence.success).getOrElse(F.invalid("Phase design caller selection is absent"))
    designInput = Json.obj("schema" -> Json.fromString("sm-workflow.phase-design-input.v1"),
      "binding" -> designInputJson(pending.value), "result_schema" -> schemaJson,
      "purpose" -> Json.fromString(subject(pending.value) + "; preserve exact scope and checks. No tools or source edits."),
      "model" -> Json.fromString(choice.decision.model),
      "reasoningEffort" -> Json.fromString(choice.decision.effort)).noSpaces
    claim = Claim(input.callerIdentity, session.participantIdentity, input.pendingRevision)
    saved <- _save_c(session, declaration, core, pending.record,
      pending.value.copy(disposition = "caller-claimed", callerClaim = Some(claim)), true)
  } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimResult(
    "sm-workflow.phase-design-claim-ack.v1", "claimed", input.sessionId, input.strategyReference,
    input.attemptIdentity, input.sourceRevision, input.pendingRevision, saved.record.revision.value.toString,
    input.callerIdentity, session.participantIdentity, designInput)

  /** Caller owns the actual launch/terminal observation, as for ordinary
    * strategic caller reports. Model selection alone is never provenance. */
  private def _caller_result_c(pending: Attempt, raw: Json): Consequence[Attempt] = {
    val c = raw.hcursor
    val binding = for {
      claim <- pending.callerClaim
      choice <- pending.callerChoice
      if pending.disposition == "caller-claimed"
      if c.get[String]("schema").toOption.contains("sm-workflow.phase-design-observation.v1")
      if c.get[String]("callerIdentity").toOption.contains(claim.caller)
      if c.get[String]("participantIdentity").toOption.contains(claim.participant)
      if c.get[String]("request").toOption.contains(pending.request) && c.get[String]("work").toOption.contains(pending.work)
      launch <- c.downField("rawObservation").downField("launchReturn").focus
      execution <- launch.hcursor.get[String]("agent_id").toOption.orElse(launch.hcursor.get[String]("task_name").toOption).filter(_text)
      if launch.hcursor.get[String]("agent_id").toOption.forall(_ == execution) &&
        launch.hcursor.get[String]("task_name").toOption.forall(_ == execution)
      terminal <- c.downField("rawObservation").downField("terminalReturn").focus
      if terminal.hcursor.get[String]("executorIdentity").toOption.contains(execution)
      actual <- c.downField("rawObservation").downField("observed").focus
      if actual.hcursor.get[String]("executorIdentity").toOption.contains(execution)
    } yield (claim, choice, execution, terminal, actual)
    binding.map { (claim, choice, execution, terminal, actual) =>
      val metadata = Map("ai.execution.provider" -> "codex", "caller" -> claim.caller, "participant" -> claim.participant,
        "phase_strategy_request" -> pending.request, "phase_strategy_work" -> pending.work,
        "execution_id" -> execution, "receipt_source" -> "project-caller-observed",
        "caller_observation" -> raw.noSpaces)
      val returned = for {
        bytes <- c.downField("rawObservation").get[String]("designBytes").toOption
        if c.get[String]("outcome").toOption.contains("completed")
        if terminal.hcursor.get[String]("status").toOption.contains("completed")
        if terminal.hcursor.get[String]("resultBytes").toOption.contains(bytes)
        raw <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(bytes).toOption
        designed <- acceptDesign(pending, raw)
      } yield designed
      val model = actual.hcursor.get[String]("model").toOption.filter(_text)
      val entitlement = actual.hcursor.get[String]("entitlement").toOption.filter(_text)
      val attribution = metadata ++ model.map("observed_model" -> _) ++ entitlement.map("observed_entitlement" -> _)
      val outcome = returned match {
        case Some(designed) if model.contains(choice.decision.model) && entitlement.contains("codex-subscription") =>
          designed.copy(disposition = "adopted",
            observedDesigner = model.map(name => Observation("codex", name, attribution)), evidence = attribution, reason = None)
        case Some(_) if model.isEmpty || entitlement.isEmpty =>
          pending.copy(disposition = "unavailable", evidence = attribution,
            reason = Some("phase-design-observed-model-or-entitlement-unavailable"))
        case _ => pending.copy(disposition = "uncertain", evidence = attribution,
          reason = Some("phase-design-terminal-result-or-attribution-not-admitted"))
      }
      Consequence.success(outcome)
    }.getOrElse(F.invalid("Phase design observation crosses its claimed caller or execution"))
  }

  def reportC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, pending: Saved,
      input: org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicObservationInput):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
    _ <- GoalPhaseParticipantAdmission.admitC(session.participantIdentity, core.executionContext)
    _ <- if (session.current == pending.record && pending.value.binding.session == input.sessionId &&
      pending.value.request == input.strategyReference && pending.value.work == input.attemptIdentity &&
      pending.value.sourceRevision == input.sourceRevision && pending.record.revision.value.toString == input.pendingRevision &&
      pending.value.callerClaim.exists(claim => declaration.logicalOrigin.orElse(
        declaration.executionOrigin.map(_.current.contextIdentity)).contains(claim.caller) &&
        claim.participant == session.participantIdentity)) Consequence.unit
      else F.invalid("Phase design report crosses its claimed native frontier")
    raw <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(input.observation).fold(e => F.invalid(e.message), Consequence.success)
    sources = core.component.toVector.flatMap(_.port.entries.collect { case value: CallerReceiptSource => value })
    _ <- if (sources.size <= 1) Consequence.unit else F.invalid("Phase design receipt sources are ambiguous")
    verified <- sources.headOption.fold(Consequence.success(Option.empty[Attempt]))(_.observeC(pending.value, raw, core))
    value = verified.filter(value => follows(pending.value, value) &&
      (value.disposition != "adopted" || admitted(value))).getOrElse(
      pending.value.copy(disposition = "uncertain", reason = Some("phase-design-caller-receipt-source-unavailable"),
        evidence = Map("caller_observation" -> raw.noSpaces)))
    saved <- _save_c(session, declaration, core, pending.record, value, true)
    response <- waitC(saved.record, value, "Phase design observation retained",
      if (admitted(value)) "Continue with ordinary Advance; implementation remains separately issued."
      else value.reason.getOrElse("No implementation or replacement dispatch is authorized."))
  } yield response

  private def waitC(record: InstanceRecord, value: Attempt, title: String, detail: String):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
    F.waitC(record, title, detail).map(_.copy(controlSummary = Some(Record.dataAuto(
      "schema" -> "sm-workflow.phase-design-state.v1", "sessionId" -> value.binding.session,
      "strategyReference" -> value.request, "attemptIdentity" -> value.work,
      "sourceRevision" -> value.sourceRevision, "pendingRevision" -> record.revision.value.toString,
      "disposition" -> value.disposition, "requestedDesigner" -> value.requestedDesigner,
      "strategyKind" -> (if (value.stepBinding.nonEmpty) "step" else "phase"),
      "stepIdentity" -> value.stepBinding.map(_.step.identity).getOrElse(""),
      "observedProvider" -> value.observedDesigner.map(_.provider).getOrElse("unknown"),
      "observedModel" -> value.observedDesigner.map(_.model).getOrElse("unknown"),
      "inputTokens" -> value.evidence.getOrElse("ai.usage.input_tokens", "unknown"),
      "outputTokens" -> value.evidence.getOrElse("ai.usage.output_tokens", "unknown"),
      "callerIdentity" -> value.callerClaim.map(_.caller).getOrElse(""),
      "reason" -> value.reason.getOrElse("")))))

  def advanceC(session: F.Session, declaration: F.Declaration, source: InstanceRecord,
      binding: Binding, prior: Option[Saved], core: ActionCall.Core,
      step: Option[GoalPhaseStepStrategy.Binding] = None): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
    val retained = prior.filter(saved => step.fold(saved.value.binding == binding && saved.value.stepBinding.isEmpty)(
      selected => saved.value.stepBinding.contains(selected)))
    def fresh: Attempt = step.fold(intent(binding, source.revision.value.toString))(
      selected => stepIntent(binding, selected, source.revision.value.toString))
    val correctedRoute = WorkflowAiDispatch.selectTypedRunner(core).toOption.exists(_._2)
    def startC(selectedCaller: Option[WorkflowAiDispatch.CallerChoice] = None):
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- validateBindingC(binding)
      saved <- _save_c(session, declaration, core, source, fresh, false)
      outcome = _execute(saved.value, core)
      choice <- if (conclusivelyUnsent(outcome)) selectedCaller.fold(_caller_choice_c(saved.value, declaration, core))(
        selected => Consequence.success(Some(selected)))
        else Consequence.success(None)
      actual = choice.fold(outcome)(selected => outcome.copy(disposition = "caller-ready", callerChoice = Some(selected)))
      result <- _save_c(session, declaration, core, saved.record, actual, true)
      response <- waitC(result.record, actual, "Phase strategy attempt retained",
        if (admitted(actual)) "The adopted strategy precedes implementation; continue with ordinary Advance."
        else if (actual.disposition == "caller-ready") "Claim the Phase design through claimGoalPhaseStrategicAttempt: reference=" +
          actual.request + "; attempt=" + actual.work + "; source=" + actual.sourceRevision + "; pending=" + result.record.revision.value
        else actual.reason.getOrElse("Phase strategy was not admitted; implementation remains unissued."))
    } yield response
    retained match {
      case None if step.nonEmpty && prior.exists(saved => !Set("adopted", "unavailable")(saved.value.disposition) ||
          saved.value.disposition == "unavailable" && !conclusivelyUnsent(saved.value)) =>
        waitC(source, prior.get.value, "Prior Step strategy requires reconciliation",
          "Changed inputs cannot authorize a replacement for an unresolved inference or caller claim.")
      case Some(saved) if conclusivelyUnsent(saved.value) && correctedRoute &&
          !saved.value.evidence.contains("no_send_provenance") => startC()
      case Some(saved) if conclusivelyUnsent(saved.value) =>
        _caller_choice_c(fresh, declaration, core).flatMap {
          case Some(selected) => startC(Some(selected))
          case None => waitC(source, saved.value, "Phase strategy unavailable without dispatch", saved.value.reason.getOrElse("No authorized design route"))
        }
      case Some(saved) => waitC(source, saved.value, "Phase strategy awaits an attributable result",
        saved.value.reason.getOrElse("The retained strategy intent has no admitted result; no duplicate dispatch is permitted."))
      case None => startC()
    }
  }
}
