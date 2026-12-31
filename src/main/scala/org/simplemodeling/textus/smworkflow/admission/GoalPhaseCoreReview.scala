package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.util.function.{Function, Supplier}
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.ai.runner.{AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerRequirement}
import org.goldenport.protocol.Property
import org.goldenport.record.Record
import GoalPhaseReviewRouteAdmission as Admission

/** AI Core dispatch of one issued WorkOrder through its bounded or large operation. */
private[admission] object GoalPhaseCoreReview {
  val largeCapability = "textus-ai.claude-large-review.v1"
  val largeLimit = 2 * 1024 * 1024
  val boundedCapability = Admission.capability
  val workOrderCapability = "textus-ai.work-order-routing.v1"
  val largeWorkOrderCapability = "textus-ai.claude-large-work-order.v1"
  val fileWorkOrderCapability = "textus-ai.claude-file-work-order.v2"
  val fileWorkOrderLimit = 128 * 1024

  enum Entry {
    case Bounded, Large
  }

  enum Policy(val wire: String) {
    case VerifiedFree extends Policy("verified-free-v1")
    case Default extends Policy("default-v1")
  }

  final case class Classification(kind: WorkflowAiThinkingPolicy.WorkKind, purpose: String,
    executionClass: WorkflowAiThinkingPolicy.ExecutionClass, independenceRequired: Boolean) {
    private[GoalPhaseCoreReview] def fields: Vector[(String, Json)] = Vector(
      "workKind" -> kind.wire.asJson, "workPurpose" -> purpose.asJson,
      "executionClass" -> executionClass.wire.asJson, "independenceRequired" -> independenceRequired.asJson)
  }

  def reviewClassification(routing: WorkflowAiThinkingPolicy.ReviewRouting): Classification =
    Classification(WorkflowAiThinkingPolicy.WorkKind.IndependentReview, routing.purpose.wire, routing.executionClass,
      independenceRequired = true)

  def repairClassification(routing: WorkflowAiThinkingPolicy.RepairRouting): Classification =
    Classification(routing.purpose.kind, routing.purpose.wire, routing.executionClass, independenceRequired = false)

  sealed trait SentWire {
    def request: Admission.Request
    def packet: Json
    def schema: Record
    def shape: Json
    def classification: Classification
    def policy: Policy
    def isWorkOrder: Boolean
    def referencedPrompt: Option[String] = None
    lazy val text: String = referencedPrompt.getOrElse(packet.noSpaces)
    lazy val boundedBytes: Int = text.getBytes(UTF_8).length
    def operationBytes: Long = request.fileScope.fold(boundedBytes.toLong)(_.originalWorkBytes)
    lazy val largeBytes: Int = {
      val fields = request.fileScope.toVector.map(_ => "contract" -> fileWorkOrderCapability.asJson) ++
        Vector("prompt" -> text.asJson, "schema" -> shape) ++ request.fileScope.map(scope => "files" -> scope.files.asJson)
      Json.obj(fields*).noSpaces.getBytes(UTF_8).length
    }

    def contract(entry: Entry): String = entry match {
      case Entry.Bounded => if (isWorkOrder) workOrderCapability else boundedCapability
      case Entry.Large if request.fileScope.nonEmpty => fileWorkOrderCapability
      case Entry.Large => if (isWorkOrder) largeWorkOrderCapability else largeCapability
    }

    def entry(limit: Int, prior: Option[Entry]): Option[Entry] = {
      if (request.fileScope.nonEmpty)
        Option.when(prior.forall(_ == Entry.Large) && operationBytes > WorkflowAiDispatch.reviewMaximumBytes &&
          largeBytes <= fileWorkOrderLimit)(Entry.Large)
      else {
        val bounded = boundedBytes <= math.min(limit, WorkflowAiDispatch.reviewMaximumBytes)
        def _large_ : Boolean = (!isWorkOrder || boundedBytes > WorkflowAiDispatch.reviewMaximumBytes) &&
          largeBytes <= largeLimit
        prior match {
          case Some(Entry.Bounded) => Option.when(bounded)(Entry.Bounded)
          case Some(Entry.Large) => Option.when(_large_)(Entry.Large)
          case None => if (bounded) Some(Entry.Bounded) else Option.when(_large_)(Entry.Large)
        }
      }
    }
  }

  final case class Wire(request: Admission.Request, packet: Json, schema: Record, shape: Json,
    routing: WorkflowAiThinkingPolicy.ReviewRouting) extends SentWire {
    def classification: Classification = reviewClassification(routing)
    val policy = Policy.VerifiedFree
    val isWorkOrder = false
  }

  final case class WorkOrderWire private[GoalPhaseCoreReview] (request: Admission.Request, packet: Json,
    schema: Record, shape: Json, classification: Classification, policy: Policy,
    override val referencedPrompt: Option[String] = None) extends SentWire {
    val isWorkOrder = true
  }

  def available(core: ActionCall.Core, runner: AiRunner): Boolean =
    WorkflowAiDispatch.selectedSupportsCapability(core, runner, boundedCapability) &&
      WorkflowAiDispatch.selectedSupportsCapability(core, runner, WorkflowAiDispatch.evaluationCapability)

  def workOrderAvailable(core: ActionCall.Core, runner: AiRunner): Boolean =
    WorkflowAiDispatch.selectedSupportsCapability(core, runner, workOrderCapability) &&
      WorkflowAiDispatch.selectedSupportsCapability(core, runner, WorkflowAiDispatch.evaluationCapability)

  def fileWorkOrderAvailable(core: ActionCall.Core, runner: AiRunner): Boolean =
    WorkflowAiDispatch.selectedSupportsCapability(core, runner, fileWorkOrderCapability) &&
      WorkflowAiDispatch.selectedSupportsCapability(core, runner, WorkflowAiDispatch.evaluationCapability)

  def wireC(request: Admission.Request, routing: WorkflowAiThinkingPolicy.ReviewRouting,
    prompt: String, criteria: Vector[String], checks: String, schema: Record): Consequence[Wire] =
    if (request.fileScope.nonEmpty) _invalid("An inline review cannot carry a file scope")
    else _output_shape_c(schema).map(shape => Wire(request, _packet(request, prompt, criteria, checks, shape), schema, shape, routing))

  def workOrderC(request: Admission.Request, classification: Classification, prompt: String,
    acceptance: Vector[String], checks: String, schema: Record, policy: Policy): Consequence[WorkOrderWire] =
    if (request.fileScope.nonEmpty) _invalid("An inline WorkOrder cannot carry a file scope")
    else if (request.allowPrepaid != (policy == Policy.Default)) _invalid("WorkOrder policy differs from the admitted credit authorization")
    else _output_shape_c(schema).map(shape =>
      WorkOrderWire(request, _packet(request, prompt, acceptance, checks, shape), schema, shape, classification, policy))

  def fileWorkOrderC(request: Admission.Request, classification: Classification, instructions: String,
    schema: Record, policy: Policy): Consequence[WorkOrderWire] = for {
    _ <- if (request.allowPrepaid == (policy == Policy.Default)) Consequence.unit
      else _invalid("WorkOrder policy differs from the admitted credit authorization")
    scope <- request.fileScope.filter(_.valid).fold(_invalid[Admission.FileScope]("Invalid file WorkOrder scope"))(Consequence.success)
    _ <- if (_file_access_valid(scope, classification) && Option(instructions).exists(_.trim.nonEmpty)) Consequence.unit
      else _invalid("WorkOrder classification or instructions cross the issued file scope")
    shape <- _output_shape_c(schema, fileWorkOrder = true)
    wire = WorkOrderWire(request, Json.obj(), schema, shape, classification, policy, Some(instructions))
    _ <- if (wire.largeBytes <= fileWorkOrderLimit) Consequence.unit else _invalid("File WorkOrder envelope exceeds its UTF-8 limit")
  } yield wire

  private def _file_access_valid(scope: Admission.FileScope, classification: Classification): Boolean =
    classification.kind match {
      case WorkflowAiThinkingPolicy.WorkKind.IndependentReview =>
        classification.independenceRequired && !scope.files.exists(_.editable)
      case WorkflowAiThinkingPolicy.WorkKind.ProgramRepair | WorkflowAiThinkingPolicy.WorkKind.CompilerRepair =>
        !classification.independenceRequired && scope.files.exists(_.editable)
      case _ => false
    }

  def executeC(runner: AiRunner, wire: SentWire, entry: Entry, limit: Int,
    store: Admission.Store, current: () => Consequence[Boolean], judge: WorkflowAiDispatch.Judge,
    encode: Option[() => Consequence[String]] = None,
    files: Option[GoalPhaseReferencedWork.Issued] = None, candidateCheck: Option[() => Consequence[Unit]] = None)
    (using ExecutionContext):
    Consequence[(AiRecordResponse, Option[Admission.Effect])] = {
    val request = wire.request
    if (request.allowPrepaid != (wire.policy == Policy.Default))
      return _invalid("WorkOrder policy differs from the admitted credit authorization")
    if (wire.referencedPrompt.nonEmpty != request.fileScope.nonEmpty || (!wire.isWorkOrder && request.fileScope.nonEmpty))
      return _invalid("WorkOrder instructions differ from the selected input form")
    if (request.fileScope != files.map(_.scope))
      return _invalid("WorkOrder file contents cross its issued scope")
    if (wire.isWorkOrder && !wire.entry(limit, Some(entry)).contains(entry))
      return _invalid("WorkOrder input is outside the selected operation's byte limit")
    if (request.fileScope.exists(scope =>
        !scope.valid || !_file_access_valid(scope, wire.classification) || wire.referencedPrompt.forall(_.trim.isEmpty)))
      return _invalid("WorkOrder crosses the issued file scope")

    val contract = wire.contract(entry)
    val base = Vector("candidateIdentity" -> request.work.candidate.asJson, "candidateRevision" -> request.work.revision.asJson) ++
      request.continuation.map(value => "evidenceContinuation" -> value.reference.asJson)
    val callback = Admission.callback(request, store, current, candidateCheck)
    val properties = Vector(Property(Admission.property, callback, None),
      WorkflowAiDispatch.evaluationProperty(judge)) ++ files.map(issued =>
        Property(GoalPhaseReferencedWork.contentMatcherProperty, issued.contentMatcher, None))
    val classification = wire.classification.fields
    val record = entry match {
      case Entry.Bounded =>
        val review = Json.obj((base ++ request.continuation.map(value => "continuationRoute" -> value.route.asJson))*)
        val generic = Json.obj((classification ++ Vector("id" -> request.identity.asJson, "workIdentity" -> request.work.work.asJson,
          "resultIdentity" -> "GoalPhaseWorkResult".asJson, "contextAccess" -> "supplied-content".asJson,
          "requiredCapabilities" -> Json.arr(), "requiredTools" -> Json.arr(), "callerEligible" -> Json.False,
          "maxLatencyMillis" -> WorkflowAiDispatch.noLatencyLimitMillis.asJson, "budgetMicrounits" -> 0L.asJson,
          "maxOutputCharacters" -> 65536.asJson, "maxInputBytes" -> math.min(limit, WorkflowAiDispatch.reviewMaximumBytes).asJson,
          "routingPolicy" -> wire.policy.wire.asJson))*)
        val encoder = new Supplier[Consequence[String]] {
          def get(): Consequence[String] = encode.fold(Consequence.success(wire.text)) { supply =>
            supply().flatMap(text =>
              if (text == wire.text) Consequence.success(text)
              else _invalid("WorkOrder encoder crossed the selected input"))
          }
        }
        AiRecordRequest("", wire.schema, requirement = AiRunnerRequirement(purpose = Some("software-analysis")),
          metadata = Map("ai.task.contract" -> contract, "ai.task.generic" -> generic.noSpaces, "ai.task.review" -> review.noSpaces),
          properties = properties :+ Property("textus-ai.generic-dispatch.encoder", encoder, None))
      case Entry.Large =>
        val review = Json.obj((base ++ Vector("requestId" -> request.identity.asJson, "workIdentity" -> request.work.work.asJson,
          "attemptId" -> request.identity.asJson))*)
        AiRecordRequest(wire.text, wire.schema, requirement = AiRunnerRequirement(purpose = Some("software-analysis")),
          metadata = Map("ai.task.contract" -> contract, "ai.task.review" -> review.noSpaces,
            "ai.task.work-routing" -> Json.obj(classification*).noSpaces) ++
            request.fileScope.map(scope => "ai.task.work-order-files" -> scope.manifest.noSpaces), properties = properties)
    }
    for {
      response <- WorkflowAiDispatch.executeRecordC(runner, record)
      _ <- if (response.metadata.get("ai.task.contract").contains(contract) &&
        response.metadata.get("ai.task.id").contains(request.identity) &&
        (!wire.isWorkOrder || (response.metadata.get("ai.task.work_identity").contains(request.work.work) &&
          (if (request.fileScope.nonEmpty) _file_scope_matches(wire, response.metadata)
            else response.metadata.get("ai.task.encoded_bytes").forall(_.toIntOption.contains(wire.boundedBytes))) &&
          (entry != Entry.Large || response.metadata.get("ai.task.route").contains("claude-cli")))) &&
        (entry == Entry.Bounded || (
          response.metadata.get("ai.task.work_identity").contains(request.work.work) &&
          response.metadata.get("ai.task.candidate_identity").contains(request.work.candidate) &&
          response.metadata.get("ai.task.candidate_revision").contains(request.work.revision) &&
          response.metadata.get("ai.task.attempt_id").contains(request.identity)))) Consequence.unit
        else _invalid(if (wire.isWorkOrder) "AI Core returned a crossed WorkOrder response" else "AI Core returned a crossed review response")
      effect <- Admission.effectC(request, store).leftMap { conclusion =>
        callback.refusal.fold(conclusion)(reason => conclusion ++ Consequence.operationIllegal(
          Admission.refusalCode(reason), "AI route admission callback refused").conclusion)
      }
    } yield (response.copy(metadata = response.metadata - "sm.workflow.route_admission_refusal" ++
      callback.refusal.map("sm.workflow.route_admission_refusal" -> _)), effect)
  }

  private def _file_scope_matches(wire: SentWire, metadata: Map[String, String]): Boolean =
    wire.request.fileScope.exists(scope =>
      metadata.get("ai.task.workspace_id").contains(scope.workspaceId) &&
        metadata.get("ai.task.encoded_bytes").flatMap(_.toLongOption).contains(scope.originalWorkBytes) &&
        metadata.get("ai.task.process_input_bytes").flatMap(_.toIntOption).contains(wire.largeBytes) &&
        (!wire.classification.independenceRequired || metadata.get("ai.task.changed_paths").forall(value =>
          io.circe.parser.parse(value).toOption.flatMap(_.asArray).exists(_.isEmpty))))

  private def _output_shape_c(schema: Record, fileWorkOrder: Boolean = false): Consequence[Json] = {
    val raw = if (fileWorkOrder) schema.getString("schemaJson").fold(schema.toJsonStringC)(Consequence.success)
      else schema.toJsonStringC
    raw.flatMap(source => io.circe.parser.parse(source).toOption.filter(_.isObject)
      .fold(_invalid[Json]("Invalid review output shape"))(Consequence.success))
  }

  private def _packet(request: Admission.Request, prompt: String, acceptance: Vector[String], checks: String,
    shape: Json): Json =
    Json.obj("requestId" -> request.identity.asJson, "workIdentity" -> request.work.work.asJson,
      "candidateIdentity" -> request.work.candidate.asJson, "candidateRevision" -> request.work.revision.asJson,
      "work" -> prompt.asJson, "acceptance" -> acceptance.asJson,
      "evidence" -> Json.obj("checksReceipt" -> checks.asJson), "outputShape" -> shape)

  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict(reason)
}
