package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.util.function.Supplier
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.ai.runner.{AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerRequirement}
import org.goldenport.protocol.Property
import org.goldenport.record.Record
import GoalPhaseReviewRouteAdmission as Admission

/** The two AI Core review operations use the same issued WorkOrder. */
private[admission] object GoalPhaseCoreReview {
  val largeCapability = "textus-ai.claude-large-review.v1"
  val largeLimit = 2 * 1024 * 1024
  val boundedCapability = Admission.capability

  enum Entry {
    case Bounded, Large
  }

  final case class Wire(request: Admission.Request, packet: Json, schema: Record, shape: Json,
    routing: WorkflowAiThinkingPolicy.ReviewRouting) {
    val text: String = packet.noSpaces
    def boundedBytes: Int = text.getBytes(UTF_8).length
    def largeBytes: Int = Json.obj("prompt" -> text.asJson, "schema" -> shape).noSpaces.getBytes(UTF_8).length
    def entry(limit: Int, prior: Option[Entry]): Option[Entry] = {
      val bounded = boundedBytes <= math.min(limit, WorkflowAiDispatch.reviewMaximumBytes)
      val large = largeBytes <= largeLimit
      prior match {
        case Some(Entry.Bounded) => Option.when(bounded)(Entry.Bounded)
        case Some(Entry.Large) => Option.when(large)(Entry.Large)
        case None => if (bounded) Some(Entry.Bounded) else Option.when(large)(Entry.Large)
      }
    }
  }

  def available(core: ActionCall.Core, runner: AiRunner): Boolean =
    WorkflowAiDispatch.selectedSupportsCapability(core, runner, boundedCapability) &&
      WorkflowAiDispatch.selectedSupportsCapability(core, runner, WorkflowAiDispatch.evaluationCapability)

  def wireC(request: Admission.Request, routing: WorkflowAiThinkingPolicy.ReviewRouting,
    prompt: String, criteria: Vector[String], checks: String, schema: Record): Consequence[Wire] = for {
    source <- schema.toJsonStringC
    shape <- io.circe.parser.parse(source).toOption.filter(_.isObject)
      .fold(_invalid[Json]("Invalid review output shape"))(Consequence.success)
    packet = Json.obj("requestId" -> request.identity.asJson, "workIdentity" -> request.work.work.asJson,
      "candidateIdentity" -> request.work.candidate.asJson, "candidateRevision" -> request.work.revision.asJson,
      "work" -> prompt.asJson, "acceptance" -> criteria.asJson,
      "evidence" -> Json.obj("checksReceipt" -> checks.asJson), "outputShape" -> shape)
  } yield Wire(request, packet, schema, shape, routing)

  def executeC(runner: AiRunner, wire: Wire, entry: Entry, limit: Int,
    store: Admission.Store, current: () => Consequence[Boolean], judge: WorkflowAiDispatch.Judge)(using ExecutionContext):
    Consequence[(AiRecordResponse, Option[Admission.Effect])] = {
    val request = wire.request
    val contract = if (entry == Entry.Bounded) boundedCapability else largeCapability
    val base = Vector("candidateIdentity" -> request.work.candidate.asJson, "candidateRevision" -> request.work.revision.asJson) ++
      request.continuation.map(value => "evidenceContinuation" -> value.reference.asJson)
    val properties = Vector(Property(Admission.property, Admission.callback(request, store, current), None),
      WorkflowAiDispatch.evaluationProperty(judge))
    val classification = Vector("workKind" -> "independent-review".asJson,
      "workPurpose" -> wire.routing.purpose.wire.asJson, "executionClass" -> wire.routing.executionClass.wire.asJson,
      "independenceRequired" -> Json.True)
    val record = entry match {
      case Entry.Bounded =>
        val review = Json.obj((base ++ request.continuation.map(value => "continuationRoute" -> value.route.asJson))*)
        val generic = Json.obj((classification ++ Vector("id" -> request.identity.asJson, "workIdentity" -> request.work.work.asJson,
          "resultIdentity" -> "GoalPhaseWorkResult".asJson, "contextAccess" -> "supplied-content".asJson,
          "requiredCapabilities" -> Json.arr(), "requiredTools" -> Json.arr(), "callerEligible" -> Json.False,
          "maxLatencyMillis" -> WorkflowAiDispatch.noLatencyLimitMillis.asJson, "budgetMicrounits" -> 0L.asJson,
          "maxOutputCharacters" -> 65536.asJson, "maxInputBytes" -> math.min(limit, WorkflowAiDispatch.reviewMaximumBytes).asJson,
          "routingPolicy" -> "verified-free-v1".asJson))*)
        val encoder = new Supplier[Consequence[String]] {
          def get(): Consequence[String] = Consequence.success(wire.text)
        }
        AiRecordRequest("", wire.schema, requirement = AiRunnerRequirement(purpose = Some("software-analysis")),
          metadata = Map("ai.task.contract" -> contract, "ai.task.generic" -> generic.noSpaces, "ai.task.review" -> review.noSpaces),
          properties = properties :+ Property("textus-ai.generic-dispatch.encoder", encoder, None))
      case Entry.Large =>
        val review = Json.obj((base ++ Vector("requestId" -> request.identity.asJson, "workIdentity" -> request.work.work.asJson,
          "attemptId" -> request.identity.asJson))*)
        AiRecordRequest(wire.text, wire.schema, requirement = AiRunnerRequirement(purpose = Some("software-analysis")),
          metadata = Map("ai.task.contract" -> contract, "ai.task.review" -> review.noSpaces,
            "ai.task.work-routing" -> Json.obj(classification*).noSpaces), properties = properties)
    }
    for {
      response <- WorkflowAiDispatch.executeRecordC(runner, record)
      _ <- if (response.metadata.get("ai.task.contract").contains(contract) &&
        response.metadata.get("ai.task.id").contains(request.identity) &&
        (entry == Entry.Bounded || (
          response.metadata.get("ai.task.work_identity").contains(request.work.work) &&
          response.metadata.get("ai.task.candidate_identity").contains(request.work.candidate) &&
          response.metadata.get("ai.task.candidate_revision").contains(request.work.revision) &&
          response.metadata.get("ai.task.attempt_id").contains(request.identity)))) Consequence.unit
        else _invalid("AI Core returned a crossed review response")
      effect <- Admission.effectC(request, store)
    } yield (response, effect)
  }

  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict(reason)
}
