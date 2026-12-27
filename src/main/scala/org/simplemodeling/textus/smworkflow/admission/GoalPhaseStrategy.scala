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
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.record.Record
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeRun as F

/** One native, revision-bound Phase design. A requested model is never an
  * observation of who returned the design. No provider response grants scope.
  * @since   Dec. 11, 2026
  * @version Dec. 23, 2026
  */
private[smworkflow] object GoalPhaseStrategy {
  final case class Step(identity: String, outputs: Vector[String], ownedPaths: Vector[String],
    dependencies: Vector[String], criteria: Vector[String], architecture: Vector[String],
    validation: Vector[String], risks: Vector[String], validationNotes: Option[Vector[String]] = None)
  final case class Design(steps: Vector[Step], criteria: Vector[String],
    integration: Vector[String], closureChecks: Vector[String], closureNotes: Option[Vector[String]] = None)
  final case class Binding(session: String, plan: O.Plan, base: O.Snapshot)
  final case class Observation(provider: String, model: Option[String], metadata: Map[String, String],
    effort: Option[String] = None, entitlement: Option[String] = None)
  final case class Attempt(binding: Binding, sourceRevision: String, request: String,
    work: String, requestedDesigner: String, disposition: String,
    design: Option[Design] = None, observedDesigner: Option[Observation] = None,
    reason: Option[String] = None, evidence: Map[String, String] = Map.empty,
    callerChoice: Option[WorkflowAiDispatch.CallerChoice] = None, callerClaim: Option[Claim] = None,
    stepBinding: Option[GoalPhaseStepStrategy.Binding] = None, stepDesign: Option[GoalPhaseStepStrategy.Design] = None,
    callerRoute: Option[CallerRoute] = None)
  final case class CallerRoute(context: Option[String], checkout: String)
  final case class Claim(caller: String, participant: String, pendingRevision: String)
  given Encoder[CallerRoute] = deriveEncoder
  given Decoder[CallerRoute] = deriveDecoder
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
      reference <- _caller_resource_c(pointer.resource)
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
      result = _with_resource(observed, pointer.resource, pointer.sha256, receipt.provenance, receipt.claimRevision)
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
  given Encoder.AsObject[Step] = deriveEncoder[Step].mapJsonObject(fields =>
    if (fields("validationNotes").contains(Json.Null)) fields.remove("validationNotes") else fields)
  given Decoder[Step] = deriveDecoder
  given Encoder.AsObject[Design] = deriveEncoder[Design].mapJsonObject(fields =>
    if (fields("closureNotes").contains(Json.Null)) fields.remove("closureNotes") else fields)
  given Decoder[Design] = deriveDecoder
  given Encoder[Binding] = deriveEncoder
  given Decoder[Binding] = deriveDecoder
  given Encoder.AsObject[Observation] = deriveEncoder[Observation].mapJsonObject(_.filter { case (_, value) => !value.isNull })
  given Decoder[Observation] = deriveDecoder
  given Encoder.AsObject[Attempt] = deriveEncoder[Attempt].mapJsonObject(fields =>
    if (fields("callerRoute").contains(Json.Null)) fields.remove("callerRoute") else fields)
  given Decoder[Attempt] = deriveDecoder

  val intentCause = "ordered-phase-strategy:intent"
  val resultCause = "ordered-phase-strategy:result"
  private val _legacy_refusal = "phase-design-terminal-result-or-attribution-not-admitted"
  def isCause(cause: String): Boolean = cause == intentCause || cause == resultCause

  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "GoalPhaseStrategyAttempt"
    def encode(value: Attempt): Json = value.asJson
    def decode(value: Json): Either[String, Attempt] = value.as[Attempt].left.map(_.message)
  }
  private def _reference(source: InstanceRecord, result: Boolean): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(source.identity.value + ":phase-strategy:" + source.revision.value +
      (if (result) ":result" else ":intent"), "1")
  private def _text(value: String): Boolean = Option(value).exists(_.trim.nonEmpty)
  private def _texts(values: Vector[String]): Boolean = Option(values).exists(items => items.nonEmpty && items.forall(_text))
  private def _notes(values: Option[Vector[String]]): Boolean =
    Option(values).exists(_.forall(notes => Option(notes).exists(_.forall(_text))))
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
    val basevalid = Option(binding.base).exists(base => Vector(base.head, base.tree).forall(value =>
      Option(value).exists(_.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})"))))
    val valid = _text(binding.session) && basevalid && ids.nonEmpty && ids.distinct == ids && ordered && !conflicts
    O.validatePlanC(plan).flatMap(_ => if (valid) Consequence.unit
      else F.invalid("Phase strategy input has conflicting scope or dependencies"))
  }

  def validateC(binding: Binding, design: Design): Consequence[Unit] = validateBindingC(binding).flatMap { _ =>
    _design_issue(binding, design).fold(Consequence.unit)(F.invalid)
  }

  private def _design_issue(binding: Binding, design: Design): Option[String] = {
    val plan = binding.plan
    val required = criteria(plan)
    val identities = plan.steps.map(step => Some(step.identity))
    val matches = Option(design).flatMap(value => Option(value.steps)).exists { steps =>
      val supplied: Vector[Option[String]] = steps.map(step => Option(step).map(_.identity))
      supplied == identities
    }
    if (!matches)
      Some("steps: expected all adopted Step identities in Plan order")
    else if (design.criteria != required) Some("criteria: expected the adopted condition identities in Plan order")
    else if (!_texts(design.integration)) Some("integration: expected nonempty design guidance")
    else if (design.closureChecks != plan.phaseChecks) Some("closureChecks: expected the registered Plan closure checks")
    else if (!_notes(design.closureNotes)) Some("closureNotes: expected explanatory text")
    else design.steps.zip(plan.steps).iterator.flatMap { (strategy, step) =>
      val field = if (strategy.ownedPaths != step.ownedPaths) Some("ownedPaths: expected the adopted scope")
      else if (strategy.dependencies != step.dependencies) Some("dependencies: expected the adopted dependencies")
      else if (!Option(strategy.criteria).exists(items => items.distinct == items &&
          items.forall(required.contains))) Some("criteria: expected unique, adopted condition identities")
      else if (strategy.validation != step.checks) Some("validation: expected the registered Plan checks")
      else if (!_notes(strategy.validationNotes)) Some("validationNotes: expected explanatory text")
      else Vector("outputs" -> strategy.outputs, "architecture" -> strategy.architecture, "risks" -> strategy.risks)
        .collectFirst { case (name, values) if !_texts(values) => name + ": expected nonempty design guidance" }
      field.map("steps[" + step.identity + "]." + _)
    }.nextOption().orElse {
      val supplied: Vector[String] = design.steps.flatMap(_.criteria)
      val covered = supplied.toSet
      Option.when(!required.forall(covered.contains))("steps.criteria: expected coverage of every adopted condition")
    }
  }
  def adopted(value: Attempt, binding: Binding): Boolean = value.stepBinding.isEmpty && value.stepDesign.isEmpty &&
    value.binding == binding && value.disposition == "adopted" && value.design.exists(validateC(binding, _).isSuccess) && attributed(value)

  def attributed(value: Attempt): Boolean = value.observedDesigner.exists(observation => _text(observation.provider) &&
      observation.metadata.get("ai.execution.provider").contains(observation.provider) &&
      (if (value.callerChoice.nonEmpty) callerAdopted(value, observation)
       else observation.model.filter(_text).exists(model =>
         WorkflowAiDispatch.phaseReceiptValid(observation.metadata, value.request, value.work, Some(model)))))

  private val _string = Record.dataAuto("type" -> "string")
  private val _strings = Record.dataAuto("type" -> "array", "items" -> _string)
  private def _object(fields: Vector[(String, Record)]): Record = Record.dataAuto("type" -> "object",
    "additionalProperties" -> false, "required" -> fields.map(_._1),
    "properties" -> Record.dataAuto(fields*))
  private val _step_schema = _object(Vector("identity" -> _string, "outputs" -> _strings,
    "ownedPaths" -> _strings, "dependencies" -> _strings, "criteria" -> _strings,
    "architecture" -> _strings, "validationNotes" -> _strings, "risks" -> _strings))
  private val _schema = _object(Vector("steps" -> Record.dataAuto("type" -> "array", "items" -> _step_schema),
    "criteria" -> _strings, "integration" -> _strings, "closureNotes" -> _strings))

  def intent(binding: Binding, revision: String): Attempt = Attempt(binding, revision,
    binding.session + ":phase-strategy:" + revision + ":request",
    binding.session + ":phase-strategy:" + revision, "gpt-6-astra", "pending")

  def stepIntent(binding: Binding, step: GoalPhaseStepStrategy.Binding, revision: String): Attempt =
    intent(binding, revision).copy(requestedDesigner = GoalPhaseStepStrategy.requestedDesigner(step), stepBinding = Some(step))

  def matchesIntent(value: Attempt, expected: Attempt): Boolean =
    value.copy(callerRoute = None) == expected && value.callerRoute.forall { route =>
      route.context.forall(GoalPhaseNativeExecution.contextValid) && _text(route.checkout) &&
        scala.util.Try(java.nio.file.Path.of(route.checkout)).toOption.exists(path =>
          path.isAbsolute && path.normalize.toString == route.checkout)
    }

  private def admitted(value: Attempt): Boolean = value.stepBinding.fold(adopted(value, value.binding))(
    GoalPhaseStepStrategy.adopted(value, _))
  private def schema(value: Attempt): Record = if (value.stepBinding.nonEmpty) GoalPhaseStepStrategy.schema else _schema
  private[admission] def workKind(value: Attempt): WorkflowAiThinkingPolicy.WorkKind =
    if (value.stepBinding.exists(GoalPhaseStepStrategy.isRoutine))
      WorkflowAiThinkingPolicy.WorkKind.TaskInstructionGeneration else WorkflowAiThinkingPolicy.WorkKind.StrategicDesign
  private def _selected_designer(value: Attempt): String =
    value.callerChoice.flatMap(_.decision.requestedModel).getOrElse(value.requestedDesigner)
  private def _selection_facts(value: Attempt): Map[String, String] =
    Map("strategy.requested.designer" -> _selected_designer(value)) ++ value.stepBinding.map(binding =>
      "strategy.selection.reason" -> GoalPhaseStepStrategy.selectionReason(binding))
  private def subject(value: Attempt): String = if (value.stepBinding.nonEmpty)
    "Design the immediate Step from its adopted Phase, current base and accepted predecessor outputs" else
    "Design the complete adopted Phase before implementation"
  private def designInputJson(value: Attempt): Json = value.stepBinding.fold(value.binding.asJson)(_.asJson)
  private def _decode_design[A: Decoder](raw: Json): Either[String, A] =
    raw.as[A].left.map(error => io.circe.CursorOp.opsToPath(error.history) + ": " + error.message)

  private def _accept_design(value: Attempt, raw: Json): Either[String, Attempt] = value.stepBinding match {
    case Some(binding) => for {
      design <- _decode_design[GoalPhaseStepStrategy.Design](
        raw.mapObject(_.add("testTargets", binding.step.checks.asJson)))
      _ <- GoalPhaseStepStrategy.designIssue(binding, design).toLeft(())
    } yield value.copy(stepDesign = Some(design), design = None)
    case None =>
      val plan = value.binding.plan
      val stepchecks: Vector[(String, Vector[String])] = plan.steps.map(step => step.identity -> step.checks)
      val checks = stepchecks.toMap
      val projected = raw.mapObject { fields =>
        val selected = fields("steps").flatMap(_.asArray).fold(fields)(steps => fields.add("steps",
          Json.fromValues(steps.map(_.mapObject { item =>
            val registered = item("identity").flatMap(_.asString).flatMap(checks.get).getOrElse(Vector.empty)
            item.add("validation", registered.asJson)
          }))))
        selected.add("closureChecks", plan.phaseChecks.asJson)
      }
      for {
        design <- _decode_design[Design](projected)
        _ <- _design_issue(value.binding, design).toLeft(())
      } yield value.copy(design = Some(design))
  }

  private def _save_c(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
      source: InstanceRecord, value: Attempt, result: Boolean): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(source, result), source,
      source.revision, F.history(source,
        source.currentProgression.map(_.value).getOrElse("phase.Implementation"),
        if (result) resultCause else intentCause),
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
    observation.provider == "codex" && (for {
      raw <- observation.metadata.get("caller_observation").flatMap(text =>
        io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption)
      // Historical adoption did not inspect the receipt's raw effort field.
      replay <- _caller_result_c(value.copy(disposition = "caller-claimed", design = None, stepDesign = None,
        observedDesigner = None), raw, legacyReplay = value.callerRoute.isEmpty && observation.effort.isEmpty).toOption
      if replay.disposition == "adopted" && replay.design == value.design && replay.stepDesign == value.stepDesign
      verified <- replay.observedDesigner
    } yield verified.model == observation.model && observation.effort.forall(verified.effort.contains) &&
      observation.entitlement.forall(verified.entitlement.contains) &&
      Set("caller", "participant", "phase_strategy_request", "phase_strategy_work", "execution_id", "receipt_source")
        .forall(key => verified.metadata.get(key) == observation.metadata.get(key))).contains(true)

  private def _caller_resource_c(resource: String): Consequence[org.goldenport.cncf.resource.ResourceReference.Url] =
    org.goldenport.cncf.resource.ResourceReference.parseC(resource).flatMap {
      case file: org.goldenport.cncf.resource.ResourceReference.Url if file.scheme == "file" => Consequence.success(file)
      case _ => F.invalid("Phase caller evidence requires a configured file Resource")
    }

  private def _caller_resource_facts(pointer: CallerResource, revision: String): Map[String, String] =
    Map("caller_resource" -> pointer.resource, "caller_resource_sha256" -> pointer.sha256,
      "provenance" -> "project-caller-observed", "claim_revision" -> revision)

  /** Replay the observation admitted by the Resource bridge without rereading
    * its original file. The retained observation includes the exact returned bytes. */
  /** A native caller-ready choice is issued before Claim can authorize a launch.
    * A different adopted Plan can replace that unattended Step request while
    * the original intent remains in history. A Claim or execution observation
    * requires its own reconciliation.
    */
  def obsoleteUnclaimedStep(value: Attempt, binding: Binding, step: GoalPhaseStepStrategy.Binding): Boolean =
    value.binding.session == binding.session && value.binding.base == binding.base &&
      value.binding.plan.identity == binding.plan.identity && value.binding.plan.phase == binding.plan.phase &&
      value.binding.plan.repository == binding.plan.repository && value.binding.plan.revision != binding.plan.revision &&
      value.stepBinding.exists(_ != step) && value.disposition == "caller-ready" &&
      value.callerRoute.exists(_.context.nonEmpty) && value.callerChoice.nonEmpty && value.callerClaim.isEmpty &&
      value.design.isEmpty && value.stepDesign.isEmpty && value.observedDesigner.isEmpty &&
      value.reason.isEmpty && value.evidence == _selection_facts(value)

  private def _retained_caller_capture(value: Attempt): Option[(Json, CallerResource, Attempt)] = for {
    claim <- value.callerClaim
    pending <- scala.util.Try(BigInt(claim.pendingRevision)).toOption.filter(_ >= 0)
    resource <- value.evidence.get("caller_resource")
    digest <- value.evidence.get("caller_resource_sha256").filter(_.matches("[0-9a-f]{64}"))
    if _caller_resource_c(resource).isSuccess
    pointer = CallerResource("sm-workflow.phase-design-caller-resource.v1", resource, digest)
    raw <- value.evidence.get("caller_observation").flatMap(text =>
      io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption)
    claimed = value.copy(disposition = "caller-claimed", design = None, stepDesign = None, observedDesigner = None,
      reason = None, evidence = Map.empty)
    replay <- _caller_result_c(claimed, raw).toOption
    if value.evidence == replay.evidence ++ _caller_resource_facts(pointer, (pending + 1).toString)
  } yield (raw, pointer, replay)

  private def _correction_origin(value: Attempt): Option[(Json, CallerResource)] = for {
    capture <- _retained_caller_capture(value)
    if value.stepBinding.isEmpty && value.stepDesign.isEmpty && value.design.isEmpty
    (raw, pointer, replay) = capture
    if replay.disposition == "design-invalid"
    if (value.disposition == "design-invalid" && value.reason == replay.reason) ||
      (value.disposition == "uncertain" && value.observedDesigner.isEmpty && value.reason.contains(_legacy_refusal))
    if _terminal_design_bytes(raw).exists(_text)
  } yield (raw, pointer)

  private def _entitlement_correction_origin(value: Attempt): Option[(Json, CallerResource)] = for {
    origin <- Option.when(value.stepBinding.nonEmpty && value.disposition == "attribution-mismatch" &&
      value.reason.contains("phase-design-attribution-mismatch: entitlement") &&
      value.design.isEmpty && value.stepDesign.isEmpty && value.observedDesigner.isEmpty)(value)
    capture <- _retained_caller_capture(origin)
    (raw, pointer, replay) = capture
    if replay.disposition == value.disposition && replay.reason == value.reason
    if raw.hcursor.downField("rawObservation").downField("observed").get[String]("entitlement").contains("unknown")
  } yield (raw, pointer)

  def correctionEligible(value: Attempt): Boolean =
    _correction_origin(value).nonEmpty || _entitlement_correction_origin(value).nonEmpty

  private def _without_observed_entitlement(raw: Json): Option[Json] = for {
    execution <- raw.hcursor.downField("rawObservation").focus
    observed <- execution.hcursor.downField("observed").focus
  } yield raw.mapObject(_.add("rawObservation",
    execution.mapObject(_.add("observed", observed.mapObject(_.remove("entitlement"))))))

  private def _corrected_entitlement(prior: Attempt, next: Attempt): Boolean =
    next.callerChoice == prior.callerChoice && next.callerClaim == prior.callerClaim && (for {
      origin <- _entitlement_correction_origin(prior)
      (original, oldPointer) = origin
      capture <- _retained_caller_capture(next)
      (corrected, newPointer, replay) = capture
      observed <- corrected.hcursor.downField("rawObservation").downField("observed").focus
      if observed.hcursor.downField("entitlement").focus.forall(_.isNull)
      if newPointer.resource != oldPointer.resource && newPointer.sha256 != oldPointer.sha256
      if replay.disposition == "adopted" && admitted(next)
      claimRevision <- next.evidence.get("claim_revision")
      if next == _with_resource(replay, newPointer.resource, newPointer.sha256, "project-caller-observed", claimRevision)
      expected <- _without_observed_entitlement(original)
    } yield _without_observed_entitlement(corrected).contains(expected)).contains(true)

  private def _execution_without_design(raw: Json): Option[Json] = for {
    execution <- raw.hcursor.downField("rawObservation").focus
    terminal <- execution.hcursor.downField("terminalReturn").focus
  } yield raw.mapObject(_.add("rawObservation", execution.mapObject(_.remove("designBytes")
    .add("terminalReturn", terminal.mapObject(_.remove("resultBytes"))))))

  private def _corrected_design(prior: Attempt, next: Attempt): Boolean =
    next.disposition == "adopted" && next.reason.isEmpty &&
      next.callerChoice == prior.callerChoice && next.callerClaim == prior.callerClaim && admitted(next) &&
      (for {
        origin <- _correction_origin(prior)
        (original, oldpointer) = origin
        capture <- _retained_caller_capture(next)
        (corrected, newpointer, replay) = capture
        if newpointer.resource != oldpointer.resource && newpointer.sha256 != oldpointer.sha256
        if replay.disposition == "adopted" && replay.design == next.design
        execution <- _execution_without_design(original)
      } yield _execution_without_design(corrected).contains(execution)).contains(true)

  /** Replay checks every append-only transition. A corrected design attaches
    * to the same completed execution that returned a structurally unusable design. */
  def follows(prior: Attempt, next: Attempt): Boolean = {
    val same = next.copy(disposition = prior.disposition, design = prior.design,
      observedDesigner = prior.observedDesigner, stepDesign = prior.stepDesign, reason = prior.reason, evidence = prior.evidence,
      callerChoice = prior.callerChoice, callerClaim = prior.callerClaim) == prior
    same && (prior.disposition match {
      case "pending" => next.callerClaim.isEmpty && (next.callerChoice.isEmpty || next.disposition == "caller-ready")
      case "caller-ready" => next.disposition == "caller-claimed" && next.callerChoice == prior.callerChoice &&
        next.callerClaim.nonEmpty && next.design.isEmpty && next.stepDesign.isEmpty && next.observedDesigner.isEmpty
      case "caller-claimed" => next.callerChoice == prior.callerChoice && next.callerClaim == prior.callerClaim &&
        Set("adopted", "design-invalid", "attribution-mismatch", "unavailable", "uncertain")(next.disposition)
      case "uncertain" => _recover_legacy(prior).contains(next) || _corrected_design(prior, next)
      case "design-invalid" => _corrected_design(prior, next)
      case "attribution-mismatch" => _corrected_entitlement(prior, next)
      case _ => false
    })
  }

  private def _caller_route(declaration: F.Declaration, core: ActionCall.Core): CallerRoute = {
    val resolved = GoalPhaseOperatingProfiles.runtimeDefaults(GoalPhaseOperatingProfiles.context(declaration), core)
    val context = GoalPhaseOperatingProfiles.currentOrigin(resolved).filter(caller =>
      GoalPhaseNativeExecution.contextValid(caller) && resolved.executionOrigin.forall(origin =>
        (origin.current.profile.provider: String) == "codex" && (origin.current.contextIdentity: String) == caller))
    CallerRoute(context, declaration.target.root.toAbsolutePath.normalize.toString)
  }

  private def _designer_family(designer: String): Option[(String, String)] = designer match {
    case "gpt-6-astra" => Some("astra" -> "gpt-6.3-astra")
    case "gpt-6-sol" => Some("sol" -> "gpt-6.2-sol")
    case "gpt-6-terra" => Some("terra" -> "gpt-6.1-terra")
    case _ => None
  }

  private def _versioned_model(model: String, family: String): Boolean =
    Option(model).exists(value => value.length <= 128 &&
      value.matches(s"gpt-[0-9]+[.][0-9]+-$family(?:[.-][A-Za-z0-9][A-Za-z0-9.-]*)?"))

  private def _caller_model_matches(value: Attempt, model: String): Boolean =
    _designer_family(value.requestedDesigner).exists { case (family, _) =>
      model == value.requestedDesigner || _versioned_model(model, family)
    }

  private def _configured_model(values: Map[String, ConfigurationValue], key: String): Option[ConfigurationValue] =
    values.get(key).orElse {
      val separator = key.indexOf('.')
      if (separator < 0) None
      else values.get(key.take(separator)).flatMap {
        case ConfigurationValue.ObjectValue(children) => _configured_model(children, key.drop(separator + 1))
        case invalid => Some(invalid)
      }
    }

  private def _concrete_model_c(value: Attempt, core: ActionCall.Core): Consequence[String] =
    _designer_family(value.requestedDesigner).fold[Consequence[String]](Consequence.configurationInvalid("Invalid strategy designer family")) {
      case (family, packaged) =>
        val key = s"textus.ai.model-families.$family"
        core.component.flatMap(_.subsystem).flatMap(subsystem =>
          _configured_model(subsystem.configuration.configuration.values, key)) match {
          case None => Consequence.success(packaged)
          case Some(ConfigurationValue.StringValue(model)) if _versioned_model(model, family) => Consequence.success(model)
          case Some(_) => Consequence.configurationInvalid(s"$key requires a versioned Codex $family model")
        }
    }

  private def _caller_choice_c(value: Attempt, core: ActionCall.Core, model: String): Consequence[WorkflowAiDispatch.CallerChoice] = {
    val kind = workKind(value)
    val scope = WorkflowAiDispatch.Scope(value.request, kind, subject(value),
      Some(value.stepBinding.map(_.base.tree).getOrElse(value.binding.base.tree)), criteria(value.binding.plan),
      Vector(value.binding.plan.identity + "@" + value.binding.plan.revision),
      if (value.stepBinding.nonEmpty) "GoalPhaseStepStrategy" else "GoalPhaseStrategy")
    val family = value.stepBinding.map(GoalPhaseStepStrategy.requestedFamily).getOrElse("astra")
    val routine = value.stepBinding.exists(binding => GoalPhaseStepStrategy.isRoutine(binding))
    val role = if (routine) "ordinary" else "hardest"
    val thinking = if (routine) "standard-work" else "deep-thinking"
    val work = WorkflowAiDispatch.GenericWork(scope, value.work, schema(value), None, thinking, 60000L, 0L,
      65536, WorkflowAiDispatch.reviewMaximumBytes, workKind = Some(kind))
    val fallback = WorkflowAiDispatch.Decision("codex", role, model, "medium",
      "Selected Codex designer for the captured task", Some(thinking))
    WorkflowCodexLaunch.resolveC(core, None, None).flatMap { preference =>
      val chosen = if (preference.model.value.nonEmpty)
        Consequence.success(fallback.copy(codexLaunch = Some(_designer_effort(preference))))
      else WorkflowAiDispatch.assignmentRunnerC(core).flatMap {
        case Some(_) => WorkflowAiDispatch.resolveExplicitFamilyC(core, fallback, family,
          preference.effort.value.getOrElse("medium"))
        case None => WorkflowCodexLaunch.resolveC(core, Some(model), Option.when(routine)("medium"))
          .map(launch => fallback.copy(codexLaunch = Some(_designer_effort(launch))))
      }
      chosen.flatMap { authorized =>
        WorkflowAiDispatch.resolveCallerLocalC(core, work, authorized)(decision =>
          decision.transport == "codex" && decision.requestedModel == authorized.requestedModel &&
            decision.requestedEffort == authorized.requestedEffort)
      }
    }
  }

  private def _selected_designer_matches(value: Attempt, choice: WorkflowAiDispatch.CallerChoice): Boolean =
    choice.decision.familySelection match {
      case Some(f) if f.capability == WorkflowAiDispatch.assignmentResolutionCapability =>
        f.selectionKind.contains("explicit") &&
          f.family == value.stepBinding.map(GoalPhaseStepStrategy.requestedFamily).getOrElse("astra")
      case _ => choice.decision.codexLaunch.exists(_.model.source == "host") ||
        choice.decision.requestedModel.exists(model => _caller_model_matches(value, model))
    }

  private def _designer_effort(launch: WorkflowCodexLaunch.Selection): WorkflowCodexLaunch.Selection =
    if (launch.effort.value.nonEmpty) launch else launch.copy(effort = WorkflowCodexLaunch.Field("work", Some("medium")))

  private def _caller_authorized(value: Attempt, declaration: F.Declaration, core: ActionCall.Core, caller: String): Boolean =
    value.callerRoute match {
      case Some(route) => route.context.contains(caller) && route == _caller_route(declaration, core) &&
        value.callerChoice.exists(choice => choice.decision.transport == "codex" &&
          _selected_designer_matches(value, choice))
      case None => declaration.executionOrigin.exists(origin => (origin.current.contextIdentity: String) == caller &&
        (origin.current.profile.provider: String) == "codex" &&
        value.callerChoice.exists(choice => (choice.decision.model: String) == (origin.current.profile.model: String))) &&
        declaration.logicalOrigin.forall(value => (value: String) == caller)
    }

  private def readOnlySource(value: Attempt, route: CallerRoute): Json = {
    val paths = value.stepBinding.map(_.step.ownedPaths)
      .getOrElse {
        val owned: Vector[String] = value.binding.plan.steps.flatMap(_.ownedPaths)
        owned.distinct
      }
    val base = value.stepBinding.map(_.base).getOrElse(value.binding.base)
    Json.obj("checkout" -> Json.fromString(route.checkout), "head" -> Json.fromString(base.head),
      "tree" -> Json.fromString(base.tree), "paths" -> Json.fromValues(paths.map(Json.fromString)))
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
      _caller_authorized(pending.value, declaration, core, input.callerIdentity)) Consequence.unit
      else F.invalid("Phase design claim crosses its exact unclaimed caller intent")
    schemaJson <- schema(pending.value).toJsonStringC.flatMap(encoded => io.circe.parser.parse(encoded)
      .fold(error => F.invalid(error.message), Consequence.success))
    choice <- pending.value.callerChoice.map(Consequence.success).getOrElse(F.invalid("Phase design caller selection is absent"))
    purpose = pending.value.callerRoute.fold("; preserve exact scope and checks. No tools or source edits.")(_ =>
      "; preserve exact scope and checks. Read only the listed paths at the supplied checkout and revision. " +
      "Use read-only Git or file inspection. Do not edit files, run builds or change workflow state.")
    resultContract = if (pending.value.stepBinding.nonEmpty)
      " Return sourceAnchors as a nonempty list of exact strings from binding.step.ownedPaths. " +
        "Use testNotes for explanations about the existing checks. The workflow sets testTargets from the Plan. " +
        "Return only the result schema fields and do not propose new commands."
      else " Preserve each Step's identity, order, owned paths and dependencies exactly as bound. " +
        "Use only issued condition IDs in criteria and cover all required and optional conditions. " +
        "Use validationNotes and closureNotes for explanations about existing checks. " +
        "The workflow sets executable checks from the Plan. Return only the result schema fields and do not propose new commands."
    designInput = Json.obj((Vector("schema" -> Json.fromString("sm-workflow.phase-design-input.v1"),
      "binding" -> designInputJson(pending.value), "result_schema" -> schemaJson,
      "purpose" -> Json.fromString(subject(pending.value) + purpose + resultContract)) ++
      choice.decision.requestedModel.map(model => "model" -> Json.fromString(model)) ++
      choice.decision.requestedEffort.map(effort => "reasoningEffort" -> Json.fromString(effort)) ++
      choice.decision.codexLaunch.map(value => "codexLaunch" -> value.asJson) ++
      pending.value.callerRoute.map(route => "readOnlySource" -> readOnlySource(pending.value, route)))*).noSpaces
    claim = Claim(input.callerIdentity, session.participantIdentity, input.pendingRevision)
    saved <- _save_c(session, declaration, core, pending.record,
      pending.value.copy(disposition = "caller-claimed", callerClaim = Some(claim)), true)
  } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimResult(
    "sm-workflow.phase-design-claim-ack.v1", "claimed", input.sessionId, input.strategyReference,
    input.attemptIdentity, input.sourceRevision, input.pendingRevision, saved.record.revision.value.toString,
    input.callerIdentity, session.participantIdentity, designInput)

  private def _terminal_design_bytes(raw: Json): Option[String] = {
    val cursor = raw.hcursor
    val execution = cursor.downField("rawObservation")
    val terminal = execution.downField("terminalReturn")
    for {
      bytes <- execution.get[String]("designBytes").toOption
      if cursor.get[String]("outcome").toOption.contains("completed")
      if terminal.get[String]("status").toOption.contains("completed")
      if terminal.get[String]("resultBytes").toOption.contains(bytes)
    } yield bytes
  }

  /** Caller owns the actual launch/terminal observation, as for ordinary
    * strategic caller reports. Model selection alone is never provenance. */
  private def _caller_result_c(pending: Attempt, raw: Json, legacyReplay: Boolean = false): Consequence[Attempt] = {
    val c = raw.hcursor
    val binding = for {
      claim <- pending.callerClaim
      choice <- pending.callerChoice
      if pending.disposition == "caller-claimed"
      if choice.decision.transport == "codex"
      if pending.callerRoute.forall(route => route.context.contains(claim.caller) &&
        _selected_designer_matches(pending, choice))
      if c.get[String]("schema").toOption.contains("sm-workflow.phase-design-observation.v1")
      if c.get[String]("callerIdentity").toOption.contains(claim.caller)
      if c.get[String]("participantIdentity").toOption.contains(claim.participant)
      if c.get[String]("request").toOption.contains(pending.request) && c.get[String]("work").toOption.contains(pending.work)
      launch <- c.downField("rawObservation").downField("launchReturn").focus
      execution <- launch.hcursor.get[String]("agent_id").toOption.orElse(launch.hcursor.get[String]("task_name").toOption).filter(_text)
      if launch.hcursor.get[String]("agent_id").toOption.forall(value => (value: String) == execution) &&
        launch.hcursor.get[String]("task_name").toOption.forall(value => (value: String) == execution)
      terminal <- c.downField("rawObservation").downField("terminalReturn").focus
      if terminal.hcursor.get[String]("executorIdentity").toOption.contains(execution)
      actual <- c.downField("rawObservation").downField("observed").focus
      if actual.hcursor.get[String]("executorIdentity").toOption.contains(execution)
      model <- actual.hcursor.get[Option[String]]("model").toOption.filter(_.forall(_text))
      effort <- if (legacyReplay) Some(None) else actual.hcursor.get[Option[String]]("effort").toOption.filter(_.forall(_text))
      entitlement <- actual.hcursor.get[Option[String]]("entitlement").toOption.filter(_.forall(_text))
    } yield (claim, choice, execution, model, effort, entitlement)
    binding.map { (claim, choice, execution, model, effort, entitlement) =>
      val metadata = Map("ai.execution.provider" -> "codex", "caller" -> claim.caller, "participant" -> claim.participant,
        "phase_strategy_request" -> pending.request, "phase_strategy_work" -> pending.work,
        "execution_id" -> execution, "receipt_source" -> "project-caller-observed",
        "caller_observation" -> raw.noSpaces)
      val completed = _terminal_design_bytes(raw)
      val attribution = metadata ++ model.map("observed_model" -> _) ++ effort.map("observed_effort" -> _) ++
        entitlement.map("observed_entitlement" -> _)
      val mismatch = Vector(
        Option.when(model.exists(actual => choice.decision.requestedModel.exists(expected => (expected: String) != (actual: String))))("model"),
        Option.when(effort.exists(actual => choice.decision.requestedEffort.exists(expected => (expected: String) != (actual: String))))("effort"),
        Option.when(entitlement.exists(value => (value: String) != "codex-subscription"))("entitlement")
      ).flatten
      val outcome = completed match {
        case None => pending.copy(disposition = "uncertain", evidence = attribution,
          reason = Some("phase-design-terminal-result-unconfirmed: expected completed execution and matching result bytes"))
        case Some(_) if mismatch.nonEmpty => pending.copy(disposition = "attribution-mismatch", evidence = attribution,
          reason = Some("phase-design-attribution-mismatch: " + mismatch.mkString(", ")))
        case Some(bytes) =>
          val observed = Some(Observation("codex", model, attribution, effort, entitlement))
          val design = io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(bytes)
            .left.map(_ => "result: expected a valid JSON design object")
            .flatMap(_accept_design(pending, _))
          design match {
            case Right(value) => value.copy(disposition = "adopted", observedDesigner = observed,
              evidence = attribution, reason = None)
            case Left(issue) => pending.copy(disposition = "design-invalid", observedDesigner = observed,
              evidence = attribution, reason = Some(issue))
          }
      }
      Consequence.success(outcome)
    }.getOrElse(F.invalid("Phase design observation crosses its claimed caller or execution"))
  }

  private def _with_resource(value: Attempt, resource: String, digest: String, provenance: String,
      revision: String): Attempt = {
    val facts = Map("provenance" -> provenance, "caller_resource" -> resource, "caller_resource_sha256" -> digest)
    value.copy(evidence = value.evidence ++ facts + ("claim_revision" -> revision),
      observedDesigner = value.observedDesigner.map(observation => observation.copy(metadata = observation.metadata ++ facts)))
  }

  // Reuse the claim-bound capture already admitted by the normal Resource port.
  // The retained observation, rather than a new file read or execution, is the input.
  private def _retained_result(value: Attempt): Option[Attempt] =
    _retained_caller_capture(value).map { case (_, pointer, replay) =>
      _with_resource(replay, pointer.resource, pointer.sha256, "project-caller-observed", value.evidence("claim_revision"))
    }

  private def _recover_legacy(value: Attempt): Option[Attempt] =
    Option.when(value.disposition == "uncertain" && value.reason.contains(_legacy_refusal))(value)
      .flatMap(_retained_result).filter(result => Set("adopted", "design-invalid")(result.disposition))

  def canRedesign(value: Attempt): Boolean =
    value.disposition == "design-invalid" && _retained_result(value).exists(_.disposition == "design-invalid")

  def reportC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, pending: Saved,
      input: org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicObservationInput):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
    _ <- GoalPhaseParticipantAdmission.admitC(session.participantIdentity, core.executionContext)
    correction = correctionEligible(pending.value)
    _ <- if (session.current == pending.record && pending.value.binding.session == input.sessionId &&
      pending.value.request == input.strategyReference && pending.value.work == input.attemptIdentity &&
      pending.value.sourceRevision == input.sourceRevision && pending.record.revision.value.toString == input.pendingRevision &&
      pending.value.callerClaim.exists(claim => claim.participant == session.participantIdentity &&
        pending.value.callerRoute.fold(declaration.logicalOrigin.orElse(
          declaration.executionOrigin.map(_.current.contextIdentity)).contains(claim.caller))(_ =>
          _caller_authorized(pending.value, declaration, core, claim.caller)))) Consequence.unit
      else F.invalid("Phase design report crosses its claimed native frontier")
    _ <- if (pending.value.disposition == "caller-claimed" ||
      correction && pending.record.suspension.isEmpty) Consequence.unit
      else F.invalid("Phase design report requires an active claim or an eligible completed design correction")
    raw <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(input.observation).fold(e => F.invalid(e.message), Consequence.success)
    sources = core.component.toVector.flatMap(_.port.entries.collect { case value: CallerReceiptSource => value })
    _ <- if (sources.size <= 1) Consequence.unit else F.invalid("Phase design receipt sources are ambiguous")
    claimed = if (correction) pending.value.copy(disposition = "caller-claimed") else pending.value
    verified <- sources.headOption.fold(Consequence.success(Option.empty[Attempt]))(_.observeC(claimed, raw, core))
    accepted = verified.filter(value => follows(pending.value, value) &&
      (value.disposition != "adopted" || admitted(value)))
    value <- if (correction)
      accepted.fold(F.invalid[Attempt]("Phase design correction does not match the completed caller execution"))(Consequence.success)
      else Consequence.success(accepted.getOrElse(pending.value.copy(disposition = "uncertain",
        reason = Some("phase-design-caller-receipt-source-unavailable"),
        evidence = Map("caller_observation" -> raw.noSpaces))))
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
      "disposition" -> value.disposition, "requestedDesigner" -> _selected_designer(value),
      "strategyKind" -> (if (value.stepBinding.nonEmpty) "step" else "phase"),
      "stepIdentity" -> value.stepBinding.map(_.step.identity).getOrElse(""),
      "observedProvider" -> value.observedDesigner.map(_.provider).getOrElse("unknown"),
      "requestedEffort" -> value.callerChoice.flatMap(_.decision.requestedEffort).getOrElse("unknown"),
      "observedModel" -> value.observedDesigner.flatMap(_.model).getOrElse("unknown"),
      "observedEffort" -> value.evidence.getOrElse("observed_effort", "unknown"),
      "observedEntitlement" -> value.evidence.getOrElse("observed_entitlement", "unknown"),
      "inputTokens" -> value.evidence.getOrElse("ai.usage.input_tokens", "unknown"),
      "outputTokens" -> value.evidence.getOrElse("ai.usage.output_tokens", "unknown"),
      "callerIdentity" -> value.callerClaim.map(_.caller)
        .orElse(value.callerRoute.filter(_ => value.disposition == "caller-ready").flatMap(_.context)).getOrElse(""),
      "reason" -> value.reason.getOrElse("")))))

  def advanceC(session: F.Session, declaration: F.Declaration, source: InstanceRecord,
      binding: Binding, prior: Option[Saved], core: ActionCall.Core,
      step: Option[GoalPhaseStepStrategy.Binding] = None): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
    val retained = prior.filter(saved => step.fold(saved.value.binding == binding && saved.value.stepBinding.isEmpty)(
      selected => saved.value.stepBinding.contains(selected)))
    val route = _caller_route(declaration, core)
    val fresh = step.fold(intent(binding, source.revision.value.toString))(
      selected => stepIntent(binding, selected, source.revision.value.toString)).copy(callerRoute = Some(route))
    def _start_c_():
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- validateBindingC(binding)
      model <- route.context.fold(Consequence.success(Option.empty[String]))(_ => _concrete_model_c(fresh, core).map(Some(_)))
      saved <- _save_c(session, declaration, core, source, fresh, false)
      actual = model match {
        case None => saved.value.copy(disposition = "unavailable", reason = Some("No authorized Codex design caller context."),
          evidence = Map("send_state" -> "not-sent"))
        case Some(concrete) => _caller_choice_c(saved.value, core, concrete) match {
          case Consequence.Success(selected) =>
            val ready = saved.value.copy(disposition = "caller-ready", callerChoice = Some(selected))
            ready.copy(evidence = _selection_facts(ready))
          case Consequence.Failure(conclusion) => saved.value.copy(disposition = "unavailable",
            reason = Some("Codex caller selection refused: " + conclusion.toString), evidence = Map("send_state" -> "not-sent"))
        }
      }
      result <- _save_c(session, declaration, core, saved.record, actual, true)
      response <- waitC(result.record, actual, "Phase strategy attempt retained",
        if (admitted(actual)) "The adopted strategy precedes implementation; continue with ordinary Advance."
        else if (actual.disposition == "caller-ready") "Claim the Phase design through claimGoalPhaseStrategicAttempt: reference=" +
          actual.request + "; attempt=" + actual.work + "; source=" + actual.sourceRevision + "; pending=" + result.record.revision.value
        else actual.reason.getOrElse("Phase strategy was not admitted; implementation remains unissued."))
    } yield response
    (retained, prior) match {
      case (None, Some(saved)) if step.exists(selected => !obsoleteUnclaimedStep(saved.value, binding, selected)) &&
          (!Set("adopted", "unavailable")(saved.value.disposition) ||
            saved.value.disposition == "unavailable" && !conclusivelyUnsent(saved.value)) =>
        waitC(source, saved.value, "Prior Step strategy requires reconciliation",
          "Changed inputs cannot authorize a replacement for an unresolved inference or caller claim.")
      case (Some(saved), _) if conclusivelyUnsent(saved.value) &&
          route.context.exists(context => !saved.value.callerRoute.flatMap(_.context).contains(context)) => _start_c_()
      case (Some(saved), _) if canRedesign(saved.value) => _start_c_()
      case (Some(saved), _) => _recover_legacy(saved.value) match {
        case Some(actual) => for {
          result <- _save_c(session, declaration, core, source, actual, true)
          response <- waitC(result.record, actual, "Retained design result reassessed",
            if (admitted(actual)) "The completed design has been adopted with the Plan checks. Continue with ordinary Advance."
            else actual.reason.getOrElse("The retained completed design is invalid. Continue with ordinary Advance."))
        } yield response
        case None => waitC(source, saved.value, "Phase strategy awaits an attributable result",
          saved.value.reason.getOrElse("The retained strategy intent has no admitted result; no duplicate dispatch is permitted."))
      }
      case (None, _) => _start_c_()
    }
  }
}
