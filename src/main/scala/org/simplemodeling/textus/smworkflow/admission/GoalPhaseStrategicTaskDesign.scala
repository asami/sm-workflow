/**
 * @since   Nov. 29, 2026
 *  version Nov. 30, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, DecodingFailure, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.cncf.workflow.WorkflowResultJsonV1
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{WorkflowContinuation, WorkflowInteraction}

/** Stateless strategy decisions. Evidence is supplied by the owning workflow;
  * this object neither observes a provider nor grants an execution effect.
  */
private[smworkflow] object GoalPhaseStrategicTaskDesign {
  final case class Candidate(head: String, tree: String)
  given Encoder[Candidate] = deriveEncoder
  given Decoder[Candidate] = deriveDecoder
  /** Passive facts from the actual issued request; this conveys no effect authority. */
  final case class IssuedContext(session: String, sourceRevision: String, generation: Long,
    workKind: String, step: Option[String], planIdentity: String, planRevision: String,
    goal: String, candidate: Option[Candidate], evidenceReferences: Vector[String],
    checks: Vector[String], capabilities: Option[Vector[String]],
    taskSpecification: Option[TaskSpecification] = None, takeOverReason: Option[String] = None,
    application: Option[GoalPhaseStepStrategy.Application] = None,
    partialResume: Option[GoalPhasePartialWork.Resume] = None,
    partialBaseline: Option[GoalPhasePartialWork.Observation] = None)
  object IssuedContext {
    given Encoder[IssuedContext] = deriveEncoder[IssuedContext].mapJson(_.mapObject(_.filter {
      case ("step" | "candidate" | "capabilities" | "taskSpecification" | "takeOverReason" | "application" | "partialResume" | "partialBaseline", value) => !value.isNull
      case _ => true
    }))
    private val decoder: Decoder[IssuedContext] = deriveDecoder
    given Decoder[IssuedContext] = Decoder.instance { cursor =>
      if (Vector("step", "candidate", "capabilities", "taskSpecification", "takeOverReason", "application", "partialResume", "partialBaseline").exists(k => cursor.downField(k).focus.exists(_.isNull)))
        Left(DecodingFailure("Optional issued strategy facts must be absent or valid", cursor.history))
      else decoder.tryDecode(cursor).flatMap(value =>
        if (issuedValid(value)) Right(value)
        else Left(DecodingFailure("Invalid issued strategy facts", cursor.history)))
    }
  }

  def captureIssued(request: GoalPhaseNativeWork.Request): Option[IssuedContext] = {
    if (request == null || request.selectedPlan == null || request.stepIdentity == null ||
        request.candidate == null || request.checksReceipt == null ||
        request.selectedPlan.steps == null || request.selectedPlan.steps.exists(_ == null)) None
    else {
      val checks = request.stepIdentity match {
        case Some(step) => request.selectedPlan.steps.find(_.identity == step).map(_.checks)
        case None => Some(request.selectedPlan.phaseChecks)
      }
      checks.flatMap { selected =>
        val candidate = _issued_candidate(request)
        val result = IssuedContext(request.instanceIdentity, request.sourceRevision, request.generation,
          request.kind, request.stepIdentity, request.selectedPlan.identity, request.selectedPlan.revision,
          request.purpose, candidate, request.checksReceipt.toVector, selected, None,
          application = request.strategyContext.flatMap(_.application),
          partialResume = request.partialResume, partialBaseline = request.partialBaseline)
        Option.when(issuedValid(result))(result)
      }
    }
  }

  def issuedValid(value: IssuedContext): Boolean = value != null &&
    Vector(value.session, value.sourceRevision, value.workKind, value.planIdentity,
      value.planRevision, value.goal).forall(_text) && value.generation >= 0 &&
    value.step != null && value.step.forall(_text) && value.candidate != null &&
    value.candidate.forall(c => c != null && _text(c.head) && _text(c.tree)) &&
    _texts(value.evidenceReferences) && _texts(value.checks) && value.capabilities != null &&
    value.capabilities.forall(_texts) && value.taskSpecification != null &&
    value.taskSpecification.forall(_task_valid) && value.takeOverReason != null &&
    value.takeOverReason.forall(_text) && !(value.taskSpecification.nonEmpty && value.takeOverReason.nonEmpty) &&
    value.application != null && value.application.forall(GoalPhaseStepStrategy.applicationValid)

  /** A retained check failure supplies a candidate only for its own unique RepairStep. */
  private def _issued_candidate(request: GoalPhaseNativeWork.Request): Option[Candidate] = {
    if (request == null || request.candidate == null) None
    else request.candidate match {
      case Some(value) => Option(value).map(v => Candidate(v.head, v.tree))
      case None if request.kind == "RepairStep" && request.stepIdentity != null && request.stepIdentity.nonEmpty &&
          request.selectedPlan != null && request.selectedPlan.steps != null &&
          request.selectedPlan.steps.count(step => step != null && request.stepIdentity.contains(step.identity)) == 1 &&
          request.checkFailure != null =>
        request.checkFailure.filter(failure => failure != null && failure.validation != null &&
          request.stepIdentity.contains(failure.validation.step) &&
          GoalPhaseNativeWork.admitCheckFailureContextC(failure).isSuccess)
          .flatMap(failure => Option(failure.validation.candidate)).map(value => Candidate(value.head, value.tree))
      case _ => None
    }
  }

  def issuedMatches(request: GoalPhaseNativeWork.Request): Boolean =
    request != null && request.strategyContext != null &&
      request.strategyContext.forall { value =>
        if (!issuedValid(value) || !value.application.forall(GoalPhaseStepStrategy.applicationMatches(_, request))) false
        else value.taskSpecification match {
          case None => captureIssued(request).contains(value.copy(takeOverReason = None))
          case Some(spec) =>
            value.candidate.contains(spec.candidate) &&
              captureIssued(request).contains(value.copy(taskSpecification = None)) &&
              spec.mandatoryValidation == value.checks
        }
      }
  final case class StrategyContext(goal: String, currentState: String, constraints: Vector[String],
    evidence: Vector[String], attempts: Vector[Attempt], capabilities: Vector[String],
    candidate: Candidate, diagnostic: String, semanticContext: String, projectPolicy: String,
    toolVersion: String, decisionContract: String)
  final case class Attempt(strategy: String, candidate: Candidate, diagnostic: String, failed: Boolean)
  final case class Applicability(diagnostic: String, semanticContext: String, projectPolicy: String,
    toolVersion: String, evidence: Vector[String])
  final case class Directive(identity: String, version: String, applicability: Applicability,
    reviewViewpoints: Vector[String], executionInstructions: Vector[String], repairStrategy: String,
    decomposition: Vector[String], requiredContext: Vector[String], expectedOutputs: Vector[String],
    validationConditions: Vector[String], requiredCapabilities: Vector[String], provenance: String)

  /** Advisory output is not a Directive and grants no authority to edit or close work. */
  final case class AdvisoryOpportunity(owner: String, session: String, sequence: String, trigger: String)
  /** Owner-authenticated observation, not a model-selected measure or execution grant. */
  final case class AdvisoryProgressBaseline(evidenceReference: String, openFindings: Vector[String],
    check: String, mandatoryChecks: Vector[String])
  final case class AdvisoryBinding(candidate: Candidate, planIdentity: String, planRevision: String,
    opportunity: AdvisoryOpportunity, findings: Vector[String], evidenceReferences: Vector[String],
    originalEvidence: Vector[String], mandatoryChecks: Vector[String], allowedPaths: Vector[String],
    dependencies: Vector[String], priorApproachIds: Vector[String], priorActions: Vector[String],
    progressBaseline: Option[AdvisoryProgressBaseline] = None,
    candidates: Option[Vector[GoalPhaseNativeWork.AdvisoryApproach]] = None)
  final case class AdvisoryProgress(check: String, measure: String, baseline: Long, target: Long,
    direction: String, noNewMandatoryRegressions: Boolean, evidenceReference: String = "")
  final case class AdvisoryPresentation(cause: String, choice: String, consequences: String,
    uncertainty: String, nextVerification: String)
  final case class AdvisoryProposal(binding: AdvisoryBinding, approachId: String, instructions: String,
    rationale: String, cause: String, priorComparison: String, findings: Vector[String],
    evidenceReferences: Vector[String], originalEvidence: Vector[String], checks: Vector[String],
    paths: Vector[String], dependencies: Vector[String], openQuestions: Vector[String],
    progress: AdvisoryProgress, presentation: AdvisoryPresentation)

  /** Decision-stage advisory history is deliberately distinct from an issued
    * executable WorkOrder. It never contains a boundInput or Directive. */
  final case class AdvisoryIntent(participant: String, sourceRevision: String, requestReference: String,
    binding: AdvisoryBinding, contextDigest: String, attempt: String, continuation: String,
    inputReference: String, prompt: String, schemaDigest: String, outputBytes: Long, outputTokens: Long, inputLimit: Int)
  final case class AdvisoryOutcome(disposition: String, proposal: Option[AdvisoryProposal], evidence: Option[Json])
  final case class AdvisoryAttempt(intent: AdvisoryIntent, outcome: Option[AdvisoryOutcome])

  given Encoder[AdvisoryOpportunity] = deriveEncoder
  given Decoder[AdvisoryOpportunity] = deriveDecoder
  given Encoder[AdvisoryProgressBaseline] = deriveEncoder
  given Decoder[AdvisoryProgressBaseline] = deriveDecoder
  given Encoder[AdvisoryBinding] = deriveEncoder[AdvisoryBinding].mapJson(_.mapObject(_.filter {
    case (key, value) => key != "candidates" || !value.isNull
  }))
  given Decoder[AdvisoryBinding] = deriveDecoder
  given Encoder[AdvisoryProgress] = deriveEncoder
  given Decoder[AdvisoryProgress] = deriveDecoder
  given Encoder[AdvisoryPresentation] = deriveEncoder
  given Decoder[AdvisoryPresentation] = deriveDecoder
  given Encoder[AdvisoryProposal] = deriveEncoder
  given Decoder[AdvisoryProposal] = deriveDecoder
  given Encoder[AdvisoryIntent] = deriveEncoder
  given Decoder[AdvisoryIntent] = deriveDecoder
  given Encoder[AdvisoryOutcome] = deriveEncoder
  given Decoder[AdvisoryOutcome] = deriveDecoder
  given Encoder[AdvisoryAttempt] = deriveEncoder
  given Decoder[AdvisoryAttempt] = deriveDecoder

  private def _advisoryAttemptValid(value: AdvisoryAttempt): Boolean = {
    if (value == null || value.intent == null || value.outcome == null) return false
    val i = value.intent
    val b = i.binding
    val bindingValid = b != null && b.candidate != null && b.opportunity != null &&
      Vector(b.candidate.head, b.candidate.tree, b.planIdentity, b.planRevision, b.opportunity.owner,
        b.opportunity.session, b.opportunity.sequence, b.opportunity.trigger, i.participant, i.sourceRevision,
        i.requestReference, i.contextDigest, i.attempt, i.continuation, i.inputReference, i.schemaDigest).forall(_text) &&
      _texts(b.findings) && b.findings.nonEmpty && _texts(b.evidenceReferences) && b.evidenceReferences.nonEmpty &&
      b.originalEvidence != null && b.originalEvidence.nonEmpty && b.originalEvidence.forall(s => s != null && s.nonEmpty) &&
      _texts(b.mandatoryChecks) && b.mandatoryChecks.nonEmpty && _texts(b.allowedPaths) && b.allowedPaths.nonEmpty &&
      _texts(b.dependencies) && _texts(b.priorApproachIds) && _texts(b.priorActions) &&
      _advisoryBaselineValid(b) && _advisoryCandidatesValid(b) && i.sourceRevision.toLongOption.exists(_ > 0) && i.prompt != null && i.prompt.nonEmpty &&
      i.prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 512 * 1024 &&
      i.outputBytes > 0 && i.outputTokens > 0 && i.inputLimit > 0 && i.inputLimit <= 512 * 1024
    bindingValid && value.outcome.forall { result =>
      result != null && result.proposal != null && result.evidence != null &&
        result.evidence.exists(e => e != null && e.asObject.exists(_.nonEmpty)) && (result.disposition match {
          case "completed" => result.proposal.exists(p => validateAdvisory(b, p).isRight)
          case "no-dispatch" | "unavailable" | "declined" | "invalid" | "unknown" => result.proposal.isEmpty
          case _ => false
        })
    }
  }

  val advisoryAttemptCodec: WorkflowResultJsonV1.PayloadCodec[AdvisoryAttempt] =
    new WorkflowResultJsonV1.PayloadCodec[AdvisoryAttempt] {
      val typeIdentity = "GoalPhaseStrategicAdvisoryAttempt"
      def encode(value: AdvisoryAttempt): Json = Json.obj(
        "schemaVersion" -> Json.fromString("sm-workflow.goal-phase-strategic-advisory.v1"),
        "payload" -> value.asJson)
      def decode(value: Json): Either[String, AdvisoryAttempt] = for {
        raw <- Option(value).toRight("Advisory attempt is absent")
        attempt <- raw.hcursor.get[AdvisoryAttempt]("payload").left.map(_.message)
        _ <- Either.cond(_advisoryAttemptValid(attempt) && encode(attempt) == raw, (),
          "Invalid or noncanonical advisory attempt")
      } yield attempt
    }

  /** No result and unknown both keep the original stop and forbid redispatch. */
  def advisoryReplay(value: AdvisoryAttempt): Either[String, Option[AdvisoryProposal]] =
    if (!_advisoryAttemptValid(value)) Left("invalid retained advisory")
    else value.outcome match {
      case None => Left("pending advisory; no redispatch")
      case Some(result) if result.disposition == "unknown" => Left("uncertain advisory; no redispatch")
      case Some(result) if result.disposition == "completed" => Right(result.proposal)
      case Some(_) => Right(None)
    }

  private def _advisoryCandidatesValid(binding: AdvisoryBinding): Boolean = binding != null && binding.candidates != null &&
    binding.candidates.forall { rows =>
      rows != null && rows.size >= 2 && rows.size <= 32 && rows.forall(_ != null) &&
        GoalPhaseNativeWork.AdvisorySelection.valid(GoalPhaseNativeWork.AdvisorySelection(
          rows.map(_.findingOrdinal).distinct, binding.evidenceReferences, "bound candidates",
          Some(GoalPhaseNativeWork.AdvisoryApproaches(rows))), Int.MaxValue) && rows.forall(r => r != null &&
        r.affectedPaths != null && r.affectedPaths.nonEmpty && r.affectedPaths.forall(binding.allowedPaths.contains) &&
        binding.evidenceReferences.contains(r.reviewReference) && binding.evidenceReferences.contains(r.checksReference)) &&
        rows.groupBy(_.findingOrdinal).values.forall(g => g.size >= 2 && g.map(_.kind).distinct.size == g.size &&
          g.map(_.action).distinct.size == g.size)
    }

  private def _advisoryBaselineValid(binding: AdvisoryBinding): Boolean =
    binding != null && binding.progressBaseline != null && binding.progressBaseline.exists { b =>
      b != null && _text(b.evidenceReference) && binding.evidenceReferences.contains(b.evidenceReference) &&
        b.openFindings != null && b.openFindings.nonEmpty && b.openFindings.forall(_text) &&
        b.openFindings.distinct == b.openFindings && b.openFindings == binding.findings &&
        b.mandatoryChecks != null && b.mandatoryChecks == binding.mandatoryChecks &&
        b.mandatoryChecks.nonEmpty && b.check == b.mandatoryChecks.head
    }

  /** This only evaluates owner-supplied observations after the ordinary checks;
    * it does not dispatch checks, admit work, or grant an execution authority. */
  final case class AdvisoryProgressObservation(candidate: Candidate, planRevision: String,
    openFindings: Vector[String], evidenceReference: String,
    checks: Vector[GoalPhaseRuntimeRepairControl.RequiredCheckEvidence])
  def advisoryProgressObserved(binding: AdvisoryBinding, proposal: AdvisoryProposal,
      observation: AdvisoryProgressObservation): Boolean = {
    import WorkflowDevelopmentController as C
    validateAdvisory(binding, proposal).isRight && observation != null && observation.candidate != null &&
      _text(observation.candidate.head) && _text(observation.candidate.tree) &&
      observation.planRevision == binding.planRevision && _text(observation.evidenceReference) &&
      observation.openFindings != null && observation.openFindings.distinct == observation.openFindings &&
      observation.openFindings.forall(binding.findings.contains) &&
      observation.openFindings.size.toLong <= proposal.progress.target && observation.checks != null &&
      observation.checks.forall(_ != null) && observation.checks.map(_.identity) == binding.mandatoryChecks &&
      observation.checks.forall { check =>
        check.candidate == C.Candidate(observation.candidate.head, observation.candidate.tree) &&
          check.planRevision == binding.planRevision && check.status == "satisfied" && _text(check.reference)
      }
  }

  /** Owner-provided binding is authoritative; exact equality preserves original
    * evidence, while check equality prevents an advisory from weakening tests. */
  def validateAdvisory(binding: AdvisoryBinding, proposal: AdvisoryProposal): Either[String, AdvisoryProposal] = {
    def nonempty(values: Vector[String]): Boolean = values != null && values.nonEmpty && values.forall(_text) &&
      values.distinct == values
    def optional(values: Vector[String]): Boolean = values != null && values.forall(_text) && values.distinct == values
    def normal(value: String): String = value.toLowerCase(java.util.Locale.ROOT)
      .replace("don't", "do not").replace("don’t", "do not").replaceAll("[^a-z0-9]+", " ").trim
    def weakensChecks(value: String): Boolean = {
      val words = normal(Option(value).getOrElse(""))
      val tokens = words.split(" ").toSet
      (tokens.exists(Set("skip", "omit", "disable", "bypass")) ||
        words.matches(".*\\b(do not|dont|never|avoid) (run|execute|perform)\\b.*")) &&
        tokens.exists(Set("test", "tests", "check", "checks", "validation", "validations"))
    }
    def english(value: String): Boolean = _text(value) && value.exists(c => (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))
    def japanese(value: String): Boolean = _text(value) && value.exists(c =>
      (c >= '\u3040' && c <= '\u30ff') || (c >= '\u3400' && c <= '\u9fff'))
    def validPath(path: String): Boolean = _text(path) && !path.startsWith("/") &&
      !path.split('/').exists(p => p.isEmpty || p == "." || p == ".." || p == ".git")
    val validBinding = binding != null && binding.candidate != null &&
      _text(binding.candidate.head) && _text(binding.candidate.tree) && _text(binding.planIdentity) &&
      _text(binding.planRevision) && binding.opportunity != null &&
      Vector(binding.opportunity.owner, binding.opportunity.session, binding.opportunity.sequence,
        binding.opportunity.trigger).forall(_text) && nonempty(binding.findings) &&
      nonempty(binding.evidenceReferences) && binding.originalEvidence != null &&
      binding.originalEvidence.nonEmpty && binding.originalEvidence.forall(s => s != null && s.nonEmpty) &&
      nonempty(binding.mandatoryChecks) && nonempty(binding.allowedPaths) && binding.allowedPaths.forall(validPath) &&
      optional(binding.dependencies) && optional(binding.priorApproachIds) && optional(binding.priorActions) &&
      _advisoryBaselineValid(binding) && _advisoryCandidatesValid(binding)
    if (!validBinding || proposal == null || proposal.binding != binding) Left("advisory binding unavailable or crossed")
    else if (weakensChecks(proposal.instructions)) Left("advisory instructions weaken required validation")
    else if (!english(proposal.instructions) || !english(proposal.rationale) || !english(proposal.cause) ||
        !english(proposal.priorComparison) || !_text(proposal.approachId) ||
        binding.priorApproachIds.contains(proposal.approachId) || normal(proposal.instructions).isEmpty ||
        binding.priorActions.exists(a => normal(a) == normal(proposal.instructions)))
      Left("advisory action or prior comparison invalid")
    else if (!nonempty(proposal.findings) || !proposal.findings.forall(binding.findings.contains) ||
        proposal.evidenceReferences != binding.evidenceReferences || proposal.originalEvidence != binding.originalEvidence ||
        proposal.checks != binding.mandatoryChecks || proposal.dependencies != binding.dependencies ||
        !nonempty(proposal.paths) || !proposal.paths.forall(p => validPath(p) && binding.allowedPaths.exists(a =>
          p == a || p.startsWith(a + "/"))) || !optional(proposal.openQuestions))
      Left("advisory evidence, obligations or scope crossed")
    else if (binding.candidates.exists(rows => proposal.findings != binding.findings ||
        rows.count(r => r.action == proposal.instructions && r.affectedPaths == proposal.paths) != 1))
      Left("advisory does not select one supplied candidate")
    else if (proposal.progress == null || !proposal.progress.noNewMandatoryRegressions ||
        !binding.progressBaseline.exists { baseline =>
          proposal.progress.check == baseline.check && proposal.progress.measure == "open-review-findings" &&
            proposal.progress.evidenceReference == baseline.evidenceReference &&
            proposal.progress.baseline == baseline.openFindings.size.toLong &&
            proposal.progress.direction == "decrease" && proposal.progress.target == proposal.progress.baseline - 1
        })
      Left("advisory progress is not measurable against a required check")
    else if (proposal.presentation == null || !Vector(proposal.presentation.cause, proposal.presentation.choice,
        proposal.presentation.consequences, proposal.presentation.uncertainty,
        proposal.presentation.nextVerification).forall(japanese))
      Left("Japanese advisory presentation is incomplete")
    else Right(proposal)
  }
  enum ExecutorFamily {
    case Terra, Sol
  }
  /** Current executor evidence is supplied by the owner; it does not launch work. */
  final case class ExecutorRoute(model: String, family: ExecutorFamily, capabilities: Vector[String],
    eligible: Boolean, verified: Boolean, reference: String)
  final case class ExecutorSelection(model: String, family: ExecutorFamily, reference: String)
  final case class TaskSpecification(candidate: Candidate, directive: Directive, origin: String,
    selectedModel: Option[String], entitlement: Option[String], uncertainty: Vector[String],
    applicabilityEvidence: Vector[String], mandatoryValidation: Vector[String],
    templateReference: Option[String] = None, templateQualificationReference: Option[String] = None,
    executor: Option[ExecutorSelection] = None)
  given Encoder[Applicability] = deriveEncoder
  given Decoder[Applicability] = deriveDecoder
  given Encoder[Directive] = deriveEncoder
  given Decoder[Directive] = deriveDecoder
  given Encoder[ExecutorFamily] = Encoder.encodeString.contramap(_.toString)
  given Decoder[ExecutorFamily] = Decoder.decodeString.emap {
    case "Terra" => Right(ExecutorFamily.Terra)
    case "Sol" => Right(ExecutorFamily.Sol)
    case _ => Left("Unknown executor family")
  }
  given Encoder[ExecutorSelection] = deriveEncoder
  given Decoder[ExecutorSelection] = deriveDecoder
  given Encoder[TaskSpecification] = deriveEncoder[TaskSpecification].mapJson(_.mapObject(_.filter {
    case ("selectedModel" | "entitlement" | "templateReference" | "templateQualificationReference" | "executor", value) => !value.isNull
    case _ => true
  }))
  given Decoder[TaskSpecification] = deriveDecoder

  /** The references identify the qualified catalog entry and its qualification evidence. */
  final case class QualifiedTemplate(directive: Directive, reference: String,
    qualificationReference: String, qualified: Boolean)
  /** A verified Textus AI route reserves included allowance inside its one
    * invocation. Selecting the route does not assert that allowance is available.
    */
  final case class FreeAllowance(eligible: Boolean, includedOnly: Boolean, verified: Boolean)
  final case class Subscription(eligible: Boolean, utilization: Option[Double], ceiling: Double,
    observedAt: Long, resetAt: Long, maximumAge: Long)
  /** Identity and verification describe the host's actual observation, not a model or credit grant. */
  final case class UsageObservationSource(reference: String, verified: Boolean)
  final case class CodexSubscriptionObservation(subscription: Subscription, source: UsageObservationSource)

  /** Normalize the Codex weekly subscription window only. Times are Unix seconds. */
  def subscriptionFromCodexUsage(payload: Json, observedAt: Long, ceiling: Double,
      maximumAge: Long, source: UsageObservationSource): Option[CodexSubscriptionObservation] = {
    if (payload == null || !payload.isObject || source == null || !source.verified || !_text(source.reference) ||
        observedAt <= 0 || ceiling.isNaN || ceiling.isInfinity || ceiling <= 0 || ceiling > 1 || maximumAge < 0)
      return None
    val root = payload.hcursor
    val ordinary = root.get[Boolean]("ordinaryUsageAllowed").toOption
    val perid = root.downField("rateLimitsByLimitId").focus
    val bucket = perid match {
      case Some(value) if !value.isObject => return None
      case Some(value) => value.hcursor.downField("codex").focus
      case None => root.downField("rateLimits").focus
    }
    for {
      allowed <- ordinary
      entry <- bucket.filter(_.isObject)
      if entry.hcursor.get[String]("limitId").toOption.contains("codex")
      spend <- entry.hcursor.get[Boolean]("spendControlReached").toOption
      windows <- {
        val values = Vector("primary", "secondary").flatMap(name => entry.hcursor.downField(name).focus.filterNot(_.isNull))
        if (values.forall(value => value.isObject && value.hcursor.get[Long]("windowDurationMins").toOption
            .exists(duration => duration > 0 && duration <= 10080))) Some(values) else None
      }
      weekly = windows.filter(_.hcursor.get[Long]("windowDurationMins").toOption.contains(10080L))
      if weekly.size == 1
      window = weekly.head.hcursor
      used <- window.downField("usedPercent").focus.flatMap(_.asNumber).map(_.toDouble)
      if !used.isNaN && !used.isInfinity && used >= 0 && used <= 100
      reset <- window.get[Long]("resetsAt").toOption.filter(value =>
        value > observedAt && value - observedAt <= 7L * 24L * 60L * 60L)
    } yield CodexSubscriptionObservation(
      Subscription(allowed && !spend, Some(used / 100.0), ceiling, observedAt, reset, maximumAge), source)
  }

  enum Decision {
    case Deterministic(rule: String, evidence: Vector[String])
    case Execute(specification: TaskSpecification)
    case Design(model: String, entitlement: String)
    case DesignMetered(model: String, authorizationReference: String, maxCostMicrounits: Long,
      budgetEvidenceReference: String)
    case TakeOver(reason: String)
    case RecoverUncertainEffect
  }

  /** Bind the selection to the transaction prepared by the native compiler rule. */
  private[admission] val compilerRuleIdentity = "circe-error-get-message-v1"
  private[admission] val fixedCompilerRuleIdentity = "compiler-fixed-rules-v1"

  private[admission] def supportsCompilerRule(decision: Decision.Deterministic): Boolean =
    decision != null && Set(compilerRuleIdentity, fixedCompilerRuleIdentity)(decision.rule) && decision.evidence != null &&
      decision.evidence.size == 1 && _text(decision.evidence.head)

  private[admission] def compilerRule(transaction: DeterministicRepair.Transaction,
    identity: String = compilerRuleIdentity): Decision.Deterministic =
    Decision.Deterministic(identity, Vector(transaction.validationReference))

  private[admission] def admitsCompilerRule(decision: Decision.Deterministic,
    transaction: DeterministicRepair.Transaction): Boolean =
    supportsCompilerRule(decision) && DeterministicRepair.validTransaction(transaction) && decision == compilerRule(transaction, decision.rule)

  /** The native preparation is the owner of this fact; host rule names alone do
    * not qualify an effect. Select against the same RepairStep and failure that
    * ordinary semantic dispatch would issue. */
  private[admission] def selectPreparedCompiler(request: GoalPhaseNativeWork.Request,
      transaction: DeterministicRepair.Transaction, validationRevision: String): Either[String, Decision.Deterministic] = for {
    captured <- captureIssued(request).toRight("Compiler rule has no bounded issued context")
    candidate <- captured.candidate.toRight("Compiler rule has no issued candidate")
    failure <- Option(request.checkFailure).flatten.toRight("Compiler rule has no retained failure")
    selection <- Option(failure.validation).flatMap(value => scala.util.Try(
      DeterministicRepair.deterministicCompilerFinding(value).map(finding => finding.checkIdentity -> compilerRuleIdentity)
        .orElse(DeterministicRepair.compilerLocators(value).headOption
          .map(finding => finding.checkIdentity -> fixedCompilerRuleIdentity))).toOption.flatten)
      .toRight("Compiler rule has no complete deterministic diagnostic")
    (check, identity) = selection
    _ <- Either.cond(Option(validationRevision).exists(_.matches("[1-9][0-9]*")) &&
      Option(transaction).exists(_.validationReference == validationRevision + ":" + check), (),
      "Compiler transaction crosses the retained validation check")
    _ <- Either.cond(request.kind == "RepairStep" && validTransactionForRequest(request, transaction) &&
      Option(failure.validation.candidate).exists(_.tree == transaction.candidate) && candidate.tree == transaction.candidate &&
      Option(request.stepIdentity).flatten.contains(failure.validation.step) &&
      Option(failure.changedPaths).exists(_.contains(transaction.path)), (), "Compiler transaction crosses its issued failure")
    plan = request.selectedPlan.identity + "@" + request.selectedPlan.revision
    context = StrategyContext(request.purpose, "candidate " + candidate.head + " " + candidate.tree,
      captured.checks, Vector(transaction.validationReference), Vector.empty, Vector.empty, candidate,
      "compiler:" + transaction.validationReference, plan, plan, "sm-workflow-strategy-v1",
      "goal-phase-ordered-implementation-evidence-v1")
    rule = compilerRule(transaction, identity)
    assessment = IssuedAssessment(context, Some(rule.rule -> rule.evidence), None, None,
      FreeAllowance(false, false, false), Subscription(false, None, 0.0, 0, 0, 0), 0,
      DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted), None, None)
    selected <- selectIssued(request, assessment)
    decision <- selected match {
      case IssuedResolution.Pending(value: Decision.Deterministic) if admitsCompilerRule(value, transaction) => Right(value)
      case _ => Left("Compiler transaction was not selected for this issued RepairStep")
    }
  } yield decision

  private def validTransactionForRequest(request: GoalPhaseNativeWork.Request,
      transaction: DeterministicRepair.Transaction): Boolean =
    DeterministicRepair.validTransaction(transaction) && transaction.session == request.instanceIdentity &&
      transaction.sourceRevision == request.sourceRevision

  enum DesignResult {
    case NotAttempted, Invalid, Uncertain, Valid
  }

  /** A received directive is usable only for the exact context and route that produced it. */
  final case class DesignEvidence(context: StrategyContext, directive: Directive,
    selectedModel: String, entitlement: String, provenance: String)
  enum RouteOutcome {
    case NotAttempted
    case Unavailable
    case Invalid
    case Uncertain
    case Received(evidence: DesignEvidence)
  }
  /** The owner supplies the verified current selection for a new route, or the
    * selection retained when an already attempted route was dispatched.
    */
  final case class SubscriptionModel(identity: String, verified: Boolean)
  /** The caller attests the named authorization and the independent budget observation. */
  final case class MeteredAuthorization(context: StrategyContext, model: String, reference: String,
    maxCostMicrounits: Long, verified: Boolean)
  final case class MonetaryBudget(model: String, remainingMicrounits: Long, observedAt: Long,
    validUntil: Long, evidenceReference: String, independentlyVerified: Boolean)
  final case class MeteredRoute(authorization: MeteredAuthorization, requestCostBoundMicrounits: Long,
    budget: Option[MonetaryBudget], outcome: RouteOutcome)
  final case class DesignOutcomes(astra: RouteOutcome, sol: RouteOutcome,
    subscriptionModel: Option[SubscriptionModel] = None, metered: Option[MeteredRoute] = None)

  private def _text(value: String): Boolean = value != null && value.nonEmpty && value.length <= 4096 &&
    value == value.trim && !value.exists(_.isControl)
  private def _texts(values: Vector[String]): Boolean =
    values != null && values.size <= 128 && values.forall(_text)
  private def _valid_context(value: StrategyContext): Boolean = value != null &&
    _text(value.goal) && _text(value.currentState) && _text(value.diagnostic) &&
    _text(value.semanticContext) && _text(value.projectPolicy) && _text(value.toolVersion) &&
    _text(value.decisionContract) && value.candidate != null && _text(value.candidate.head) &&
    _text(value.candidate.tree) && value.constraints != null && value.evidence != null &&
    value.attempts != null && value.attempts.size <= 128 && value.attempts.forall(a =>
      a != null && _text(a.strategy) && a.candidate != null && _text(a.candidate.head) &&
        _text(a.candidate.tree) && _text(a.diagnostic)) && _texts(value.constraints) &&
    _texts(value.evidence) && _texts(value.capabilities)
  private def _matches(context: StrategyContext, directive: Directive): Boolean = {
    if (directive == null) return false
    val a = directive.applicability
    _text(directive.identity) && _text(directive.version) && _text(directive.provenance) && a != null &&
      a.diagnostic == context.diagnostic && a.semanticContext == context.semanticContext &&
      a.projectPolicy == context.projectPolicy && a.toolVersion == context.toolVersion &&
      _texts(a.evidence) && a.evidence.nonEmpty && a.evidence.forall(context.evidence.contains) &&
      _texts(directive.requiredContext) && directive.requiredContext.forall(context.evidence.contains) &&
      _texts(directive.requiredCapabilities) && directive.requiredCapabilities.forall(context.capabilities.contains) &&
      _texts(directive.reviewViewpoints) && _texts(directive.executionInstructions) &&
      _text(directive.repairStrategy) && _texts(directive.decomposition) &&
      _texts(directive.expectedOutputs) && _texts(directive.validationConditions) &&
      directive.validationConditions.nonEmpty &&
      !context.attempts.exists(a => a.strategy == directive.identity + "@" + directive.version &&
        a.candidate == context.candidate && a.diagnostic == context.diagnostic && a.failed)
  }
  private def _task_valid(spec: TaskSpecification): Boolean = {
    if (spec == null || spec.candidate == null || !_text(spec.candidate.head) || !_text(spec.candidate.tree) ||
        spec.directive == null || spec.executor == null || spec.executor.isEmpty || spec.selectedModel == null ||
        spec.entitlement == null || spec.templateReference == null || spec.templateQualificationReference == null) return false
    val directive = spec.directive
    val applicability = directive.applicability
    val executor = spec.executor.get
    val modelvalid = executor != null && executor.family != null && _text(executor.model) && _text(executor.reference) &&
      executor.model.endsWith("-" + executor.family.toString.toLowerCase(java.util.Locale.ROOT))
    val attribution = if (spec.origin == "ai-designed") spec.selectedModel.exists(_text) && spec.entitlement.exists(_text)
      else Set("template", "prepared")(spec.origin) && spec.selectedModel.isEmpty && spec.entitlement.isEmpty
    modelvalid && attribution && _text(directive.identity) && _text(directive.version) && _text(directive.provenance) &&
      _text(directive.repairStrategy) && applicability != null && _text(applicability.diagnostic) &&
      _text(applicability.semanticContext) && _text(applicability.projectPolicy) && _text(applicability.toolVersion) &&
      _texts(applicability.evidence) && applicability.evidence.nonEmpty &&
      spec.applicabilityEvidence == applicability.evidence && _texts(spec.uncertainty) &&
      _texts(directive.reviewViewpoints) && _texts(directive.executionInstructions) &&
      (directive.reviewViewpoints.nonEmpty || directive.executionInstructions.nonEmpty) &&
      _texts(directive.decomposition) && _texts(directive.requiredContext) && _texts(directive.expectedOutputs) &&
      directive.expectedOutputs.nonEmpty && _texts(directive.validationConditions) && directive.validationConditions.nonEmpty &&
      _texts(directive.requiredCapabilities) && _texts(spec.mandatoryValidation) && spec.mandatoryValidation.nonEmpty &&
      spec.templateReference.forall(_text) && spec.templateQualificationReference.forall(_text)
  }

  /** Attach only the actual selector decision to the current issued Request. */
  def attachIssued(request: GoalPhaseNativeWork.Request, decision: Decision): Either[String, GoalPhaseNativeWork.Request] = {
    val baseline = captureIssued(request).toRight("Issued request has no bounded strategy context")
    for {
      captured <- baseline
      _ <- Either.cond(issuedMatches(request), (), "Existing issued context differs from the request")
      spec <- decision match {
        case Decision.Execute(value) if _task_valid(value) => Right(value)
        case _ => Left("An executor-bound task specification is required")
      }
      candidate <- captured.candidate.toRight("Issued work has no admissible candidate")
      _ <- Either.cond(candidate == spec.candidate && captured.checks == spec.mandatoryValidation,
        (), "Task specification crosses the issued candidate or mandatory checks")
      _ <- Either.cond(request.strategyContext.forall(_.taskSpecification.forall(_ == spec)), (),
        "An already issued task specification cannot be replaced")
    } yield request.copy(strategyContext = Some(captured.copy(taskSpecification = Some(spec))))
  }

  def attachTakeOver(request: GoalPhaseNativeWork.Request, reason: String): Either[String, GoalPhaseNativeWork.Request] = for {
    captured <- captureIssued(request).toRight("Take Over requires bounded current Work")
    _ <- Either.cond(_text(reason) && issuedMatches(request) && request.strategyContext.forall(_.taskSpecification.isEmpty), (),
      "Take Over reason or current Work is invalid")
  } yield request.copy(strategyContext = Some(captured.copy(takeOverReason = Some(reason))))

  def canFollowAstra(prior: StrategicAttempt, next: StrategicAttempt): Boolean =
    prior != null && next != null && prior.intent != null && next.intent != null &&
      prior.intent.allowance == "verified-daily" && prior.intent.model == "gpt-6-astra" &&
      prior.result.exists(r => Set("no-dispatch", "invalid")(r.disposition)) &&
      next.intent.allowance == "codex-subscription" &&
      prior.intent.session == next.intent.session && prior.intent.workKind == next.intent.workKind &&
      prior.intent.step == next.intent.step && prior.intent.generation == next.intent.generation &&
      prior.intent.candidate == next.intent.candidate

  /** An owner may supply assessed facts only for the exact current issued candidate.
    * This performs no acquisition, reservation, inference, launch or state mutation.
    */
  /** Optional finding-disposition purpose supplied by the same trusted owner.
    * Absence keeps the existing strategic-design contract unchanged. */
  final case class FindingStrategy(inventory: WorkflowDevelopmentController.FindingInventory,
    active: Set[WorkflowDevelopmentController.OccurrenceKey], grounds: Vector[WorkflowDevelopmentController.Ground],
    required: Vector[WorkflowDevelopmentController.RequiredObservation],
    authenticatedChecks: Vector[GoalPhaseRuntimeRepairControl.RequiredCheckEvidence],
    binding: WorkflowDevelopmentController.ContextBinding, context: WorkflowDevelopmentController.ContextResult,
    ambiguityJustification: Option[String], selection: Option[GoalPhaseApiReview.IssuedAssessmentSelection] = None,
    budget: Option[GoalPhaseBoundedContext.Budget] = None,
    originalManifest: Vector[WorkflowDevelopmentController.ContextItem] = Vector.empty,
    originalLimits: Option[WorkflowDevelopmentController.ContextLimits] = None)
  final case class IssuedAssessment(context: StrategyContext, deterministicRule: Option[(String, Vector[String])],
    template: Option[Directive], prepared: Option[Directive], free: FreeAllowance, subscription: Subscription,
    now: Long, outcomes: DesignOutcomes, qualifiedTemplates: Option[Vector[QualifiedTemplate]],
    executorRoutes: Option[Vector[ExecutorRoute]], findingStrategy: Option[FindingStrategy] = None)
  final case class WeeklyFact(session: String, sourceRevision: String, participant: String, caller: String,
    thread: String, turn: String, item: String, observedAt: String, rawExchange: String,
    workKind: String, step: String, generation: Long, candidate: Candidate)
  private given Encoder[WeeklyFact] = deriveEncoder
  private given Decoder[WeeklyFact] = deriveDecoder
  val weeklyFactCodec: WorkflowResultJsonV1.PayloadCodec[WeeklyFact] = new WorkflowResultJsonV1.PayloadCodec[WeeklyFact] {
    val typeIdentity = "GoalPhaseWeeklyUsageFact"
    def encode(value: WeeklyFact): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.goal-phase-weekly-usage.v1"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, WeeklyFact] = for {
      raw <- Option(value).toRight("Weekly fact is absent")
      fact <- raw.hcursor.get[WeeklyFact]("payload").left.map(_.message)
      _ <- Either.cond(Vector(fact.session, fact.sourceRevision, fact.participant, fact.caller, fact.thread,
        fact.turn, fact.item, fact.observedAt, fact.workKind, fact.step).forall(_text) &&
        fact.rawExchange != null && fact.rawExchange.nonEmpty && fact.rawExchange.length <= 512 * 1024 &&
        fact.sourceRevision.toLongOption.exists(_ > 0) && fact.generation >= 0 &&
        Set("ReviewStep", "RepairStep")(fact.workKind) && fact.candidate != null &&
        _text(fact.candidate.head) && _text(fact.candidate.tree) && encode(fact) == raw, (), "Invalid weekly fact")
    } yield fact
  }
  def weeklyMatches(fact: WeeklyFact, request: GoalPhaseNativeWork.Request): Boolean =
    fact != null && request != null && request.instanceIdentity == fact.session && request.kind == fact.workKind &&
      request.stepIdentity.contains(fact.step) && request.generation == fact.generation &&
      _issued_candidate(request).contains(fact.candidate)

  /** Optional trusted host adapter for already available, work-bound facts.
    * It must not acquire new evidence, call a model, or perform any effect.
    */
  /** This records only a route to a daily-gated runner. Reservation and actual
    * model are independently admitted by that runner before invocation. */
  def withBoundedDailyRoute(value: IssuedAssessment, available: Boolean): IssuedAssessment =
    if (value != null && available) value.copy(free = FreeAllowance(eligible = true, includedOnly = true, verified = true))
    else value
  trait IssuedAssessmentSource {
    def assessment(request: GoalPhaseNativeWork.Request): org.goldenport.Consequence[Option[IssuedAssessment]]
    /** Hosts retain their own model and route facts; caller usage only updates the
      * weekly observation for the same candidate, under the host's age policy. */
    def assessmentWithWeekly(request: GoalPhaseNativeWork.Request, fact: Option[WeeklyFact], now: Long):
        org.goldenport.Consequence[Option[IssuedAssessment]] = assessment(request).flatMap {
      case Some(value) if value != null && value.subscription != null && fact.exists(weeklyMatches(_, request)) =>
        val f = fact.get
        val locator = org.simplemodeling.textus.smworkflow.value.WorkflowCodexSourceLocator(f.thread, f.turn, f.item)
        org.simplemodeling.textus.smworkflow.caller.NativeCallerInformation.weeklyUsageExchangeC(locator, f.caller,
          f.observedAt, f.rawExchange, value.subscription.ceiling, value.subscription.maximumAge).map { observed =>
            Some(value.copy(subscription = observed.subscription, now = now))
          }
      case other => org.goldenport.Consequence.success(other)
    }
  }
  def hasIssuedCandidate(request: GoalPhaseNativeWork.Request): Boolean = _issued_candidate(request).nonEmpty
  def assessedRequestC(request: GoalPhaseNativeWork.Request,
      sources: Vector[IssuedAssessmentSource]): org.goldenport.Consequence[GoalPhaseNativeWork.Request] = {
    import org.goldenport.Consequence
    if (!hasIssuedCandidate(request) || sources.isEmpty) Consequence.success(request)
    else if (sources.size != 1 || sources.head == null) Consequence.stateConflict("Issued strategy assessment source is ambiguous")
    else sources.head.assessment(request).flatMap {
      case None => Consequence.success(request)
      case Some(assessment) => selectIssued(request, assessment) match {
        case Right(IssuedResolution.Bound(bound)) => Consequence.success(bound)
        case Right(IssuedResolution.Pending(_)) =>
          Consequence.stateConflict("Issued strategy assessment requires its retained owner continuation before Work dispatch")
        case Right(IssuedResolution.NeedsDecision(reason)) => Consequence.stateConflict(reason)
        case Left(reason) => Consequence.stateConflict(reason)
      }
    }
  }
  enum IssuedResolution {
    case Bound(request: GoalPhaseNativeWork.Request)
    case Pending(decision: Decision)
    case NeedsDecision(reason: String)
  }
  def selectIssued(request: GoalPhaseNativeWork.Request, assessment: IssuedAssessment): Either[String, IssuedResolution] =
    for {
      captured <- captureIssued(request).toRight("Issued request has no bounded strategy context")
      _ <- Either.cond(issuedMatches(request), (), "Existing issued context differs from the request")
      candidate <- _issued_candidate(request).toRight("Issued work has no admissible candidate")
      _ <- Either.cond(assessment != null && assessment.context != null && assessment.context.candidate == candidate,
        (), "Assessment crosses the issued candidate")
      finding <- if (assessment.outcomes != null && assessment.outcomes.astra == RouteOutcome.NotAttempted &&
        assessment.outcomes.sol == RouteOutcome.NotAttempted && assessment.outcomes.metered != null && assessment.outcomes.metered.isEmpty)
        findingStrategyRoute(request, captured, assessment.findingStrategy)
        else Right(None)
      decision = select(assessment.context, assessment.deterministicRule, assessment.template, assessment.prepared,
        assessment.free, assessment.subscription, assessment.now, assessment.outcomes, captured.checks,
        assessment.qualifiedTemplates, assessment.executorRoutes)
      result <- finding match {
        case Some(WorkflowDevelopmentController.AssessmentRoute.DecisionNeeded) =>
          Right(IssuedResolution.NeedsDecision("Finding assessment has missing, crossed or unresolved evidence"))
        case Some(WorkflowDevelopmentController.AssessmentRoute.Deterministic) => Right(IssuedResolution.Bound(request))
        case Some(WorkflowDevelopmentController.AssessmentRoute.Advisory) =>
          Right(IssuedResolution.NeedsDecision("Finding advisory requires its own retained assessment; executable strategy is not applicable"))
        case _ => decision match {
          case value: Decision.Execute => attachIssued(request, value).map(IssuedResolution.Bound.apply)
          case other => Right(IssuedResolution.Pending(other))
        }
      }
    } yield result

  private[admission] def findingStrategyRoute(request: GoalPhaseNativeWork.Request, captured: IssuedContext,
    supplied: Option[FindingStrategy]): Either[String, Option[WorkflowDevelopmentController.AssessmentRoute]] = {
    import WorkflowDevelopmentController as C
    if (supplied == null) Left("Finding strategy selection is invalid")
    else supplied match {
      case None => Right(None)
      case Some(value) if value == null || request == null || captured == null || value.binding == null ||
          value.inventory == null || value.active == null || value.grounds == null || value.required == null ||
          value.authenticatedChecks == null ||
          value.ambiguityJustification == null || captured.candidate.isEmpty || request.stepIdentity.isEmpty ||
          value.binding.owner != "GoalPhaseWorkflow" || value.binding.session != request.instanceIdentity ||
          value.binding.plan != request.selectedPlan.revision || value.binding.step != request.stepIdentity.get ||
          value.binding.candidate != C.Candidate(captured.candidate.get.head, captured.candidate.get.tree) ||
          !request.checksReceipt.contains(value.binding.checksReceipt) ||
          value.binding.allowedChecks.toSet != captured.checks.toSet => Right(Some(C.AssessmentRoute.DecisionNeeded))
      case Some(value) =>
        val b = value.binding
        val assessment = C.assessFindings(value.inventory, b.candidate, b.plan, value.active, value.grounds, value.required)
        val projection = C.projectAdvisoryAssessment(b, value.inventory, assessment, value.active, value.authenticatedChecks)
        val contextBound = for {
          selection <- Option(value.selection).flatten
          budget <- Option(value.budget).flatten
          limits <- Option(value.originalLimits).flatten
          if value.originalManifest != null
          state <- Option(value.context).flatMap(x => Option(x.state).flatten)
          entries <- projection.toOption
          if C.contextStateValid(state) && state.binding == b &&
            entries.forall(state.manifest.contains) && state.manifest.exists(item =>
              item.id == "selected-evidence" && item.reference == "owner-selection" &&
                item.availability == C.ContextAvailability.Supplied)
          rebuilt = GoalPhaseApiReview.prepareAssessmentContext(selection, b, b.candidate, selection.selectionCandidate,
            selection.request, selection.instructions, budget, value.originalManifest, limits,
            value.inventory, assessment, value.active, Some(value.authenticatedChecks))
          if rebuilt == value.context
        } yield state
        val context = if (contextBound.nonEmpty) value.context else null
        Right(Some(C.assessmentRouting(assessment, b, context, value.ambiguityJustification).route))
    }
  }

  /** A native intent is tied to the actual WorkOrder, never a prospective Work. */
  final case class StrategicAttemptIntent(session: String, sourceRevision: String, workKind: String,
    step: String, generation: Long, candidate: Candidate, continuation: String, expectedRevision: String,
    attempt: String, inputReference: String, model: String, allowance: String, issuedInput: Json,
    callerChoice: Option[WorkflowAiDispatch.CallerChoice] = None)
  /** A subscription target identifies the retained attempt, not an unissued Work. */
  def subscriptionAttemptReference(session: String, attempt: String): String = {
    val encoder = java.util.Base64.getUrlEncoder.withoutPadding()
    def part(value: String): String = encoder.encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
    "sm-workflow-strategy-attempt:" + part(session) + ":" + part(attempt)
  }
  final case class SubscriptionClaim(session: String, strategyReference: String, attempt: String,
    sourceRevision: String, pendingRevision: String, participant: String, callerIdentity: String)
  private given Encoder[SubscriptionClaim] = deriveEncoder
  private given Decoder[SubscriptionClaim] = deriveDecoder
  val subscriptionClaimCodec: WorkflowResultJsonV1.PayloadCodec[SubscriptionClaim] =
    new WorkflowResultJsonV1.PayloadCodec[SubscriptionClaim] {
      val typeIdentity = "GoalPhaseSubscriptionClaim"
      def encode(value: SubscriptionClaim): Json = Json.obj(
        "schemaVersion" -> Json.fromString("sm-workflow.subscription-claim.v1"), "payload" -> value.asJson)
      def decode(value: Json): Either[String, SubscriptionClaim] = for {
        raw <- Option(value).toRight("Subscription claim is absent")
        claim <- raw.hcursor.get[SubscriptionClaim]("payload").left.map(_.message)
        _ <- Either.cond(Vector(claim.session, claim.strategyReference, claim.attempt, claim.sourceRevision,
          claim.pendingRevision, claim.participant, claim.callerIdentity).forall(_text) &&
          claim.sourceRevision.toLongOption.exists(_ > 0) && claim.pendingRevision.toLongOption.exists(_ > 0) &&
          claim.strategyReference == subscriptionAttemptReference(claim.session, claim.attempt) &&
          encode(claim) == raw, (), "Invalid subscription claim")
      } yield claim
    }
  def subscriptionClaimMatches(claim: SubscriptionClaim, intent: StrategicAttemptIntent,
      sourceRevision: String, pendingRevision: String, participant: String): Boolean =
    claim != null && intent != null && intent.allowance == "codex-subscription" &&
      subscriptionClaimCodec.decode(subscriptionClaimCodec.encode(claim)).isRight &&
      claim.session == intent.session && claim.strategyReference == intent.inputReference &&
      claim.attempt == intent.attempt && claim.sourceRevision == sourceRevision &&
      claim.pendingRevision == pendingRevision && claim.participant == participant
  final case class StrategicAttemptResult(disposition: String, boundInput: Option[Json], evidence: Option[Json])
  final case class StrategicAttempt(intent: StrategicAttemptIntent, result: Option[StrategicAttemptResult])

  def subscriptionDesignInput(intent: StrategicAttemptIntent, assessment: IssuedAssessment): Either[String, String] = for {
    request <- GoalPhaseNativeWork.inputCodec.decode(intent.issuedInput)
    _ <- Either.cond(intent.allowance == "codex-subscription" && selectIssued(request, assessment).toOption.contains(
      IssuedResolution.Pending(Decision.Design(intent.model, "codex-subscription"))), (), "Subscription design is no longer eligible")
    step <- request.selectedPlan.steps.find(value => request.stepIdentity.contains(value.identity)).toRight("Current Step is absent")
    callerEffort = intent.callerChoice.map(_.decision).filter(_.source.nonEmpty).map(_.effort)
    payload = Json.obj((Vector("schema" -> Json.fromString("sm-workflow.subscription-design-input.v1"),
      "session" -> Json.fromString(intent.session), "attempt" -> Json.fromString(intent.attempt),
      "context" -> assessment.context.asJson, "ownedPaths" -> Json.fromValues(step.ownedPaths.map(Json.fromString)),
      "mandatoryValidation" -> Json.fromValues(step.checks.map(Json.fromString))) ++
      callerEffort.map(effort => "reasoningEffort" -> Json.fromString(effort)))*)
    encoded = payload.noSpaces
    _ <- Either.cond(encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 512 * 1024, (), "Subscription design input is too large")
  } yield encoded

  /** The subscription owner must retain a one-attempt intent before asking its
    * caller to execute. An actual receipt is distinct from model selection. */
  final case class SubscriptionDesignIntent(session: String, continuation: String, expectedRevision: String,
    attempt: String, inputReference: String, model: String, context: StrategyContext, issuedInput: Json)
  final case class SubscriptionDesignReceipt(session: String, continuation: String, expectedRevision: String,
    attempt: String, executionId: String, actualModel: Option[String], actualEntitlement: Option[String],
    outcome: String, evidence: Option[DesignEvidence])
  /** Trusted host adapter supplies an actual observation, never a model call. */
  trait SubscriptionReceiptSource {
    def observe(intent: StrategicAttemptIntent, raw: Json): org.goldenport.Consequence[Option[(IssuedAssessment, SubscriptionDesignReceipt)]]
    def observeWithWeekly(intent: StrategicAttemptIntent, raw: Json, weekly: Option[WeeklyFact], now: Long):
        org.goldenport.Consequence[Option[(IssuedAssessment, SubscriptionDesignReceipt)]] = observe(intent, raw)
  }
  /** Default source requires caller-retained capability observations in the same
    * attributed weekly exchange. Configured names alone never establish availability. */
  final class NormalStrategicSource(ceiling: Double, maximumAge: Long)
      extends IssuedAssessmentSource with SubscriptionReceiptSource {
    def assessment(request: GoalPhaseNativeWork.Request): org.goldenport.Consequence[Option[IssuedAssessment]] =
      org.goldenport.Consequence.success(None)
    override def assessmentWithWeekly(request: GoalPhaseNativeWork.Request, weekly: Option[WeeklyFact], now: Long):
        org.goldenport.Consequence[Option[IssuedAssessment]] = {
      val computed = for {
        f <- weekly.filter(weeklyMatches(_, request))
        captured <- captureIssued(request)
        candidate <- captured.candidate
        document <- io.circe.parser.parse(f.rawExchange).toOption
        facts <- document.hcursor.get[Vector[Json]]("capabilityObservations").toOption
        if facts.nonEmpty && facts.size <= 128
        if facts.forall { fact =>
          val c = fact.hcursor
          fact.asObject.exists(_.keys.toSet == Set("model", "effort", "availability", "source")) &&
            c.get[String]("model").toOption.exists(_text) && c.get[String]("effort").toOption.exists(_text) &&
            c.get[String]("source").toOption.exists(_text) &&
            c.get[String]("availability").toOption.exists(Set("available", "unavailable", "unknown"))
        }
        available = facts.filter(_.hcursor.get[String]("availability").toOption.contains("available"))
        sol = available.filter(_.hcursor.get[String]("model").toOption.exists(_.matches("gpt-[0-9]+(?:\\.[0-9]+)?-sol")))
        if sol.map(_.hcursor.get[String]("model").toOption.get).distinct.size == 1
        model = sol.head.hcursor.get[String]("model").toOption.get
        selected = facts.filter { value =>
          val name = value.hcursor.get[String]("model").toOption.get
          (name.endsWith("-terra") || name == model) &&
            (name.endsWith("-terra") || value.hcursor.get[String]("availability").toOption.contains("available"))
        }
        routes = selected.map { value =>
          val c = value.hcursor
          val name = c.get[String]("model").toOption.get
          ExecutorRoute(name, if (name.endsWith("-terra")) ExecutorFamily.Terra else ExecutorFamily.Sol,
            Vector.empty, eligible = c.get[String]("availability").toOption.contains("available"),
            verified = !c.get[String]("availability").toOption.contains("unknown"), c.get[String]("source").toOption.get)
        }.distinct
        if routes.nonEmpty
        observed <- org.simplemodeling.textus.smworkflow.caller.NativeCallerInformation.weeklyUsageExchangeC(
          org.simplemodeling.textus.smworkflow.value.WorkflowCodexSourceLocator(f.thread, f.turn, f.item),
          f.caller, f.observedAt, f.rawExchange, ceiling, maximumAge).toOption
        step <- request.stepIdentity
        evidence = (captured.evidenceReferences :+ ("git:" + candidate.head + ":" + candidate.tree)).distinct
        context = StrategyContext(request.purpose, "candidate " + candidate.head + " " + candidate.tree,
          captured.checks, evidence, Vector.empty, Vector.empty, candidate,
          request.kind + ":" + step, request.selectedPlan.identity + "@" + request.selectedPlan.revision,
          request.selectedPlan.identity + "@" + request.selectedPlan.revision, "sm-workflow-strategy-v1",
          "goal-phase-ordered-implementation-evidence-v1")
      } yield IssuedAssessment(context, None, None, None, FreeAllowance(false, false, false),
        observed.subscription, now, DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted,
          Some(SubscriptionModel(model, verified = true))), None, Some(routes))
      org.goldenport.Consequence.success(computed)
    }
    def observe(intent: StrategicAttemptIntent, raw: Json): org.goldenport.Consequence[Option[(IssuedAssessment, SubscriptionDesignReceipt)]] =
      org.goldenport.Consequence.success(None)
    override def observeWithWeekly(intent: StrategicAttemptIntent, raw: Json, weekly: Option[WeeklyFact], now: Long):
        org.goldenport.Consequence[Option[(IssuedAssessment, SubscriptionDesignReceipt)]] = {
      val result = for {
        request <- GoalPhaseNativeWork.inputCodec.decode(intent.issuedInput).toOption
        assessment <- assessmentWithWeekly(request, weekly, now).toOption.flatten
        observation <- Option(raw).flatMap(_.hcursor.downField("rawObservation").focus)
        launch <- observation.hcursor.downField("launchReturn").focus
        launched <- launch.hcursor.get[String]("task_name").toOption.orElse(launch.hcursor.get[String]("agent_id").toOption)
        if launch.hcursor.get[String]("task_name").toOption.forall(_ == launched) &&
          launch.hcursor.get[String]("agent_id").toOption.forall(_ == launched) &&
          raw.hcursor.get[String]("launchIdentity").toOption.contains(launched)
        actual <- observation.hcursor.downField("observed").focus.filter(_.isObject)
        if actual.hcursor.get[String]("executorIdentity").toOption.contains(launched)
        model <- actual.hcursor.get[String]("model").toOption.filter(_text)
        entitlement <- actual.hcursor.get[String]("entitlement").toOption.filter(_text)
        source <- actual.hcursor.get[String]("source").toOption.filter(_text)
        if model == intent.model && entitlement == "codex-subscription"
        outcome <- raw.hcursor.get[String]("outcome").toOption
        evidence <- if (outcome == "completed") for {
          bytes <- observation.hcursor.get[String]("directiveBytes").toOption
          directive <- io.circe.parser.parse(bytes).toOption.flatMap(_.as[Directive].toOption)
          if directive.provenance == launched
        } yield Some(DesignEvidence(assessment.context, directive, model, entitlement, launched))
        else Option.when(outcome == "invalid")(None)
        if source.nonEmpty
      } yield (assessment, SubscriptionDesignReceipt(intent.session, intent.continuation, intent.expectedRevision,
        intent.attempt, launched, Some(model), Some(entitlement), outcome, evidence))
      org.goldenport.Consequence.success(result)
    }
  }
  /** Explicit host installation; configuration values do not create observations. */
  final case class HostSources(assessment: IssuedAssessmentSource, receipt: SubscriptionReceiptSource)
  trait SubscriptionDesignOwner {
    def execute(intent: SubscriptionDesignIntent): org.goldenport.Consequence[SubscriptionDesignReceipt]
  }

  /** An absent, malformed, crossed or ambiguous receipt remains uncertain;
    * callers must not turn it into permission to launch again. */
  def subscriptionReceipt(intent: SubscriptionDesignIntent, receipt: SubscriptionDesignReceipt): RouteOutcome = {
    val validIntent = intent != null && _valid_context(intent.context) && _text(intent.session) &&
      _text(intent.continuation) && _text(intent.expectedRevision) &&
      intent.expectedRevision.toLongOption.exists(_ > 0) && _text(intent.model) &&
      Option(intent.issuedInput).flatMap(GoalPhaseNativeWork.inputCodec.decode(_).toOption).exists(r =>
        r.instanceIdentity == intent.session && issuedMatches(r) && _issued_candidate(r).contains(intent.context.candidate)) &&
      intent.attempt == intent.continuation + ":strategic-design:" + intent.expectedRevision &&
      intent.inputReference == subscriptionAttemptReference(intent.session, intent.attempt)
    val attributable = validIntent && receipt != null && _text(receipt.executionId) &&
      receipt.session == intent.session && receipt.continuation == intent.continuation &&
      receipt.expectedRevision == intent.expectedRevision && receipt.attempt == intent.attempt &&
      receipt.actualModel != null && receipt.actualEntitlement != null &&
      receipt.actualModel.contains(intent.model) && receipt.actualEntitlement.contains("codex-subscription") && receipt.evidence != null
    val noDispatch = validIntent && receipt != null && _text(receipt.executionId) &&
      receipt.session == intent.session && receipt.continuation == intent.continuation &&
      receipt.expectedRevision == intent.expectedRevision && receipt.attempt == intent.attempt &&
      receipt.outcome == "no-dispatch" && receipt.actualModel == None &&
      receipt.actualEntitlement == None && receipt.evidence == None
    if (noDispatch) RouteOutcome.Unavailable
    else if (!attributable) RouteOutcome.Uncertain
    else receipt.outcome match {
      case "completed" => receipt.evidence match {
        case Some(e) if e != null && e.context == intent.context && e.selectedModel == intent.model &&
            e.entitlement == "codex-subscription" && e.provenance == receipt.executionId && _matches(intent.context, e.directive) =>
          RouteOutcome.Received(e)
        case _ => RouteOutcome.Invalid
      }
      case "invalid" if receipt.evidence.isEmpty => RouteOutcome.Invalid
      case "unknown" if receipt.evidence.isEmpty => RouteOutcome.Uncertain
      case _ => RouteOutcome.Uncertain
    }
  }
  private given Encoder[Attempt] = deriveEncoder
  private given Decoder[Attempt] = deriveDecoder
  private given Encoder[StrategyContext] = deriveEncoder
  private given Decoder[StrategyContext] = deriveDecoder
  private given Encoder[DesignEvidence] = deriveEncoder
  private given Decoder[DesignEvidence] = deriveDecoder
  private given Encoder[SubscriptionDesignReceipt] = deriveEncoder
  private given Decoder[SubscriptionDesignReceipt] = deriveDecoder

  private given Encoder.AsObject[StrategicAttemptIntent] = deriveEncoder[StrategicAttemptIntent].mapJsonObject(fields =>
    if (fields("callerChoice").contains(Json.Null)) fields.remove("callerChoice") else fields)
  private given Decoder[StrategicAttemptIntent] = deriveDecoder
  private given Encoder[StrategicAttemptResult] = deriveEncoder
  private given Decoder[StrategicAttemptResult] = deriveDecoder
  private given Encoder[StrategicAttempt] = deriveEncoder
  private given Decoder[StrategicAttempt] = deriveDecoder

  def strategicIntent(work: WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing],
      assessment: IssuedAssessment, inputReference: String, subscription: Boolean = false): Either[String, StrategicAttempt] = {
    if (work == null || work.current == null || !_text(inputReference) || !inputReference.startsWith("sm-workflow-work:"))
      return Left("Actual issued work and retained resource are required")
    work.current match {
      case order: WorkflowContinuation.WorkOrder[?] =>
        val raw = Option(order.request).flatMap(r => Option(r.input)).flatten
        val request = raw.flatMap(value => Option(value.value).collect { case r: GoalPhaseNativeWork.Request => r })
        for {
          input <- request.toRight("Actual GoalPhase Work input is absent")
          _ <- Either.cond(raw.exists(_.typeIdentity == GoalPhaseNativeWork.inputCodec.typeIdentity) &&
            Set("RepairStep", "ReviewStep")(input.kind) && input.stepIdentity.exists(_text) &&
            order.request.runId.value == input.instanceIdentity, (), "Strategy intent crosses the issued Work")
          candidate <- _issued_candidate(input).toRight("Issued Work has no admissible candidate")
          continuation = order.request.continuationId.value
          revision = order.request.expectedRevision.value
          _ <- Either.cond(_text(continuation) && _text(revision) && revision.toLongOption.exists(_ > 0) &&
            _text(input.sourceRevision) && input.sourceRevision.toLongOption.exists(_ > 0), (), "Work identity is invalid")
          reference <- WorkflowRetainedWork.decodeResourceC(inputReference).toOption.toRight("Strategy Work resource is invalid")
          _ <- Either.cond(reference.owner == "GoalPhaseWorkflow" && reference.sessionId == input.instanceIdentity &&
            reference.identity == continuation && reference.revision == revision &&
            reference.completionOperation == GoalPhaseNativeRun.completionOperation.operation &&
            reference.materialType == GoalPhaseNativeWork.inputCodec.typeIdentity, (), "Strategy Work resource crosses its WorkOrder")
          attempt = continuation + ":strategic-design:" + revision
          model <- if (subscription) selectIssued(input, assessment).flatMap {
            case IssuedResolution.Pending(Decision.Design(value, "codex-subscription")) if _text(value) => Right(value)
            case _ => Left("Owner assessment does not admit this subscription attempt")
          } else GoalPhaseApiReview.strategicTask(input, assessment, attempt, continuation, inputReference, 512 * 1024)
            .map(_ => "gpt-6-astra").toRight("Owner assessment does not admit this bounded Astra attempt")
          intent = StrategicAttemptIntent(input.instanceIdentity, input.sourceRevision, input.kind,
            input.stepIdentity.get, input.generation, candidate, continuation, revision, attempt,
            if (subscription) subscriptionAttemptReference(input.instanceIdentity, attempt) else inputReference,
            model, if (subscription) "codex-subscription" else "verified-daily", GoalPhaseNativeWork.inputCodec.encode(input))
        } yield StrategicAttempt(intent, None)
      case _ => Left("Actual issued WorkOrder is required")
    }
  }

  /** The native owner must atomically retain this codec's intent before any effect.
    * This codec alone does not acquire authority, persist, or launch a provider.
    */
  val strategicAttemptCodec: WorkflowResultJsonV1.PayloadCodec[StrategicAttempt] =
    new WorkflowResultJsonV1.PayloadCodec[StrategicAttempt] {
      val typeIdentity = "GoalPhaseStrategicAttempt"
      def encode(value: StrategicAttempt): Json = Json.obj(
        "schemaVersion" -> Json.fromString("sm-workflow.goal-phase-strategic-attempt.v1"), "payload" -> value.asJson)
      def decode(value: Json): Either[String, StrategicAttempt] = for {
        wire <- Option(value).toRight("Strategy attempt is absent")
        attempt <- wire.hcursor.get[StrategicAttempt]("payload").left.map(_.message)
        _ <- Either.cond(_attempt_valid(attempt) && encode(attempt) == wire, (), "Invalid or noncanonical strategy attempt")
      } yield attempt
    }

  private def _attempt_valid(value: StrategicAttempt): Boolean = {
    if (value == null || value.intent == null || value.result == null) return false
    val intent = value.intent
    val input = GoalPhaseNativeWork.inputCodec.decode(intent.issuedInput).toOption
    val actual = input.flatMap(_issued_candidate)
    val binding = input.exists(r => issuedMatches(r) && r.instanceIdentity == intent.session &&
      r.sourceRevision == intent.sourceRevision && r.kind == intent.workKind && r.stepIdentity.contains(intent.step) &&
      r.generation == intent.generation && Set("RepairStep", "ReviewStep")(r.kind)) &&
      actual.contains(intent.candidate) && intent.candidate != null && intent.generation >= 0 &&
      _text(intent.sourceRevision) && intent.sourceRevision.toLongOption.exists(_ > 0) && _text(intent.continuation) &&
      _text(intent.expectedRevision) && intent.expectedRevision.toLongOption.exists(_ > 0) &&
      intent.attempt == intent.continuation + ":strategic-design:" + intent.expectedRevision &&
      _text(intent.inputReference) && (if (intent.allowance == "codex-subscription")
        intent.inputReference == subscriptionAttemptReference(intent.session, intent.attempt)
      else WorkflowRetainedWork.decodeResourceC(intent.inputReference).toOption.exists(reference =>
        reference.owner == "GoalPhaseWorkflow" && reference.sessionId == intent.session &&
        reference.identity == intent.continuation && reference.revision == intent.expectedRevision &&
        reference.completionOperation == GoalPhaseNativeRun.completionOperation.operation &&
        reference.materialType == GoalPhaseNativeWork.inputCodec.typeIdentity)) &&
      ((intent.model == "gpt-6-astra" && intent.allowance == "verified-daily") ||
        (_text(intent.model) && intent.allowance == "codex-subscription"))
    val caller = intent.callerChoice != null && intent.callerChoice.forall { value =>
      value != null && value.decision != null && intent.allowance == "codex-subscription" &&
        value.decision.transport == "codex" && value.decision.model == intent.model &&
        _text(value.decision.effort) && _text(value.detail)
    }
    binding && caller && value.result.forall { result =>
      if (intent.allowance == "codex-subscription" && result != null && result.disposition != "unknown")
        _valid_subscription_result(intent, input, result)
      else result != null && result.boundInput != null && result.evidence != null &&
        Set("no-dispatch", "invalid", "completed", "unknown")(result.disposition) &&
        (if (result.disposition == "completed") result.boundInput.exists { raw =>
          GoalPhaseNativeWork.inputCodec.decode(raw).toOption.exists { bound =>
            input.exists(original => bound.copy(strategyContext = original.strategyContext) == original) &&
              issuedMatches(bound) && bound.strategyContext.flatMap(_.taskSpecification).exists(spec =>
                spec.selectedModel.contains(intent.model) && spec.entitlement.contains("verified-free"))
          }
        } else result.boundInput.isEmpty) &&
        (result.disposition match {
          case "completed" | "invalid" => result.evidence.exists { evidence =>
            val legacy = Json.obj("model" -> Json.fromString(intent.model),
              "reservationBasis" -> Json.fromString("verified-daily-reservation"))
            evidence == legacy || (evidence.asObject.exists(_.keys.toSet == Set("model", "reservationBasis", "routeAttempts")) &&
              evidence.hcursor.get[String]("model").contains(intent.model) &&
              evidence.hcursor.get[String]("reservationBasis").contains("verified-daily-reservation") &&
              evidence.hcursor.get[String]("routeAttempts").toOption.exists { attempts =>
                WorkflowAiDispatch.phaseReceiptValid(Map("ai.task.route_attempts" -> attempts,
                  "ai.execution.provider" -> "openai", "ai.execution.model" -> intent.model,
                  "ai.usage.reservation_basis" -> "verified-daily-reservation"),
                  intent.attempt, intent.continuation, Some(intent.model))
              })
          }
          case "no-dispatch" => result.evidence.exists(e => e.hcursor.get[String]("reason").toOption
            .exists(Set("declined", "ai.input-budget", "ai.cost-budget")) &&
            e.hcursor.downField("routeEvidence").focus.forall(_strategic_route_evidence(intent, _)))
          case "unknown" => result.evidence.isEmpty || result.evidence.exists(_strategic_route_evidence(intent, _)) || (intent.allowance == "codex-subscription" &&
            result.evidence.exists(_subscription_receipt_bound(intent, _)))
          case _ => false
        })
    }
  }

  private def _strategic_route_evidence(intent: StrategicAttemptIntent, evidence: Json): Boolean = {
    val cursor = evidence.hcursor
    val raw = cursor.get[String]("ai.task.route_attempts").toOption
    cursor.get[String]("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      cursor.get[String]("ai.task.id").contains(intent.attempt) &&
      cursor.get[String]("ai.task.disposition").toOption.exists(Set("unavailable", "api-declined", "api-failed", "api-uncertain")) &&
      raw.forall(value => io.circe.parser.parse(value).toOption.exists { json =>
        val c = json.hcursor
        c.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
          c.get[String]("request_id").contains(intent.attempt) &&
          c.get[String]("work_identity").contains(intent.continuation) &&
          c.get[Option[String]]("active_attempt_id").toOption.flatten.isEmpty &&
          c.get[Vector[Json]]("attempts").isRight
      })
  }

  private def _valid_subscription_result(intent: StrategicAttemptIntent, input: Option[GoalPhaseNativeWork.Request],
      result: StrategicAttemptResult): Boolean = {
    if (result.boundInput == null || result.evidence == null || result.evidence.isEmpty) return false
    val proof = result.evidence.get
    val receipt = proof.hcursor.get[SubscriptionDesignReceipt]("receipt").toOption
    val raw = proof.hcursor.downField("observation").focus
    val checked = for {
      original <- input
      r <- receipt
      context <- proof.hcursor.get[StrategyContext]("context").toOption
      evidenceRaw <- raw
      _ <- Option.when(_subscription_receipt_bound(intent, evidenceRaw) &&
        evidenceRaw.hcursor.get[String]("outcome").toOption.contains(r.outcome) &&
        evidenceRaw.hcursor.get[String]("launchIdentity").toOption.contains(r.executionId))(())
      design = SubscriptionDesignIntent(intent.session, intent.continuation, intent.expectedRevision,
        intent.attempt, intent.inputReference, intent.model, context, intent.issuedInput)
      _ <- (result.disposition, subscriptionReceipt(design, r)) match {
        case ("completed", RouteOutcome.Received(e)) => for {
          boundRaw <- result.boundInput
          bound <- GoalPhaseNativeWork.inputCodec.decode(boundRaw).toOption
          spec <- bound.strategyContext.flatMap(_.taskSpecification)
          _ <- Option.when(bound.copy(strategyContext = original.strategyContext) == original &&
            issuedMatches(bound) && spec.directive == e.directive && spec.selectedModel.contains(intent.model) &&
            spec.entitlement.contains("codex-subscription"))(())
        } yield ()
        case ("invalid", RouteOutcome.Invalid) if result.boundInput.isEmpty => Some(())
        case ("no-dispatch", RouteOutcome.Unavailable) if result.boundInput.isEmpty => Some(())
        case _ => None
      }
    } yield ()
    checked.nonEmpty
  }

  /** A trusted host result must still match the retained intent, caller observation,
    * current candidate and the selector's eligible executor. */
  def retainTrustedSubscriptionResult(pending: StrategicAttempt, raw: Json, assessment: IssuedAssessment,
      receipt: SubscriptionDesignReceipt): Either[String, StrategicAttempt] = for {
    _ <- Either.cond(_attempt_valid(pending) && pending.result.isEmpty &&
      pending.intent.allowance == "codex-subscription" && assessment != null && assessment.context != null &&
      assessment.outcomes != null && receipt != null && _subscription_receipt_bound(pending.intent, raw) &&
      raw.hcursor.get[String]("outcome").toOption.contains(receipt.outcome) &&
      raw.hcursor.get[String]("launchIdentity").toOption.contains(receipt.executionId), (),
      "Pending subscription intent and caller observation are required")
    input <- GoalPhaseNativeWork.inputCodec.decode(pending.intent.issuedInput)
    design = SubscriptionDesignIntent(pending.intent.session, pending.intent.continuation,
      pending.intent.expectedRevision, pending.intent.attempt, pending.intent.inputReference,
      pending.intent.model, assessment.context, pending.intent.issuedInput)
    observed = subscriptionReceipt(design, receipt)
    selected <- observed match {
      case RouteOutcome.Received(_) => selectIssued(input, assessment.copy(outcomes =
        assessment.outcomes.copy(astra = RouteOutcome.Unavailable, sol = observed)))
        .flatMap {
          case IssuedResolution.Bound(value) => Right(("completed", Some(GoalPhaseNativeWork.inputCodec.encode(value))))
          case _ => Left("Observed directive has no eligible executor")
        }
      case RouteOutcome.Invalid => Right(("invalid", None))
      case RouteOutcome.Unavailable => Right(("no-dispatch", None))
      case _ => Left("Receipt does not establish an attributable outcome")
    }
    result = pending.copy(result = Some(StrategicAttemptResult(selected._1, selected._2,
      Some(Json.obj("observation" -> raw, "receipt" -> receipt.asJson, "context" -> assessment.context.asJson)))))
    _ <- Either.cond(_attempt_valid(result), (), "Observed design crosses its original intent")
  } yield result

  /** Retain an attributable caller observation even when actual model or
    * entitlement cannot be established. It never authorizes a redispatch. */
  private def _subscription_receipt_bound(intent: StrategicAttemptIntent, raw: Json): Boolean = {
    if (intent == null || raw == null || !raw.isObject) return false
    val c = raw.hcursor
    raw.asObject.exists(_.keys.toSet == Set("schema", "session", "continuation", "expectedRevision", "attempt",
      "callerIdentity", "launchIdentity", "terminalIdentity", "outcome", "rawObservation")) &&
      c.get[String]("schema").toOption.contains("sm-workflow.subscription-caller-receipt.v1") &&
      c.get[String]("session").toOption.contains(intent.session) &&
      c.get[String]("continuation").toOption.contains(intent.continuation) &&
      c.get[String]("expectedRevision").toOption.contains(intent.expectedRevision) &&
      c.get[String]("attempt").toOption.contains(intent.attempt) &&
      c.get[String]("callerIdentity").toOption.exists(_text) &&
      c.get[String]("launchIdentity").toOption.exists(_text) &&
      c.get[String]("terminalIdentity").toOption.exists(_text) &&
      c.get[String]("outcome").toOption.exists(Set("completed", "invalid", "unknown", "no-dispatch")) &&
      c.downField("rawObservation").focus.exists(value => !value.isNull)
  }

  def retainSubscriptionObservation(intent: StrategicAttempt, raw: Json): Either[String, StrategicAttempt] = for {
    _ <- Either.cond(_attempt_valid(intent) && intent.result.isEmpty &&
      intent.intent.allowance == "codex-subscription", (), "A pending subscription intent is required")
    _ <- Either.cond(_subscription_receipt_bound(intent.intent, raw), (), "Caller receipt crosses its pending intent")
    saved = intent.copy(result = Some(StrategicAttemptResult("unknown", None, Some(raw))))
    _ <- Either.cond(_attempt_valid(saved), (), "Caller receipt cannot be retained")
  } yield saved

  /** Turn one actual bounded outcome into a retained result; unknown never authorizes retry. */
  def strategicAttemptResult(intent: StrategicAttempt, assessment: IssuedAssessment,
      output: GoalPhaseApiReview.BoundedRecordResult, routeEvidence: Option[Json] = None): Either[String, StrategicAttempt] = for {
    _ <- Either.cond(_attempt_valid(intent) && intent.result.isEmpty, (), "An unconsumed strategy intent is required")
    request <- GoalPhaseNativeWork.inputCodec.decode(intent.intent.issuedInput)
    task <- GoalPhaseApiReview.strategicTask(request, assessment, intent.intent.attempt, intent.intent.continuation,
      intent.intent.inputReference, 512 * 1024).toRight("Strategy assessment differs from the intent")
    recorded = output match {
      case GoalPhaseApiReview.BoundedRecordResult.Completed(response) =>
        val attributable = response != null && GoalPhaseApiReview.strategicBindingValid(task, response)
        if (!attributable) StrategicAttemptResult("unknown", None, None)
        else GoalPhaseApiReview.strategicResponse(request, assessment, task, response) match {
          case Right(IssuedResolution.Bound(bound)) => StrategicAttemptResult("completed",
            Some(GoalPhaseNativeWork.inputCodec.encode(bound)), Some(Json.obj((Vector("model" -> Json.fromString("gpt-6-astra"),
              "reservationBasis" -> Json.fromString("verified-daily-reservation")) ++
              response.metadata.get("ai.task.route_attempts").map("routeAttempts" -> Json.fromString(_)))*)))
          case _ => StrategicAttemptResult("invalid", None, Some(Json.obj((Vector("model" -> Json.fromString("gpt-6-astra"),
            "reservationBasis" -> Json.fromString("verified-daily-reservation")) ++
            response.metadata.get("ai.task.route_attempts").map("routeAttempts" -> Json.fromString(_)))*)))
        }
      case GoalPhaseApiReview.BoundedRecordResult.Declined => StrategicAttemptResult("no-dispatch", None,
        Some(Json.obj((Vector("reason" -> Json.fromString("declined")) ++ routeEvidence.map("routeEvidence" -> _))*)))
      case GoalPhaseApiReview.BoundedRecordResult.Blocked(reason) if Set("ai.input-budget", "ai.cost-budget")(reason) =>
        StrategicAttemptResult("no-dispatch", None, Some(Json.obj("reason" -> Json.fromString(reason))))
      case _ => StrategicAttemptResult("unknown", None, routeEvidence)
    }
    result = intent.copy(result = Some(recorded))
    _ <- Either.cond(_attempt_valid(result), (), "Strategy result crosses its retained intent")
  } yield result

  private def _subscription_eligible(value: Subscription, now: Long): Boolean = value != null &&
    value.eligible && value.ceiling > 0 && value.ceiling <= 1 && value.maximumAge >= 0 &&
    value.observedAt <= now && now < value.resetAt && now - value.observedAt <= value.maximumAge &&
    value.utilization.exists(x => !x.isNaN && x >= 0 && x < value.ceiling)

  /** Rules are already qualified by their owner. Templates must match the current
    * candidate context; their previous result never substitutes for validation.
    * Route outcomes are retained by the caller and never authorize an effect themselves.
    */
  def select(context: StrategyContext, deterministicRule: Option[(String, Vector[String])],
    template: Option[Directive], prepared: Option[Directive], free: FreeAllowance,
    subscription: Subscription, now: Long, outcomes: DesignOutcomes,
    mandatoryValidation: Vector[String], qualifiedTemplates: Option[Vector[QualifiedTemplate]] = None,
    executorRoutes: Option[Vector[ExecutorRoute]] = None): Decision = {
    if (!_valid_context(context) || !_texts(mandatoryValidation) || mandatoryValidation.isEmpty ||
        outcomes == null || outcomes.astra == null || outcomes.sol == null || outcomes.subscriptionModel == null ||
        outcomes.metered == null || outcomes.metered.exists(route => route == null || route.outcome == null || route.budget == null) ||
        qualifiedTemplates == null || executorRoutes == null)
      Decision.TakeOver("Missing bounded context or mandatory validation")
    else if (outcomes.astra == RouteOutcome.Uncertain || outcomes.sol == RouteOutcome.Uncertain ||
        outcomes.metered.exists(_.outcome == RouteOutcome.Uncertain))
      Decision.RecoverUncertainEffect
    else {
      val rule = deterministicRule.filter { case (id, evidence) => _text(id) && evidence != null &&
        evidence.nonEmpty && evidence.forall(context.evidence.contains) &&
        !context.attempts.exists(a => a.strategy == id && a.candidate == context.candidate &&
          a.diagnostic == context.diagnostic && a.failed) }
      def _spec_(d: Directive, origin: String, model: Option[String] = None,
          entitlement: Option[String] = None, reference: Option[String] = None,
          qualification: Option[String] = None): TaskSpecification = TaskSpecification(context.candidate, d,
        origin, model, entitlement, Vector.empty, d.applicability.evidence, mandatoryValidation, reference, qualification)
      def _received_(outcome: RouteOutcome, model: String, entitlement: String): Option[TaskSpecification] =
        outcome match {
          case RouteOutcome.Received(evidence) if evidence != null && evidence.context == context &&
              evidence.selectedModel == model && evidence.entitlement == entitlement &&
              _text(evidence.provenance) && evidence.directive != null &&
              evidence.directive.provenance == evidence.provenance && _matches(context, evidence.directive) =>
            Some(_spec_(evidence.directive, "ai-designed", Some(model), Some(entitlement)))
          case _ => None
        }
      val solmodel = outcomes.subscriptionModel.filter(value => value != null && value.verified && _text(value.identity))
        .map(_.identity)
      def _authorized_(route: MeteredRoute): Boolean = {
        val auth = route.authorization
        auth != null && auth.verified && auth.context == context && _text(auth.reference) &&
          _text(auth.model) && auth.model.matches("gpt-[0-9]+(?:\\.[0-9]+)?-sol") &&
          route.requestCostBoundMicrounits > 0 && auth.maxCostMicrounits >= route.requestCostBoundMicrounits
      }
      def _execute_(specification: TaskSpecification): Decision = executorRoutes match {
        case None => Decision.Execute(specification)
        case Some(routes) if routes != null && routes.nonEmpty && routes.size <= 128 && routes.forall(route =>
            route != null && route.family != null && route.verified && _text(route.model) &&
              _text(route.reference) && _texts(route.capabilities)) =>
          val candidates = routes.distinct.filter(route => route.eligible &&
            specification.directive.requiredCapabilities.forall(route.capabilities.contains))
          val terra = candidates.filter(_.family == ExecutorFamily.Terra)
          val sol = candidates.filter(_.family == ExecutorFamily.Sol)
          val selected = if (terra.size == 1) terra.headOption
            else if (terra.isEmpty && routes.exists(_.family == ExecutorFamily.Terra) && sol.size == 1) sol.headOption else None
          selected.fold[Decision](Decision.TakeOver("No unambiguous eligible executor"))(route =>
            Decision.Execute(specification.copy(executor = Some(ExecutorSelection(route.model, route.family, route.reference)))))
        case _ => Decision.TakeOver("No unambiguous eligible executor")
      }
      def _fallback_(): Decision = prepared.filter(_matches(context, _))
        .map(d => _execute_(_spec_(d, "prepared")))
        .getOrElse(Decision.TakeOver("No applicable strategy or admissible design route"))
      val selectedtemplate = qualifiedTemplates match {
        case None => template.filter(_matches(context, _)).map(d => _spec_(d, "template"))
        case Some(entries) if entries != null && entries.size <= 128 =>
          val matches = entries.filter(entry => entry != null && entry.qualified && _text(entry.reference) &&
            _text(entry.qualificationReference) && _matches(context, entry.directive)).distinct
          if (matches.size == 1) Some(_spec_(matches.head.directive, "template", reference = Some(matches.head.reference),
            qualification = Some(matches.head.qualificationReference)))
          else None
        case _ => None
      }
      rule.map { case (id, evidence) => Decision.Deterministic(id, evidence) }
        .orElse(selectedtemplate.map(_execute_))
        .getOrElse {
          _received_(outcomes.astra, "gpt-6-astra", "verified-free")
            .orElse(solmodel.flatMap(model => _received_(outcomes.sol, model, "codex-subscription")))
            .orElse(outcomes.metered.filter(_authorized_).flatMap(route =>
              _received_(route.outcome, route.authorization.model, "metered-sol")))
            .map(_execute_).getOrElse {
              if (outcomes.metered.nonEmpty) {
                val route = outcomes.metered.get
                val budget = route.budget.filter(value => route.authorization != null && value != null && value.independentlyVerified &&
                  _text(value.evidenceReference) && value.model == route.authorization.model &&
                  value.observedAt <= now && now < value.validUntil &&
                  value.remainingMicrounits >= route.requestCostBoundMicrounits)
                if (_authorized_(route) && route.outcome == RouteOutcome.NotAttempted && budget.nonEmpty)
                  Decision.DesignMetered(route.authorization.model, route.authorization.reference,
                    route.requestCostBoundMicrounits, budget.get.evidenceReference)
                else _fallback_()
              } else if (outcomes.astra == RouteOutcome.NotAttempted && free != null &&
                  free.eligible && free.verified && free.includedOnly)
                Decision.Design("gpt-6-astra", "verified-free")
              else if (outcomes.sol == RouteOutcome.NotAttempted && solmodel.nonEmpty && _subscription_eligible(subscription, now))
                Decision.Design(solmodel.get, "codex-subscription")
              else _fallback_()
            }
        }
    }
  }

  /** Legacy results do not carry the joint route and context evidence required to
    * admit a received design. Treat them as consumed, preserving the old fallback.
    */
  def select(context: StrategyContext, deterministicRule: Option[(String, Vector[String])],
    template: Option[Directive], prepared: Option[Directive], free: FreeAllowance,
    subscription: Subscription, now: Long, designResult: DesignResult,
    designed: Option[Directive], mandatoryValidation: Vector[String]): Decision = {
    val outcomes = designResult match {
      case DesignResult.NotAttempted => DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted)
      case DesignResult.Uncertain => DesignOutcomes(RouteOutcome.Uncertain, RouteOutcome.NotAttempted)
      case _ => DesignOutcomes(RouteOutcome.Invalid, RouteOutcome.Invalid)
    }
    select(context, deterministicRule, template, prepared, free, subscription, now, outcomes, mandatoryValidation)
  }
}
