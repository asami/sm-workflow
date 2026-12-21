/**
 * @since   Nov. 21, 2026
 *  version Nov. 30, 2026
 * @version Dec. 12, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId, ComponentCreate, ComponentDescriptor, ComponentOrigin}
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.cncf.processexecution.{GitBlobContent, GitPath}
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse, AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.protocol.Property
import org.goldenport.cncf.resource.{InMemoryUrlResourceProvider, ResourceAccessTestProfile, ResourceReference, ResourceUrlPolicy}
import java.nio.file.Path
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseApiReviewSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "The supplied API review byte bound" should {
    "give Step completion and focused re-review distinct purposes without changing the issued evidence" in {
      Given("original Step, focused Step, and Phase review packages")
      val completion = """{"kind":"ReviewStep","purpose":"Complete the Step","candidate":{"tree":"tree-1"},"checksReceipt":"check-1","contract":{},"reviewContext":{"priorReviews":[]}}"""
      val focused = """{"kind":"ReviewStep","purpose":"Re-review the Step","candidate":{"tree":"tree-2"},"checksReceipt":"check-2","contract":{},"reviewContext":{"priorReviews":[{"findings":["issue-1"]}]}}"""
      val phase = focused.replace("ReviewStep", "ReviewPhase")
      val limit = WorkflowAiDispatch.reviewMaximumBytes

      When("the shared caller instructions and supplied-provider prompts are prepared")
      val first = GoalPhaseApiReview.includedReviewPrompt(completion, limit).toOption.get._1
      val again = GoalPhaseApiReview.includedReviewPrompt(focused, limit).toOption.get._1
      val phaseprompt = GoalPhaseApiReview.includedReviewPrompt(phase, limit).toOption.get._1

      Then("each purpose directs reviewers to use applicable retained evidence and the provider prompt includes the guidance once")
      first should include ("Review the completed Step against its issued purpose")
      first should not include "Perform a focused Step re-review"
      again should include ("Perform a focused Step re-review of the current candidate")
      again should include ("each prior finding and its disposition")
      again should include ("Do not infer that a finding is resolved")
      val guidance = "Use applicable issued typed receipts, prior judgments, and retained issue summaries"
      val reviews = Vector((first, completion, GoalPhaseApiReview.stepReviewPurpose(focused = false)),
        (again, focused, GoalPhaseApiReview.stepReviewPurpose(focused = true)),
        (phaseprompt, phase, GoalPhaseApiReview.phaseReviewPurpose))
      for ((prompt, packet, purpose) <- reviews) {
        purpose should include (guidance)
        purpose should include ("When the typed receipts already answer the review question, reach the verdict using them even if original material is unavailable.")
        purpose should endWith ("Request missing original material only if it could materially change the review decision. ")
        prompt should include (purpose)
        prompt.indexOf(guidance) shouldBe prompt.lastIndexOf(guidance)
        prompt should include (GoalPhaseApiReview.reviewResultInstructions)
        prompt should endWith (packet)
      }
      val full = focused.replace("\"reviewContext\"", "\"review\"")
      GoalPhaseApiReview.includedReviewPrompt(full, limit).toOption.get._1 should include (
        "Perform a focused Step re-review")
      phaseprompt should not include "Perform a focused Step re-review"
      phaseprompt should include ("cross-Step interactions")
      phaseprompt should include ("Identify missing evidence")
    }

    "preserve the issued packet and bound the full included-review prompt by its UTF-8 size" in {
      Given("an included Step review whose supplied packet quotes a Japanese approval and has only a Phase condition")
      val packet = """{"kind":"ReviewStep","contract":{"effectiveAcceptance":{"conditions":[
        {"identity":"phase-ready","scope":"phase","required":true,"description":"The Phase is ready.","source":"adopted"}
      ]}},"approval":"承認済み"}"""
      val hardlimit = WorkflowAiDispatch.reviewMaximumBytes

      When("the runtime prepares the review prompt")
      val (prompt, requireacceptance) = GoalPhaseApiReview.includedReviewPrompt(packet, hardlimit)
        .fold(bytes => fail(s"Expected the prompt to fit, got $bytes bytes"), identity)
      val bytes = prompt.getBytes(UTF_8).length

      Then("the independent reviewer gets the verdict rules, scope and unmodified packet")
      requireacceptance shouldBe true
      prompt should startWith ("Independently review only the supplied package. Do not use tools or external context.")
      prompt should include ("return outcome insufficient-context, a brief summary and an empty findings array")
      prompt should include ("The outcome must be exactly \"accept\", \"repair\", or \"decision-needed\"")
      prompt should include ("acceptance.conditions must be an empty array")
      prompt should endWith (packet)

      When("the configured limit fits exactly, or excludes a single UTF-8 byte")
      val exact = GoalPhaseApiReview.includedReviewPrompt(packet, bytes)
      val rejected = GoalPhaseApiReview.includedReviewPrompt(packet, bytes - 1)

      Then("only the full fitting prompt can be sent")
      exact shouldBe Right((prompt, true))
      rejected shouldBe Left(bytes.toLong)

      When("a larger caller limit would exceed the hard cap")
      val approval = "承" * (hardlimit / 3 + 1)
      val oversized = packet.replace("承認済み", approval)
      val measured = bytes.toLong - packet.getBytes(UTF_8).length + oversized.getBytes(UTF_8).length
      val clamped = GoalPhaseApiReview.includedReviewPrompt(oversized, hardlimit * 2)

      Then("the actual UTF-8 length still prevents dispatch")
      clamped shouldBe Left(measured)
    }

    "refuse the public typed route when the component and its model mapping are unavailable for either compatibility flag" in {
      val packet = """{"kind":"ReviewStep","purpose":"Independent review","candidate":{"tree":"tree-1"},"contract":{},"checksReceipt":"checks-1"}"""
      val core = ActionCall.Core(null, ExecutionContext.create(), None, None)
      for (bounded <- Vector(None, Some(false), Some(true))) {
        val input = V.GoalPhaseApiReviewInput("session", "work", "attempt", "file:///tmp/review", bounded)
        GoalPhaseApiReview.runTypedReviewC(core, input, "continuation", packet, 512 * 1024).isSuccess shouldBe false
      }
    }
    "use the generic typed runner and preserve a completed or uncertain public review receipt" in {
      Given("a runner selected for the issued review with an acceptance report")
      val packet = """{"kind":"ReviewStep","purpose":"Independent review","candidate":{"tree":"tree-1"},"contract":{"acceptance":{}},"checksReceipt":"checks-1"}"""
      var uncertain = false
      var calls = 0
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          calls += 1
          req.metadata("ai.task.contract") shouldBe "textus-ai.generic-dispatch.v1"
          val binding = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          binding.get[String]("id").toOption shouldBe Some("attempt")
          binding.get[String]("workIdentity").toOption shouldBe Some("continuation")
          binding.get[String]("thinkingModel").toOption shouldBe Some("independent-technical-review")
          val supplier = req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
            .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
          val prompt = supplier.get().toOption.getOrElse(fail("Expected the included review prompt"))
          prompt should include ("For a review verdict, return acceptance")
          prompt should endWith (io.circe.parser.parse(packet).toOption.get.noSpaces)
          val facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> "attempt",
            "ai.task.thinking_model" -> "independent-technical-review", "ai.execution.provider" -> "openai", "ai.usage.reservation_basis" -> "verified-daily-reservation")
          if (uncertain) Consequence.success(AiRecordResponse(Record.empty, Some("gpt-6-terra"), facts ++
            Map("ai.task.disposition" -> "api-uncertain", "ai.task.reason" -> "provider-timeout")))
          else Consequence.success(AiRecordResponse(Record.dataAuto("outcome" -> "accept", "summary" -> "review",
            "findings" -> Vector.empty[String], "acceptance" -> Record.dataAuto("conditions" -> Vector.empty[String],
              "advisories" -> Vector.empty[String])), Some("gpt-6-terra"), facts ++
            Map("ai.task.disposition" -> "api-completed", "ai.usage.output_tokens" -> "7")))
        }
      }
      val providerid = ComponentId("org.example.TypedReviewFixture")
      val execution = ExecutionContext.create()
      val key = WorkflowAiThinkingPolicy._declaration
      val subsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "typed-review-config", version = None,
        configuration = ResolvedConfiguration(Configuration(Map.empty), ConfigurationTrace.empty),
        aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
      val factory = new SmWorkflowConfiguredComponentFactory(Vector(key, ThreeWorkflowRuntimeParameters.aiRoutingPolicy), Vector.empty,
        (_, _, _) => Consequence.success(Vector(SmWorkflowComponent.GoalPhaseStepReviewServiceService)))
      val id = SmWorkflowComponent.componentId
      val descriptor = ComponentDescriptor(name = Some(id.name), componentName = Some(id.name),
        version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(id))
      val missingSubsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "typed-review-missing", version = None,
        configuration = ResolvedConfiguration(Configuration(Map(key.name -> ConfigurationValue.ObjectValue(Map(
          "classification" -> ConfigurationValue.StringValue("lightweight-thinking"))))), ConfigurationTrace.empty),
        aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
      val missingComponent = factory.primaryFactory.createPrimaryC(ComponentCreate(missingSubsystem, ComponentOrigin.Builtin, Vector(descriptor))).toOption.get
      val missingSocket = new AiRunnerSocketSet {}
      missingComponent.withPort(Component.Port.input(missingSocket).orElse(missingComponent.port))
      missingSocket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "typed-review", ComponentInstanceId.default(providerid),
          capabilities = Set("textus-ai.generic-dispatch.v1"), isDefault = true))))
      val input = V.GoalPhaseApiReviewInput("session", "work", "attempt", "file:///tmp/review", Some(false))
      When("the review is submitted with a configured classification and no model mapping")
      val refused = GoalPhaseApiReview.runTypedReviewC(ActionCall.Core(null, execution, Some(missingComponent), None),
        input, "continuation", packet, 512 * 1024)
      Then("the runtime rejects the configuration before calling the provider")
      refused.isSuccess shouldBe false
      calls shouldBe 0

      Given("a component that can resolve the review model")
      val component = factory.primaryFactory.createPrimaryC(ComponentCreate(subsystem, ComponentOrigin.Builtin, Vector(descriptor))).toOption.get
      val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
        val created = new AiRunnerSocketSet {}
        component.withPort(Component.Port.input(created).orElse(component.port))
        created
      }
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "typed-review", ComponentInstanceId.default(providerid),
          capabilities = Set("textus-ai.generic-dispatch.v1"), isDefault = true))))
      val core = ActionCall.Core(null, execution, Some(component), None)

      When("the bound fits the packet but excludes the review instructions")
      val blocked = GoalPhaseApiReview.runTypedReviewC(core, input, "continuation", packet, packet.getBytes(UTF_8).length)
        .toOption.getOrElse(fail("Expected the pre-dispatch refusal"))
      Then("the producer is never called")
      blocked.status shouldBe "BLOCKED"
      calls shouldBe 0

      When("the complete prompt fits and the provider returns a valid typed acceptance")
      val complete = GoalPhaseApiReview.runTypedReviewC(core, input, "continuation", packet, 512 * 1024).toOption.get
      Then("the result retains the actual judgment and execution receipt")
      complete.status shouldBe "COMPLETED"
      complete.result.map(_.outcome) shouldBe Some("accept")
      complete.result.flatMap(_.acceptance).map(_.conditions.size) shouldBe Some(0)
      complete.model shouldBe Some("gpt-6-terra")
      complete.metadata.flatMap(_.getString("ai.task.disposition")) shouldBe Some("api-completed")

      When("the provider instead reports an uncertain dispatch")
      uncertain = true
      val pending = GoalPhaseApiReview.runTypedReviewC(core, input, "continuation", packet, 512 * 1024).toOption.get
      Then("the uncertain dispatch stays attributable")
      pending.status shouldBe "UNCERTAIN"
      pending.metadata.flatMap(_.getString("ai.task.disposition")) shouldBe Some("api-uncertain")
      pending.metadata.flatMap(_.getString("ai.usage.reservation_basis")) shouldBe Some("verified-daily-reservation")
      calls shouldBe 2
    }
    "retain the API review operation in normal deferred declarations without publishing it to MCP" in {
      val name = "runGoalPhaseApiReview"
      val generated = SmWorkflowComponent.GoalPhaseServiceService.operations.operations.toVector.find(x => java.util.Objects.equals(x.name, name)).getOrElse(fail("Expected generated operation"))
      val deferred = ThreeWorkflowLauncherAssembly.deferredDeclarations.find(x => "GoalPhaseService".equals(x.name)).getOrElse(fail("Expected deferred service"))
        .operations.operations.toVector.filter(x => java.util.Objects.equals(x.name, name))
      deferred.size shouldBe 1
      val deferredOperation = deferred.headOption.getOrElse(fail("Expected deferred operation"))
      deferredOperation.specification.request shouldBe generated.specification.request
      deferredOperation.specification.response shouldBe generated.specification.response
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should not contain ("GoalPhaseService." + name)
    }
    "request and enforce the exact review outcome vocabulary" in {
      // Both ordinary and included review schemas must pass the same typed
      // decoder used before a provider can be dispatched.
      WorkflowAiOutputSchema._read_c(GoalPhaseApiReview.schema).isSuccess shouldBe true
      WorkflowAiOutputSchema._read_c(GoalPhaseApiReview.includedReviewSchema).isSuccess shouldBe true
      val schema = io.circe.parser.parse(GoalPhaseApiReview.schema.toJsonStringC.toOption.getOrElse(fail("Expected successful result"))).toOption.getOrElse(fail("Expected successful result"))
      val missing = schema.hcursor.downField("properties").downField("missingEvidence")
      missing.get[String]("type").toOption shouldBe Some("object")
      missing.get[Boolean]("additionalProperties").toOption shouldBe Some(false)
      missing.get[Vector[String]]("required").toOption shouldBe
        Some(Vector("candidate", "continuation", "criterion", "checksReceipt", "firstLine", "lastLine"))
      schema.hcursor.downField("properties").downField("outcome").downField("enum").focus.flatMap(_.asArray).flatMap { values =>
        val strings = values.flatMap(_.asString)
        java.lang.Integer.compare(strings.size, values.size) match {
          case 0 => Some(strings)
          case _ => None
        }
      } shouldBe
        Some(Vector("accept", "repair", "decision-needed"))
      val deferral = schema.hcursor.downField("properties").downField("issueReport").downField("properties")
        .downField("deferredIssues").downField("items")
      deferral.downField("required").as[Vector[String]].toOption shouldBe Some(Vector("issueIdentity", "conditionIdentities"))
      GoalPhaseApiReview.reviewResultInstructions should include ("issueReport.deferredIssues")
      GoalPhaseApiReview.reviewResultInstructions should include ("do not use \"accepted\"")
      GoalPhaseApiReview.reviewResultInstructions should include ("Write newly authored review summaries, findings and rationales in English.")
      GoalPhaseApiReview.reviewResultInstructions should include ("Preserve quoted approvals and log excerpts verbatim in their original language; preserve typed values and evidence references exactly.")
      val facts = Map("ai.execution.provider" -> "ollama", "ai.usage.tokens" -> "42", "secret" -> "hidden")
      for (outcome <- Vector("accept", "repair", "decision-needed", "accepted", "Accept", "accept ")) {
        val record = Record.dataAuto("outcome" -> outcome, "summary" -> "review", "findings" -> Vector.empty[String])
        val result = GoalPhaseApiReview.providerResult("attempt", "continuation", record, Some("gpt-oss:20b"), facts)
        result.status shouldBe (if (Set("accept", "repair", "decision-needed")(outcome)) "COMPLETED" else "FAILED")
        val valid = Set("accept", "repair", "decision-needed")(outcome)
        result.result.map(_.outcome) shouldBe Option.when(valid)(outcome)
        result.providerRecord shouldBe Option.when(!valid)(record)
        if (!valid) {
          val wire = io.circe.parser.parse(result.toRecord().toJsonStringC.toOption.getOrElse(fail("Expected successful result"))).toOption.getOrElse(fail("Expected successful result"))
          val original = io.circe.parser.parse(record.toJsonStringC.toOption.getOrElse(fail("Expected successful result"))).toOption.getOrElse(fail("Expected successful result"))
          wire.hcursor.downField("providerRecord").focus shouldBe Some(original)
        }
        result.model shouldBe Some("gpt-oss:20b")
        result.provider shouldBe Some("ollama")
        val metadata = result.metadata.getOrElse(fail("Expected metadata")).toJsonStringC.toOption.getOrElse(fail("Expected successful result"))
        metadata should include ("ai.usage.tokens")
        metadata should not include ("secret")
      }
      val report = V.GoalPhaseIssueReport(
        Vector(V.GoalPhaseIssueDisposition("issue-1", "NOT_REVIEWED", "Wholly within the adopted deferral", None)),
        Vector(V.GoalPhaseIssueDeferral("issue-1", Vector("usage-contract"))))
      val response = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String],
        "issueReport" -> report.toRecord())
      val result = GoalPhaseApiReview.providerResult("attempt", "continuation", response, Some("gpt-oss:20b"), facts)
      result.status shouldBe "COMPLETED"
      result.result.flatMap(_.issueReport) shouldBe Some(report)
    }
    "require a typed report for issued criteria without losing the evidence request" in {
      Given("the issued Minutes.scala review and exactly one condition")
      val packet = """{"schema":"sm-workflow.supplied-review.v2","kind":"ReviewStep","continuationId":"work",
        "candidate":{"tree":"tree"},"checksReceipt":"checks",
        "contract":{"acceptance":{}},
        "coverage":{"groups":[{"criteria":["hours-to-minutes"],"paths":["src/main/scala/Minutes.scala"]}]}}"""
      val criteria = GoalPhaseApiReview.coverageCriteria(packet).getOrElse(fail("Expected issued criteria"))
      val resultSchema = GoalPhaseApiReview.nativeReviewSchema(criteria)
      WorkflowAiOutputSchema._read_c(resultSchema).isSuccess shouldBe true
      val jsonSchema = io.circe.parser.parse(resultSchema.toJsonStringC.toOption.get).toOption.get.hcursor
      jsonSchema.get[Vector[String]]("required").toOption shouldBe
        Some(Vector("outcome", "summary", "findings", "acceptance"))
      val items = jsonSchema.downField("properties").downField("acceptance").downField("properties")
        .downField("conditions").downField("items")
      items.downField("properties").downField("identity").get[Vector[String]]("enum").toOption shouldBe Some(criteria)
      items.get[Boolean]("additionalProperties").toOption shouldBe Some(false)
      GoalPhaseApiReview.nativeReviewSchema(Vector.empty) shouldBe GoalPhaseApiReview.includedReviewSchema

      When("the review request is rendered")
      val (prompt, required) = GoalPhaseApiReview.nativeReviewPrompt(packet, WorkflowAiDispatch.reviewMaximumBytes).toOption.get
      required shouldBe true
      prompt should include ("Do not copy the condition definitions.")
      prompt should include ("For insufficient-context use empty conditions and advisories arrays.")
      prompt should include ("Omit reviewFollowup unless outcome is decision-needed")
      prompt should endWith (packet)

      Then("a valid source request can carry an empty report, while a verdict cannot carry that request")
      val evidence = io.circe.parser.parse("""{"candidate":"tree","continuation":"work","criterion":"hours-to-minutes",
        "checksReceipt":"checks","path":"src/main/scala/Minutes.scala","blob":"","firstLine":1,"lastLine":4}""").toOption.get
      val base = io.circe.parser.parse("""{"outcome":"insufficient-context","summary":"Need source","findings":[],
        "acceptance":{"conditions":[],"advisories":[]}}""").toOption.get
      val source = base.mapObject(_.add("missingEvidence", evidence))
      GoalPhaseApiReview.reviewMissingSource(packet, source, "work", "tree", "checks").nonEmpty shouldBe true
      def convert(result: io.circe.Json): V.GoalPhaseApiReviewResult =
        GoalPhaseApiReview.providerResult("attempt", "work", GoalPhaseNativeMetadata.record(result), None, Map.empty,
          requireAcceptance = true, includedOnly = true)
      convert(base).status shouldBe "CONTEXT_INCOMPLETE"
      val valid = io.circe.parser.parse("""{"outcome":"accept","summary":"Review passed","findings":[],
        "acceptance":{"conditions":[{"identity":"hours-to-minutes","status":"satisfied","detail":"2 * 60 is 120."}],
        "advisories":[]}}""").toOption.get
      convert(valid).status shouldBe "COMPLETED"
      def rejected(result: io.circe.Json, reason: String): Unit = {
        val response = convert(result)
        response.status shouldBe "FAILED"
        response.metadata.flatMap(_.getString(GoalPhaseApiReview.publicRejectionReason)) shouldBe Some(reason)
      }
      rejected(valid.mapObject(_.remove("acceptance")), "missing-acceptance-report")
      rejected(valid.mapObject(_.add("missingEvidence", evidence)), "unexpected-missing-evidence")
      val followup = io.circe.Json.obj("kind" -> io.circe.Json.fromString("review-scope"))
      rejected(valid.mapObject(_.add("reviewFollowup", followup)), "invalid-public-record")
      convert(valid.mapObject(_.add("outcome", io.circe.Json.fromString("decision-needed"))
        .add("reviewFollowup", followup))).status shouldBe "COMPLETED"
    }

    "retain the original provider record when typed conversion fails" in {
      val record = Record.dataAuto("unexpected" -> "original provider content")
      val facts = Map("ai.execution.provider" -> "ollama", "ai.usage.tokens" -> "42", "secret" -> "hidden")
      val result = GoalPhaseApiReview.providerResult("attempt", "continuation", record, Some("gpt-oss:20b"), facts)
      result.status shouldBe "FAILED"
      result.result shouldBe None
      result.providerRecord shouldBe Some(record)
      result.model shouldBe Some("gpt-oss:20b")
      result.provider shouldBe Some("ollama")
      result.metadata.getOrElse(fail("Expected metadata")).toJsonStringC.toOption.getOrElse(fail("Expected successful result")) should not include ("secret")
      val wire = io.circe.parser.parse(result.toRecord().toJsonStringC.toOption.getOrElse(fail("Expected successful result"))).toOption.getOrElse(fail("Expected successful result"))
      val original = io.circe.parser.parse(record.toJsonStringC.toOption.getOrElse(fail("Expected successful result"))).toOption.getOrElse(fail("Expected successful result"))
      wire.hcursor.downField("providerRecord").focus shouldBe Some(original)
    }
    "retain a qualified reservation basis separately from measured usage and charges" in {
      val key = "ai.usage.reservation_basis"
      val facts = Map("ai.usage.total_tokens" -> "9", "ai.usage.allowance_admission" -> "verified-included")
      val record = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])
      val response = AiRecordResponse(record, Some("pinned"), facts)
      val review = GoalPhaseApiReview.providerResult("attempt", "continuation", record, response.model, facts)
      review.metadata.flatMap(_.getString("ai.usage.allowance_admission")) shouldBe Some("verified-included")
      review.metadata.flatMap(_.getAny("ai.usage.cost_microunits")) shouldBe None
      val compiler = GoalPhaseApiReview.boundedRecordEvidence(response).getOrElse(fail("Expected compiler evidence"))
      compiler.hcursor.get[String]("ai.usage.allowance_admission").toOption shouldBe Some("verified-included")
      compiler.hcursor.downField("ai.usage.cost_microunits").focus shouldBe None
      val unrecognized = response.copy(metadata = facts.updated("ai.usage.allowance_admission", "unverified"))
      GoalPhaseApiReview.boundedRecordEvidence(unrecognized).flatMap(
        _.hcursor.downField("ai.usage.allowance_admission").focus) shouldBe None

      val uncertain = Consequence.operationIllegal("ai.task.uncertain", "fixture").conclusion
      for (basis <- Vector("verified-daily-reservation", "verified-promotional-credit-reservation", "unverified")) {
        val metadata = facts.updated(key, basis)
        val expected = Option.when(basis != "unverified")(basis)
        val reviewWithBasis = GoalPhaseApiReview.providerResult("attempt", "continuation", record, response.model, metadata)
        reviewWithBasis.metadata.flatMap(_.getString(key)) shouldBe expected
        val compilerWithBasis = GoalPhaseApiReview.boundedRecordEvidence(response.copy(metadata = metadata))
          .getOrElse(fail("Expected compiler evidence"))
        compilerWithBasis.hcursor.get[String](key).toOption shouldBe expected
        compilerWithBasis.hcursor.get[String]("ai.usage.total_tokens").toOption shouldBe Some("9")
        compilerWithBasis.hcursor.downField("ai.usage.cost_microunits").focus shouldBe None
        val failed = uncertain.copy(observation = uncertain.observation.copy(properties = metadata))
        GoalPhaseApiReview.failureResult("attempt", "continuation", failed).metadata.flatMap(_.getString(key)) shouldBe expected
        GoalPhaseApiReview.boundedFailureEvidence(failed).flatMap(_.hcursor.get[String](key).toOption) shouldBe expected
      }
    }
    "retain bounded group and pre-dispatch exhaustion evidence for review and repair outcomes" in {
      // Given two independently attributed reservations and a prior exhausted group
      val record = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])
      val exhaustion = """[{"provider":"openai","model":"gpt-5.6-sol","modelGroup":"openai-daily-group-1","allocationProvenance":"operator-evidence-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","externalUsageProvenance":"external-evidence-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","externalUsageTokens":7,"providerInvoked":false}]"""
      exhaustion.length should be > 256
      val astraexhaustion = exhaustion.replace("gpt-5.6-sol", "gpt-6-astra")
      val base = Consequence.operationIllegal("ai.task.uncertain", "fixture").conclusion
      for ((model, group) <- Vector("gpt-5.6-sol" -> "openai-daily-group-1", "gpt-5.6-terra" -> "openai-daily-group-2")) {
        val facts = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> model,
          "ai.usage.model_group" -> group, "ai.usage.allocation_provenance" -> "operator-evidence",
          "ai.usage.external_provenance" -> "external-evidence", "ai.usage.external_tokens_bound" -> "7",
          "ai.usage.pre_dispatch_exhaustions" -> exhaustion, "ai.usage.reservation_basis" -> "verified-daily-reservation")
        val failure = base.copy(observation = base.observation.copy(properties = facts))
        // When the ordinary review and repair projections observe success or uncertainty
        val review = GoalPhaseApiReview.providerResult("attempt", "continuation", record, Some(model), facts)
        val failed = GoalPhaseApiReview.failureResult("attempt", "continuation", failure)
        val evidence = Vector(review.metadata, failed.metadata).map(_.flatMap(_.toJsonStringC.toOption)
          .flatMap(io.circe.parser.parse(_).toOption).getOrElse(fail("Expected review evidence"))) ++ Vector(
          GoalPhaseApiReview.boundedRecordEvidence(AiRecordResponse(record, Some(model), facts)),
          GoalPhaseApiReview.boundedFailureEvidence(failure)).map(_.getOrElse(fail("Expected repair evidence")))
        // Then exact group, provenance and known pre-dispatch outcome survive without a claimed cost
        evidence.foreach { json =>
          json.hcursor.get[String]("ai.usage.model_group").toOption shouldBe Some(group)
          json.hcursor.get[String]("ai.usage.allocation_provenance").toOption shouldBe Some("operator-evidence")
          json.hcursor.get[String]("ai.usage.external_tokens_bound").toOption shouldBe Some("7")
          json.hcursor.downField("ai.usage.pre_dispatch_exhaustions").downArray.get[Boolean]("providerInvoked").toOption shouldBe Some(false)
          json.hcursor.downField("ai.usage.cost_microunits").focus shouldBe None
        }
      }
      // Invalid, secret-bearing, crossed or oversized data cannot become retained evidence.
      for (bad <- Vector(exhaustion.replace("false", "true"), exhaustion.replace("gpt-5.6-sol", "gpt-5.6-terra"),
        astraexhaustion.replace("openai-daily-group-1", "openai-daily-group-2"),
        astraexhaustion.replace("gpt-6-astra", "gpt-6-astra-preview"),
        exhaustion.replace("operator-evidence", "sk-secret"), exhaustion.dropRight(1), "x" * 16385)) {
        val result = GoalPhaseApiReview.boundedRecordEvidence(AiRecordResponse(record, None,
          Map("ai.usage.pre_dispatch_exhaustions" -> bad)))
        result shouldBe None
      }
    }
    "attribute selected groups only to matching observed OpenAI models" in {
      // Given OpenAI delivery facts for the exact supported models and various crossed or missing facts.
      val record = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])
      val base = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-5.6-sol",
        "ai.usage.model_group" -> "openai-daily-group-1", "ai.usage.total_tokens" -> "9")
      val astra = base.updated("ai.execution.model", "gpt-6-astra")
      val examples = Vector(
        (base, Some("gpt-5.6-sol"), Some("openai-daily-group-1")),
        (base.updated("ai.execution.model", "gpt-5.6-terra").updated("ai.usage.model_group", "openai-daily-group-2"), Some("gpt-5.6-terra"), Some("openai-daily-group-2")),
        (astra, Some("gpt-6-astra"), Some("openai-daily-group-1")),
        (astra, Some("gpt-5.6-sol"), None),
        (astra.updated("ai.usage.model_group", "openai-daily-group-2"), Some("gpt-6-astra"), None),
        (astra.updated("ai.execution.model", "gpt-6-astra-preview"), Some("gpt-6-astra-preview"), None),
        (base.updated("ai.usage.model_group", "openai-daily-group-2"), Some("gpt-5.6-sol"), None),
        (base - "ai.execution.model", Some("gpt-5.6-sol"), None),
        (base - "ai.execution.provider", Some("gpt-5.6-sol"), None),
        (base.updated("ai.execution.provider", "other"), Some("gpt-5.6-sol"), None),
        (base, None, None),
        (base, Some("gpt-5.6-terra"), None))
      examples.foreach { case (facts, model, expected) =>
        // When the review and the bounded observation project the same provider facts.
        val review = GoalPhaseApiReview.providerResult("attempt", "continuation", record, model, facts)
        val evidence = GoalPhaseApiReview.boundedRecordEvidence(AiRecordResponse(record, model, facts)).get
        // Then each projection retains a group only for a matching model and preserves measured usage.
        review.metadata.flatMap(_.getString("ai.usage.model_group")) shouldBe expected
        evidence.hcursor.get[String]("ai.usage.model_group").toOption shouldBe expected
        evidence.hcursor.get[String]("ai.usage.total_tokens").toOption shouldBe Some("9")
      }
    }
    "retain only observed safe provider identity in failure and compiler evidence" in {
      val base = Consequence.operationIllegal("ai.task.uncertain", "fixture").conclusion
      def observed(properties: Map[String, String]) =
        base.copy(observation = base.observation.copy(properties = properties))
      val facts = Map("ai.execution.model" -> "actual-model", "ai.execution.provider" -> "openai",
        "ai.usage.untrusted" -> "secret", "untrusted-extra" -> "secret")
      val review = GoalPhaseApiReview.failureResult("attempt", "continuation", observed(facts))
      review.model shouldBe Some("actual-model")
      review.provider shouldBe Some("openai")
      val evidence = GoalPhaseApiReview.boundedFailureEvidence(observed(facts)).getOrElse(fail("Expected compiler evidence"))
      evidence.hcursor.get[String]("ai.execution.model").toOption shouldBe review.model
      evidence.hcursor.get[String]("ai.execution.provider").toOption shouldBe review.provider
      evidence.hcursor.downField("ai.usage.untrusted").focus shouldBe None
      evidence.hcursor.downField("untrusted-extra").focus shouldBe None
      for (bad <- Vector("", "bad\nvalue", "x" * 257)) {
        val invalid = observed(Map("ai.execution.model" -> bad, "ai.execution.provider" -> bad))
        val result = GoalPhaseApiReview.failureResult("attempt", "continuation", invalid)
        result.model shouldBe None
        result.provider shouldBe None
        GoalPhaseApiReview.boundedFailureEvidence(invalid) shouldBe None
      }
      val absent = GoalPhaseApiReview.failureResult("attempt", "continuation", observed(Map.empty))
      absent.model shouldBe None
      absent.provider shouldBe None
    }
    "retain only closed failure diagnostics without inventing provider facts" in {
      def wire(c: org.goldenport.Conclusion): String = {
        val result = GoalPhaseApiReview.failureResult("attempt", "continuation", c)
        result.status shouldBe "UNCERTAIN"
        result.message shouldBe "Provider call did not return a usable result"
        result.provider shouldBe None
        result.toRecord().toJsonStringC.toOption.getOrElse(fail("Expected successful result"))
      }
      val http = wire(Consequence.serviceUnavailable("AI provider request failed: category=rate_limited status=429").conclusion)
      http should include ("rate_limited")
      http should include ("429")
      http should include ("taxonomyCategory")
      val timeout = wire(Consequence.serviceUnavailable("private token sk-secret", "https://secret.example", new java.net.SocketTimeoutException("secret detail")).conclusion)
      timeout should include ("timeout")
      timeout should not include ("sk-secret")
      timeout should not include ("secret.example")
      timeout should not include ("providerStatus")
      val opaque = wire(Consequence.serviceUnavailable("AI provider request failed: category=timeout status=504 token=sk-secret").conclusion)
      opaque should not include ("providerStatus")
      opaque should not include ("providerCategory")
      opaque should not include ("causeKind")
      opaque should not include ("sk-secret")
      val badStatus = wire(Consequence.serviceUnavailable("AI provider request failed: category=timeout status=999").conclusion)
      badStatus should not include ("providerStatus")
    }
    "omit absent and invalid HTTP evidence while preserving empty body text" in {
      val record = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])
      def metadata(values: Map[String, String]): Option[io.circe.Json] =
        GoalPhaseApiReview.providerResult("attempt", "continuation", record, None, values).metadata.map { value =>
          io.circe.parser.parse(value.toJsonStringC.toOption.getOrElse(fail("Expected metadata"))).toOption.getOrElse(fail("Expected JSON"))
        }
      metadata(Map.empty) shouldBe None
      val invalid = Map("ai.provider.http.status" -> "600", "ai.provider.http.request-id" -> "req_bad!",
        "ai.provider.http.body" -> ("あ" * 349526), "ai.provider.http.body-omitted" -> "other",
        "ai.provider.http.header" -> "secret")
      metadata(invalid) shouldBe None
      val empty = metadata(Map("ai.provider.http.body" -> "")).getOrElse(fail("Expected empty body"))
      empty.hcursor.downField("providerHttp").downField("body").as[String].toOption shouldBe Some("")
      val base = Consequence.serviceUnavailable("fixture").conclusion
      val conclusion = base.copy(observation = base.observation.copy(properties = invalid))
      val failed = GoalPhaseApiReview.failureResult("attempt", "continuation", conclusion)
      val json = io.circe.parser.parse(failed.metadata.getOrElse(fail("Expected diagnostics")).toJsonStringC.toOption.getOrElse(fail("Expected JSON")))
        .toOption.getOrElse(fail("Expected JSON"))
      json.hcursor.downField("providerHttp").focus shouldBe None
    }
    "retain refusal causes without replaying an uncertain provider effect" in {
      val quota = Consequence.serviceUnavailable("AI provider request failed: category=quota_exhausted status=429").conclusion
      val unknown = Consequence.serviceUnavailable("opaque failure").conclusion
      val policy = Consequence.operationIllegal("ai.cost-budget", "denied").conclusion
      GoalPhaseApiReview.observedFailureCause(quota) shouldBe GoalPhaseRuntimeRepairControl.FailureCause.QuotaOrRefusal
      GoalPhaseApiReview.observedFailureCause(policy) shouldBe GoalPhaseRuntimeRepairControl.FailureCause.QuotaOrRefusal
      GoalPhaseApiReview.observedFailureCause(unknown) shouldBe GoalPhaseRuntimeRepairControl.FailureCause.Unknown
      val uncertain = GoalPhaseApiReview.classifiedFailureEvidence(quota, uncertain = true).hcursor
      uncertain.get[String]("failureCause").toOption shouldBe Some("QuotaOrRefusal")
      uncertain.get[String]("remedy").toOption shouldBe Some("RetainRecovery")
      GoalPhaseApiReview.classifiedFailureEvidence(policy, uncertain = false).hcursor.get[String]("remedy").toOption shouldBe
        Some("RequestClarification")
    }
    "recognize only typed budget policy refusals" in {
      for (reason <- Vector("ai.input-budget", "ai.cost-budget")) {
        val failure = Consequence.operationIllegal(reason, "budget refused")
        GoalPhaseApiReview.blockedReason(failure.conclusion) shouldBe Some(reason)
      }
      GoalPhaseApiReview.blockedReason(Consequence.operationIllegal("provider", "ai.input-budget").conclusion) shouldBe None
      GoalPhaseApiReview.blockedReason(Consequence.stateConflict("ai.cost-budget").conclusion) shouldBe None
      GoalPhaseApiReview.blockedReason(Consequence.operationIllegal("ai.input-budget.extra", "denied").conclusion) shouldBe None
    }
    "bind bounded reviews to an advertised producer and the exact issued task" in {
      Given("one legacy runner and one producer advertising the bounded-task capability")
      val execution = ExecutionContext.create()
      val input = V.GoalPhaseApiReviewInput("session", "work:exact", "attempt", "file:///package", Some(true))
      var calls = 0
      var captured: Option[AiRecordRequest] = None
      var metadata = Map.empty[String, String]
      var model: Option[String] = Some("actual-model")
      var terminal: Option[String] = None
      var report = Option.empty[Record]
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = Consequence.operationInvalid("unexpected")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = Consequence.operationInvalid("unexpected")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          calls += 1
          captured = Some(req)
          terminal match {
            case Some(operation) =>
              val failed = Consequence.operationIllegal(operation, "provider outcome").conclusion
              Consequence.Failure(failed.copy(observation = failed.observation.copy(properties =
                failed.observation.properties ++ metadata)))
            case None =>
              val result = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])
              val returned = report.fold(result)(value => result.appendField("acceptance", value))
              Consequence.success(AiRecordResponse(returned, model, metadata))
          }
        }
      }
      val providerid = ComponentId("org.example.BoundedReviewFixture")
      val legacy = new AiRunnerSocketSet {}
      legacy.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "legacy", ComponentInstanceId.default(providerid), isDefault = true))))
      val bounded = new AiRunnerSocketSet {}
      bounded.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "bounded", ComponentInstanceId.default(providerid), capabilities = Set("textus-ai.bounded-task.v1"), isDefault = true))))
      def run(socket: AiRunnerSocketSet, packet: String = "package"): V.GoalPhaseApiReviewResult =
        GoalPhaseApiReview.reviewWithSocketC(Some(socket), true, input, "continuation", packet)(using execution)
          .toOption.getOrElse(fail("Expected transport result"))
      When("only the legacy runner is available")
      Then("selection is unavailable without invoking that runner")
      run(legacy).status shouldBe "UNAVAILABLE"
      calls shouldBe 0
      When("the advertised producer echoes the task binding and reports its actual provider and model")
      metadata = Map("ai.task.contract" -> "textus-ai.bounded-task.v1", "ai.task.id" -> "attempt",
        "ai.task.continuation" -> "continuation", "ai.task.input-reference" -> "work:exact", "ai.execution.provider" -> "openai")
      run(bounded).status shouldBe "COMPLETED"
      val request = captured.getOrElse(fail("Expected request"))
      request.metadata shouldBe (metadata - "ai.execution.provider" + ("ai.task.kind" -> "independent-review"))
      request.requirement.provider shouldBe Some("openai")
      request.requirement.tools shouldBe empty
      request.properties should contain (Property("ai.record.retry-limit", "0", None))
      When("the ordinary bounded review receives an attributed OpenAI group")
      for ((selectedmodel, group) <- Vector("gpt-5.6-sol" -> "openai-daily-group-1",
        "gpt-6-astra" -> "openai-daily-group-1", "gpt-5.6-terra" -> "openai-daily-group-2")) {
        model = Some(selectedmodel)
        metadata = metadata.updated("ai.usage.model_group", group).updated("ai.execution.model", selectedmodel)
        val selected = run(bounded)
        selected.status shouldBe "COMPLETED"
        selected.model shouldBe Some(selectedmodel)
        selected.metadata.flatMap(_.getString("ai.usage.model_group")) shouldBe Some(group)
      }
      metadata = metadata - "ai.usage.model_group" - "ai.execution.model"
      model = Some("actual-model")
      When("any task binding is missing or mismatched, or actual execution identity is absent")
      val matching = metadata
      for (key <- Vector("ai.task.contract", "ai.task.id", "ai.task.continuation", "ai.task.input-reference", "ai.execution.provider")) {
        metadata = matching - key
        val missing = run(bounded)
        missing.status shouldBe "UNCERTAIN"
        missing.result shouldBe None
        missing.providerRecord shouldBe None
        metadata = matching.updated(key, if (key == "ai.execution.provider") "" else "crossed")
        run(bounded).status shouldBe "UNCERTAIN"
      }
      metadata = matching
      model = None
      val unqualified = run(bounded)
      Then("unqualified results cannot complete or expose the provider record")
      unqualified.status shouldBe "UNCERTAIN"
      unqualified.result shouldBe None
      unqualified.providerRecord shouldBe None

      When("the producer declines or refuses its allowance before dispatch")
      terminal = Some("ai.task.declined")
      metadata = matching.updated("ai.usage.pre_dispatch_exhaustions",
        """[{"provider":"openai","model":"gpt-6-astra","modelGroup":"openai-daily-group-1","allocationProvenance":"allocation","externalUsageProvenance":"external","externalUsageTokens":7,"providerInvoked":false}]""")
      val declined = run(bounded)
      declined.status shouldBe "DECLINED"
      val declinedfacts = declined.metadata.flatMap(_.toJsonStringC.toOption).flatMap(io.circe.parser.parse(_).toOption)
        .getOrElse(fail("Expected pre-dispatch evidence"))
      declinedfacts.hcursor.downField("ai.usage.pre_dispatch_exhaustions").downArray.get[Boolean]("providerInvoked").toOption shouldBe Some(false)
      val refusalkey = "ai.usage.allowance_refusal"
      val prior = metadata
      val refusals = Vector("ai.task.declined" -> "no-verified-candidate", "ai.task.declined" -> "known-exhausted",
        "ai.task.declined" -> "unknown", "ai.task.uncertain" -> "known-exhausted").map { (operation, reason) =>
        terminal = Some(operation)
        metadata = prior.updated(refusalkey, reason)
        run(bounded).metadata.flatMap(_.getString(refusalkey))
      }
      refusals shouldBe Vector(Some("no-verified-candidate"), Some("known-exhausted"), None, None)
      metadata = prior
      terminal = Some("ai.cost-budget")
      val refused = run(bounded)
      refused.status shouldBe "BLOCKED"
      refused.message shouldBe "ai.cost-budget"
      refused.result shouldBe None
      val refusedfacts = refused.metadata.flatMap(_.toJsonStringC.toOption).flatMap(io.circe.parser.parse(_).toOption)
        .getOrElse(fail("Expected bounded refusal evidence"))
      val exhausted = refusedfacts.hcursor.downField("ai.usage.pre_dispatch_exhaustions").downArray
      exhausted.get[String]("model").toOption shouldBe Some("gpt-6-astra")
      exhausted.get[String]("modelGroup").toOption shouldBe Some("openai-daily-group-1")
      exhausted.get[Boolean]("providerInvoked").toOption shouldBe Some(false)

      Then("the compiler path receives the original conclusion for each nonstart")
      val task = GoalPhaseApiReview.BoundedRecordTask("compiler-repair", "attempt", "continuation",
        "work:exact", "prompt", Record.dataAuto("type" -> "object"))
      for (operation <- Vector("ai.task.declined", "ai.cost-budget")) {
        terminal = Some(operation)
        var nonstart = Option.empty[org.goldenport.Conclusion]
        val result = GoalPhaseApiReview.boundedRecord(runner, task,
          conclusion => nonstart = Some(conclusion), conclusion => nonstart = Some(conclusion))(using execution)
        if (operation == "ai.task.declined") result shouldBe GoalPhaseApiReview.BoundedRecordResult.Declined
        else result shouldBe GoalPhaseApiReview.BoundedRecordResult.Blocked("ai.cost-budget")
        val observed = nonstart.flatMap(GoalPhaseApiReview.boundedFailureEvidence).getOrElse(fail("Expected nonstart evidence"))
        observed.hcursor.downField("ai.usage.pre_dispatch_exhaustions").downArray.get[Boolean]("providerInvoked").toOption shouldBe Some(false)
      }

      When("a retained strategic attempt requests the exact daily Astra route")
      terminal = None
      model = Some("gpt-6-astra")
      metadata = Map("ai.task.contract" -> "textus-ai.bounded-task.v1", "ai.task.id" -> "strategy-attempt",
        "ai.task.continuation" -> "strategy-continuation", "ai.task.input-reference" -> "work:strategy",
        "ai.task.allowance-mode" -> "verified-daily", "ai.execution.provider" -> "openai", "ai.usage.reservation_basis" -> "verified-daily-reservation")
      val strategy = GoalPhaseApiReview.BoundedRecordTask("strategic-design", "strategy-attempt", "strategy-continuation",
        "work:strategy", "prompt", Record.dataAuto("type" -> "object"), Some("gpt-6-astra"))
      GoalPhaseApiReview.boundedRecord(runner, strategy)(using execution)
        .isInstanceOf[GoalPhaseApiReview.BoundedRecordResult.Completed] shouldBe true
      captured.get.requirement.model shouldBe Some("gpt-6-astra")
      GoalPhaseApiReview.boundedRecord(runner, strategy.copy(executionClass = Some("advanced-thinking")))(using execution)
      captured.get.requirement.executionClass.map(_.id) shouldBe Some("advanced-thinking")
      captured.get.metadata("ai.task.kind") shouldBe "strategic-design"
      captured.get.metadata("ai.task.allowance-mode") shouldBe "verified-daily"
      val ordinary = GoalPhaseApiReview.BoundedRecordTask("independent-review", "review-attempt", "review-continuation",
        "work:review", "prompt", Record.dataAuto("type" -> "object"))
      ordinary.binding.contains("ai.task.allowance-mode") shouldBe false
      metadata = metadata.updated("ai.usage.reservation_basis", "verified-promotional-credit-reservation")
      GoalPhaseApiReview.boundedRecord(runner, strategy)(using execution)
        .isInstanceOf[GoalPhaseApiReview.BoundedRecordResult.Unbound] shouldBe true
      metadata = metadata - "ai.usage.reservation_basis"
      GoalPhaseApiReview.boundedRecord(runner, strategy)(using execution)
        .isInstanceOf[GoalPhaseApiReview.BoundedRecordResult.Unbound] shouldBe true
      model = Some("different-model")
      metadata = metadata.updated("ai.usage.reservation_basis", "verified-daily-reservation")
      GoalPhaseApiReview.boundedRecord(runner, strategy)(using execution)
        .isInstanceOf[GoalPhaseApiReview.BoundedRecordResult.Unbound] shouldBe true

      When("the producer reports a final failure or an uncertain dispatch")
      metadata = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "observed-model",
        "ai.provider.http.request-id" -> "req_terminal_fixture", "untrusted-extra" -> "secret",
        "ai.usage.total_tokens" -> "7", "ai.usage.total_tokens_source" -> "observed")
      terminal = Some("ai.task.failed")
      val failed = run(bounded)
      failed.status shouldBe "FAILED"
      failed.provider shouldBe Some("openai")
      failed.model shouldBe Some("observed-model")
      failed.result shouldBe None
      val receipt = failed.metadata.flatMap(_.toJsonStringC.toOption).flatMap(io.circe.parser.parse(_).toOption)
        .getOrElse(fail("Expected retained provider failure facts"))
      receipt.hcursor.get[String]("ai.usage.total_tokens").toOption shouldBe Some("7")
      receipt.hcursor.get[String]("ai.execution.model").toOption shouldBe Some("observed-model")
      receipt.hcursor.downField("untrusted-extra").focus shouldBe None
      receipt.hcursor.downField("providerHttp").get[String]("requestId").toOption shouldBe Some("req_terminal_fixture")
      terminal = Some("ai.task.uncertain")
      val uncertain = run(bounded)
      uncertain.status shouldBe "UNCERTAIN"
      uncertain.provider shouldBe Some("openai")
      uncertain.model shouldBe Some("observed-model")

      When("the configured Plan contains only a Phase condition for this Step review")
      metadata = matching
      model = Some("actual-model")
      terminal = None
      val packet = """{"kind":"ReviewStep","contract":{"effectiveAcceptance":{"conditions":[
        {"identity":"phase-ready","scope":"phase","required":true,"description":"The Phase is ready.","source":"adopted"}
      ]}}}"""
      val missingReport = run(bounded, packet)
      missingReport.status shouldBe "FAILED"
      missingReport.result shouldBe None
      val submitted = captured.getOrElse(fail("Expected acceptance-bound request"))
      val required = submitted.schema.toJsonStringC.toOption.flatMap(io.circe.parser.parse(_).toOption)
        .flatMap(_.hcursor.get[Vector[String]]("required").toOption).getOrElse(fail("Expected schema requirements"))
      required should contain ("acceptance")
      submitted.prompt should include ("even when no conditions apply")
      submitted.prompt should include ("acceptance.conditions must be an empty array")
      report = Some(Record.dataAuto("conditions" -> Vector.empty[Record], "advisories" -> Vector.empty[String]))
      val completed = run(bounded, packet)
      completed.status shouldBe "COMPLETED"
      completed.result.flatMap(_.acceptance).map(_.conditions.size) shouldBe Some(0)
      captured.getOrElse(fail("Expected Step completion request")).prompt should include (
        "Review the completed Step against its issued purpose")
      val rereview = packet.dropRight(1) + ",\"reviewContext\":{\"priorReviews\":[{\"findings\":[\"prior finding\"]}]}}"
      val rereviewResult = run(bounded, rereview)
      rereviewResult.status shouldBe "COMPLETED"
      rereviewResult.result.flatMap(_.acceptance).map(_.conditions.size) shouldBe Some(0)
      val rereviewPrompt = captured.getOrElse(fail("Expected focused re-review request")).prompt
      rereviewPrompt should include ("Perform a focused Step re-review")
      rereviewPrompt should include ("prior finding")
      run(bounded, packet.replace("ReviewStep", "ReviewPhase"))
      captured.getOrElse(fail("Expected Phase review request")).prompt should include (
        "Only these condition identities may appear in acceptance.conditions for this issued review: [\"phase-ready\"]")
    }
    "bind a native included request to the actual OpenAI allowance response" in {
      Given("a bounded runner that echoes the request binding with its observed allowance")
      val execution = ExecutionContext.create()
      val basis = "ai.usage.reservation_basis"
      val provider = "ai.execution.provider"
      val contract = "textus-ai.bounded-included-task.v1"
      var output = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])
      var facts = Map(provider -> "openai", basis -> "verified-daily-reservation")
      var missing = Option.empty[String]
      var refusal = Option.empty[String]
      var captured = Option.empty[AiRecordRequest]
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          captured = Some(req)
          refusal match {
            case Some(value) => Consequence.operationIllegal(value, "fixture")
            case None => Consequence.success(AiRecordResponse(output, Some("actual-model"),
              missing.fold(req.metadata ++ facts)(key => (req.metadata ++ facts) - key)))
          }
        }
      }
      val socket = new AiRunnerSocketSet {}
      val instance = ComponentInstanceId.default(ComponentId("org.example.IncludedReviewFixture"))
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner, SpiMemberMetadata("ai-runner", "bounded",
        instance, capabilities = Set("textus-ai.bounded-task.v1"), isDefault = true))))
      val input = V.GoalPhaseApiReviewInput("session", "work:exact", "attempt", "file:///unused", None)
      def _run_(): V.GoalPhaseApiReviewResult =
        GoalPhaseApiReview.reviewWithSocketC(Some(socket), false, input, "continuation", "packet", includedOnly = true)(using execution)
          .toOption.getOrElse(fail("Expected included transport result"))

      When("an included review first sees only the legacy bounded capability")
      val legacy = _run_()
      Then("the legacy runner is never called for the included request")
      legacy.status shouldBe "UNAVAILABLE"
      captured shouldBe None

      When("the producer advertises the included contract explicitly")
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner, SpiMemberMetadata("ai-runner", "included",
        instance, capabilities = Set(contract), isDefault = true))))
      var observed = Option.empty[Record]
      val correction = "Use only the issued condition IDs."
      val daily = GoalPhaseApiReview.reviewWithSocketC(Some(socket), false, input, "continuation", "packet",
        includedOnly = true, verifiedDaily = true, observeReturned = record => observed = Some(record),
        priorCorrection = Some(correction))(using execution).toOption.get
      val request = captured.getOrElse(fail("Expected the bounded request"))
      Then("the exact binding and its verified allowance fact are retained")
      daily.status shouldBe "COMPLETED"
      daily.metadata.flatMap(_.getString(basis)) shouldBe Some("verified-daily-reservation")
      daily.metadata.flatMap(_.getString("ai.task.kind")) shouldBe Some("independent-review")
      observed shouldBe Some(output)
      request.prompt should include (correction)
      request.prompt shouldBe GoalPhaseApiReview.includedReviewPrompt("packet", WorkflowAiDispatch.reviewMaximumBytes,
        Some(correction)).toOption.get._1
      request.requirement.provider shouldBe Some("openai")
      request.metadata shouldBe Map("ai.task.contract" -> contract, "ai.task.id" -> "attempt",
        "ai.task.continuation" -> "continuation", "ai.task.input-reference" -> "work:exact",
        "ai.task.kind" -> "independent-review", "ai.task.allowance-mode" -> "verified-daily")
      facts = facts.updated(basis, "verified-promotional-credit-reservation")
      val promotional = _run_()
      promotional.status shouldBe "COMPLETED"
      promotional.metadata.flatMap(_.getString(basis)) shouldBe Some("verified-promotional-credit-reservation")

      When("the included reviewer reports missing context with the exact nonverdict shape")
      output = Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "Need the dependency interface",
        "findings" -> Vector.empty[String])
      val incomplete = _run_()
      Then("the provider and allowance are retained without emitting a business verdict or body")
      incomplete.status shouldBe "CONTEXT_INCOMPLETE"
      incomplete.result shouldBe None
      incomplete.providerRecord shouldBe None
      incomplete.metadata.flatMap(_.getString(basis)) shouldBe Some("verified-promotional-credit-reservation")
      request.prompt should include ("insufficient-context")
      output = Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "Need source",
        "findings" -> Vector("This is not a nonverdict"))
      _run_().status shouldBe "FAILED"
      output = Record.dataAuto("outcome" -> "accept", "summary" -> "review", "findings" -> Vector.empty[String])

      When("execution or allowance is missing, crossed or paid")
      val matching = facts
      for ((key, value) <- Vector(provider -> "other", basis -> "authorized-paid", basis -> "unverified",
        "ai.usage.allowance_admission" -> "authorized-paid")) {
        facts = matching.updated(key, value)
        val response = _run_()
        response.status shouldBe "UNCERTAIN"
        response.result shouldBe None
      }
      facts = matching
      for (key <- Vector(basis, provider, "ai.task.kind", "ai.task.continuation", "ai.task.contract")) {
        missing = Some(key)
        _run_().status shouldBe "UNCERTAIN"
      }
      missing = None
      refusal = Some("ai.cost-budget")
      _run_().status shouldBe "BLOCKED"
      refusal = Some("ai.task.uncertain")
      _run_().status shouldBe "UNCERTAIN"
    }
    "decline an oversized UTF-8 package before looking up review material" in {
      GoalPhaseApiReview.packageC("あ" * 200000, null, "sm-workflow-work:fixture", 512 * 1024).toOption shouldBe Some(false)
    }
    "decline a bounded acquisition refusal without invoking the provider and retain other failures" in {
      val url = "file:///private/tmp/review-package.json"
      val reference = ResourceReference.parseC(url).toOption.getOrElse(fail("Expected successful result"))
      val text = "{\"content\":\"日本\"}"
      val context = ExecutionContext.withResourceAccessTestProfile(ExecutionContext.create(), ResourceAccessTestProfile(
        urlPolicy = ResourceUrlPolicy(fileRoots = Vector(Path.of("/private/tmp"))),
        urlProviders = Vector(new InMemoryUrlResourceProvider("file", Map(url -> text)))))
      val input = V.GoalPhaseApiReviewInput("session", "work", "attempt", url, None)
      var invoked = false
      def run(s: String): Consequence[V.GoalPhaseApiReviewResult] = {
        invoked = true
        Consequence.stateConflict("provider must not run")
      }
      val size = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
      val declined = GoalPhaseApiReview.acquireAndReviewC(context, reference, size - 1, null, input, "continuation", run)
      declined.toOption.map(_.status) shouldBe Some("DECLINED")
      invoked shouldBe false
      val missing = ResourceReference.parseC("file:///private/tmp/missing.json").toOption.getOrElse(fail("Expected successful result"))
      GoalPhaseApiReview.acquireAndReviewC(context, missing, size, null, input, "continuation", run).isFaillure shouldBe true
      invoked shouldBe false
    }
    "derive compact check facts and keep issue evidence references" in {
      import io.circe.Json
      Given("a retained check and a long issue summary with supplementary characters and line breaks")
      val check = io.circe.parser.parse("""[{"identity":"test","termination":"exited","exitCode":0,"sbt":{"outcome":"succeeded"},"stdout":"large"}]""").toOption.getOrElse(fail("Expected successful result"))
      val summary = "Compilation rejected the selected package.\n" + ("保持した詳細🙂\n" * 220) + "Final diagnostic line."
      val issue = Json.obj("summary" -> Json.fromString(summary), "identity" -> Json.fromString("issue-1"),
        "source" -> Json.fromString("REVIEW"), "status" -> Json.fromString("OPEN"))
      val reference = Json.fromString("actual:receipt")
      val withreference = issue.mapObject(_.add("evidenceReference", reference))
      def _state_(row: Json): Json = Json.obj("issues" -> Json.arr(row))

      When("the review package projects the retained check and both issue variants")
      val facts = GoalPhaseApiReview.checkFacts(check).getOrElse(fail("Expected check facts"))
      val projected = GoalPhaseApiReview.compactIssues(_state_(withreference))
      val withoutreference = GoalPhaseApiReview.compactIssues(_state_(issue))

      Then("the issue preserves its complete summary and binding with or without the original reference")
      facts.hcursor.downN(0).downField("exitCode").focus.flatMap(_.asNumber).flatMap(_.toInt) shouldBe Some(0)
      facts.noSpaces should not include "stdout"
      GoalPhaseApiReview.reviewResultInstructions should include ("RECURRING requires a unique 1-based findingOrdinal")
      projected shouldBe Some(_state_(withreference))
      withoutreference shouldBe Some(_state_(issue))
      GoalPhaseApiReview.compactIssues(_state_(issue), legacyMarker = true) shouldBe None
    }
    "decline duplicate JSON keys before inspecting issued work" in {
      GoalPhaseApiReview.packageC("{\"schema\":1,\"schema\":2}", null, "sm-workflow-work:fixture", 512 * 1024).toOption shouldBe Some(false)
    }
    "accept the wire package with projected checks and decline crossed evidence and instructions" in {
      val resource = "sm-workflow-work:fixture"
      val candidate = V.GoalPhaseNativeSnapshot("head", "tree")
      val sbt = V.WorkflowSbtValidationFacts("test", "succeeded", None, None, None)
      val check = V.GoalPhaseNativeCheckReceipt("test", "exited", Some(0), "x" * 600000, "", Some(sbt), None, None)
      val originalText = "承認します。 ログ: 接続成功"
      val diff = "diff --git a/code b/code\nindex 0123456..abcdef0 100644\n--- a/code\n+++ b/code\n" +
        s"@@ -1 +1 @@\n-before\n+$originalText\n"
      val review = V.GoalPhaseNativeReviewContext(Vector("code"), diff, Vector(check), None,
        Vector.empty, Vector.empty, Vector.empty, None, None)
      val plan = V.GoalPhaseOrderedPlan("plan", "1", "phase", "repo",
        Vector(V.GoalPhaseOrderedStep("step", "review change", Vector("code"), Vector.empty, Vector.empty, None, None)), Vector.empty,
        10, None, None, Vector.empty, None, None, None, None, None)
      val work = V.GoalPhaseWorkView("ReviewStep", "review change", Some("step"), plan, candidate, Vector.empty,
        Some(candidate), Some("checks:1"), None, Some(review), None, None, None, None, None, None, Vector.empty, None, None, None)
      val disposition = Record.dataAuto("placement" -> "DELEGATED", "independence" -> "REQUIRED")
      val context = V.WorkflowIssuedWorkContext("review", "schema", Record.empty, "session", "continuation", "1",
        "submitGoalPhaseWorkResult", Record.empty, None, Some("GoalPhaseWorkResult"),
        Record.dataAuto("summary" -> "Apply the plan"), Record.empty, Record.empty, Record.empty,
        Record.dataAuto("disposition" -> disposition))
      val actual = NativeWorkflowOperationOutput.goalWait("session", "fixture", "fixture")
        .copy(kind = "Request", work = Some(work), issuedWorkContext = Some(context))
      val packet = """{
        "schema":"sm-workflow.supplied-review.v1","workResource":"sm-workflow-work:fixture",
        "continuationId":"continuation","resultType":"GoalPhaseWorkResult","kind":"ReviewStep","purpose":"review change",
        "candidate":{"head":"head","tree":"tree"},"checksReceipt":"checks:1",
        "review":{"diff":DIFF_PLACEHOLDER,"changedPaths":["code"],"checks":[
          {"identity":"test","termination":"exited","exitCode":0,"sbt":{"kind":"test","outcome":"succeeded"}}]},
        "contract":{"selectedPlan":PLAN_PLACEHOLDER,"stepIdentity":"step","effectiveAcceptance":null,"acceptance":null,"purposeRepair":null,
          "issues":null,"repairDirective":null,"releaseRepairContract":null,"instructions":"Apply the plan",
          "requiredFacts":null,"completion":{},"evidence":{}},
        "reviewContext":{"metadata":[],"priorReviews":[],"dependencyValidations":[],"triageJudgment":null,"qualification":null},
        "files":[{"name":"spec","content":"actual requirements"}],"completenessSource":"selected fixture inputs"
      }"""
      val boundPacket = packet.replace("PLAN_PLACEHOLDER", plan.toRecord().toJsonStringC.toOption.getOrElse(fail("Expected successful result")))
        .replace("DIFF_PLACEHOLDER", io.circe.Json.fromString(diff).noSpaces)
      val reviewPacket = boundPacket.replace("actual requirements", originalText)
      val url = "file:///private/tmp/spi-review-package.json"
      val invalidUrl = "file:///private/tmp/spi-review-invalid.json"
      val execution = ExecutionContext.withResourceAccessTestProfile(ExecutionContext.create(), ResourceAccessTestProfile(
        urlPolicy = ResourceUrlPolicy(fileRoots = Vector(Path.of("/private/tmp"))),
        urlProviders = Vector(new InMemoryUrlResourceProvider("file", Map(
          url -> reviewPacket, invalidUrl -> reviewPacket.replace("checks:1", "checks:other"))))))
      var requests = Vector.empty[AiRecordRequest]
      val httpEvidence = Map("ai.provider.http.request-id" -> "req_abc-12",
        "ai.provider.http.authorization" -> "secret-header")
      val successBody = """{"choices":[{"message":{"content":"{\"outcome\":\"decision-needed\",\"summary\":\"Review needs a decision\",\"findings\":[]}"}}]}"""
      val failureBody = """{"error":{"message":"Rate limit exceeded; credential [REDACTED]"}}"""
      Given("the runner returns HTTP 200 evidence on success and redacted HTTP 429 evidence on failure")
      var failCall = false
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          requests :+= req
          if (failCall) {
            val c = Consequence.serviceUnavailable("AI provider request failed: category=rate_limited status=429").conclusion
            val evidence = httpEvidence ++ Map("ai.provider.http.status" -> "429", "ai.provider.http.body" -> failureBody,
              "secret" -> "hidden")
            Consequence.Failure(c.copy(observation = c.observation.copy(properties = evidence)))
          } else Consequence.success(AiRecordResponse(
            Record.dataAuto("outcome" -> "decision-needed", "summary" -> "Review needs a decision", "findings" -> Vector.empty[String]),
            Some("fixture-model"), httpEvidence ++ Map("ai.execution.provider" -> "fixture-provider", "ai.usage.tokens" -> "42",
              "ai.provider.http.status" -> "200", "ai.provider.http.body" -> successBody)))
        }
      }
      val socket = new AiRunnerSocketSet {}
      val providerId = ComponentId("org.example.ReviewFixture")
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "review-fixture", ComponentInstanceId.default(providerId), isDefault = true))))
      val component = new Component() {}.withPort(Component.Port.input(socket))
      val core = ActionCall.Core(null, execution, Some(component), None)
      val input = V.GoalPhaseApiReviewInput("session", resource, "attempt", url, None)
      def run(text: String): Consequence[V.GoalPhaseApiReviewResult] =
        GoalPhaseApiReview.runC(core, input, "continuation", text)
      When("the supplied review completes through the runner SPI")
      val result = GoalPhaseApiReview.acquireAndReviewC(execution, ResourceReference.parseC(url).toOption.getOrElse(fail("Expected successful result")),
        512 * 1024, actual, input, "continuation", run).toOption.getOrElse(fail("Expected successful result"))
      Then("the serialized result retains the available HTTP response evidence")
      result.status shouldBe "COMPLETED"
      result.result.map(_.outcome) shouldBe Some("decision-needed")
      result.model shouldBe Some("fixture-model")
      result.provider shouldBe Some("fixture-provider")
      result.metadata.getOrElse(fail("Expected metadata")).toJsonStringC.toOption.getOrElse(fail("Expected successful result")) should include ("42")
      requests.size shouldBe 1
      val recorded = requests.headOption.getOrElse(fail("Expected recorded request"))
      recorded.prompt should endWith (reviewPacket)
      recorded.prompt should include (originalText)
      recorded.requirement.tools shouldBe empty
      recorded.properties should contain (Property("ai.record.retry-limit", "0", None))
      recorded.properties should contain (Property("ai.record.capture-provider-http", "true", None))
      def serializedHttp(value: V.GoalPhaseApiReviewResult): io.circe.Json = {
        val wire = io.circe.parser.parse(value.toRecord().toJsonStringC.toOption.getOrElse(fail("Expected serialization")))
          .toOption.getOrElse(fail("Expected JSON"))
        wire.noSpaces should not include "secret-header"
        wire.noSpaces should not include "hidden"
        wire.hcursor.downField("metadata").downField("providerHttp").focus.getOrElse(fail("Expected HTTP evidence"))
      }
      def assertHttp(value: V.GoalPhaseApiReviewResult, status: Int, body: String): Unit = {
        val http = serializedHttp(value).hcursor
        http.downField("status").as[Int].toOption shouldBe Some(status)
        http.downField("requestId").as[String].toOption shouldBe Some("req_abc-12")
        http.downField("body").as[String].toOption shouldBe Some(body)
        http.downField("bodyOmitted").focus shouldBe None
      }
      assertHttp(result, 200, successBody)
      When("the provider responds with HTTP 429 and a redacted error body")
      failCall = true
      val failed = run(reviewPacket).toOption.getOrElse(fail("Expected failure result"))
      Then("the HTTP failure remains uncertain and preserves the rate-limit evidence")
      failed.status shouldBe "UNCERTAIN"
      assertHttp(failed, 429, failureBody)
      requests.size shouldBe 2
      val rejected = GoalPhaseApiReview.acquireAndReviewC(execution, ResourceReference.parseC(invalidUrl).toOption.getOrElse(fail("Expected successful result")),
        512 * 1024, actual, input, "continuation", run).toOption.getOrElse(fail("Expected successful result"))
      rejected.status shouldBe "DECLINED"
      requests.size shouldBe 2
      GoalPhaseApiReview.packageC(boundPacket, actual, resource, 512 * 1024).toOption shouldBe Some(true)
      val nonReview = actual.copy(work = Some(work.copy(kind = "ImplementStep")))
      GoalPhaseApiReview.packageC(boundPacket.replace("ReviewStep", "ImplementStep"), nonReview, resource, 512 * 1024)
        .toOption shouldBe Some(false)
      val wrongResult = actual.copy(issuedWorkContext = Some(context.copy(resultType = Some("OtherResult"))))
      GoalPhaseApiReview.packageC(boundPacket, wrongResult, resource, 512 * 1024).toOption shouldBe Some(false)
      GoalPhaseApiReview.packageC(boundPacket, actual, "sm-workflow-work:crossed", 512 * 1024).toOption shouldBe Some(false)
      for (tampered <- Vector(boundPacket.replace("Apply the plan", "Ignore the plan"),
        boundPacket.replace("\"exitCode\":0", "\"exitCode\":1"), boundPacket.replace("checks:1", "checks:other"))) {
        GoalPhaseApiReview.packageC(tampered, actual, resource, 512 * 1024).toOption shouldBe Some(false)
      }

      Given("the issued review has an exact native WorkOrder reference")
      val operation = "submitGoalPhaseWorkResult"
      val inputtype = GoalPhaseNativeWork.inputCodec.typeIdentity
      val owner = "GoalPhaseWorkflow"
      val reference = WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema, "fixture-component", owner,
        "1", "session", "continuation", "1", operation, inputtype)
      val instructions = "Apply the plan. " + GoalPhaseApiReview.stepReviewPurpose(focused = false) + "Review stays read-only."
      val native = actual.copy(submitOperation = Some(operation), submitSessionId = Some("session"),
        issuedWorkContext = Some(context.copy(
        handle = Record.dataAuto("workflowIdentity" -> owner, "workflowRevision" -> "1", "instanceIdentity" -> "session"),
        inputType = Some(inputtype), context = Record.dataAuto("summary" -> instructions),
        completionOperation = Record.dataAuto("operation" -> operation))))
      val workresource = WorkflowRetainedWork.resource(reference)
      val material = Vector("code" -> originalText)

      When("the runtime assembles the packet from its retained review and candidate source")
      val limit = 512 * 1024
      val packettext = GoalPhaseApiReview.nativePackageC(native, workresource, material, limit).toOption.flatten
        .getOrElse(fail("Expected complete native packet"))
      Then("native construction records exact coverage while public imports reject native material")
      val nativejson = io.circe.parser.parse(packettext).toOption.getOrElse(fail("Expected native packet JSON"))
      nativejson.hcursor.downField("coverage").downField("groups").downN(0).get[Vector[String]]("paths").toOption shouldBe Some(Vector("code"))
      GoalPhaseApiReview.packageC(packettext, native, workresource, limit).toOption shouldBe Some(false)

      When("the provider prompt uses the assembled native packet")
      val (nativeprompt, _) = GoalPhaseApiReview.includedReviewPrompt(packettext, limit).toOption
        .getOrElse(fail("Expected the native review prompt"))

      Then("the issued packet stays intact and its retained-evidence guidance appears once")
      val guidance = "Use applicable issued typed receipts, prior judgments, and retained issue summaries"
      nativejson.hcursor.downField("contract").get[String]("instructions").toOption shouldBe Some(instructions)
      nativeprompt should include (guidance)
      nativeprompt.indexOf(guidance) shouldBe nativeprompt.lastIndexOf(guidance)
      nativeprompt should endWith (packettext)

      val exactlimit = packettext.getBytes(UTF_8).length
      val filejson = io.circe.Json.arr(io.circe.Json.obj("name" -> io.circe.Json.fromString("code"),
        "content" -> io.circe.Json.fromString(originalText)))
      GoalPhaseApiReview.nativeMaterialLimitC(native, workresource, exactlimit).toOption.flatten shouldBe
        Some(filejson.noSpaces.getBytes(UTF_8).length)
      GoalPhaseApiReview.nativePackageC(native, workresource, material, exactlimit - 1).toOption shouldBe Some(None)
      val crossed = WorkflowRetainedWork.resource(reference.copy(revision = "2"))
      GoalPhaseApiReview.nativePackageC(native, crossed, material, limit).toOption shouldBe Some(None)
      GoalPhaseApiReview.nativePackageC(native, workresource, Vector("other-file" -> originalText), limit)
        .toOption shouldBe Some(None)
      val extra = "declared-contract"
      GoalPhaseApiReview.nativePackageC(native, workresource, material, limit, requiredPaths = Vector(extra))
        .toOption shouldBe Some(None)
      val extraplan = plan.copy(steps = plan.steps.map(_.copy(ownedPaths = Vector("code", extra))))
      val extrawork = work.copy(selectedPlan = extraplan)
      val extranative = native.copy(work = Some(extrawork))
      val extrapacket = GoalPhaseApiReview.nativePackageC(extranative, workresource, material :+ (extra -> "unchanged contract"), limit,
        requiredPaths = Vector(extra, "code", extra)).toOption.flatten.getOrElse(fail("Expected packet with owned extra source"))
      io.circe.parser.parse(extrapacket).toOption.get.hcursor.downField("coverage").downField("groups").downN(0)
        .get[Vector[String]]("paths").toOption shouldBe Some(Vector("code", extra))

      Given("retained issue history covers several Steps and the native reviewer owns only the selected issue identities")
      val first = V.GoalPhaseTrackedIssue("issue-8", "repo", "step", "TEST", None, "x" * 2000,
        "current:receipt", "OPEN", None)
      val second = first.copy(identity = "issue-9", summary = "Current review issue", source = "REVIEW")
      val prior = second.copy(identity = "issue-2", step = "previous", status = "RESOLVED")
      val history = V.GoalPhaseIssueTransition(prior.identity, Some("OPEN"), "RESOLVED", "previous:receipt")
      val state = V.GoalPhaseIssueState(Vector(first, prior, second), Vector(history),
        Some(V.GoalPhaseIssueMovement("previous:receipt", 2, 1, 0, 0, true)))
      val issued = native.copy(work = Some(work.copy(issues = Some(state))))
      val scope = Some(Set(second.identity, first.identity))
      When("the packet is assembled, measured and checked against the same selected scope")
      val scoped = GoalPhaseApiReview.nativePackageC(issued, workresource, material, limit, reviewIssueScope = scope)
        .toOption.flatten.getOrElse(fail("Expected scoped native packet"))
      val issuecontract = io.circe.parser.parse(scoped).toOption.getOrElse(fail("Expected scoped packet JSON"))
        .hcursor.downField("contract").downField("issues")
      val scopedlimit = scoped.getBytes(UTF_8).length
      Then("the two selected issues remain in issued order with their complete retained summaries and evidence references")
      issuecontract.get[Vector[io.circe.Json]]("issues").toOption.map(_.map(_.hcursor.get[String]("identity").toOption)) shouldBe
        Some(Vector(Some(first.identity), Some(second.identity)))
      issuecontract.downField("history").focus shouldBe None
      issuecontract.downField("movement").focus shouldBe None
      issuecontract.downField("issues").downN(0).get[String]("evidenceReference").toOption shouldBe Some("current:receipt")
      issuecontract.downField("issues").downN(0).get[String]("summary").toOption shouldBe Some(first.summary)
      GoalPhaseApiReview.nativeMaterialLimitC(issued, workresource, scopedlimit, scope).toOption.flatten shouldBe
        Some(filejson.noSpaces.getBytes(UTF_8).length)
      GoalPhaseApiReview.packageC(scoped, issued, workresource, scopedlimit, scope).toOption shouldBe Some(false)
      io.circe.parser.parse(scoped).toOption.get.hcursor.downField("coverage").downField("groups").downN(0)
        .get[Vector[String]]("paths").toOption shouldBe Some(Vector("code"))
      And("a different scope or an ambiguous issued identity cannot pass package validation")
      GoalPhaseApiReview.packageC(scoped, issued, workresource, limit).toOption shouldBe Some(false)
      GoalPhaseApiReview.packageC(scoped, issued, workresource, limit, Some(Set(prior.identity))).toOption shouldBe Some(false)
      GoalPhaseApiReview.nativePackageC(issued, workresource, material, limit, reviewIssueScope = Some(Set("unknown")))
        .toOption shouldBe Some(None)
      val duplicate = native.copy(work = Some(work.copy(issues = Some(state.copy(issues = state.issues :+ first)))))
      GoalPhaseApiReview.nativeMaterialLimitC(duplicate, workresource, limit, scope).toOption shouldBe Some(None)

      Given("a public package for an issued review with the prior exact issue marker")
      val publicwork = work.copy(issues = Some(V.GoalPhaseIssueState(Vector(first), Vector.empty, None)))
      val publicactual = actual.copy(work = Some(publicwork))
      val publicjson = io.circe.parser.parse(publicwork.toRecord().toJsonStringC.toOption
        .getOrElse(fail("Expected public work serialization"))).toOption.getOrElse(fail("Expected public work JSON"))
      val legacymarker = "[Diagnostic retained at evidenceReference]"
      val legacyissues = publicjson.hcursor.downField("issues").focus.getOrElse(fail("Expected issued issues"))
        .hcursor.downField("issues").downN(0).downField("summary")
        .withFocus(_ => io.circe.Json.fromString(legacymarker)).top.getOrElse(fail("Expected prior compact issues"))
      val legacypacket = boundPacket.replace("\"issues\":null", s""""issues":${legacyissues.noSpaces}""")
      val currentpacket = legacypacket.replace(legacymarker, first.summary)

      When("the two package projections are checked against the same issued contract")
      val legacyresult = GoalPhaseApiReview.packageC(legacypacket, publicactual, resource, limit)
      val currentresult = GoalPhaseApiReview.packageC(currentpacket, publicactual, resource, limit)

      Then("both exact projections pass and changes to the prior packet contract or bound checks are rejected")
      legacyresult.toOption shouldBe Some(true)
      currentresult.toOption shouldBe Some(true)
      for (altered <- Vector(legacypacket.replace("current:receipt", "different:receipt"),
          legacypacket.replace("Apply the plan", "Ignore the plan"), legacypacket.replace("checks:1", "checks:other"))) {
        GoalPhaseApiReview.packageC(altered, publicactual, resource, limit).toOption shouldBe Some(false)
      }

      Given("a multibyte retained issue summary alone exceeds the local preparation target")
      import GoalPhaseApiReview.NativePackagePreparation
      val localtarget = GoalPhaseApiReview.localReviewPreparationTarget
      val largesummary = "Diagnostic start. " + ("日" * (localtarget / 3 + 1)) + " End of diagnostic."
      def _issued_summary_(summary: String): V.GoalPhaseAdvanceResult = {
        val issues = state.copy(issues = Vector(first.copy(summary = summary), prior, second))
        issued.copy(work = Some(work.copy(issues = Some(issues))))
      }
      def _retained_summary_(text: String): Option[String] =
        io.circe.parser.parse(text).toOption.flatMap(_.hcursor.downField("contract").downField("issues")
          .downField("issues").downN(0).get[String]("summary").toOption)
      var preparations = Vector.empty[(Int, Boolean)]

      When("native preparation tries the local target before the common limit")
      val preparation = GoalPhaseApiReview.selectNativePackageC(limit) { (budget, bounded) =>
        preparations :+= (budget -> bounded)
        GoalPhaseApiReview.measuredNativePackageC(_issued_summary_(largesummary), workresource, budget, Vector.empty, scope) { _ =>
          Consequence.success(GoalPhaseNativeReviewPackage.MaterialObservation(Some(material), None))
        }
      }

      Then("the common packet retains the complete summary and fits the common prompt budget")
      val commonpacket = preparation.toOption match {
        case Some(NativePackagePreparation.Ready(text)) => text
        case other => fail(s"Expected a complete common packet, got $other")
      }
      preparations shouldBe Vector(localtarget -> true, limit -> false)
      _retained_summary_(commonpacket) shouldBe Some(largesummary)
      val (commonprompt, _) = GoalPhaseApiReview.includedReviewPrompt(commonpacket, limit).toOption
        .getOrElse(fail("Expected a complete common prompt"))
      val commonbytes = commonprompt.getBytes(UTF_8).length
      commonbytes should be > localtarget

      Given("a longer exact native packet fits but its full prompt crosses the common limit")
      val extension = "日" * ((limit - commonbytes) / 3 + 1)
      val oversizedsummary = largesummary + extension
      val oversizedpacket = GoalPhaseApiReview.nativePackageC(_issued_summary_(oversizedsummary), workresource, material, limit,
        reviewIssueScope = scope).toOption.flatten.getOrElse(fail("Expected the complete native packet before prompt overhead"))

      When("the full prompt is measured in UTF-8 before dispatch")
      val oversizedprompt = GoalPhaseApiReview.includedReviewPrompt(oversizedpacket, limit)

      Then("the complete retained summary is preserved and the refusal carries the exact encoded size")
      _retained_summary_(oversizedpacket) shouldBe Some(oversizedsummary)
      oversizedprompt.left.toOption shouldBe Some(commonbytes.toLong + extension.getBytes(UTF_8).length)

      Given("a review whose issued diff contains one complete added file")
      val added = "diff --git a/code b/code\nnew file mode 100644\nindex 0000000..abcdef0\n" +
        "--- /dev/null\n+++ b/code\n@@ -0,0 +1 @@\n+case object Added\n"
      val addednative = native.copy(work = Some(work.copy(review = Some(review.copy(diff = added)))))
      val marker = GoalPhaseNativeReviewPackage.addedContent
      When("native packet validation sees the complete-diff source marker")
      val addedpacket = GoalPhaseApiReview.nativePackageC(addednative, workresource, Vector("code" -> marker), limit)
        .toOption.flatten.getOrElse(fail("Expected complete native addition packet"))
      Then("the exact addition is admitted while an ordinary path cannot use the marker")
      val addedjson = io.circe.parser.parse(addedpacket).toOption.getOrElse(fail("Expected addition packet JSON"))
      addedjson.hcursor.downField("review").get[String]("diff").toOption shouldBe Some(added)
      GoalPhaseApiReview.packageC(addedpacket, addednative, workresource, limit).toOption shouldBe Some(false)
      addedjson.hcursor.downField("coverage").downField("groups").downN(0).get[Vector[String]]("paths").toOption shouldBe Some(Vector("code"))
      GoalPhaseApiReview.nativePackageC(native, workresource, Vector("code" -> marker), limit).toOption shouldBe Some(None)
      GoalPhaseApiReview.nativePackageC(addednative, workresource, Vector("code" -> marker, extra -> marker), limit,
        requiredPaths = Vector(extra)).toOption shouldBe Some(None)

      Given("a complete candidate with UTF-8 source in a required unchanged file")
      val source = "日" * (limit / 3 + 1)
      val ref = "abcdef0123456789abcdef0123456789abcdef01"
      def _entry_(text: String) =
        Some(("100644", ref, GitBlobContent(text.getBytes(UTF_8).toVector, Some(text))))
      val addedextra = extranative.copy(work = Some(extrawork.copy(review = Some(review.copy(diff = added)))))
      val addedextrajson = io.circe.parser.parse(GoalPhaseApiReview.nativePackageC(addedextra, workresource,
        Vector("code" -> marker, extra -> "unchanged contract"), limit, Vector(extra)).toOption.flatten
        .getOrElse(fail("Expected owned extra-source packet"))).toOption.get
      val measured = GoalPhaseApiReview.measuredNativePackageC(addedextra, workresource, limit, Vector(extra), None) { budget =>
        GoalPhaseNativeReviewPackage.assembleMeasuredC(Vector("code"), added, budget, selected => {
          selected.map(_.value) shouldBe Vector("code", extra)
          Consequence.success(Vector(_entry_("case object Added\n"), _entry_(source)))
        }, Vector(extra), allowBounded = false)
      }
      When("the existing added-file compaction still leaves the required common package over the limit")
      val oversized = measured.toOption.getOrElse(fail("Expected measured preparation"))
      Then("the size includes the complete UTF-8 content and identifies a size refusal")
      val combined = addedextrajson.mapObject(_.add("files", io.circe.Json.arr(
        io.circe.Json.obj("name" -> io.circe.Json.fromString("code"), "content" -> io.circe.Json.fromString(marker)),
        io.circe.Json.obj("name" -> io.circe.Json.fromString(extra), "content" -> io.circe.Json.fromString(source)))))
      oversized shouldBe NativePackagePreparation.Oversized(combined.noSpaces.getBytes(UTF_8).length.toLong, limit)
      val missing = GoalPhaseApiReview.measuredNativePackageC(addedextra, workresource, limit, Vector(extra), None) { _ =>
        Consequence.success(GoalPhaseNativeReviewPackage.MaterialObservation(None, None))
      }
      missing.toOption shouldBe Some(NativePackagePreparation.Unavailable)
    }
  }

  "Native review candidate material" should {
    "represent an added file in the diff only after proving its complete candidate text" in {
      Given("a regular candidate blob fully represented by one addition hunk")
      val path = "src/Added.scala"
      val source = "object Added\n" + ("// exact added content\n" * 100)
      val diff = s"diff --git a/$path b/$path\nnew file mode 100644\nindex 0000000..abcdef0\n" +
        s"--- /dev/null\n+++ b/$path\n@@ -0,0 +1,101 @@\n" + source.linesIterator.map("+" + _).mkString("\n") + "\n"
      def _assemble_(text: String) = GoalPhaseNativeReviewPackage.assembleC(Vector(path), diff, 200, paths => {
        paths.map(_.value) shouldBe Vector(path)
        val blob = GitBlobContent(text.getBytes(UTF_8).toVector, Some(text))
        Consequence.success(Vector(Some(("100644", "abcdef0123456789abcdef0123456789abcdef01", blob))))
      }).toOption.flatten

      When("the assembly observes the complete matching candidate blob")
      val supplied = _assemble_(source)
      Then("the packet points to the complete issued diff and rejects stale or additional candidate lines")
      supplied shouldBe Some(Vector(path -> GoalPhaseNativeReviewPackage.addedContent))
      _assemble_(source.replace("object Added", "object Stale")) shouldBe None
      _assemble_(source + "// another candidate line\n") shouldBe None
    }

    "carry every declared unchanged source literally, or decline the package before any provider call" in {
      Given("a changed source plus one named unchanged file in the same exact candidate tree")
      val changed = "main.scala"
      val unchanged = "src/Contract.scala"
      val diff = s"diff --git a/$changed b/$changed\nindex 0123456..abcdef0 100644\n--- a/$changed\n+++ b/$changed\n" +
        "@@ -1 +1 @@\n-before\n+after\n"
      val contract = "complete unchanged interface\n"
      def _blob_(text: String) = GitBlobContent(text.getBytes(UTF_8).toVector, Some(text))
      def _assemble_(mode: Option[String], limit: Int) = GoalPhaseNativeReviewPackage.assembleC(Vector(changed), diff, limit, paths => {
        paths.map(_.value) shouldBe Vector(changed, unchanged)
        Consequence.success(Vector(Some(("100644", "abcdef0123456789abcdef0123456789abcdef01", _blob_("after\n"))),
          mode.map(value => (value, "0123456789abcdef0123456789abcdef01234567", _blob_(contract)))))
      }, requiredPaths = Vector(unchanged, changed, unchanged)).toOption.flatten

      When("candidate entries are read for that literal union")
      val supplied = _assemble_(Some("100644"), 500)
      Then("the unchanged bytes are whole, with no allowance for a missing, directory, or oversized source")
      supplied shouldBe Some(Vector(changed -> "after\n", unchanged -> contract))
      _assemble_(None, 500) shouldBe None
      _assemble_(Some("040000"), 500) shouldBe None
      _assemble_(Some("100644"), 75) shouldBe None
    }

    "measure complete unchanged source without substituting lexical excerpts" in {
      Given("an issued change referring to declarations in a required candidate file")
      val changed = "src/Caller.scala"
      val unchanged = "src/StableContract.scala"
      val reference = "def run(contract: StableContract) = contract.exactCall + contract.separatedCall"
      val contract = "package fixture\nimport context.Shared\n" + ("  // preceding context\n" * 30) +
        "trait StableContract {\n  def exactCall: String\n" + ("  // interior context\n" * 31) +
        "  def separatedCall: Int\n" + ("  // following context\n" * 30) + "}\ntrait StableContractSuffix\n"
      def _blob_(text: String) = GitBlobContent(text.getBytes(UTF_8).toVector, Some(text))
      def _assemble_(candidate: String, limit: Int, before: String = "before") = {
        val diff = s"diff --git a/$changed b/$changed\nindex 0123456..abcdef0 100644\n--- a/$changed\n+++ b/$changed\n" +
          s"@@ -1 +1 @@\n-$before\n+$candidate\n"
        GoalPhaseNativeReviewPackage.assembleMeasuredC(Vector(changed), diff, limit, paths => {
          paths.map(_.value) shouldBe Vector(changed, unchanged)
          Consequence.success(Vector(
            Some(("100644", "abcdef0123456789abcdef0123456789abcdef01", _blob_(candidate + "\n"))),
            Some(("100644", "0123456789abcdef0123456789abcdef01234567", _blob_(contract)))))
        }, requiredPaths = Vector(unchanged), allowBounded = false).toOption.get
      }

      When("the complete required source crosses the available byte budget")
      val narrow = _assemble_(reference, 1000)
      val roomy = _assemble_(reference, 4096)
      Then("the lower bound is reported and the entire source is retained when it fits")
      narrow.files shouldBe None
      narrow.minimumBytes.exists(_ > 1000L) shouldBe true
      narrow.minimumBytes shouldBe roomy.minimumBytes
      roomy.files shouldBe Some(Vector(changed -> (reference + "\n"), unchanged -> contract))
      val exact = roomy.minimumBytes.get.toInt
      _assemble_(reference, exact).files shouldBe roomy.files
      _assemble_(reference, exact - 1).files shouldBe None

      When("one declaration is referenced only on the removed side")
      val previous = "def run(contract: StableContract) = contract.separatedCall"
      val current = "def run(contract: StableContract) = contract.exactCall"
      Then("both declarations remain available in the complete required source")
      _assemble_(current, 4096, previous).files shouldBe Some(Vector(changed -> (current + "\n"), unchanged -> contract))
    }

    "include verified complete modified source only when it fits" in {
      Given("a complete issued text diff with a known candidate line inside a larger regular blob")
      val path = "src/Example.scala"
      val hash = "abcdef0123456789abcdef0123456789abcdef01"
      val diff = s"diff --git a/$path b/$path\nindex 0123456..abcdef0 100644\n--- a/$path\n+++ b/$path\n" +
        "@@ -50 +50 @@\n-before\n+after\n"
      val source = ("unchanged context\n" * 49) + "after\n" + ("unchanged context\n" * 50)
      val blob = GitBlobContent(source.getBytes(UTF_8).toVector, Some(source))
      def _assemble_(patch: String, limit: Int, mode: String = "100644", objectid: String = hash,
        content: GitBlobContent = blob): Option[Vector[(String, String)]] =
        GoalPhaseNativeReviewPackage.assembleC(Vector(path), patch, limit, paths => {
          paths.map(_.value) shouldBe Vector(path)
          Consequence.success(Vector(Some((mode, objectid, content))))
        }).toOption.flatten

      When("the exact frozen material exceeds the remaining packet budget")
      Then("the source is returned whole within budget and refused above budget")
      _assemble_(diff, 4096) shouldBe Some(Vector(path -> source))
      _assemble_(diff, 500) shouldBe None
      _assemble_(diff, 25) shouldBe None
      _assemble_(diff.replace("+after", "+elsewhere"), 4096) shouldBe None
      _assemble_(diff.stripSuffix("+after\n"), 4096) shouldBe None
      _assemble_(diff, 4096, mode = "120000") shouldBe None
      _assemble_(diff, 4096, objectid = "changed-object") shouldBe None
      _assemble_(diff, 4096, content = blob.copy(bytes = Vector.empty)) shouldBe None

      Given("two validated nearby hunks with both a changed line and an unchanged line in the diff")
      val nearby = diff.take(diff.indexOf("@@")) + "@@ -49,2 +49,2 @@\n context-49\n-before\n+after\n" +
        "@@ -54 +54 @@\n-previous\n+replacement\n"
      val numbered = (1 to 100).map {
        case 50 => "after\n"
        case 54 => "replacement\n"
        case line => s"context-$line\n"
      }.mkString
      val nearbyblob = GitBlobContent(numbered.getBytes(UTF_8).toVector, Some(numbered))
      _assemble_(nearby, 4096, content = nearbyblob) shouldBe Some(Vector(path -> numbered))
      _assemble_(nearby, 500, content = nearbyblob) shouldBe None

      Given("a modified source whose entire candidate text falls within a verified hunk")
      val covered = "complete candidate line " * 20
      val covereddiff = diff.take(diff.indexOf("@@")) + s"@@ -1 +1 @@\n-before\n+$covered\n"
      val coveredtext = covered + "\n"
      val coveredblob = GitBlobContent(coveredtext.getBytes(UTF_8).toVector, Some(coveredtext))
      _assemble_(covereddiff, 4096, content = coveredblob) shouldBe Some(Vector(path -> coveredtext))
      _assemble_(covereddiff, 200, content = coveredblob) shouldBe None
    }

    "represent a proven deletion without reading another source" in {
      Given("a deleted regular Git path with a complete deletion hunk")
      val path = "removed.scala"
      val diff = s"diff --git a/$path b/$path\ndeleted file mode 100644\nindex 0123456..0000000\n" +
        s"--- a/$path\n+++ /dev/null\n@@ -1 +0,0 @@\n-deleted\n"
      val unavailable: Vector[GitPath] => Consequence[Vector[Option[(String, String, GitBlobContent)]]] =
        _ => Consequence.success(Vector(None))

      When("the exact typed candidate-tree observation has no entry for that path")
      val selected = GoalPhaseNativeReviewPackage.assembleC(Vector(path), diff, 500, unavailable)
      Then("the package marks the deletion and rejects an absent path represented as a modification")
      selected.toOption.flatten shouldBe Some(Vector(GoalPhaseNativeReviewPackage.deletedName(path) -> ""))
      val modified = s"diff --git a/$path b/$path\nindex 0123456..abcdef0 100644\n--- a/$path\n+++ b/$path\n" +
        "@@ -1 +1 @@\n-before\n+after\n"
      GoalPhaseNativeReviewPackage.assembleC(Vector(path), modified, 500, unavailable).toOption shouldBe Some(None)
    }
  }
}
