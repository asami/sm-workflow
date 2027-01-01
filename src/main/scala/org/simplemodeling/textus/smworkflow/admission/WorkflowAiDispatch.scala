/**
 * @since   Nov. 29, 2026
 *  version Nov. 30, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Json}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.util.function.{Function, Supplier}
import org.goldenport.{Conclusion, Consequence}
import org.goldenport.observation.{Descriptor, Taxonomy}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.RuntimeConfig
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ComponentSelector, SpiContract}
import org.goldenport.cncf.spi.ai.runner.{AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerRequirement, AiRunnerSocketSet}
import org.goldenport.datatype.{ExternalId, IdentifierBase, SpecialId}
import org.goldenport.configuration.{ConfigurationValue, ResolvedConfiguration}
import org.goldenport.protocol.Property
import org.goldenport.record.Record
import scala.concurrent.duration.{FiniteDuration, MILLISECONDS}

/** Shared, effect-free boundary for a classified unit. Provider authorization,
  * reservation and the retained execution intent remain with their owners.
  */
private[smworkflow] object WorkflowAiDispatch {
  import WorkflowAiThinkingPolicy.{ThinkingModel, WorkKind}

  /** The largest input of one round that textus-ai-core accepts on the free route. The value that applies
    * comes from `GoalPhaseApiReview.packageLimitC`. A larger one needs a change of textus-ai-core first. */
  val reviewMaximumBytes = 512 * 1024

  enum RouteBilling(val wire: String) {
    case Local extends RouteBilling("local")
    case VerifiedFree extends RouteBilling("verified-free")
    case Subscription extends RouteBilling("subscription")
  }
  /** What a selection needs to know about one route. */
  final case class RouteProperties(identity: String, order: Int, inputBytes: Int, deadlineMillis: Option[Long],
    followup: Boolean, billing: RouteBilling)
  enum RouteFit {
    case Eligible(route: RouteProperties)
    case TooLarge(route: RouteProperties, bytes: Long)
  }
  /** Each route is judged by its own input limit. A route that cannot take the input does not exclude another one. */
  def routeFits(routes: Vector[RouteProperties], bytes: Long): Vector[RouteFit] =
    routes.sortBy(route => (route.order, route.identity)).map { route =>
      if (bytes <= route.inputBytes) RouteFit.Eligible(route) else RouteFit.TooLarge(route, bytes)
    }
  /** The first route in order that can take the input. */
  def firstFit(routes: Vector[RouteProperties], bytes: Long): Option[RouteProperties] =
    routeFits(routes, bytes).collectFirst { case RouteFit.Eligible(route) => route }
  val phaseRoutingCapability = "textus-ai.provider-routing.v1"
  private val _caller_selection_capability = "textus-ai.codex-caller-selection.v1"
  private val _legacy_routing_capability = "textus-ai.phase-25.4-routing.v1"
  private val _generic_capability = "textus-ai.generic-dispatch.v1"
  private val _continuation_capability = "textus-ai.response-continuation.v1"

  private[admission] val assignmentResolutionCapability = "textus-ai.codex-assignment-resolution.v2"

  final case class AssignmentResolution(selectionKind: String, family: String, source: String,
    revision: String, model: String, effort: String, availability: String)

  private[admission] def assignmentResolution(metadata: Map[String, String], selectionKind: String,
      selection: String, effort: String): Option[AssignmentResolution] = {
    val roleFamilies = Map("mechanical" -> "luna", "small" -> "terra", "ordinary" -> "terra",
      "sol-medium" -> "terra", "difficult" -> "terra", "hardest" -> "sol")
    val expected = if (selectionKind == "explicit") Option.when(Set("sol", "astra", "terra", "luna")(selection))(selection)
      else if (selectionKind == "role") roleFamilies.get(selection) else None
    for {
      family <- expected
      if metadata.get("ai.task.contract").contains(assignmentResolutionCapability)
      if metadata.get("ai.task.selection_kind").contains(selectionKind)
      if metadata.get("ai.task.caller_family").contains(family)
      source <- metadata.get("ai.task.caller_family_source") if Set("home-conf", "home-json", "packaged")(source)
      revision <- metadata.get("ai.task.caller_family_revision") if _valid_execution_label(revision)
      model <- metadata.get("ai.task.caller_model") if _valid_execution_label(model)
      if Set("minimal", "low", "medium", "high", "xhigh")(effort)
      if metadata.get("ai.task.caller_effort").contains(effort)
      availability <- metadata.get("ai.task.caller_model_availability") if Set("available", "unknown")(availability)
    } yield AssignmentResolution(selectionKind, family, source, revision, model, effort, availability)
  }

  /** Resolve a fresh assignment once.  Retained assignments must use their
    * saved decision instead of calling this operation again. */
  private[admission] def resolveAssignmentC(runner: AiRunner, selectionKind: String, selection: String,
      effort: String)(using ExecutionContext): Consequence[AssignmentResolution] = {
    val key = if (selectionKind == "explicit") Some("family") else if (selectionKind == "role") Some("role") else None
    val validSelection = key.exists {
      case "family" => Set("sol", "astra", "terra", "luna")(selection)
      case "role" => Set("mechanical", "small", "ordinary", "sol-medium", "difficult", "hardest")(selection)
      case _ => false
    }
    if (!validSelection || !Set("minimal", "low", "medium", "high", "xhigh")(effort))
      Consequence.configurationInvalid("Invalid Codex assignment request")
    else {
      val assignment = Json.obj(key.get -> Json.fromString(selection), "effort" -> Json.fromString(effort),
        "availability" -> Json.fromString("unknown"))
      val request = AiRecordRequest("", Record.empty, metadata = Map(
        "ai.task.contract" -> assignmentResolutionCapability, "ai.task.assignment" -> assignment.noSpaces))
      executeRecordC(runner, request).flatMap { response =>
        assignmentResolution(response.metadata, selectionKind, selection, effort)
          .filter(_.availability == "unknown")
          .fold[Consequence[AssignmentResolution]](Consequence.configurationInvalid(
            "Textus AI assignment evidence is absent, invalid or crossed"))(Consequence.success)
      }
    }
  }

  final class ProviderRoutingSocket extends AiRunnerSocketSet {
    override def spiContract: SpiContract[AiRunner] = SpiContract(phaseRoutingCapability, classOf[AiRunner])
  }

  final class CodexCallerSelectionSocket extends AiRunnerSocketSet {
    override def spiContract: SpiContract[AiRunner] = SpiContract(_caller_selection_capability, classOf[AiRunner])
  }

  private def _caller_selection_runner(core: ActionCall.Core): Option[AiRunner] =
    core.component.flatMap(_.port.get[CodexCallerSelectionSocket]).flatMap(
      _.aiRunner(ComponentSelector(capabilities = Set(_caller_selection_capability)))(using core.executionContext).toOption)

  private[admission] def assignmentRunner(core: ActionCall.Core): Option[AiRunner] =
    core.component.flatMap(_.port.get[CodexCallerSelectionSocket]).flatMap(
      _.aiRunner(ComponentSelector(capabilities = Set(assignmentResolutionCapability)))(using core.executionContext).toOption)

  /** A declared v2 capability is a commitment: a missing socket member must
    * fail closed. Older descriptors without that declaration retain v1 behavior. */
  private[admission] def assignmentRunnerC(core: ActionCall.Core): Consequence[Option[AiRunner]] = {
    val selected = assignmentRunner(core)
    val declared = core.component.flatMap(_.subsystem).flatMap(_.descriptor)
      .exists(_.componentBindings.exists(_.capabilities.contains(assignmentResolutionCapability)))
    if (declared && selected.isEmpty)
      Consequence.configurationInvalid("The assembly declares Textus AI assignment resolution v2 but its caller-selection runner is unavailable")
    else Consequence.success(selected)
  }

  private[admission] def recordCodexObservationC(core: ActionCall.Core, observation: Json): Consequence[Unit] = Consequence.run {
    _caller_selection_runner(core).fold(Consequence.operationInvalid[Unit](
      "Textus AI Codex caller observation is unavailable")) { runner =>
      val contract = "textus-ai.codex-caller-observation.v1"
      val request = AiRecordRequest("", Record.empty, metadata = Map(
        "ai.task.contract" -> contract, "ai.task.codex-observation" -> observation.noSpaces))
      executeRecordC(runner, request)(using core.executionContext).flatMap { response =>
        if (response.metadata.get("ai.task.contract").contains(contract) &&
            response.metadata.get("ai.task.disposition").contains("recorded")) Consequence.unit
        else Consequence.operationInvalid("Textus AI did not acknowledge the Codex caller observation")
      }
    }
  }

  private def _advertised_runner(core: ActionCall.Core, capabilities: Set[String]): Option[AiRunner] =
    core.component.flatMap(_.port.entries.collectFirst {
      case socket: AiRunnerSocketSet if socket.spiContract.name == "ai-runner" => socket
    }).flatMap(_.aiRunner(ComponentSelector(capabilities = capabilities))(using core.executionContext).toOption)

  private def _provider_routing_runner(core: ActionCall.Core): Option[AiRunner] =
    core.component.flatMap(_.port.get[ProviderRoutingSocket]).flatMap { socket =>
      Vector(phaseRoutingCapability, _legacy_routing_capability).iterator.flatMap { capability =>
        socket.aiRunner(ComponentSelector(capabilities = Set(_generic_capability, capability)))(using core.executionContext).toOption
      }.nextOption()
    }

  /** Check the already selected service, without resolving another provider. */
  private[admission] def supportsContinuation(socket: AiRunnerSocketSet, runner: AiRunner): Boolean = {
    val members = socket.spiMembers.filter(member => member.service.asInstanceOf[AnyRef] eq runner.asInstanceOf[AnyRef])
    members.size == 1 && members.head.metadata.capabilities.contains(_continuation_capability)
  }

  def selectedSupportsContinuation(core: ActionCall.Core, runner: AiRunner): Boolean =
    _selected_socket(core, runner).exists(supportsContinuation(_, runner))

  val reviewRoutingCapability = "textus-ai.work-routing.v1"

  def selectedSupportsReviewRouting(core: ActionCall.Core, runner: AiRunner): Boolean =
    selectedSupportsCapability(core, runner, reviewRoutingCapability)

  private[admission] def selectedSupportsCapability(core: ActionCall.Core, runner: AiRunner, capability: String): Boolean =
    _selected_socket(core, runner).exists { socket =>
      val members = socket.spiMembers.filter(member => member.service.asInstanceOf[AnyRef] eq runner.asInstanceOf[AnyRef])
      members.size == 1 && members.head.metadata.capabilities.contains(capability)
    }

  /** Whether the selected service asks the workflow about each answer before it chooses the next route. */
  private[admission] def supportsEvaluation(socket: AiRunnerSocketSet, runner: AiRunner): Boolean = {
    val members = socket.spiMembers.filter(member => member.service.asInstanceOf[AnyRef] eq runner.asInstanceOf[AnyRef])
    members.size == 1 && members.head.metadata.capabilities.contains(evaluationCapability)
  }

  private def _selected_socket(core: ActionCall.Core, runner: AiRunner): Option[AiRunnerSocketSet] =
    core.component.flatMap { component =>
      val routing: Option[AiRunnerSocketSet] = component.port.get[ProviderRoutingSocket].filter(_.spiMembers.exists(member =>
        (member.service.asInstanceOf[AnyRef] eq runner.asInstanceOf[AnyRef]) &&
          member.metadata.capabilities.contains(_generic_capability) &&
          member.metadata.capabilities.exists(Set(phaseRoutingCapability, _legacy_routing_capability))))
      val socket = routing.orElse(component.port.entries.collectFirst {
        case candidate: AiRunnerSocketSet if candidate.spiContract.name == "ai-runner" => candidate
      })
      socket
    }

  private val _air_claude_profiles = Set("air-full", "air-local-claude")
  private val _routing_profiles = Set("mini-full", "mini-local", "mini-api") ++ _air_claude_profiles
  private val _routing_settings = Vector("textus.ai.bounded-task.provider-routing", "textus.ai.bounded-task.phase-25.4-routing")

  private def _selected_runtime_profile(configuration: ResolvedConfiguration): Option[String] =
    RuntimeConfig.getString(configuration, "textus.ai.profile")
      .map(_.trim.toLowerCase(java.util.Locale.ROOT)).filter(_.nonEmpty)

  private[admission] def selectedRuntimeProfile(core: ActionCall.Core): Option[String] =
    Option(core).flatMap(_.component).flatMap(_.subsystem).flatMap(subsystem => _selected_runtime_profile(subsystem.configuration))

  /** Select the ordinary Phase policy. Textus AI authorizes and orders the individual routes. */
  private[admission] def ordinaryPhasePrepaid(core: ActionCall.Core): Boolean =
    Option(core).flatMap(_.component).exists { component =>
      !component.initializationParameters.resolve(ThreeWorkflowRuntimeParameters.aiRoutingPolicy)
        .toOption.exists(_.value.nonEmpty) &&
      component.subsystem.exists(subsystem =>
        RuntimeConfig.getString(subsystem.configuration, "textus.ai.bounded-task.openai-credit-mode")
          .contains("prepaid-no-auto-recharge"))
    }

  private[admission] def selectsCodexOnlyReview(core: ActionCall.Core): Boolean =
    core.component.flatMap(_.subsystem).exists { subsystem =>
      val configuration = subsystem.configuration
      _selected_runtime_profile(configuration).exists(Set("codex", "codex-cli")) &&
        RuntimeConfig.getString(configuration, "textus.ai.bounded-task.openai").contains("false") &&
        RuntimeConfig.getString(configuration, "textus.ai.bounded-task.local-ollama").contains("false")
    }

  private def _declared(values: Map[String, ConfigurationValue], path: String): Boolean =
    values.contains(path) || values.exists {
      case (prefix, ConfigurationValue.ObjectValue(children)) if path.startsWith(prefix + ".") =>
        _declared(children, path.drop(prefix.length + 1))
      case _ => false
    }

  private def _configured_routing(core: ActionCall.Core): Option[(String, String)] =
    core.component.flatMap(_.subsystem).flatMap { subsystem =>
      val configuration = subsystem.configuration
      val profile = _selected_runtime_profile(configuration).filter(_routing_profiles)
        .orElse(_routing_settings.find(key => _declared(configuration.configuration.values, key) ||
          RuntimeConfig.getString(configuration, key).nonEmpty))
      profile.map { value =>
        val assembly = subsystem.descriptor.flatMap(_.assemblyDescriptor).map(source =>
          source.path.map(_.toString).getOrElse(source.source))
          .orElse(RuntimeConfig.getString(configuration, RuntimeConfig.assemblyDescriptorKey))
          .getOrElse("SmWorkflow CAR assembly-descriptor.yaml")
        value -> assembly
      }
    }

  private[admission] def goalRoutingRequired(core: ActionCall.Core): Boolean =
    _configured_routing(core).nonEmpty || core.component.exists(component =>
      component.initializationParameters.resolve(ThreeWorkflowRuntimeParameters.aiRoutingPolicy)
        .toOption.exists(_.value.nonEmpty))

  def admitConfiguredRoutingC(core: ActionCall.Core): Consequence[Unit] =
    _configured_routing(core) match {
      case Some((profile, assembly)) if _provider_routing_runner(core).isEmpty =>
        Consequence.configurationInvalid(
          s"AI routing profile '$profile' requires an active $phaseRoutingCapability runner in assembly '$assembly'")
      case _ => Consequence.unit
    }

  def phaseRunner(core: ActionCall.Core): Option[AiRunner] =
    _provider_routing_runner(core).orElse {
      if (_configured_routing(core).nonEmpty) None
      else _advertised_runner(core, Set(_generic_capability, _legacy_routing_capability))
    }

  enum RunnerRefusal(val wire: String) {
    case RequiredUnavailable extends RunnerRefusal("required-ai-routing-runner-unavailable")
    case InvalidPolicy extends RunnerRefusal("invalid-ai-routing-policy")
    case Unavailable extends RunnerRefusal("typed-dispatch-runner-unavailable")
  }

  /** Host policy and producer capability are separate facts. The selected
    * mode is returned with the runner and must travel with that selection. */
  def selectTypedRunner(core: org.goldenport.cncf.action.ActionCall.Core): Either[RunnerRefusal, (AiRunner, Boolean)] = {
    val policy = core.component match {
      case Some(component) => component.initializationParameters.resolve(ThreeWorkflowRuntimeParameters.aiRoutingPolicy) match {
        case Consequence.Success(value) => Right(value.value.nonEmpty)
        case Consequence.Failure(_) => Left(RunnerRefusal.InvalidPolicy)
      }
      case None => Right(false)
    }
    policy.flatMap { policyRequired =>
      val required = policyRequired || _configured_routing(core).nonEmpty
      phaseRunner(core).map(runner => (runner, true)).orElse {
        if (required) None
        else _advertised_runner(core, Set(_generic_capability))
          .map(runner => (runner, false))
      }.toRight(if (required) RunnerRefusal.RequiredUnavailable else RunnerRefusal.Unavailable)
    }
  }

  def typedRunner(core: org.goldenport.cncf.action.ActionCall.Core): Option[(AiRunner, Boolean)] =
    selectTypedRunner(core).toOption

  /** The producer selects the model for a classified included review. Explicit
    * model requirements and the existing legacy preference retain their meaning. */
  def phaseRequestedModel(decision: Decision, classified: Boolean = false): Option[String] =
    if (decision != null && decision.model == "gpt-6-astra" &&
      decision.reason == "Included bounded review capability verified; allowance remains provider-owned" &&
      (classified || decision.executionClass.exists(Set("simple-work", "simple-thinking", "standard-work")))) None
    else Option(decision).map(_.model)

  final case class Scope(identity: String, kind: WorkKind, purpose: String, candidate: Option[String],
    acceptance: Vector[String], evidence: Vector[String], resultType: String,
    base: Option[String] = None, requiredPaths: Vector[String] = Vector.empty) derives Codec.AsObject
  final case class Reference(identity: String, revision: String) derives Codec.AsObject
  final case class UnitOfWork(scope: Scope, dispatch: GoalPhaseDispatchPolicy.Capture,
    references: Vector[Reference], content: Vector[String]) derives Codec.AsObject
  final case class Route(provider: String, model: String, effort: String) derives Codec.AsObject
  final case class ContinuationDigest private[WorkflowAiDispatch] (value: String)
  final case class ContinuationScope(work: WorkId, candidate: ContinuationDigest, conditions: ContinuationDigest, firstRequest: RequestId)
  private final case class Previous(scope: ContinuationScope, organization: String, project: String,
    model: String, responseId: String, capability: String, provider: String)
  private def digest(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.getBytes(UTF_8)).map(b => f"${b & 0xff}%02x").mkString
  def continuationScope(work: String, candidate: String, conditions: String, firstRequest: String): ContinuationScope =
    ContinuationScope(WorkId(work), ContinuationDigest(digest(candidate)), ContinuationDigest(digest(conditions)), RequestId(firstRequest))

  /** The capability stays inside this invocation-local exchange, never in outcome metadata. */
  final class ContinuationExchange private[WorkflowAiDispatch] (scope: ContinuationScope, prior: Option[Previous])
      extends Function[Record, Consequence[Record]] {
    private var claimed = false
    private var terminal = false
    private var previous: Option[Previous] = None
    private var noResult = false
    private var followupIssued = false
    override def toString: String = "ContinuationExchange(<redacted>)"
    def matches(work: String, request: String): Boolean = synchronized {
      scope.work.value == work && (if (prior.isEmpty) scope.firstRequest.value == request else scope.firstRequest.value != request)
    }
    private def invalid: Consequence[Record] = Consequence.operationIllegal("ai.task.continuation", "Invalid continuation exchange")
    private def fields(p: Previous): Record = Record.dataAuto("kind" -> "follow-up", "work" -> scope.work.value,
      "candidate" -> scope.candidate.value, "conditions" -> scope.conditions.value, "firstRequest" -> scope.firstRequest.value,
      "organization" -> p.organization, "project" -> p.project, "model" -> p.model,
      "responseId" -> p.responseId, "capability" -> p.capability, "provider" -> p.provider)
    override def apply(record: Record): Consequence[Record] = synchronized {
      val obj = Option(record).filter(r => r.fields.map(_.key).distinct.size == r.fields.size)
        .flatMap(_.toJsonStringC.toOption).flatMap(io.circe.parser.parse(_).toOption).flatMap(_.asObject)
      obj.flatMap(_("kind")).flatMap(_.asString) match {
        case Some("claim") if !claimed && !terminal && obj.exists(_.keys.toSet == Set("kind")) =>
          claimed = true
          Consequence.success(prior.fold(Record.dataAuto("kind" -> "initial", "work" -> scope.work.value,
            "candidate" -> scope.candidate.value, "conditions" -> scope.conditions.value, "firstRequest" -> scope.firstRequest.value))(fields))
        case Some("no-result") if claimed && !terminal && obj.exists(_.keys.toSet == Set("kind")) =>
          terminal = true; noResult = true; Consequence.success(Record.empty)
        case Some("previous") if claimed && !terminal =>
          val expected = Set("kind", "work", "candidate", "conditions", "firstRequest", "organization", "project", "model", "responseId", "capability", "provider")
          val parsed = obj.filter(_.keys.toSet == expected).flatMap { o =>
            def get(k: String) = o(k).flatMap(_.asString)
            for {
              work <- get("work"); candidate <- get("candidate"); conditions <- get("conditions"); first <- get("firstRequest")
              if work == scope.work.value && candidate == scope.candidate.value && conditions == scope.conditions.value && first == scope.firstRequest.value
              organization <- get("organization").filter(ExternalId.isValidValue)
              project <- get("project").filter(ExternalId.isValidValue)
              model <- get("model").filter(ExternalId.isValidValue)
              response <- get("responseId").filter(ExternalId.isValidValue)
              capability <- get("capability").filter(_.matches("[0-9a-f]{64}"))
              provider <- get("provider").filter(_ == "openai")
            } yield Previous(scope, organization, project, model, response, capability, provider)
          }
          parsed match {
            case Some(p) => terminal = true; previous = Some(p); Consequence.success(Record.empty)
            case None => invalid
          }
        case _ => invalid
      }
    }
    def followup(metadata: Map[String, String]): Option[ContinuationExchange] = synchronized {
      val result = previous.filter(p => claimed && terminal && !noResult && !followupIssued &&
        metadata.get("ai.execution.provider").contains(p.provider) && metadata.get("ai.execution.model").contains(p.model) &&
        metadata.get("openai.response_id").contains(p.responseId))
      if (result.nonEmpty) followupIssued = true
      result.map(p => new ContinuationExchange(scope, Some(p)))
    }
    def completedWithoutPrevious: Boolean = synchronized { claimed && terminal && noResult }
  }
  def initialContinuation(scope: ContinuationScope): ContinuationExchange = new ContinuationExchange(scope, None)
  final case class GenericWork(scope: Scope, workIdentity: String, schema: Record, caller: Option[Route], reasoning: String,
    maxLatencyMillis: Long, budgetMicrounits: Long, maxOutputCharacters: Int,
    maxInputBytes: Int, requestedModel: Option[String] = None,
    requiredCapabilities: Vector[String] = Vector.empty, requiredTools: Vector[String] = Vector.empty,
    contextAccess: String = "supplied-content", phaseRoutingCapability: Option[String] = None,
    workKind: Option[WorkKind] = None, continuationExchange: Option[ContinuationExchange] = None,
    verifiedFreeOnly: Boolean = false, callerRole: Option[String] = None,
    reviewRouting: Option[WorkflowAiThinkingPolicy.ReviewRouting] = None, strategicAdvisory: Boolean = false) {
    def withReviewRouting(routing: WorkflowAiThinkingPolicy.ReviewRouting, supported: Boolean): GenericWork =
      copy(reasoning = routing.executionClass.wire, reviewRouting = Option.when(supported)(routing))
    /** The same work as a new complete request. textus-ai-core owns the order of the routes. */
    def again(identity: String): GenericWork = copy(scope = scope.copy(identity = identity), continuationExchange = None)
  }

  /** Advisory preflight is only a qualification, never a provider reservation.
    * The selected runner must still enforce the free allowance on dispatch. */
  private[admission] def advisoryPreflight(work: GenericWork, task: GoalPhaseApiReview.BoundedRecordTask,
    binding: GoalPhaseStrategicTaskDesign.AdvisoryBinding,
    free: GoalPhaseStrategicTaskDesign.FreeAllowance, runnerAvailable: Boolean): Either[String, GenericWork] =
    if (work == null || task == null || binding == null || binding.candidate == null || free == null ||
        !runnerAvailable || !free.eligible || !free.includedOnly || !free.verified)
      Left("verified free Astra route unavailable")
    else if (task.kind != "strategic-advisory" || !task.verifiedDaily || task.requestedModel != Some("gpt-6-astra") ||
        work.scope == null || work.scope.kind != WorkKind.StrategicDesign || work.scope.identity != task.attempt ||
        work.scope.candidate != Some(binding.candidate.tree) || !work.scope.evidence.contains(task.inputReference) ||
        work.workIdentity != task.continuation || work.schema != task.schema || !work.strategicAdvisory ||
        !work.phaseRoutingCapability.contains(phaseRoutingCapability) ||
        !work.workKind.contains(WorkKind.StrategicDesign) || work.reasoning != "deep-thinking" || work.reviewRouting.nonEmpty ||
        !work.requestedModel.contains("gpt-6-astra") || !work.verifiedFreeOnly ||
        work.caller.nonEmpty || work.budgetMicrounits != 0 || work.continuationExchange.nonEmpty ||
        work.maxInputBytes <= 0 || work.maxOutputCharacters <= 0 || work.maxLatencyMillis <= 0)
      Left("advisory route or limits invalid")
    else Right(work)

  /** The latency of work that has no time limit of its own. The settings of textus-ai-core then decide. */
  private[admission] val noLatencyLimitMillis: Long = 86400000L

  private[admission] val evaluationCapability = "textus-ai.generic-result-evaluation.v1"
  private val _evaluation_property = "textus-ai.generic-dispatch.result-evaluator"

  /** What the workflow says about one answer, before textus-ai-core ends the request or takes the next route. */
  enum Judgement {
    case Accepted
    case NeedsContext
    case Rejected(reason: String)
  }

  /** Judges only the record of an answer. It has no effect and does not know which route gave the answer. */
  type Judge = Record => Judgement

  /** The producer admits only short reason codes. */
  private[admission] def reasonCode(value: String): String = {
    val code = Option(value).getOrElse("").replaceAll("[^A-Za-z0-9._:-]+", "-").dropWhile(!_.isLetterOrDigit).take(128)
    if (code.isEmpty) "answer-not-admitted" else code
  }

  private[admission] def evaluationProperty(judge: Judge): Property = {
    val carrier = new Function[Record, Json] {
      def apply(record: Record): Json = judge(record) match {
        case Judgement.Accepted => Json.obj("disposition" -> "accepted".asJson)
        case Judgement.NeedsContext => Json.obj("disposition" -> "needs-additional-context".asJson)
        case Judgement.Rejected(reason) => Json.obj("disposition" -> "rejected".asJson, "reason_id" -> reasonCode(reason).asJson)
      }
    }
    Property(_evaluation_property, carrier, None)
  }

  /** One answer that the workflow refused, with its reason code. */
  final case class RefusedAnswer(attempt: String, route: String, reason: String, answer: Json)

  private[admission] def refusedAnswers(value: GenericOutcome): Vector[RefusedAnswer] = refusedAnswers(value.metadata.asJson)

  private[admission] def refusedAnswers(facts: Json): Vector[RefusedAnswer] =
    _route_attempts(facts).flatMap { entry =>
        val evaluation = entry.downField("evaluation")
        for {
          _ <- evaluation.get[String]("disposition").toOption.filter(_ == "rejected")
          attempt <- entry.get[String]("attempt_id").toOption
          route <- entry.get[String]("route").toOption
          reason <- evaluation.get[String]("reason_id").toOption
          answer <- evaluation.downField("answer").focus
        } yield RefusedAnswer(attempt, route, reason, answer)
      }

  /** The reasons of requests that ended before the last one, with every answer that the workflow refused in them. */
  private[admission] def earlierRequests(sends: Vector[(String, Option[Json])]): String = sends.map { (reason, facts) =>
    val refused = facts.toVector.flatMap(refusedAnswers).map(answer => s"${answer.route} answer refused: ${answer.reason}")
    " The request before it ended (" + (reason +: refused).mkString(", ") + ")."
  }.mkString

  /** The tokens that the receipt of one send reports. The daily route reports only
    * the observed total. Parts that disagree with their total are no report. */
  private[admission] def reportedTokens(facts: Json): Option[Long] = {
    val refused = _refused_receipts(facts).map(_reported_tokens)
    // A request without a usable answer has no receipt of its own.
    val own = Option.when(refused.isEmpty || facts.hcursor.get[String]("ai.task.disposition").toOption.exists(answered))(
      _reported_tokens(facts))
    val counted = refused ++ own
    Option.when(counted.forall(_.nonEmpty))(counted.flatten.sum)
  }

  /** The receipts of the answers that the workflow refused. They used tokens too. */
  private def _refused_receipts(facts: Json): Vector[Json] =
    _route_attempts(facts).filter(_.downField("evaluation").get[String]("disposition").toOption.exists(Set("rejected", "failed")))
      .flatMap(_.downField("receipt").focus)

  private def _route_attempts(facts: Json): Vector[io.circe.HCursor] =
    facts.hcursor.get[String]("ai.task.route_attempts").toOption.flatMap(io.circe.parser.parse(_).toOption)
      .flatMap(_.hcursor.get[Vector[Json]]("attempts").toOption).toVector.flatten.map(_.hcursor)

  private def _reported_tokens(facts: Json): Option[Long] = {
    def count(name: String): Option[Long] =
      facts.hcursor.get[String]("ai.usage." + name).toOption.flatMap(_.toLongOption).filter(_ >= 0)
    def stated(name: String): Boolean = facts.hcursor.downField("ai.usage." + name).focus.nonEmpty
    if (!stated("input_tokens") && !stated("output_tokens"))
      count("total_tokens").filter(_ => facts.hcursor.get[String]("ai.usage.total_tokens_source").contains("observed"))
    else for {
      in <- count("input_tokens")
      out <- count("output_tokens")
      total <- scala.util.Try(Math.addExact(in, out)).toOption
      if !stated("total_tokens") || count("total_tokens").contains(total)
    } yield total
  }

  final case class GenericOutcome(disposition: Disposition, apiDisposition: Option[ApiDisposition], reason: Option[OutcomeReason],
    caller: Option[Caller], record: Record, model: Option[ModelId], metadata: Map[String, String])

  /** An identity issued by the workflow or named in a workflow result contract. */
  sealed abstract class WorkflowAiId(value: String) extends SpecialId(value, WorkflowAiId.MAX_UTF8_BYTES)

  object WorkflowAiId {
    val MAX_UTF8_BYTES: Int = 4096
    def isValidValue(value: String): Boolean = IdentifierBase.isBoundedValue(value, MAX_UTF8_BYTES)
  }

  final case class RequestId private[WorkflowAiDispatch] (wire: String) extends WorkflowAiId(wire)
  final case class WorkId private[WorkflowAiDispatch] (wire: String) extends WorkflowAiId(wire)
  final case class OutputContractId private[WorkflowAiDispatch] (wire: String) extends WorkflowAiId(wire)
  final case class InputPayload private[WorkflowAiDispatch] (wire: String)
  object InputPayload {
    def fromWireC(value: String): Consequence[InputPayload] =
      if (Option(value).exists(_.nonEmpty)) Consequence.success(InputPayload(value))
      else Consequence.operationIllegal("ai.task.encoder", "AI input payload is absent")
  }
  final case class ModelId private[WorkflowAiDispatch] (wire: String) extends ExternalId(wire)
  final case class OutcomeReason private[WorkflowAiDispatch] (wire: String)
  final case class ReasoningEffort private[WorkflowAiDispatch] (wire: String)
  final case class CapabilityId private[WorkflowAiDispatch] (wire: String) extends ExternalId(wire)
  final case class ToolId private[WorkflowAiDispatch] (wire: String) extends ExternalId(wire)
  final case class ReasoningClass private[WorkflowAiDispatch] (wire: String)
  final case class Caller private[WorkflowAiDispatch] (model: ModelId, effort: ReasoningEffort)
  final case class CostBudgetMicrounits(value: Long) {
    require(value >= 0)
  }
  final case class OutputCharacterLimit(value: Int) {
    require(value > 0)
  }
  final case class InputByteLimit(value: Int) {
    require(value > 0)
  }
  final case class Limits private[WorkflowAiDispatch] (maxLatency: FiniteDuration, costBudget: CostBudgetMicrounits,
    outputLimit: OutputCharacterLimit, inputLimit: InputByteLimit) {
    require(maxLatency != null && maxLatency.toMillis > 0 && maxLatency.toMillis <= noLatencyLimitMillis)
  }
  enum ContextAccess(val wire: String) {
    case SuppliedContent extends ContextAccess("supplied-content")
    case CallerLocal extends ContextAccess("caller-local")
  }

  enum Disposition(val wire: String) {
    case ApiCompleted extends Disposition("api-completed")
    case CallerExecution extends Disposition("caller-execution")
    case Unavailable extends Disposition("unavailable")
    case ApiDeclined extends Disposition("api-declined")
    case ApiFailed extends Disposition("api-failed")
    case ApiUncertain extends Disposition("api-uncertain")
    /** The answer asks for more input. Its record is the request. */
    case NeedsAdditionalContext extends Disposition("needs-additional-context")
    /** Every eligible route was used, and the workflow refused each answer that it gave. */
    case NoUsableAnswer extends Disposition("no-usable-answer")
    /** The workflow could not judge an answer. */
    case EvaluationFailed extends Disposition("evaluation-failed")
    /** A route could not be prepared because of its configuration. */
    case RoutePreparationFailed extends Disposition("route-preparation-failed")

    /** The record holds an answer of an identified route. */
    def answered: Boolean = this == ApiCompleted || this == NeedsAdditionalContext
  }

  private[admission] def answered(disposition: String): Boolean =
    Disposition.values.exists(value => value.wire == disposition && value.answered)

  enum ApiDisposition(val wire: String) {
    case Declined extends ApiDisposition("api-declined")
    case Failed extends ApiDisposition("api-failed")
    case Uncertain extends ApiDisposition("api-uncertain")
  }

  final case class Work private[WorkflowAiDispatch] (requestId: RequestId, workId: WorkId, outputContractId: OutputContractId,
    schema: WorkflowAiOutputSchema, thinking: Option[ThinkingModel],
    contextAccess: ContextAccess, kind: Option[WorkKind], capabilities: Vector[CapabilityId],
    tools: Vector[ToolId], limits: Limits, phaseRouting: Boolean, legacyModel: Option[ModelId],
    legacyReasoning: ReasoningClass, caller: Option[Caller], continuationExchange: Option[ContinuationExchange],
    verifiedFreeOnly: Boolean, callerRole: Option[String],
    reviewRouting: Option[WorkflowAiThinkingPolicy.ReviewRouting], strategicAdvisory: Boolean)

  private def _valid_wire_text(value: String): Boolean =
    Option(value).exists(v => v.nonEmpty && v == v.trim && !v.exists(_.isControl))

  private[admission] def _retained_work_c(work: GenericWork, thinking: Option[ThinkingModel],
      diagnostic: Boolean = false): Consequence[Work] =
    if (work != null && work.scope != null && WorkflowAiId.isValidValue(work.scope.identity) &&
        WorkflowAiId.isValidValue(work.workIdentity) && WorkflowAiId.isValidValue(work.scope.resultType) &&
        work.schema != null && _valid_wire_text(work.reasoning) &&
        work.caller != null && work.requestedModel != null && work.requiredCapabilities != null && work.requiredTools != null &&
        work.callerRole != null && work.callerRole.forall(role => _legacy_standard.contains(role) &&
          work.contextAccess == ContextAccess.CallerLocal.wire && thinking.nonEmpty && work.caller.isEmpty &&
          work.requestedModel.isEmpty && !diagnostic) &&
        work.phaseRoutingCapability != null && work.workKind != null && work.continuationExchange != null &&
        work.reviewRouting != null && work.reviewRouting.forall(value => value != null && value.valid &&
          work.workKind.contains(WorkKind.IndependentReview) && work.scope.kind.isReview &&
          work.reasoning == value.executionClass.wire && work.phaseRoutingCapability.nonEmpty &&
          work.contextAccess == ContextAccess.SuppliedContent.wire && !diagnostic) &&
        (!work.strategicAdvisory || (work.scope.kind == WorkKind.StrategicDesign &&
          work.workKind.contains(WorkKind.StrategicDesign) && work.phaseRoutingCapability.contains(phaseRoutingCapability) &&
          thinking.nonEmpty && work.verifiedFreeOnly && work.requestedModel.contains("gpt-6-astra") &&
          work.reasoning == "deep-thinking" && work.budgetMicrounits == 0 && work.caller.isEmpty &&
          work.callerRole.isEmpty && work.reviewRouting.isEmpty && work.continuationExchange.isEmpty &&
          work.contextAccess == ContextAccess.SuppliedContent.wire && !diagnostic)) &&
        (!work.verifiedFreeOnly || (work.phaseRoutingCapability.nonEmpty && thinking.nonEmpty && !diagnostic)) &&
        (work.continuationExchange.isEmpty || (work.phaseRoutingCapability.nonEmpty && thinking.nonEmpty)) &&
        work.continuationExchange.forall(_.matches(work.workIdentity, work.scope.identity)) &&
        work.phaseRoutingCapability.forall(value => value == phaseRoutingCapability || value == _legacy_routing_capability) &&
        work.workKind.forall(kind => kind != null && kind.generic) &&
        (work.workKind.isEmpty || work.phaseRoutingCapability.nonEmpty) &&
        (work.requiredCapabilities ++ work.requiredTools).forall(ExternalId.isValidValue) &&
        work.caller.forall(r => r != null && r.provider == "codex" && ExternalId.isValidValue(r.model) && _valid_wire_text(r.effort)) &&
        work.requestedModel.forall(ExternalId.isValidValue) && ContextAccess.values.exists(_.wire == work.contextAccess) &&
        work.maxLatencyMillis > 0 && work.maxLatencyMillis <= noLatencyLimitMillis && work.budgetMicrounits >= 0 &&
        work.maxOutputCharacters > 0 && work.maxInputBytes > 0 && work.maxInputBytes <= reviewMaximumBytes)
      WorkflowAiOutputSchema._read_c(work.schema, diagnostic).map(schema => Work(
        requestId = RequestId(work.scope.identity),
        workId = WorkId(work.workIdentity),
        outputContractId = OutputContractId(work.scope.resultType),
        schema = schema,
        thinking = thinking,
        contextAccess = ContextAccess.values.find(_.wire == work.contextAccess).get,
        kind = work.workKind,
        capabilities = work.requiredCapabilities.map(CapabilityId.apply),
        tools = work.requiredTools.map(ToolId.apply),
        limits = Limits(FiniteDuration(work.maxLatencyMillis, MILLISECONDS), CostBudgetMicrounits(work.budgetMicrounits),
          OutputCharacterLimit(work.maxOutputCharacters), InputByteLimit(work.maxInputBytes)),
        phaseRouting = work.phaseRoutingCapability.nonEmpty,
        legacyModel = work.requestedModel.map(ModelId.apply),
        legacyReasoning = ReasoningClass(work.reasoning),
        caller = work.caller.map(route => Caller(ModelId(route.model), ReasoningEffort(route.effort))),
        continuationExchange = work.continuationExchange, verifiedFreeOnly = work.verifiedFreeOnly, callerRole = work.callerRole,
        reviewRouting = work.reviewRouting, strategicAdvisory = work.strategicAdvisory))
    else Consequence.operationIllegal("ai.task.invalid", "Invalid workflow AI dispatch request")

  private[admission] val preparationNoSendCode = "ai.task.generic.preparation.no-send"
  private val _preparation_code = "ai.task.generic.preparation"
  private val _adapter_code = "ai.dispatch.adapter"

  private[admission] val _conclusion_codes = Set("unclassified", "ai.task.invalid", "ai.task.encoder",
    "ai.task.declined", "ai.task.failed", "ai.task.dispatch", "ai.task.generic.encoder",
    _preparation_code, "ai.output.schema", "ai.input-budget", "ai.cost-budget", _adapter_code, preparationNoSendCode) ++
    GoalPhaseReviewRouteAdmission.refusalCodes

  private val _configuration_properties = Set(
    "textus.ai.bounded-task.openai-daily-local-policy", "textus.ai.bounded-task.openai-groups",
    "textus.ai.bounded-task.openai-allocation", "textus.ai.bounded-task.openai-daily-evidence-source")
  private val _daily_policy_key = "textus.ai.bounded-task.openai-daily-local-policy"
  private val _daily_groups_key = "textus.ai.bounded-task.openai-groups"
  private val _daily_unconfigured = "OpenAI daily allowance is not configured for the current UTC day"

  def dailyConfigurationProperty(core: ActionCall.Core): Option[String] =
    core.component.flatMap(_.subsystem).map { subsystem =>
      if (_declared(subsystem.configuration.configuration.values, _daily_policy_key)) _daily_policy_key else _daily_groups_key
    }

  private def _daily_preparation_failure(value: Conclusion): Boolean =
    value.causes.exists(cause => cause.observation.taxonomy.category == Taxonomy.Category.Configuration &&
      cause.observation.getMessage.contains(_daily_unconfigured))

  final case class PreparationCause(category: String, symptom: String, code: String)
  object PreparationCause {
    given Codec.AsObject[PreparationCause] = io.circe.generic.semiauto.deriveCodec
  }
  final case class ConfigurationPreflight(stage: String, dispatchEffect: String,
    property: Option[String], causes: Vector[PreparationCause]) {
    private def _effect_valid: Boolean = {
      val codes = causes.map(_.code)
      val attestations = codes.count(_ == preparationNoSendCode)
      dispatchEffect match {
        case "not-dispatched" => preparationCodesNotDispatched(codes)
        case "unconfirmed" => attestations == 0 && codes.takeRight(2) == Vector(_preparation_code, _adapter_code)
        case _ => false
      }
    }

    def valid: Boolean =
      Set("provider-preparation", "daily-provider-preparation")(stage) && _effect_valid && property.forall(_configuration_properties) &&
        causes.exists(_.category == Taxonomy.Category.Configuration.name) &&
        causes.forall(cause => Taxonomy.Category.values.exists(_.name == cause.category) &&
          Taxonomy.Symptom.values.exists(_.name == cause.symptom) && _conclusion_codes(cause.code))

    /** Export the same ordered taxonomy and approved operation codes. The
      * original provider text and arbitrary descriptor facets stay private. */
    def conclusion(message: String): Conclusion = {
      val sanitized = causes.map { cause =>
        val category = Taxonomy.Category.values.find(_.name == cause.category).get
        val symptom = Taxonomy.Symptom.values.find(_.name == cause.symptom).get
        val operation = Descriptor.Facet.Operation(cause.code)
        org.goldenport.consequence.Failures.fail(Taxonomy(category, symptom), Seq(operation)).conclusion
      }
      (sanitized :+ Consequence.configurationInvalid(message).conclusion).reduce(_ ++ _)
    }
  }
  object ConfigurationPreflight {
    given Codec.AsObject[ConfigurationPreflight] = io.circe.generic.semiauto.deriveCodec
  }

  /** A route-local preparation failure is insufficient. The producer must
    * attest that the entire synchronous request ended before any dispatch. */
  def configurationPreflight(value: Conclusion, dailyProperty: Option[String] = None): Option[ConfigurationPreflight] = {
    _configuration_preflight(value.causes.toVector, dailyProperty)
  }

  private[admission] def preparationNotDispatched(value: Conclusion): Boolean =
    preparationCodesNotDispatched(value.causes.toVector.map(_cause_code))

  private[admission] def preparationCodesNotDispatched(codes: Vector[String]): Boolean = {
    val preparation = Vector(_preparation_code, preparationNoSendCode)
    codes.count(_ == preparationNoSendCode) == 1 &&
      (codes.endsWith(preparation :+ _adapter_code) ||
        codes.endsWith(preparation ++ Vector("ai.task.dispatch", _adapter_code)))
  }

  private[admission] def diagnosticConfigurationPreflight(value: Conclusion): Option[ConfigurationPreflight] = {
    val causes = value.causes.toVector
    val tail = causes.takeRight(3).map(_cause_code)
    val normalized = if (tail == Vector(preparationNoSendCode, "ai.task.dispatch", _adapter_code))
      causes.patch(causes.size - 2, Vector.empty, 1) else causes
    _configuration_preflight(normalized, None)
  }

  private def _configuration_preflight(causes: Vector[Conclusion], dailyproperty: Option[String]): Option[ConfigurationPreflight] = {
    val configurations = causes.filter(_.observation.taxonomy.category == Taxonomy.Category.Configuration)
    val properties = configurations.flatMap(_.observation.getMessage).flatMap { message =>
      message.split("[^a-zA-Z0-9_.-]+").filter(_configuration_properties)
    }.distinct
    val ordered = causes.map { cause =>
      val taxonomy = cause.observation.taxonomy
      PreparationCause(taxonomy.category.name, taxonomy.symptom.name, _cause_code(cause))
    }
    val effect = if (ordered.exists(_.code == preparationNoSendCode)) "not-dispatched" else "unconfirmed"
    val daily = causes.exists(_daily_preparation_failure)
    val projected = ConfigurationPreflight(if (daily) "daily-provider-preparation" else "provider-preparation", effect, properties match {
      case Vector(single) => Some(single)
      case _ => dailyproperty.filter(_ => daily).filter(_configuration_properties)
    }, ordered)
    Option.when(projected.valid)(projected)
  }

  private def _cause_code(cause: Conclusion): String =
    cause.observation.cause.descriptor.facets.collectFirst {
      case Descriptor.Facet.Operation(name) if _conclusion_codes(name) => name
    }.getOrElse("unclassified")

  /** Preserve ordered causal codes without copying provider messages or prompts. A failure whose code is not known
    * also keeps what `unknownCause` reads. A confirmed refusal before any dispatch keeps its exact form. */
  def conclusionEvidence(value: Conclusion): Json = {
    val causes = value.causes.toVector
    val codes = causes.map(_cause_code)
    val evidence = Json.obj("conclusionCauses" -> Json.fromValues(codes.map(code => Json.obj("code" -> Json.fromString(code)))))
    val unknown = codes.indexOf(_unclassified)
    if (unknown < 0 || preparationCodesNotDispatched(codes)) evidence
    else _unknown_facts(causes(unknown)).foldLeft(evidence) { case (json, (key, fact)) =>
      json.mapObject(_.add(key, Json.fromString(fact)))
    }
  }

  /** What is kept of the first cause without a known code. `stage` is the first known operation that reported it, or
    * `unclassified`. `code` comes from its taxonomy and is equal for equal kinds of failure. `reference` is equal for the
    * same message, which itself stays private, so that repeated failures can be matched. */
  final case class UnknownCause(stage: String, code: String, reference: String)

  /** Reads the unknown cause of kept evidence. Evidence that is older, changed or has only known codes has none. */
  def unknownCause(evidence: Json): Option[UnknownCause] = {
    val cursor = evidence.hcursor
    val codes = cursor.get[Vector[Json]]("conclusionCauses").toOption.toVector.flatten.flatMap(_.hcursor.get[String]("code").toOption)
    for {
      unknown <- Option(codes.indexOf(_unclassified)).filter(_ >= 0)
      stage = codes.drop(unknown + 1).find(_ != _unclassified).getOrElse(_unclassified)
      if _conclusion_codes(stage)
      category <- cursor.get[String](_category_fact).toOption.filter(_unknown_code.matches)
      symptom <- cursor.get[String](_symptom_fact).toOption.filter(_unknown_code.matches)
      detail <- cursor.get[String](_kind_fact).toOption
      (kind, reference) <- detail match {
        case _unknown_detail(kind, reference) => Some(kind -> reference)
        case _ => None
      }
    } yield UnknownCause(stage, Vector(category, symptom, kind).mkString("."), reference)
  }

  // The retained receipts of a review admit these facts and no others, so the kind and the reference share one fact.
  private def _unknown_facts(cause: Conclusion): Vector[(String, String)] = {
    val observation = cause.observation
    def _name_(value: String): String = value.replaceAll("[^A-Za-z0-9_-]", "-").take(64)
    val category = _name_(observation.taxonomy.category.name)
    val symptom = _name_(observation.taxonomy.symptom.name)
    val kind = observation.cause.kind.fold("unspecified")(value => _name_(value.name))
    val text = Vector(category, symptom, kind, observation.getMessage.getOrElse("")).mkString("\n")
    val digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)))
    Vector(_category_fact -> category, _symptom_fact -> symptom, _kind_fact -> (kind + " diagnostic:" + digest.take(16)))
  }
  private val _category_fact = "taxonomyCategory"
  private val _symptom_fact = "taxonomySymptom"
  private val _kind_fact = "causeKind"
  private val _unknown_code = "[A-Za-z0-9_-]{1,64}".r
  private val _unknown_detail = "([A-Za-z0-9_-]{1,64}) (diagnostic:[0-9a-f]{16})".r
  private val _unclassified = "unclassified"

  /** Executes an already selected record request without modifying its wire
    * shape or adding selection and admission to legacy compatibility calls. */
  def executeRecordC(runner: AiRunner, request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
    runner.generateRecord(request)

  /** One request through the producer's generic admission. The supplier is
    * deliberately lazy: only the selected producer may materialize content.
    * A failure or uncertain outcome is never retried by this entry point. */
  def dispatchRetainedC(runner: AiRunner, work: GenericWork, encode: () => Consequence[String],
      core: org.goldenport.cncf.action.ActionCall.Core, judge: Option[Judge] = None)
      (using ExecutionContext): Consequence[GenericOutcome] =
    Consequence.run {
      // A service without the capability gives its answer as before, and the workflow judges it afterwards.
      val evaluator = judge.filter(_ => _selected_socket(core, runner).exists(supportsEvaluation(_, runner)))
      WorkflowAiThinkingPolicy._select_c(core, work).flatMap(thinking => _retained_work_c(work, thinking))
        .flatMap(request => _dispatch_with_context_c(runner, request, () => encode().flatMap(InputPayload.fromWireC), None, evaluator))
    }

  def dispatchRetainedC(runner: AiRunner, work: GenericWork, encode: () => Consequence[String])
      (using ExecutionContext): Consequence[GenericOutcome] =
    _retained_work_c(work, None).flatMap(request => dispatchC(runner, request, () => encode().flatMap(InputPayload.fromWireC)))

  def dispatchC(runner: AiRunner, request: Work, encode: () => Consequence[InputPayload])
      (using ExecutionContext): Consequence[GenericOutcome] =
    _dispatch_with_context_c(runner, request, encode, None, None)

  private[admission] def diagnosticRecordC(runner: AiRunner, request: Work, input: InputPayload,
      target: AiRecordDiagnosticService.Target)(using ExecutionContext): Consequence[GenericOutcome] =
    if (!request.phaseRouting || request.thinking.isEmpty || request.caller.nonEmpty ||
        request.contextAccess != ContextAccess.SuppliedContent || request.continuationExchange.nonEmpty)
      Consequence.operationIllegal("ai.task.invalid", "Invalid structured diagnostic dispatch")
    else _dispatch_with_context_c(runner, request, () => Consequence.success(input), Some(target), None)

  private def _dispatch_with_context_c(runner: AiRunner, intent: Work, encode: () => Consequence[InputPayload],
      target: Option[AiRecordDiagnosticService.Target], judge: Option[Judge])
      (using ExecutionContext): Consequence[GenericOutcome] = Consequence.run {
    _dispatch_wire_c(runner, intent, encode, target,
      judge.filter(_ => intent.phaseRouting && intent.contextAccess == ContextAccess.SuppliedContent))
  }.leftMap(original => original ++ Consequence.operationIllegal[Unit]("ai.dispatch.adapter",
    "Generic workflow dispatch failed").conclusion)

  private[admission] def advisoryWireFields(intent: Work): Vector[(String, Json)] =
    if (!intent.strategicAdvisory) Vector.empty else Vector(
      "workPurpose" -> "step-strategy".asJson, "executionClass" -> "deep-thinking".asJson,
      "independenceRequired" -> Json.False,
      "requestedModel" -> intent.legacyModel.get.wire.asJson)

  private def _dispatch_wire_c(runner: AiRunner, intent: Work, encode: () => Consequence[InputPayload],
      target: Option[AiRecordDiagnosticService.Target], judge: Option[Judge])
      (using ExecutionContext): Consequence[GenericOutcome] = {
    val thinking = intent.thinking
    def _invalid_ = Consequence.operationIllegal("ai.task.invalid", "Invalid generic workflow dispatch or response")
    def _valid_(s: String) = _valid_wire_text(s)
    if (runner == null || encode == null) return _invalid_
    val fields = Vector(
      "id" -> intent.requestId.value.asJson, "workIdentity" -> intent.workId.value.asJson,
      "resultIdentity" -> intent.outputContractId.value.asJson, "contextAccess" -> intent.contextAccess.wire.asJson,
      "reasoning" -> intent.legacyReasoning.wire.asJson,
      "requiredCapabilities" -> intent.capabilities.map(_.value).asJson,
      "requiredTools" -> intent.tools.map(_.value).asJson, "maxLatencyMillis" -> intent.limits.maxLatency.toMillis.asJson,
      "budgetMicrounits" -> intent.limits.costBudget.value.asJson, "maxOutputCharacters" -> intent.limits.outputLimit.value.asJson,
      "maxInputBytes" -> intent.limits.inputLimit.value.asJson,
      "callerEligible" -> (intent.caller.nonEmpty || intent.callerRole.nonEmpty).asJson) ++
      intent.callerRole.map(role => "callerRole" -> role.asJson) ++
      intent.kind.toVector.map(value => "workKind" -> value.wire.asJson) ++
      intent.reviewRouting.toVector.flatMap(value => Vector(
        "workPurpose" -> value.purpose.wire.asJson, "executionClass" -> value.executionClass.wire.asJson,
        "independenceRequired" -> Json.True)) ++
      advisoryWireFields(intent) ++
      target.map(value => "diagnosticTarget" -> value.wire.asJson) ++
      Option.when(intent.verifiedFreeOnly)("routingPolicy" -> "verified-free-v1".asJson) ++
      intent.continuationExchange.toVector.map(_ => "continuationExchange" -> Json.True) ++
      (thinking match {
        case Some(value) => Vector("thinkingModel" -> value.wire.asJson) ++
          intent.legacyModel.toVector.filter(_ => intent.reviewRouting.nonEmpty).map(model => "requestedModel" -> model.wire.asJson)
        case None => intent.legacyModel.toVector.map(value => "requestedModel" -> value.wire.asJson) ++
          intent.caller.toVector.flatMap(value => Vector("callerModel" -> value.model.wire.asJson, "callerEffort" -> value.effort.wire.asJson))
      })
    val supplier = new Supplier[Consequence[String]] { def get(): Consequence[String] =
      if (intent.contextAccess == ContextAccess.CallerLocal)
        Consequence.operationIllegal("ai.task.encoder", "Caller-local work has no API input payload")
      else Consequence.run(encode()).map(_.wire)
    }
    val contract = "textus-ai.generic-dispatch.v1"
    val request = AiRecordRequest("", intent.schema._wire_record, requirement = AiRunnerRequirement(purpose = Some("software-analysis")),
      metadata = Map("ai.task.contract" -> contract, "ai.task.generic" -> Json.obj(fields*).noSpaces),
      properties = Vector(Property("textus-ai.generic-dispatch.encoder", supplier, None)) ++
        intent.continuationExchange.toVector.map(value => Property("textus-ai.generic-dispatch.continuation-exchange", value, None)) ++
        judge.toVector.map(evaluationProperty))
    executeRecordC(runner, request).flatMap { response =>
      val metadata = response.metadata
      val disposition = metadata.get("ai.task.disposition")
      val answered = disposition.exists(WorkflowAiDispatch.answered)
      val api = metadata.get("ai.task.api_disposition")
      val reason = metadata.get("ai.task.reason")
      val hasCallerFields = metadata.contains("ai.task.caller_model") || metadata.contains("ai.task.caller_effort")
      val caller = for {
        model <- metadata.get("ai.task.caller_model")
        effort <- metadata.get("ai.task.caller_effort")
        if ExternalId.isValidValue(model) && _valid_(effort)
        if intent.callerRole.nonEmpty || intent.caller.exists(offered =>
          thinking.nonEmpty || (offered.model.wire == model && offered.effort.wire == effort))
      } yield Caller(ModelId(model), ReasoningEffort(effort))
      val bound = metadata.get("ai.task.contract").contains(contract) &&
        metadata.get("ai.task.id").contains(intent.requestId.value) &&
        metadata.get("ai.task.thinking_model") == thinking.map(_.wire) &&
        metadata.get("ai.task.caller_role") == intent.callerRole &&
        (!intent.verifiedFreeOnly || metadata.get("ai.task.routing_policy").contains("verified-free-v1")) &&
        target.forall(value => metadata.get("ai.task.diagnostic_target").contains(value.wire)) &&
        (!answered || intent.reviewRouting.forall(value =>
          metadata.get("ai.task.work_kind").contains(WorkKind.IndependentReview.wire) &&
          metadata.get("ai.task.work_purpose").contains(value.purpose.wire) &&
          metadata.get("ai.task.execution_class").contains(value.executionClass.wire) &&
          metadata.get("ai.task.independence_required").contains("true")))
      val structured = (api, metadata.get("ai.task.api_result")) match {
        case (None, None) => true
        case (Some(_), Some(raw)) =>
        io.circe.parser.parse(raw).toOption.exists { json =>
          val cursor = json.hcursor
          cursor.get[String]("schema_version").contains("textus-ai.api-observation.v1") &&
            cursor.get[String]("request_id").contains(intent.requestId.value) &&
            cursor.get[String]("work_identity").contains(intent.workId.value) &&
            cursor.get[String]("result_identity").contains(intent.outputContractId.value) &&
            cursor.get[String]("disposition").toOption.exists(value => api.forall(_ == value)) &&
            cursor.get[String]("reason").toOption == reason
        }
        case _ => false
      }
      val attemptsBound = metadata.get("ai.task.route_attempts").forall { raw =>
        intent.phaseRouting && io.circe.parser.parse(raw).toOption.exists { json =>
          val cursor = json.hcursor
          cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
            cursor.get[String]("request_id").contains(intent.requestId.value) &&
            cursor.get[String]("work_identity").contains(intent.workId.value) &&
            cursor.get[Vector[Json]]("attempts").toOption.exists { attempts =>
              val entries = attempts.map(_.hcursor)
              val ids = entries.flatMap(_.get[String]("attempt_id").toOption)
              val wellformed = ids.size == entries.size && ids.forall(ExternalId.isValidValue) && ids.distinct.size == ids.size &&
                entries.forall { entry =>
                  entry.get[String]("route").toOption.exists(route => _provider_routes(route) &&
                    (!intent.verifiedFreeOnly || route != "openai-prepaid-credit") && target.forall(_.allows(route))) &&
                    (!entry.get[String]("disposition").contains("completed") || target.forall(_.dailyPool.forall(pool =>
                      entry.downField("receipt").get[String]("ai.usage.model_group").contains(pool)))) &&
                    entry.get[String]("disposition").toOption.exists(Set("completed", "declined", "failed", "uncertain"))
                }
              val activeField = cursor.get[Option[String]]("active_attempt_id")
              val active = activeField.toOption.flatten
              wellformed && activeField.isRight && (if (answered) active.exists { id =>
                entries.count(entry => entry.get[String]("attempt_id").contains(id) &&
                  entry.get[String]("disposition").contains("completed")) == 1
              } else active.isEmpty)
            }
        }
      }
      val known = disposition.exists {
        case "caller-execution" => caller.nonEmpty && reason.exists(_valid_) &&
          api.forall(Set("api-declined", "api-failed", "api-uncertain"))
        case "api-completed" | "needs-additional-context" => (disposition.contains("api-completed") || judge.nonEmpty) && api.isEmpty && !hasCallerFields && response.model.exists(ExternalId.isValidValue) &&
          (thinking.nonEmpty || intent.legacyModel.forall(model => response.model.contains(model.wire))) &&
          (if (intent.phaseRouting) phaseReceiptValid(metadata, intent.requestId.value, intent.workId.value, response.model)
           else metadata.get("ai.execution.provider").contains("openai") &&
             metadata.get("ai.usage.reservation_basis").contains("verified-daily-reservation"))
        case "unavailable" | "api-declined" | "api-failed" | "api-uncertain" =>
          api.isEmpty && !hasCallerFields && reason.exists(_valid_)
        case "evaluation-failed" | "route-preparation-failed" =>
          judge.nonEmpty && api.isEmpty && !hasCallerFields && reason.exists(_valid_)
        case "no-usable-answer" => judge.nonEmpty && api.isEmpty && !hasCallerFields && reason.isEmpty &&
          refusedAnswers(metadata.asJson).nonEmpty
        case _ => false
      }
      val typedDisposition = disposition.flatMap(name => Disposition.values.find(_.wire == name))
      val typedApi = api.flatMap(name => ApiDisposition.values.find(_.wire == name))
      if (!bound || !known || !structured || !attemptsBound || !response.model.forall(ExternalId.isValidValue) ||
          typedDisposition.isEmpty || typedApi.size != api.size ||
          (intent.phaseRouting && answered &&
            !metadata.contains("ai.task.route_attempts"))) _invalid_
      else Consequence.success(GenericOutcome(typedDisposition.get, typedApi, reason.map(OutcomeReason.apply),
        caller, response.record, response.model.map(ModelId.apply), metadata))
    }
  }
  private val _timeout_reasons = Set("provider-http-timeout", "provider-timeout-before-dispatch",
    "provider-timeout-after-dispatch")
  private val _provider_routes = Set("local-ollama", "openai-daily", "openai-complimentary-monthly", "openai-prepaid-credit")

  private[admission] def unresolvedApi(value: GenericOutcome): Boolean =
    value.disposition == Disposition.ApiUncertain || value.apiDisposition.contains(ApiDisposition.Uncertain) ||
      value.metadata.get("ai.task.route_attempts").flatMap(raw => io.circe.parser.parse(raw).toOption)
        .flatMap(_.hcursor.get[Vector[Json]]("attempts").toOption)
        .exists(_.exists(_.hcursor.get[String]("disposition").contains("uncertain")))

  private[admission] def prepaidNoSend(value: GenericOutcome, request: String, work: String): Boolean =
    value.disposition == Disposition.Unavailable && value.apiDisposition.isEmpty &&
      value.metadata.get("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      value.metadata.get("ai.task.id").contains(request) &&
      value.metadata.get("ai.task.routing_policy").contains("default-v1") &&
      (value.metadata.get("ai.task.route_attempts") match {
        case None => value.reason.exists(_.wire == "No eligible route")
        case Some(raw) => io.circe.parser.parse(raw).toOption.exists { json =>
          val cursor = json.hcursor
          cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
            cursor.get[String]("request_id").contains(request) &&
            cursor.get[String]("work_identity").contains(work) &&
            cursor.get[Option[String]]("active_attempt_id").contains(None) &&
            cursor.get[Vector[Json]]("attempts").toOption.exists { attempts =>
              val entries = attempts.map(_.hcursor)
              val ids = entries.flatMap(_.get[String]("attempt_id").toOption)
              entries.nonEmpty && ids.size == entries.size && ids.forall(ExternalId.isValidValue) &&
                ids.distinct.size == ids.size && entries.forall { entry =>
                  entry.get[String]("route").toOption.exists(_provider_routes) &&
                    entry.get[String]("disposition").contains("declined")
                }
            }
        }
      })

  /** Classify only producer-attributed terminal records; unknown effects remain unknown. */
  private[admission] def advisoryTerminalDisposition(disposition: Disposition, facts: Map[String, String],
      request: String, work: String): String = {
    val bound = Option(facts).flatMap(_.get("ai.task.route_attempts")).flatMap(io.circe.parser.parse(_).toOption)
      .filter { value =>
        val c = value.hcursor
        c.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
          c.get[String]("request_id").contains(request) && c.get[String]("work_identity").contains(work) &&
          c.get[Option[String]]("active_attempt_id").contains(None)
      }.flatMap(_.hcursor.get[Vector[Json]]("attempts").toOption).filter { entries =>
        val ids = entries.flatMap(_.hcursor.get[String]("attempt_id").toOption)
        entries.nonEmpty && ids.size == entries.size && ids.distinct.size == ids.size &&
          ids.forall(ExternalId.isValidValue) && entries.forall { entry =>
            val c = entry.hcursor
            c.get[String]("route").toOption.exists(_provider_routes) &&
              c.get[String]("disposition").contains("declined") &&
              c.get[String]("reason").toOption.exists(_.nonEmpty)
          }
      }
    def noSend(entry: Json): Boolean = entry.hcursor.downField("receipt").focus.isEmpty &&
      entry.hcursor.downField("dispatch_selection").focus.isEmpty
    def settled(entry: Json): Boolean = {
      val c = entry.hcursor
      val receipt = c.downField("receipt")
      val keys = Vector("ai.execution.provider", "ai.execution.model", "ai.usage.reservation_basis",
        "ai.usage.settlement_status", "ai.usage.total_tokens", "ai.usage.total_tokens_source", "ai.usage.cost_microunits")
      c.get[String]("route").contains("openai-daily") &&
        keys.forall(k => receipt.get[Option[String]](k).toOption.flatten == facts.get(k)) &&
        facts.get("ai.execution.provider").contains("openai") &&
        facts.get("ai.usage.reservation_basis").contains("verified-daily-reservation") &&
        facts.get("ai.usage.settlement_status").contains("settled") &&
        facts.get("ai.usage.total_tokens_source").contains("observed") &&
        facts.get("ai.usage.total_tokens").flatMap(_.toLongOption).exists(_ >= 0) &&
        facts.get("ai.usage.cost_microunits").forall(_.toLongOption.contains(0L))
    }
    val noEffects = bound.exists(_.forall(noSend))
    val settledDecline = bound.exists(entries => entries.count(settled) == 1 &&
      entries.forall(e => noSend(e) || settled(e)))
    disposition match {
      case Disposition.Unavailable if noEffects => "unavailable"
      case Disposition.ApiDeclined if noEffects || settledDecline => "declined"
      case _ => "unknown"
    }
  }

  def providerTimeout(facts: Json, request: String, work: String, terminalOnly: Boolean = false): Option[String] =
    facts.hcursor.get[String]("ai.task.route_attempts").toOption.flatMap(io.circe.parser.parse(_).toOption)
      .map(_.hcursor).filter(cursor =>
        cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
        cursor.get[String]("request_id").contains(request) &&
        cursor.get[String]("work_identity").contains(work))
      .flatMap(_.get[Vector[Json]]("attempts").toOption).flatMap { attempts =>
        val observed = attempts.map(_.hcursor)
        val unresolved = observed.exists(entry => entry.get[String]("disposition").contains("uncertain") &&
          (terminalOnly || !entry.get[String]("reason").toOption.exists(_timeout_reasons)))
        if (unresolved) None
        else observed.reverseIterator.flatMap { entry => for {
          reason <- entry.get[String]("reason").toOption.filter(_timeout_reasons)
          route <- entry.get[String]("route").toOption.filter(_provider_routes)
          disposition <- entry.get[String]("disposition").toOption
          if disposition == "declined" ||
            disposition == (if (reason == "provider-timeout-before-dispatch") "failed" else "uncertain")
        } yield s"$route: $reason" }.nextOption()
      }

  /** A completed result is admitted only for the active, identity-bound route
    * and the producer receipt must agree with the returned execution facts. */
  def phaseReceiptValid(metadata: Map[String, String], request: String, work: String, model: Option[String],
    allowClaude: Boolean = false, allowPrepaid: Boolean = false): Boolean =
    metadata.get("ai.task.route_attempts").flatMap(raw => io.circe.parser.parse(raw).toOption).exists { json =>
      val cursor = json.hcursor
      val active = cursor.get[String]("active_attempt_id").toOption
      val entries = cursor.get[Vector[Json]]("attempts").toOption.getOrElse(Vector.empty)
      val matching = entries.filter(entry => entry.hcursor.get[String]("attempt_id").toOption == active)
      val ids = entries.flatMap(_.hcursor.get[String]("attempt_id").toOption)
      val entriesValid = ids.size == entries.size && ids.forall(id => id.nonEmpty && id == id.trim && !id.exists(_.isControl)) &&
        ids.distinct.size == ids.size && entries.forall { entry =>
          val item = entry.hcursor
          item.get[String]("route").toOption.exists(route => _provider_routes(route) || (allowClaude && route == "claude-cli")) &&
            item.get[String]("disposition").toOption.exists(Set("completed", "declined", "failed", "uncertain"))
        }
      entriesValid && cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
        cursor.get[String]("request_id").contains(request) && cursor.get[String]("work_identity").contains(work) &&
        active.nonEmpty && matching.size == 1 && matching.headOption.exists { entry =>
          val item = entry.hcursor
          val receipt = item.downField("receipt")
          def same(key: String): Boolean = receipt.get[Option[String]](key).toOption.flatten == metadata.get(key)
          val route = item.get[String]("route").toOption
          val provider = metadata.get("ai.execution.provider")
          val basis = metadata.get("ai.usage.reservation_basis")
          item.get[String]("disposition").contains("completed") &&
            metadata.get("ai.execution.model") == model && model.exists(_.nonEmpty) &&
            Vector("ai.execution.provider", "ai.execution.model", "ai.usage.reservation_basis").forall(same) &&
            ((route.contains("local-ollama") && provider.contains("ollama") && basis.isEmpty) ||
              (route.contains("openai-daily") && provider.contains("openai") && basis.contains("verified-daily-reservation")) ||
              (route.contains("openai-complimentary-monthly") && provider.contains("openai") &&
                basis.contains("verified-promotional-credit-reservation")) ||
              ((!allowClaude || allowPrepaid) && route.contains("openai-prepaid-credit") && provider.contains("openai") &&
                basis.contains("provider-prepaid-balance")) ||
              (allowClaude && route.contains("claude-cli") && provider.contains("claude-code") && basis.isEmpty))
        }
    }
  enum DecisionSource(val wire: String) {
    case TextusAi extends DecisionSource("textus-ai")
  }
  object DecisionSource {
    given Codec[DecisionSource] = Codec.from(
      io.circe.Decoder.decodeString.emap(text => values.find(_.wire == text).toRight("Unknown AI decision source")),
      io.circe.Encoder.encodeString.contramap(_.wire))
  }
  final case class FamilySelection(capability: String, family: String, source: String, revision: String,
    availability: String, selectionKind: Option[String] = None)
  object FamilySelection {
    given Codec.AsObject[FamilySelection] = Codec.AsObject.from(
      io.circe.Decoder.instance { cursor =>
        val fields = cursor.value.asObject
        if (fields.exists(obj => obj("selectionKind").nonEmpty && obj("selection_kind").nonEmpty))
          Left(io.circe.DecodingFailure("Duplicate family selection aliases", cursor.history))
        else {
          val normalized = cursor.value.mapObject(obj => obj("selection_kind").fold(obj)(value =>
            obj.remove("selection_kind").add("selectionKind", value)))
          io.circe.generic.semiauto.deriveDecoder[FamilySelection].decodeJson(normalized)
        }
      },
      io.circe.generic.semiauto.deriveEncoder[FamilySelection].mapJsonObject(fields =>
        if (fields("selectionKind").contains(Json.Null)) fields.remove("selectionKind") else fields))
  }
  private def v2Family(value: AssignmentResolution): FamilySelection =
    FamilySelection(assignmentResolutionCapability, value.family, value.source, value.revision,
      value.availability, Some(value.selectionKind))

  private[admission] def resolveExplicitFamilyC(core: ActionCall.Core, fallback: Decision,
      family: String, effort: String): Consequence[Decision] =
    assignmentRunner(core).fold[Consequence[Decision]](
      Consequence.configurationInvalid("Textus AI assignment resolver is unavailable")) { runner =>
      resolveAssignmentC(runner, "explicit", family, effort)(using core.executionContext).map { selected =>
        fallback.copy(model = selected.model, effort = selected.effort, reason = _resolved_role_reason,
          source = Some(DecisionSource.TextusAi), codexLaunch = None, familySelection = Some(v2Family(selected)), roleResolution = Some("resolved-role"))
      }
    }

  private def validFamily(value: FamilySelection, decision: Decision): Boolean =
    if (value.capability == assignmentResolutionCapability) {
      val metadata = Map("ai.task.contract" -> value.capability,
        "ai.task.selection_kind" -> value.selectionKind.getOrElse(""), "ai.task.caller_family" -> value.family,
        "ai.task.caller_family_source" -> value.source, "ai.task.caller_family_revision" -> value.revision,
        "ai.task.caller_model" -> decision.model, "ai.task.caller_effort" -> decision.effort,
        "ai.task.caller_model_availability" -> value.availability)
      val selection = if (value.selectionKind.contains("explicit")) value.family else decision.role
      assignmentResolution(metadata, value.selectionKind.getOrElse(""), selection, decision.effort).nonEmpty
    } else value.selectionKind.isEmpty && familySelection(Map(
      "ai.task.caller_family_capability" -> value.capability, "ai.task.caller_family" -> value.family,
      "ai.task.caller_family_source" -> value.source, "ai.task.caller_family_revision" -> value.revision,
      "ai.task.caller_model_availability" -> value.availability), decision.role).contains(value)

  private[admission] def familySelection(metadata: Map[String, String], role: String): Option[FamilySelection] = for {
    capability <- metadata.get("ai.task.caller_family_capability") if capability == "textus-ai.codex-model-family-resolution.v1"
    family <- metadata.get("ai.task.caller_family")
    if Map("mechanical" -> "luna", "small" -> "terra", "ordinary" -> "terra",
      "sol-medium" -> "sol", "difficult" -> "sol", "hardest" -> "sol").get(role).contains(family)
    source <- metadata.get("ai.task.caller_family_source") if Set("home-conf", "home-json", "packaged")(source)
    revision <- metadata.get("ai.task.caller_family_revision") if _valid_execution_label(revision)
    availability <- metadata.get("ai.task.caller_model_availability") if Set("available", "unknown")(availability)
  } yield FamilySelection(capability, family, source, revision, availability)

  final case class Decision(transport: String, role: String, model: String, effort: String, reason: String,
    executionClass: Option[String] = None, source: Option[DecisionSource] = None,
    codexLaunch: Option[WorkflowCodexLaunch.Selection] = None, familySelection: Option[FamilySelection] = None,
    roleResolution: Option[String] = None) {
    def requestedModel: Option[String] =
      if (roleResolved(this)) Option(model) else codexLaunch.fold(Option(model))(_.model.value)
    def requestedEffort: Option[String] =
      if (roleResolved(this)) Option(effort) else codexLaunch.fold(Option(effort))(_.effort.value)
    def codexRoute: Option[Route] = for {
      model <- requestedModel if transport == "codex"
      effort <- requestedEffort
    } yield Route("codex", model, effort)
  }
  object Decision {
    given Codec.AsObject[Decision] = Codec.AsObject.from(
      io.circe.Decoder.instance { cursor =>
        val aliases = Vector("executionClass" -> "execution_class", "codexLaunch" -> "codex_launch",
          "familySelection" -> "family_selection", "roleResolution" -> "role_resolution")
        val fields = cursor.value.asObject
        if (fields.exists(obj => aliases.exists { case (camel, snake) =>
          obj(camel).nonEmpty && obj(snake).nonEmpty && obj(camel) != obj(snake)
        })) Left(io.circe.DecodingFailure("Contradictory decision aliases", cursor.history))
        else if (fields.exists(obj => Vector("roleResolution", "role_resolution").exists(key => obj(key).contains(Json.Null))))
          Left(io.circe.DecodingFailure("Null role resolution", cursor.history))
        else {
          val normalized = aliases.foldLeft(cursor.value) { case (json, (camel, snake)) =>
            json.mapObject(obj => obj(snake).fold(obj)(value => obj.remove(snake).add(camel, value)))
          }
          io.circe.generic.semiauto.deriveDecoder[Decision].decodeJson(normalized)
        }
      },
      io.circe.generic.semiauto.deriveEncoder[Decision].mapJsonObject(fields =>
        Vector("source", "codexLaunch", "familySelection", "roleResolution").foldLeft(fields) { (current, key) =>
          if (current(key).contains(Json.Null)) current.remove(key) else current
        }))
  }
  private val _resolved_caller_reason = "Textus AI selected the caller from the abstract thinking model"
  private val _resolved_role_reason = "Textus AI resolved the issued Codex role"

  private[admission] def roleResolved(decision: Decision): Boolean =
    decision != null && decision.source.contains(DecisionSource.TextusAi) &&
      (decision.roleResolution.contains("resolved-role") ||
        (decision.roleResolution.isEmpty && decision.reason == _resolved_role_reason))

  /** Use the registered resolver only for a fresh assignment. Legacy assembly
    * owners without this socket and retained decisions keep their existing path. */
  private[admission] def resolveFreshCallerC(core: ActionCall.Core, scope: Scope, fallback: Decision):
      Consequence[Decision] = if (fallback.codexLaunch.exists(selection =>
        selection.model.value.nonEmpty)) Consequence.success(fallback)
    else assignmentRunnerC(core).flatMap {
    case Some(runner) => resolveAssignmentC(runner, "role", fallback.role, fallback.codexLaunch.flatMap(_.effort.value).getOrElse(fallback.effort))(using core.executionContext)
      .map(selected => fallback.copy(model = selected.model, effort = selected.effort,
        reason = _resolved_role_reason, source = Some(DecisionSource.TextusAi), codexLaunch = None,
        familySelection = Some(v2Family(selected)), roleResolution = Some("resolved-role")))
    case None => _caller_selection_runner(core) match {
    case None =>
      core.component.flatMap(_.subsystem).flatMap(_.descriptor).fold(Consequence.success(fallback)) { descriptor =>
        org.goldenport.cncf.subsystem.GenericSubsystemDescriptor.resolveAssemblySpiBindings(descriptor).flatMap { bindings =>
          if (bindings.exists(_.socket.contract == _caller_selection_capability))
            Consequence.configurationInvalid(s"The selected assembly requires an active ${_caller_selection_capability} runner")
          else Consequence.success(fallback)
        }
      }
    case Some(runner) =>
      val work = GenericWork(scope, scope.identity, Record.dataAuto("type" -> "object"), None,
        "standard-work", 60000L, 0L, 4096, reviewMaximumBytes, contextAccess = ContextAccess.CallerLocal.wire,
        callerRole = Some(fallback.role))
      dispatchRetainedC(runner, work,
        () => Consequence.operationIllegal("ai.task.encoder", "Caller-local work has no API payload"), core)(using core.executionContext)
        .flatMap {
          case value if value.disposition == Disposition.CallerExecution && value.caller.nonEmpty =>
            val caller = value.caller.get
            familySelection(value.metadata, fallback.role).fold[Consequence[Decision]](
              Consequence.configurationInvalid("Textus AI model-family evidence is absent, invalid or unavailable")) { family =>
              Consequence.success(fallback.copy(model = caller.model.wire, effort = caller.effort.wire,
                reason = _resolved_role_reason, source = Some(DecisionSource.TextusAi), familySelection = Some(family), roleResolution = Some("resolved-role")))
            }
          case _ => Consequence.configurationInvalid("Textus AI did not resolve the issued Codex role")
        }
    }
  }

  private def _valid_execution_label(value: String): Boolean =
    value.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")

  def retainedCaller(template: Decision, facts: Json): Option[Decision] = {
    val fields = facts.hcursor
    for {
      model <- fields.get[String]("ai.task.caller_model").toOption.filter(_valid_execution_label)
      effort <- fields.get[String]("ai.task.caller_effort").toOption.filter(_valid_execution_label)
      if template.transport == "codex"
      launchMatches = template.codexLaunch.forall(selection =>
        selection.model.value.forall(_ == model) && selection.effort.value.forall(_ == effort))
      decision <- fields.get[String]("ai.task.thinking_model").toOption match {
        case Some(thinking) if _valid_execution_label(thinking) && launchMatches && roleResolved(template) =>
          Option.when(template.requestedModel.forall(_ == model) && template.requestedEffort.forall(_ == effort))(template)
        case Some(thinking) if _valid_execution_label(thinking) && launchMatches =>
          Some(template.copy(model = model, effort = effort, reason = _resolved_caller_reason,
            source = Some(DecisionSource.TextusAi)))
        case None => Option.when(template.requestedModel.contains(model) && template.requestedEffort.contains(effort))(template)
        case _ => None
      }
    } yield decision
  }
  final case class CallerChoice(decision: Decision, detail: String) derives Codec.AsObject

  /** Classify the executor independently of the earlier design attempt. The
    * selected caller remains subject to the issued role and host policy; this
    * supplies an abstract thinking class, not a provider or model grant. */
  private[admission] def implementationThinkingScope(scope: Scope,
      policy: GoalPhaseDispatchPolicy.Capture): Scope = {
    val kind = if (Set("difficult", "hardest").contains(policy.role)) WorkKind.StrategicDesign
      else WorkKind.Implementation
    scope.copy(kind = kind)
  }

  /** The active caller authority remains with the issuing workflow. The runner
    * can select only a caller for this input, which has no encodable API material. */
  def resolveCallerLocalC(core: org.goldenport.cncf.action.ActionCall.Core, work: GenericWork,
      authorized: Decision)(accept: Decision => Boolean): Consequence[CallerChoice] = {
    def _fallback_(reason: String): Consequence[CallerChoice] =
      Consequence.success(CallerChoice(authorized, reason))
    if (authorized.transport != "codex" || !accept(authorized))
      return Consequence.operationIllegal("ai.task.invalid", "Caller-local work has no authorized caller")
    WorkflowAiThinkingPolicy._select_c(core, work) match {
      case Consequence.Failure(conclusion) => return Consequence.Failure(conclusion)
      case Consequence.Success(_) => ()
    }
    val preference = authorized.codexRoute
    if (preference.isEmpty)
      return _fallback_("Codex launch inherits at least one setting")
    selectTypedRunner(core) match {
      case Left(reason) => _fallback_("Common AI dispatch unavailable: " + reason.wire)
      case Right((runner, phase)) =>
        val input = work.copy(caller = preference,
          contextAccess = ContextAccess.CallerLocal.wire,
          phaseRoutingCapability = Option.when(phase)(phaseRoutingCapability),
          workKind = work.workKind.filter(_ => phase))
        dispatchRetainedC(runner, input,
          () => Consequence.operationIllegal("ai.task.encoder", "Caller-local work has no API payload"), core)(using core.executionContext) match {
          case Consequence.Success(value) if value.disposition == Disposition.CallerExecution =>
            val facts = Json.obj(value.metadata.toVector.map { case (key, fact) => key -> Json.fromString(fact) }*)
            retainedCaller(authorized, facts).filter(accept) match {
              case Some(chosen) =>
                val reason = value.reason.map(_.wire).getOrElse(ContextAccess.CallerLocal.wire)
                Consequence.success(CallerChoice(chosen, "Common AI dispatch selected caller execution: " + reason))
              case None => _fallback_("Common AI dispatch returned a caller outside the issued policy")
            }
          case Consequence.Success(value) =>
            val reason = value.reason.map(_.wire).getOrElse(value.disposition.wire)
            _fallback_("Common AI dispatch returned " + value.disposition.wire + " for caller-local work: " + reason)
          case Consequence.Failure(conclusion) =>
            val codes = conclusionEvidence(conclusion).noSpaces
            _fallback_("Common AI dispatch rejected caller-local work: " + codes)
        }
    }
  }

  private def executionClass(role: String): Option[String] = role match {
    case "mechanical" => Some("simple-work")
    case "small" => Some("simple-thinking")
    case "ordinary" | "sol-medium" => Some("standard-work")
    case "difficult" => Some("advanced-thinking")
    case "hardest" => Some("deep-thinking")
    case _ => None
  }
  // Versioned counterparts of the standard caller mapping. This is a policy
  // choice, not evidence that an executor is available or an effect authorized.
  // Read compatibility for historical v1 decisions and older runtime assemblies.
  private val _legacy_standard = Map(
    "mechanical" -> ("gpt-6-luna", "medium"), "small" -> ("gpt-6.1-terra", "medium"),
    "ordinary" -> ("gpt-6.1-terra", "high"), "sol-medium" -> ("gpt-6.1-sol", "medium"),
    "difficult" -> ("gpt-6.1-sol", "high"), "hardest" -> ("gpt-6.1-sol", "xhigh"))
  def standardDecision(dispatch: GoalPhaseDispatchPolicy.Capture): Option[Decision] = {
    if (!GoalPhaseDispatchPolicy.valid(dispatch) || dispatch.placement != "DELEGATED") None
    else {
      val candidates = dispatch.candidates.flatMap(role => _legacy_standard.get(role).map { case (model, effort) =>
        Candidate(role, Route("codex", model, effort), available = true, admittedByPolicy = true,
          "Versioned standard policy selection; executor availability remains unverified")
      })
      select(dispatch, candidates).route.flatMap(route => candidates.find(_.route == route).map(c =>
        Decision(route.provider, c.role, route.model, route.effort, c.reason)))
    }
  }
  def standardDecisionMatches(dispatch: GoalPhaseDispatchPolicy.Capture, decision: Decision): Boolean =
    decision != null && decision.codexLaunch != null &&
      decision.codexLaunch.forall(selection => decision.transport == "codex" && selection.valid) &&
      standardDecision(dispatch).contains(decision.copy(codexLaunch = None))

  private[admission] def fallbackDecisionValid(dispatch: GoalPhaseDispatchPolicy.Capture, decision: Decision): Boolean =
    standardDecisionMatches(dispatch, decision) || (roleResolved(decision) && decisionValid(dispatch, decision))

  def decisionValid(dispatch: GoalPhaseDispatchPolicy.Capture, decision: Decision): Boolean =
    decision != null && decision.codexLaunch != null && decision.familySelection != null && decision.roleResolution != null &&
      decision.roleResolution.forall(value => value == "resolved-role" && decision.source.contains(DecisionSource.TextusAi) &&
        decision.transport == "codex" && decision.familySelection.nonEmpty) &&
      decision.familySelection.forall(f => validFamily(f, decision)) &&
      decision.codexLaunch.forall(selection => decision.transport == "codex" && selection.valid) &&
      (standardDecisionMatches(dispatch, decision) ||
      (decision.source.contains(DecisionSource.TextusAi) && decision.transport == "codex" &&
        _valid_execution_label(decision.model) && _valid_execution_label(decision.effort) &&
        standardDecision(dispatch).exists(original => original.role == decision.role &&
          original.executionClass == decision.executionClass)) ||
      (GoalPhaseDispatchPolicy.valid(dispatch) && dispatch.placement == "DELEGATED" &&
        dispatch.candidates.contains(decision.role) && decision.transport == "api" &&
        decision.model == "gpt-6-astra" && decision.effort == "runtime-configured" && decision.executionClass == executionClass(decision.role) &&
        Set("Included bounded review capability verified; allowance remains provider-owned",
          "Included bounded review capability verified; allowance remains provider-owned; classification unavailable")(decision.reason)))
  def includedReviewDecision(dispatch: GoalPhaseDispatchPolicy.Capture, capability: Boolean,
    independent: Boolean, contextAvailable: Boolean): Option[Decision] = {
    if (!capability || !independent || !contextAvailable || !GoalPhaseDispatchPolicy.valid(dispatch) ||
        dispatch.placement != "DELEGATED") None
    else {
      val route = Route("api", "gpt-6-astra", "runtime-configured")
      val reason = "Included bounded review capability verified; allowance remains provider-owned"
      val selected = select(dispatch, Vector(Candidate(dispatch.role, route, available = true,
        admittedByPolicy = true, reason = reason)))
      selected.route.map(_ => Decision("api", dispatch.role, route.model, route.effort, reason, executionClass(dispatch.role)))
    }
  }
  /** Bounded runtime owners supply their actual work kind and preflight facts.
    * This observes only an installed capability; Textus AI still owns allowance. */
  def includedOrdinaryDecision(kind: WorkKind, capability: Boolean, independent: Boolean,
    contextAvailable: Boolean): Option[Decision] = {
    if (kind != WorkKind.Review && kind != WorkKind.Repair) None
    else {
      val capture = GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, "ordinary",
        GoalPhaseDispatchPolicy.chain("ordinary"), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges)
      includedReviewDecision(capture, capability, independent, contextAvailable).map(d =>
        d.copy(reason = d.reason + "; classification unavailable"))
    }
  }
  def includedClassifiedDecision(kind: WorkKind, classification: Option[GoalPhaseWorkClassification.Classification],
    requirement: org.goldenport.cncf.workflow.WorkflowProtocolV1.ExecutionRequirement,
    capability: Boolean, independent: Boolean, contextAvailable: Boolean): Option[Decision] =
    if (classification.isEmpty) includedOrdinaryDecision(kind, capability, independent, contextAvailable)
    else GoalPhaseDispatchPolicy._capture_typed_c(Some(kind), classification, requirement, independent).toOption
      .flatMap(policy => includedReviewDecision(policy, capability, independent, contextAvailable))
  final case class Encoded(route: Route, scope: Scope, packet: Json, bytes: Int)
  /** An owner-supplied capability observation, not a provider allowance grant. */
  final case class Candidate(role: String, route: Route, available: Boolean, admittedByPolicy: Boolean, reason: String)
  final case class Selection(route: Option[Route], reason: String)

  /** Select only an observed eligible logical role. The provider remains
    * responsible for its actual admission, reservation, and settlement. */
  def select(dispatch: GoalPhaseDispatchPolicy.Capture, candidates: Vector[Candidate]): Selection = {
    if (!GoalPhaseDispatchPolicy.valid(dispatch) || candidates == null || candidates.exists(c => c == null ||
        c.route == null || !identifier(c.role) || !identifier(c.route.model) || !identifier(c.route.effort) ||
        !Set("api", "codex")(c.route.provider) || !present(c.reason)))
      Selection(None, "Invalid logical dispatch or capability observation")
    else if (dispatch.placement == "RUNTIME") Selection(None, "Deterministic work requires no AI dispatch")
    else {
      val ordered = candidates.zipWithIndex.filter { case (candidate, _) =>
        candidate.available && candidate.admittedByPolicy && dispatch.candidates.contains(candidate.role)
      }.sortBy { case (candidate, index) =>
        (dispatch.candidates.indexOf(candidate.role), if (candidate.route.provider == "api") 0 else 1, index)
      }
      ordered.headOption.fold(Selection(None, "No eligible observed route for the issued logical work")) {
        case (candidate, _) => Selection(Some(candidate.route), candidate.reason)
      }
    }
  }

  private def present(s: String): Boolean = s != null && s.trim.nonEmpty
  private def identifier(s: String): Boolean = present(s) && !s.exists(_.isControl)

  /** Encode only an already selected route: this does not claim authorization or
    * convert a missing allowance, token count, or provider response into success.
    */
  def encode(work: UnitOfWork, route: Route, maximumBytes: Int,
    referenceAvailable: Reference => Boolean): Either[String, Encoded] = {
    if (work == null || work.scope == null || route == null || work.references == null || work.content == null ||
        !GoalPhaseDispatchPolicy.valid(work.dispatch) || referenceAvailable == null || !identifier(work.scope.identity) || work.scope.kind == null ||
        !present(work.scope.purpose) || !identifier(work.scope.resultType) || work.scope.candidate == null ||
        work.scope.candidate.exists(s => !identifier(s)) || work.scope.acceptance == null || work.scope.evidence == null ||
        !work.scope.acceptance.forall(present) || !work.scope.evidence.forall(present) ||
        work.scope.base == null || !work.scope.base.forall(identifier) || work.scope.requiredPaths == null ||
        !work.scope.requiredPaths.forall(identifier) ||
        !identifier(route.model) || !identifier(route.effort) || maximumBytes <= 0)
      Left("Invalid classified AI work or route")
    else if (work.dispatch.placement == "RUNTIME") Left("Deterministic work is not an AI dispatch")
    else if (!Set("api", "codex")(route.provider)) Left("Unknown AI provider route")
    else if (work.references.exists(r => r == null || !identifier(r.identity) || !identifier(r.revision) || !referenceAvailable(r)))
      Left("A required revision-pinned reference is unavailable")
    else if (!work.content.forall(_ != null) || (route.provider == "api" && work.content.isEmpty))
      Left("Required content is unavailable")
    else if (route.provider == "codex" && work.references.isEmpty) Left("Required revision-pinned references are unavailable")
    else {
      val packet = if (route.provider == "codex") Json.obj("scope" -> work.scope.asJson,
        "references" -> work.references.distinct.asJson)
      else Json.obj("scope" -> work.scope.asJson, "content" -> work.content.distinct.asJson)
      val bytes = packet.noSpaces.getBytes(UTF_8).length
      val limit = if (work.scope.kind.isReview) math.min(maximumBytes, reviewMaximumBytes) else maximumBytes
      if (route.provider == "api" && bytes > limit) Left(s"Serialized AI packet exceeds limit: $bytes > $limit bytes")
      else Right(Encoded(route, work.scope, packet, bytes))
    }
  }

  /** Serialize an already admitted native review package without changing its
    * public schema. The owner has checked complete diff, facts and references. */
  def finalizeNativeReview(scope: Scope, packageText: String, maximumBytes: Int,
    ceiling: Int = reviewMaximumBytes): Either[String, Encoded] = for {
    _ <- Either.cond(scope != null && identifier(scope.identity) && present(scope.purpose) &&
      (scope.kind == WorkKind.ReviewStep || scope.kind == WorkKind.ReviewPhase) && scope.candidate != null && scope.candidate.exists(identifier) &&
      scope.acceptance != null && scope.acceptance.nonEmpty && scope.evidence != null && scope.evidence.nonEmpty,
      (), "Incomplete native review scope")
    packet <- io.circe.parser.parse(Option(packageText).getOrElse("")).left.map(_.message)
    cursor = packet.hcursor
    _ <- Either.cond(cursor.get[WorkKind]("kind").toOption.contains(scope.kind) &&
      cursor.get[String]("purpose").toOption.contains(scope.purpose) &&
      cursor.downField("candidate").get[String]("tree").toOption == scope.candidate &&
      cursor.downField("contract").focus.exists(_.noSpaces == scope.acceptance.head) &&
      cursor.get[String]("checksReceipt").toOption.exists(scope.evidence.contains), (), "Native package crosses its issued scope")
    bytes = packet.noSpaces.getBytes(UTF_8).length
    _ <- Either.cond(maximumBytes > 0 && bytes <= math.min(maximumBytes, ceiling), (),
      s"Serialized AI packet exceeds limit: $bytes > ${math.min(maximumBytes, ceiling)} bytes")
  } yield Encoded(Route("api", "gpt-6-astra", "runtime-configured"), scope, packet, bytes)

  def encodeMaterialized(scope: Scope, decision: Decision, content: Vector[String], maximumBytes: Int): Either[String, Encoded] = {
    if (decision == null) Left("Runtime dispatch decision is unavailable")
    else {
      val policy = GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, decision.role,
        GoalPhaseDispatchPolicy.chain(decision.role), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges)
      if (!decisionValid(policy, decision)) Left("Runtime dispatch decision is invalid")
      else encode(UnitOfWork(scope, policy, Vector.empty, content), Route(decision.transport, decision.model, decision.effort),
        maximumBytes, _ => false)
    }
  }
}
