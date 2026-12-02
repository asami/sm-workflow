/**
 * @since   Nov. 25, 2026
 * @version Nov. 30, 2026
 */
package org.simplemodeling.textus.ai.runtime

import java.net.URI
import java.time.{Instant, LocalDate, ZoneOffset}
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse, AiRecordRequest, AiRecordResponse, AiRunner}
import org.simplemodeling.textus.ai.provider.openai.{OpenAiBoundedTaskInvoker, OpenAiCreditGrant, OpenAiCreditGrantVerifier, OpenAiGroupAllocationVerifier, OpenAiLedgerBackedAllowance, OpenAiRequestSizingVerifier, OpenAiRuntimeConfig}

/** Synthetic transport and verified synthetic sizing; never constructs a network driver. */
object Phase251OfflineAllowanceFixture {
  val config = OpenAiRuntimeConfig(endpoint = URI.create("https://api.openai.com"),
    apiKey = "fixture-key", model = "gpt-5.6-terra")
  private val verifier = new OpenAiRequestSizingVerifier {
    def verify(endpoint: String, model: String, format: String, tokensPerByte: Long,
        overheadTokens: Long, provenance: String): Boolean =
      endpoint == "https://api.openai.com" && model == config.model &&
        format == "chat-completions-bounded-record-v1" && tokensPerByte == 1 &&
        Set(100L, 600000L).contains(overheadTokens) && provenance == "synthetic-fixture-only"
  }

  def allocation(dailyLimit: Long, credit: Boolean, dailyIneligible: Boolean, overhead: Long = 100L, expiredCredit: Boolean = false, claimedModel: String = config.model): String = {
    val now = Instant.now()
    val window = Vector("validFrom" -> Json.fromString(now.minusSeconds(60).toString),
      "expiresAt" -> Json.fromString(now.plusSeconds(300).toString),
      "provenance" -> Json.fromString("fixture-evidence"))
    val common = Vector("organization" -> Json.fromString("org-fixture"), "project" -> Json.fromString("proj-fixture"),
      "origin" -> Json.fromString("https://api.openai.com"), "model" -> Json.fromString(claimedModel),
      "modelPool" -> Json.fromString("openai-daily-group-2"), "inputTokenCeiling" -> Json.fromLong(1050000),
      "maxOutputTokens" -> Json.fromInt(32), "fullCostMicros" -> Json.fromLong(5250576),
      "reviewMaxOutputTokens" -> Json.fromInt(32), "repairMaxOutputTokens" -> Json.fromInt(24),
      "sizing" -> Json.obj("model" -> Json.fromString(config.model),
        "format" -> Json.fromString("chat-completions-bounded-record-v1"), "tokensPerByte" -> Json.fromLong(1),
        "overheadTokens" -> Json.fromLong(overhead), "provenance" -> Json.fromString("synthetic-fixture-only")),
      "daily" -> Json.obj((window ++ Vector("day" -> Json.fromString(now.atZone(ZoneOffset.UTC).toLocalDate.toString),
        "limitTokens" -> Json.fromLong(dailyLimit)))*))
    val creditWindow = if (expiredCredit) Vector("validFrom" -> Json.fromString(now.minusSeconds(600).toString),
      "expiresAt" -> Json.fromString(now.minusSeconds(300).toString), "provenance" -> Json.fromString("fixture-evidence")) else window
    val promotion = Option.when(credit)("credit" -> Json.obj((creditWindow ++ Vector(
      "allocationId" -> Json.fromString("credit-fixture"), "limitMicros" -> Json.fromLong(5250576)))*))
    val ineligible = Option.when(dailyIneligible)("dailyIneligible" -> Json.obj(window*))
    Json.obj((common ++ promotion ++ ineligible)*).noSpaces
  }

  def acceptsModelClaim(allocationJson: String, model: String): Boolean =
    OpenAiLedgerBackedAllowance.parse(allocationJson, config.copy(model = model)).nonEmpty

  final class Transport extends AiTaskManagedPost {
    val calls = new AtomicInteger(0)
    val replies = new ConcurrentLinkedQueue[Either[String, (Int, Option[String], String)]]()
    val bodies = new ConcurrentLinkedQueue[Json]()
    @volatile var replyForBody: Option[Json => String] = None
    @volatile var onPost: () => Unit = () => ()
    override def isQualified: Boolean = true
    def post(body: Json, timeoutMillis: Long, maxResponseBytes: Int): Either[String, (Int, Option[String], String)] = {
      calls.incrementAndGet()
      bodies.add(body)
      onPost()
      Option(replies.poll()).getOrElse(replyForBody.map(f => Right((200, Some("req-repair-fixture"), f(body))))
        .getOrElse(Left("fixture has no queued response")))
    }
  }

  def runner(context: ExecutionContext, allocationJson: String, post: Transport,
      responses: ConcurrentLinkedQueue[AiRecordResponse] = new ConcurrentLinkedQueue[AiRecordResponse](),
      sizingVerified: Boolean = true): AiRunner = {
    val authority = OpenAiLedgerBackedAllowance.parse(allocationJson, config).map(allocation =>
      OpenAiLedgerBackedAllowance.create(config, allocation, context,
        sizingVerifier = Option.when(sizingVerified)(verifier)))
    val included = for {
      approved <- OpenAiLedgerBackedAllowance.parse(allocationJson, config)
      margin <- OpenAiLedgerBackedAllowance.dailyMarginPercent(None)
    } yield new OpenAiLedgerBackedAllowance(config, approved, context, margin,
      Option.when(sizingVerified)(verifier), retainCreditObservation = true)
    val scoped = config.copy(organization = Some("org-fixture"), project = Some("proj-fixture"))
    val dailyAllocation = OpenAiLedgerBackedAllowance.parse(allocationJson, scoped)
    val monthlyAllocation = OpenAiLedgerBackedAllowance.parseComplimentaryCredit(allocationJson, scoped)
    val groupVerifier = new OpenAiGroupAllocationVerifier {
      def verify(organization: String, project: String, model: String, modelPool: String,
          day: LocalDate, limitTokens: Long, externalTokens: Long, validFrom: Instant, expiresAt: Instant,
          allocationProvenance: String, externalProvenance: String, inputTokenCeiling: Long,
          maxOutputTokens: Int): Boolean = dailyAllocation.exists { a =>
        organization == "org-fixture" && project == "proj-fixture" && model == config.model &&
          modelPool == "openai-daily-group-2" && a.organization == organization && a.project == project &&
          a.model == model && a.modelPool == modelPool && externalTokens == 0L &&
          externalProvenance == "fixture-zero-external" && inputTokenCeiling == a.inputLimit &&
          maxOutputTokens == a.outputLimit && a.daily.exists(d => java.util.Objects.equals(d.day, day) && d.limit == limitTokens &&
            java.util.Objects.equals(d.window.from, validFrom) && java.util.Objects.equals(d.window.until, expiresAt) &&
            d.window.provenance == "fixture-evidence" && allocationProvenance == d.window.provenance)
      }
    }
    val creditVerifier = new OpenAiCreditGrantVerifier {
      def verify(g: OpenAiCreditGrant): Boolean = monthlyAllocation.exists(a => a.credit.exists(c =>
        g.allocationId == "credit-fixture" && g.allocationId == c.id &&
        g.request.scope.organization == "org-fixture" && java.util.Objects.equals(g.validFrom, c.window.from) &&
        java.util.Objects.equals(g.expiresAt, c.window.until) && g.allocationMicrounits == c.limit &&
        g.requestMicrounits == a.fullCostMicros && g.allocationProvenance == "fixture-evidence" &&
        g.allocationProvenance == c.window.provenance))
    }
    val dailyBinding = new AiBoundedRecordBinding {
      val limits = AiBoundedRecordLimits(10000L, 0L, 65536)
      def prepare(request: AiTaskRequest, deadline: AiTaskDeadline)(using ExecutionContext)
          : Consequence[(Vector[AiTaskCandidate], AiTaskInvoker)] = {
        val entries = dailyAllocation.toVector.flatMap { a =>
          val group = OpenAiLedgerBackedAllowance.Group(a, 0L, "fixture-zero-external")
          val member = OpenAiLedgerBackedAllowance.routeMembers(Vector(group), request, context, groupVerifier).head
          val verified = new OpenAiLedgerBackedAllowance(scoped, a, context, 10,
            Option.when(sizingVerified)(verifier), Some(member))
          verified.assess(request, deadline.endNanos).map(c =>
            (c, group, new OpenAiBoundedTaskInvoker(verified, post, 1048576, Some(deadline))))
        }
        val invoker = new AiTaskInvoker {
          private def entry(c: AiTaskCandidate) = entries.find(e => java.util.Objects.equals(e._1, c))
          def preflight(r: AiTaskRequest, c: AiTaskCandidate): Either[String, AiTaskInvocationCapability] =
            entry(c).toRight("Candidate unavailable").flatMap(_._3.preflight(r, c))
          def invoke(r: AiTaskRequest, c: AiTaskCandidate): AiTaskDispatch = entry(c).get._3.invoke(r, c)
          override private[ai] def dispatchAfterPreflight(r: AiTaskRequest, c: AiTaskCandidate,
              d: AiTaskDeadline): AiTaskDispatch = {
            val e = entry(c).get
            val g = e._2
            d.selectGroup(AiTaskGroupEvidence(g.allocation.modelPool, g.allocation.daily.get.window.provenance,
              g.externalProvenance, g.externalTokens))
            e._3.dispatchAfterPreflight(r, c, d)
          }
        }
        Consequence.success(entries.map(_._1) -> invoker)
      }
    }
    val monthlyBinding = new AiBoundedRecordBinding {
      val limits = AiBoundedRecordLimits(10000L, 0L, 65536)
      override private[ai] def enforcesComplimentaryMonthlyReservation: Boolean = true
      def prepare(request: AiTaskRequest, deadline: AiTaskDeadline)(using ExecutionContext)
          : Consequence[(Vector[AiTaskCandidate], AiTaskInvoker)] = {
        val selected = monthlyAllocation.map(a => OpenAiLedgerBackedAllowance.create(scoped, a, context,
          sizingVerifier = Option.when(sizingVerified)(verifier), creditEvidenceVerifier = Some(creditVerifier)))
        selected match {
          case Some(value) => Consequence.success(value.assess(request, deadline.endNanos).toVector ->
            new OpenAiBoundedTaskInvoker(value, post, 1048576, Some(deadline)))
          case None => Consequence.success(Vector.empty[AiTaskCandidate] -> new AiTaskInvoker {
            def preflight(r: AiTaskRequest, c: AiTaskCandidate): Either[String, AiTaskInvocationCapability] = Left("No verified credit")
            def invoke(r: AiTaskRequest, c: AiTaskCandidate): AiTaskDispatch = throw new IllegalStateException("Unavailable fixture invoker called")
          })
        }
      }
    }
    val binding = new AiBoundedRecordBinding {
      val limits = AiBoundedRecordLimits(10000L, 0L, 65536)
      override private[ai] def genericRoutes = Some(Vector(
        AiGenericRoute(AiGenericRouteKind.VerifiedDaily, dailyBinding, "openai", 10000L),
        AiGenericRoute(AiGenericRouteKind.VerifiedComplimentaryMonthly, monthlyBinding, "openai", 10000L)))
      def prepare(request: AiTaskRequest, deadline: AiTaskDeadline)(using ExecutionContext)
          : Consequence[(Vector[AiTaskCandidate], AiTaskInvoker)] = Consequence.success(
        _prepare(authority, request, deadline).getOrElse(Vector.empty[AiTaskCandidate] -> new AiTaskInvoker {
          def preflight(r: AiTaskRequest, c: AiTaskCandidate): Either[String, AiTaskInvocationCapability] =
            throw new IllegalStateException("Unavailable fixture invoker called")
          def invoke(r: AiTaskRequest, c: AiTaskCandidate): AiTaskDispatch =
            throw new IllegalStateException("Unavailable fixture invoker called")
        }))

      override def prepareIncluded(request: AiTaskRequest, deadline: AiTaskDeadline)(using ExecutionContext)
          : Consequence[Option[(Vector[AiTaskCandidate], AiTaskInvoker)]] =
        Consequence.success(_prepare(included, request, deadline))

      private def _prepare(selected: Option[OpenAiTaskAllowanceAuthority], request: AiTaskRequest,
        deadline: AiTaskDeadline): Option[(Vector[AiTaskCandidate], AiTaskInvoker)] = selected.map { authority =>
        val candidates = authority.assess(request, deadline.endNanos).toVector
        candidates -> new OpenAiBoundedTaskInvoker(authority, post, 1048576, Some(deadline))
      }
    }
    new AiRunner {
      def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
        Consequence.operationInvalid("Unexpected generate")
      def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
        Consequence.operationInvalid("Unexpected chat")
      def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
        (if (req.metadata.get("ai.task.contract").contains("textus-ai.generic-dispatch.v1"))
          AiGenericRecordProtocol.runC(req, Some(binding))
        else AiBoundedRecordProtocol.runC(req, binding)).map { response => responses.add(response); response }
    }
  }
}
