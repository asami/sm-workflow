package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.context.{ScopeContext, ScopeKind}
import org.goldenport.cncf.processexecution.{ProcessExecutionAdmission, ProcessExecutionCapture, ProcessExecutionDriver, ProcessExecutionHandle, ProcessExecutionResult, ProcessExecutionTermination, ProcessExecutionWorkArea, ResolvedProcessExecution}
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.{ContextReference, WorkflowMechanicalTransition}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{HistoryEntry, InstanceIdentity, InstanceRecord}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{ContinuationResult, ExecutionEvidence, ExecutionObservation, TypedValue, WorkflowContinuation, WorkflowInteraction}
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.simplemodeling.model.datatype.EntityCollectionId
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

/** Executable specification for the actual GoalPhase Advance review route.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec. 29, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseNativeReviewRoutingSpec extends GoalPhaseNativeReviewRoutingFixture(false)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseCoreWorkOrderProgressionSpec
    extends GoalPhaseNativeReviewRoutingFixture(false, workOrderOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseReferencedWorkProgressionSpec
    extends GoalPhaseNativeReviewRoutingFixture(false, workOrderOnly = true, referencedWorkOnly = true)

/** Native mechanical persistence plus the reconstruction check used by the
  * strategic history walker. These are controlled historical wire fixtures,
  * not an installed CLI replay or a provider/validation qualification. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseRetainedStrategicReadbackSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  private def _same_instance(actual: InstanceRecord, expected: InstanceRecord): Unit = {
    (actual.definition.workflowIdentity, actual.definition.workflowRevision, actual.definition.sourceCorrelation,
      actual.definition.producerAbiIdentity, actual.definition.workflowAbiIdentity, actual.definition.bootstrapAbiIdentity,
      actual.definition.producerRevision) shouldBe
      (expected.definition.workflowIdentity, expected.definition.workflowRevision, expected.definition.sourceCorrelation,
        expected.definition.producerAbiIdentity, expected.definition.workflowAbiIdentity, expected.definition.bootstrapAbiIdentity,
        expected.definition.producerRevision)
    actual.copy(definition = expected.definition) shouldBe expected
  }

  private def _receipt(request: String, work: String, model: String): Map[String, String] = {
    val observed = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> model,
      "ai.usage.reservation_basis" -> "verified-daily-reservation")
    observed.updated("ai.task.route_attempts", Json.obj(
      "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
      "request_id" -> Json.fromString(request), "work_identity" -> Json.fromString(work),
      "active_attempt_id" -> Json.fromString("controlled-attempt"), "attempts" -> Json.arr(Json.obj(
        "attempt_id" -> Json.fromString("controlled-attempt"), "route" -> Json.fromString("openai-daily"),
        "disposition" -> Json.fromString("completed"), "receipt" -> observed.asJson))).noSpaces)
  }

  "Retained strategic input reconstruction" should {
    (for (version <- Vector(8, 9); outcome <- Vector("completed", "unknown", "pending")) yield (version, outcome)).foreach {
      (version, outcome) => s"read canonical v$version $outcome records without changing their boundary or repeating effects" in {
        import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
        import org.goldenport.cncf.workflow.*
        import GoalPhaseOrderedProgression as O
        import GoalPhaseStrategicTaskDesign as D
        Given("an isolated native store and controlled adopted Phase/Step designs")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/retained-strategic-readback").toAbsolutePath)
        val root = Files.createTempDirectory(parent, s"v$version-$outcome-").toRealPath()
        val input = V.GoalPhaseStartInput("retained-strategic-fixture", "sm-workflow")
        val normal = ThreeWorkflowNormalHostFixture.definition(root)
        val plan = O.Plan("retained-strategic-plan", "1", input.phaseIdentity, input.repositoryIdentity,
          Vector(O.Step("step-1", "Preserve the original scope", Vector("docs/phase.md"), Vector.empty,
            Vector("test"))), Vector("test"))
        val host = normal.copy(goal = normal.goal.copy(input = input))
        try _with_runtime_(root, "Goal", Some(host)) { (owner, component, actor, prepare) =>
          prepare(call => for {
            _ <- call.setupC(_setup_commands_(root, "Goal").size)
            selection = _goal_selection_(input, "retained-strategic-selection", "retained-strategic-start")
            _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
              selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
              take(ProfileSelectionJsonV1.encodeStorageC(selection))))
            _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
              take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
                selection.participantIdentity, plan)))))
          } yield ())
          val started = read_value[V.GoalPhaseStartResult](take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "GoalPhaseService", operation = "startGoalPhase",
              properties = NativeWorkflowOperationInputFixture.goal(input)), actor)))
          val session = InstanceIdentity(started.sessionId)
          prepare(call => {
            given ExecutionContext = call.core.executionContext
            for {
              original <- call.goalCurrentC(session)
              catalog <- GoalPhaseRuntimeCatalog.loadC()
              storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
                SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
              adapter <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, D.strategicAttemptCodec)
              _ <- {
                // Adopted designs are fixture inputs to the same application
                // builder as production; no live designer attribution is claimed.
                val base = O.Snapshot("a" * 40, "b" * 40)
                val pendingphase = GoalPhaseStrategy.intent(GoalPhaseStrategy.Binding(session.value, plan, base), "2")
                val phasedesign = GoalPhaseStrategy.Design(plan.steps.map(step => GoalPhaseStrategy.Step(step.identity,
                  Vector("Preserved output"), step.ownedPaths, step.dependencies, Vector.empty,
                  Vector("Preserve scope"), step.checks, Vector("Check interactions"))), Vector.empty,
                  Vector("Check accepted interactions"), plan.phaseChecks)
                val phasefacts = _receipt(pendingphase.request, pendingphase.work, "gpt-6-astra")
                val phase = pendingphase.copy(disposition = "adopted", design = Some(phasedesign), evidence = phasefacts,
                  observedDesigner = Some(GoalPhaseStrategy.Observation("openai", Some("gpt-6-astra"), phasefacts)))
                val stepbinding = take(GoalPhaseStepStrategy.bindingC(take(O.startC(plan, base)), phase))
                val pendingstep = GoalPhaseStrategy.stepIntent(phase.binding, stepbinding, "8")
                val stepfacts = _receipt(pendingstep.request, pendingstep.work, "gpt-6-sol")
                val step = pendingstep.copy(disposition = "adopted", evidence = stepfacts,
                  stepDesign = Some(GoalPhaseStepStrategy.Design(stepbinding.step.ownedPaths, Vector("Keep the invariant"),
                    Vector("Preserve the boundary"), Vector("Retain the output"), Vector("Read saved checks"),
                    stepbinding.step.checks, Vector("Check cross-file effects"), "Repair only owned files")),
                  observedDesigner = Some(GoalPhaseStrategy.Observation("openai", Some("gpt-6-sol"), stepfacts)))
                val draft = GoalPhaseNativeWork.Request(session.value, (original.revision.value + 2).toString,
                  "ReviewStep", Some("step-1"), 1, "Independently review the original scope", plan, base, Vector.empty,
                  Some(O.Snapshot(base.head, "c" * 40)), Some("retained-check-receipt"), None)
                def _rebuild_(legacy: Boolean): Consequence[GoalPhaseNativeWork.Request] = for {
                  application <- if (legacy) Consequence.success(None) else
                    GoalPhaseStepStrategy.applicationC(draft, phase, Map("step-1" -> step)).map(Some(_))
                  captured <- D.captureIssued(draft).map(Consequence.success).getOrElse(
                    Consequence.stateConflict("Fixture input is not capturable"))
                } yield draft.copy(strategyContext = Some(captured.copy(application = application)))
                val request = take(_rebuild_(version == 8))
                val wire = GoalPhaseNativeWork.inputCodec.encode(request)
                wire.hcursor.get[String]("schemaVersion").toOption shouldBe Some(s"sm-workflow.goal-phase-native-work-request.v$version")
                val continuation = session.value + ":ordered-review:" + request.sourceRevision
                val revision = (request.sourceRevision.toLong + 1).toString
                val reference = WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema, "fixture@default", "GoalPhaseWorkflow",
                  "fixture-v1", session.value, continuation, revision, GoalPhaseNativeRun.completionOperation.operation,
                  GoalPhaseNativeWork.inputCodec.typeIdentity)
                val intent = D.StrategicAttemptIntent(session.value, request.sourceRevision, request.kind, "step-1", 1,
                  D.Candidate(base.head, "c" * 40), continuation, revision, continuation + ":strategic-design:" + revision,
                  WorkflowRetainedWork.resource(reference), "gpt-6-astra", "verified-daily", wire)
                val applicability = D.Applicability("retained-review", "scala", "owned-scope", "fixture-v1", Vector("retained-check-receipt"))
                val directive = D.Directive("retained-directive", "1", applicability, Vector("Review interactions"),
                  Vector("Use the saved candidate"), "Preserve original scope", Vector("One bounded review"),
                  Vector("retained-check-receipt"), Vector("Independent findings"), Vector("test"), Vector("review"), "controlled-fixture")
                val specification = D.TaskSpecification(intent.candidate, directive, "ai-designed", Some("gpt-6-astra"),
                  Some("verified-free"), Vector.empty, applicability.evidence, Vector("test"),
                  executor = Some(D.ExecutorSelection("gpt-6.1-terra", D.ExecutorFamily.Terra, "controlled-route")))
                val bound = D.attachIssued(request, D.Decision.Execute(specification)).toOption.get
                val result = outcome match {
                  case "pending" => None
                  case "unknown" => Some(D.StrategicAttemptResult("unknown", None, None))
                  case _ => Some(D.StrategicAttemptResult("completed", Some(GoalPhaseNativeWork.inputCodec.encode(bound)),
                    Some(Json.obj("model" -> Json.fromString("gpt-6-astra"),
                      "reservationBasis" -> Json.fromString("verified-daily-reservation")))))
                }
                val attempt = D.StrategicAttempt(intent, result)
                val key = WorkflowMechanicalTransition.Reference(session.value + ":controlled-retained-strategic", "1")
                val entry = GoalPhaseNativeRun.history(original, original.currentProgression.get.value, "controlled-retained-strategic")
                val pure = org.goldenport.ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[org.goldenport.cncf.unitofwork.UnitOfWorkOp, X], Unit](())
                When("the canonical intent/result is persisted and reloaded through the native mechanical adapter")
                adapter.executeC(WorkflowMechanicalTransition.Intent(_configuration_, key, original, original.revision, entry,
                  TypedValue(D.strategicAttemptCodec.typeIdentity, attempt)), pure).flatMap { written =>
                  adapter.loadRetainedC(key).flatMap { loaded =>
                    val retained = loaded.get.receipt.payload.value
                    retained shouldBe attempt
                    val raw = retained.intent.issuedInput
                    Then("the actual reconstruction check preserves old absence and exact new applications")
                    take(GoalPhaseNativeWorkContinuation.retainedStrategicRequestC(raw, _rebuild_)) shouldBe request
                    result.flatMap(_.boundInput).map(GoalPhaseNativeWork.inputCodec.decode) shouldBe
                      Option.when(outcome == "completed")(Right(bound))
                    val changes: Vector[GoalPhaseNativeWork.Request => GoalPhaseNativeWork.Request] = Vector(
                      value => value.copy(candidate = Some(base)),
                      value => value.copy(selectedPlan = plan.copy(revision = "changed")),
                      value => value.copy(purpose = value.purpose + " appended instruction"),
                      value => value.copy(stepIdentity = Some("different-step")),
                      value => value.copy(sourceRevision = (value.sourceRevision.toLong + 1).toString),
                      value => value.copy(selectedPlan = plan.copy(steps = plan.steps.map(_.copy(ownedPaths = Vector("unowned.scala"))))))
                    changes.foreach { change =>
                      GoalPhaseNativeWorkContinuation.retainedStrategicRequestC(raw, legacy => _rebuild_(legacy).map(change)).isSuccess shouldBe false
                    }
                    if (version == 9) GoalPhaseNativeWorkContinuation.retainedStrategicRequestC(raw, legacy =>
                      _rebuild_(legacy).map(value => value.copy(strategyContext = value.strategyContext.map(_.copy(application = None))))).isSuccess shouldBe false
                    val malformed = wire.mapObject(_.add("schemaVersion", Json.fromString("sm-workflow.goal-phase-native-work-request.v9")))
                    if (version == 8) GoalPhaseNativeWorkContinuation.retainedStrategicRequestC(malformed, _rebuild_).isSuccess shouldBe false
                    D.strategicAttemptCodec.decode(D.strategicAttemptCodec.encode(attempt.copy(
                      intent = intent.copy(continuation = "changed-work-order")))).isLeft shouldBe true
                    val failed = Consequence.stateConflict[GoalPhaseNativeWork.Request]("Retained original reconstruction failure")
                    GoalPhaseNativeWorkContinuation.retainedStrategicRequestC(raw, _ => failed) shouldBe failed
                    // Readback alone cannot resolve pending/unknown attempts.
                    // The production walker owns their existing paused branch.
                    retained.result.exists(_.disposition == "completed") shouldBe (outcome == "completed")
                    adapter.loadRetainedC(key).flatMap { again =>
                      again.get.receipt.payload.value shouldBe retained
                      call.goalCurrentC(session).map { current =>
                        _same_instance(current, written.receipt.next)
                        current.suspension shouldBe None
                        ()
                      }
                    }
                  }
                }
              }
            } yield ()
          })
        } finally {
          import scala.jdk.CollectionConverters.*
          val files = Files.walk(root)
          try files.iterator().asScala.toVector.reverse.foreach(Files.delete) finally files.close()
        }
      }
    }
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseRepairDispatchContinuationSpec extends GoalPhaseNativeReviewRoutingFixture(true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseRepairPreparationContinuationSpec
    extends GoalPhaseNativeReviewRoutingFixture(false, repairPreparationOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseRepairPartitionSpec extends GoalPhaseNativeReviewRoutingFixture(true, partitionOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseRepairCheckpointSpec extends GoalPhaseNativeReviewRoutingFixture(true, checkpointOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseCanonicalReviewFallbackSpec extends GoalPhaseNativeReviewRoutingFixture(true, canonicalFallbackOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseRetainedEmptyAcceptanceCliSpec extends GoalPhaseNativeReviewRoutingFixture(false, retainedEmptyAcceptanceOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseClaudeReviewRoutingSpec extends GoalPhaseNativeReviewRoutingFixture(false, claudeOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseClaudeAssignedRepairSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  claudeOnly = true, assignedOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseClaudePrelaunchRepairSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  claudeOnly = true, prelaunchOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseGroupedVerifiedFreeRoutingSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  groupedFreeOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseGroupedClaudeReviewSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  claudeOnly = true, groupedClaudeOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseGroupedClaudeRepairSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  claudeOnly = true, groupedClaudeRepairOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseSingleVerifiedFreeRoutingSpec extends GoalPhaseNativeReviewRoutingFixture(false, singleFreeOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhasePrepaidReviewRepairRoutingSpec extends GoalPhaseNativeReviewRoutingFixture(false, prepaidOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseExplicitFreeRoutingConstraintSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  singleFreeOnly = true, explicitFreeOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseProfileDefaultsSpec extends GoalPhaseNativeReviewRoutingFixture(false, profileDefaultsOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseCodexOnlyReviewRoutingSpec extends GoalPhaseNativeReviewRoutingFixture(false,
  profileDefaultsOnly = true, codexReviewOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseReviewPackageLoggingSpec extends GoalPhaseNativeReviewRoutingFixture(false, reviewOversizeOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseCodexCallerObservationSpec extends GoalPhaseNativeReviewRoutingFixture(false, codexObservationOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseProviderPreflightSpec extends GoalPhaseNativeReviewRoutingFixture(false, preflightOnly = true) {
  "Routing prerequisite attribution" should {
    "distinguish absent origin, missing issued scope and an excluded placement" in {
      import GoalPhaseOperatingProfiles.*
      Given("a selected standard policy and a recognized provider routing requirement")
      val selection = Selection(standard, revision, "default")
      val configured = Context(dispatchPolicy = Some(GoalPhaseDispatchPolicy.defaultPolicy))
      val delegated = GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, "ordinary",
        GoalPhaseDispatchPolicy.chain("ordinary"), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges)
      val capture = Capture(selection, None, None, None, None, None, dispatch = Some(delegated),
        dispatchDecision = WorkflowAiDispatch.standardDecision(delegated))
      When("a configured caller has no origin or an actual delegated capture has no scope")
      val noorigin = providerConfigurationBlock(configured, selection, required = true)
      val noscope = providerAssignmentBlock(capture)
      val exclusion = providerAssignmentBlock(capture.copy(dispatch = Some(delegated.copy(
        role = "parent", candidates = Vector("parent"), placement = "INLINE")), dispatchDecision = None))
      Then("the two missing prerequisites block and the captured inline policy remains an intentional exclusion")
      noorigin.map(_.reason) shouldBe Some(providerOriginMissing)
      noorigin.flatMap(_.property) shouldBe Some(GoalPhaseNativeExecution.logicalOrigin.name)
      noorigin.exists(_.fatal) shouldBe true
      noscope.map(_.reason) shouldBe Some(providerScopeMissing)
      noscope.exists(_.fatal) shouldBe true
      exclusion.map(_.reason) shouldBe Some(providerPolicyExcluded)
      exclusion.exists(_.fatal) shouldBe false
    }
  }
}
@org.scalatest.DoNotDiscover
@org.scalatest.tags.Slow
final class GoalPhaseRepairProviderFormattingSpec extends GoalPhaseNativeReviewRoutingFixture(false, formattingOnly = true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseRetainedCompileExcerptSpec
    extends GoalPhaseNativeReviewRoutingFixture(false, preflightOnly = true, retainedCompileExcerptOnly = true)

private[admission] abstract class GoalPhaseNativeReviewRoutingFixture(continuationOnly: Boolean, partitionOnly: Boolean = false,
    checkpointOnly: Boolean = false, canonicalFallbackOnly: Boolean = false, retainedEmptyAcceptanceOnly: Boolean = false,
    claudeOnly: Boolean = false, assignedOnly: Boolean = false, prelaunchOnly: Boolean = false,
    groupedFreeOnly: Boolean = false, groupedClaudeOnly: Boolean = false, groupedClaudeRepairOnly: Boolean = false,
    singleFreeOnly: Boolean = false, preflightOnly: Boolean = false, profileDefaultsOnly: Boolean = false,
    codexReviewOnly: Boolean = false,
    reviewOversizeOnly: Boolean = false, codexObservationOnly: Boolean = false, formattingOnly: Boolean = false,
    repairPreparationOnly: Boolean = false, prepaidOnly: Boolean = false, explicitFreeOnly: Boolean = false,
    retainedCompileExcerptOnly: Boolean = false, workOrderOnly: Boolean = false, referencedWorkOnly: Boolean = false)
    extends AnyWordSpec with Matchers with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _source_path = "src/main/scala/RepairExample.scala"
  private val _support_path = "src/main/scala/RepairSupport.scala"

  private def _reference_sources(value: String): Vector[(String, String)] =
    Vector(_source_path -> "RepairExample", _support_path -> "RepairSupport",
      "src/main/scala/RepairThird.scala" -> "RepairThird").map { (path, name) =>
      path -> (s"object $name { val value: Int = $value }\n" +
        Vector.tabulate(7600)(i => "// Reference fixture source " + i + " " + ("x" * 73) + "\n").mkString +
        "// The real referenced source ends here.\n")
    }

  private val _materialized = new java.util.IdentityHashMap[AiRecordRequest, String]()

  private def _generic(request: AiRecordRequest): io.circe.HCursor =
    parse(request.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor

  private def _materialize(request: AiRecordRequest): Unit = {
    val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder")
      .getOrElse(fail("Typed content supplier is absent")).value
      .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
    val text = supplier.get().toOption.getOrElse(fail("Typed content could not be materialized"))
    _materialized.put(request, text)
  }

  private def _offline_caller_result_(root: Path, checkout: Path, offered: V.GoalPhaseAdvanceResult,
    worker: String, result: GoalPhaseNativeWork.Result): Json = {
    val bundle = Path.of(".").toRealPath()
    val request = root.resolve("caller-request.json")
    val returned = root.resolve("caller-result.json")
    Files.writeString(request, take(offered.toRecord().toJsonStringC))
    Files.writeString(returned, take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC))
    val script =
      """import json, runpy, sys
        |from pathlib import Path
        |bundle, checkout, request, worker, result = sys.argv[1:]
        |root = Path(bundle)
        |adapter = runpy.run_path(str(root / 'scripts/goal-phase-dispatch.py'))
        |mapping = json.loads((root / 'skills/sm-goal-phase/dispatch-mappings.json').read_text())
        |capabilities = [dict(entry, availability='available', source='offline-fixture') for entry in mapping['assignments'].values()]
        |before = adapter['prepare'](json.loads(Path(request).read_text()), mapping, capabilities,
        |    root=root, repository=checkout, request_artifact=request)
        |started = adapter['launched'](before, before['launch'], {'task_name': worker})
        |returned = adapter['complete'](started, worker, json.loads(Path(result).read_text()))
        |print(json.dumps(adapter['caller_route_observation'](returned)))
        |""".stripMargin
    val output = root.resolve("caller-observation.json")
    val stderr = root.resolve("caller-adapter.stderr")
    val process = new ProcessBuilder("uv", "run", "--no-cache", "--managed-python", "--no-python-downloads",
      "python", "-c", script, bundle.toString, checkout.toString, request.toString, worker, returned.toString)
      .redirectOutput(output.toFile).redirectError(stderr.toFile).start()
    if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
      process.destroyForcibly()
      fail("The offline caller adapter did not finish")
    }
    withClue(Files.readString(stderr)) { process.exitValue() shouldBe 0 }
    parse(Files.readString(output)).fold(error => fail(error.message), identity)
  }

  private def _packet(request: AiRecordRequest): Json =
    Option(_materialized.get(request)).flatMap(_.linesIterator.toVector.lastOption).flatMap(parse(_).toOption)
      .getOrElse(fail("The issued provider input has no complete candidate packet"))

  private def _isRepair(request: AiRecordRequest): Boolean =
    _packet(request).hcursor.downField("scope").get[String]("kind").toOption.contains("RepairStep")

  private def _id(request: AiRecordRequest): String =
    _generic(request).get[String]("id").fold(error => fail(error.message), identity)

  private def _prepaid_response(request: AiRecordRequest, local: Boolean, decline: Boolean,
    result: => Record): AiRecordResponse = {
    val wire = _generic(request)
    val identity = _id(request)
    val prefix = identity + ":fixture:"
    val model = if (local) "fixture-local" else "gpt-6.2-sol"
    val active = prefix + (if (local) "ollama" else "prepaid")
    val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> identity,
      "ai.task.routing_policy" -> "default-v1", "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get)
    def _declined_(attempt: String, route: String, reason: String): Json = Json.obj(
      "attempt_id" -> Json.fromString(prefix + attempt), "route" -> Json.fromString(route),
      "disposition" -> Json.fromString("declined"), "reason" -> Json.fromString(reason))
    def _routes_(selected: Option[String], attempts: Vector[Json]): String = Json.obj(
      "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"), "request_id" -> Json.fromString(identity),
      "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
      "active_attempt_id" -> selected.fold(Json.Null)(Json.fromString), "attempts" -> Json.fromValues(attempts)).noSpaces
    val prior = Option.unless(local)(_declined_("ollama", "local-ollama", "no-verified-candidate")).toVector
    if (decline) {
      val reason = "prepaid-credit-exhausted-until-next-utc-day"
      val attempts = prior :+ _declined_("prepaid", "openai-prepaid-credit", reason)
      AiRecordResponse(Record.empty, None, metadata ++ Map("ai.task.disposition" -> "api-declined",
        "ai.task.reason" -> reason, "ai.task.route_attempts" -> _routes_(None, attempts)))
    } else {
      val observed = Map("ai.execution.provider" -> (if (local) "ollama" else "openai"), "ai.execution.model" -> model) ++
        (if (local) Map.empty else Map("ai.usage.reservation_basis" -> "provider-prepaid-balance",
          "ai.provider.http.request-id" -> ("req_fixture_prepaid_" + identity.split(":").last)))
      val receipt = Json.obj(observed.toVector.map((key, value) => key -> Json.fromString(value))*)
      val completed = Json.obj("attempt_id" -> Json.fromString(active),
        "route" -> Json.fromString(if (local) "local-ollama" else "openai-prepaid-credit"),
        "disposition" -> Json.fromString("completed"), "receipt" -> receipt)
      AiRecordResponse(result, Some(model), metadata ++ observed ++ Map("ai.task.disposition" -> "api-completed",
        "ai.task.route_attempts" -> _routes_(Some(active), prior :+ completed)))
    }
  }

  private def _repairPacket(request: AiRecordRequest): Json = {
    val envelope = _packet(request).hcursor
    val scope = envelope.downField("scope")
    scope.get[String]("kind").toOption shouldBe Some("RepairStep")
    scope.get[String]("resultType").toOption shouldBe Some("GoalPhaseWorkResult")
    val content = envelope.get[Vector[String]]("content").fold(error => fail(error.message), identity)
    content.size shouldBe 1
    val packet = content.head.linesIterator.toVector.lastOption.flatMap(parse(_).toOption)
      .getOrElse(fail("The repair material has no complete candidate packet"))
    scope.get[String]("purpose").toOption shouldBe packet.hcursor.get[String]("purpose").toOption
    scope.get[String]("candidate").toOption shouldBe packet.hcursor.get[String]("candidate").toOption
    packet
  }

  private lazy val _advisory_replay = Option.when(formattingOnly)(sys.env.get("SM_WORKFLOW_P34_ADVISORY_REPLAY"))
    .flatten.map { name =>
      val data = parse(Files.readString(Path.of(name))).fold(error => fail(error.message), identity).hcursor
      val replies = data.get[Vector[Json]]("replies").fold(error => fail(error.message), identity)
      val replacements = replies.map(_.hcursor.get[String]("replacement").fold(error => fail(error.message), identity)).distinct
      replies.size shouldBe 4
      replacements shouldBe Vector("42")
      val candidate = data.get[String]("candidate").fold(error => fail(error.message), identity)
      val output = data.get[String]("resultOutput").fold(error => fail(error.message), identity)
      (candidate, replacements.head, Path.of(output))
    }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val compile = super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("sbtPrograms absent")).mapArray(_.map(_.mapObject(
        _.add("operation", Json.fromString("compile")))))))
    val configured = if (workOrderOnly) compile.mapObject { fields =>
      val programs = fields("gitPrograms").get.mapArray(_.map(_.mapObject { program =>
        val limit = if (referencedWorkOnly) 8 * 1024 * 1024 else 1048576
        program.add("limits", program("limits").get.mapObject(_.add("stdoutBytes", limit.asJson)))
      }))
      fields.add("gitPrograms", programs)
    } else compile
    val base = P34ControlledMetalsFixture.withProgram(configured, root)
    if (!formattingOnly) base else {
      val capability = WorkflowScalaToolProcess.capability
      val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
        "terminationGraceMillis" -> 1000L, "stdinBytes" -> 1048576L, "stdoutBytes" -> 1048576L,
        "stderrBytes" -> 65536L, "argumentCount" -> 16L, "argumentBytes" -> 4096L,
        "artifactCount" -> 1L, "artifactBytes" -> 1L, "workAreaBytes" -> 4194304L)
        .map((key, value) => key -> Json.fromLong(value))*)
      val program = Json.obj("capability" -> Json.fromString(capability),
        "identity" -> Json.fromString("fixture-scalafmt-3-8-6"),
        "executable" -> Json.fromString(Path.of("scripts/sm-workflow-scala-tool-bridge.py").toRealPath().toString),
        "fixedArguments" -> Json.arr(Json.fromString("--java"),
          Json.fromString(Path.of(System.getProperty("java.home"), "bin", "java").toRealPath().toString),
          Json.fromString("--classpath-file"),
          Json.fromString(Path.of("target/sm-workflow/scala-tool-fixture/scalafmt-classpath.txt").toRealPath().toString)),
        "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
        "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")),
        "allowedArtifacts" -> Json.arr(), "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)
      base.mapObject { fields =>
        val grants = fields("grants").flatMap(_.asArray).getOrElse(Vector.empty).map { grant =>
          if (grant.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name))
            grant.mapObject(g => g.add("capabilities", Json.fromValues(
              g("capabilities").flatMap(_.asArray).getOrElse(Vector.empty) :+ Json.fromString(capability))))
          else grant
        }
        fields.add("grants", Json.fromValues(grants)).add("programs", Json.fromValues(
          fields("programs").flatMap(_.asArray).getOrElse(Vector.empty) :+ program))
      }
    }
  }

  private def _evidence_parameters(root: Path, goal: ThreeWorkflowRuntimeParameters.Goal): Map[String, String] = {
    Files.createDirectories(root.resolve("repository"))
    val path = Files.createDirectories(root.resolve("evidence")).toRealPath()
    val collection = EntityCollectionId("smworkflow", "cli", "provider_rejection_evidence").print
    val component = Json.fromString(SmWorkflowComponent.componentId.name)
    val workspace = Json.fromString("provider-rejection-evidence")
    val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields =>
      fields.add("records", Json.fromValues(fields("records").get.asArray.get :+ Json.obj(
        "componentId" -> component, "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection)))))
    val process = process_plan(root, "Goal", goal).mapObject(fields => fields
      .add("workspaces", Json.fromValues(fields("workspaces").get.asArray.get :+ Json.obj(
        "identity" -> workspace, "root" -> Json.fromString(path.toString))))
      .add("workspaceGrants", Json.fromValues(fields("workspaceGrants").get.asArray.get :+ Json.obj(
        "componentId" -> component, "workspaceId" -> workspace, "access" -> Json.fromString("manage")))))
    Map(CommonEvidence.declaration.name -> Json.obj("schemaVersion" -> Json.fromString(CommonEvidence.schemaVersion),
      "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection),
      "hostIdentity" -> Json.fromString("spec-host"), "workspaceIdentity" -> workspace,
      "directory" -> Json.fromString("entries")).noSpaces,
      "textus.subsystem.storage.plan" -> storage.noSpaces, "textus.subsystem.process-execution.plan" -> process.noSpaces)
  }

  private def _claude_parameters(root: Path, goal: ThreeWorkflowRuntimeParameters.Goal): Map[String, String] = {
    Files.createDirectories(root.resolve("repository"))
    val fake = root.resolve("fake-claude-review")
    val trace = root.resolve("fake-claude-review.trace")
    // This executable is a local fixture. It never invokes Claude or any provider.
    val assigned = root.getFileName.toString.startsWith("claude-assigned-")
    val capability = if (assigned) ClaudeCode.assignedEditCapability else ClaudeCode.capability
    val bridge = root.resolve("fixture-claude-assigned-bridge")
    if (assigned) {
      Files.copy(Path.of("scripts/sm-workflow-claude-code-no-tools.py"), bridge)
      require(bridge.toFile.setExecutable(true))
      Files.writeString(fake, """#!/usr/bin/python3
import json, pathlib, sys
request = sys.stdin.read()
work = json.loads(request.split('Issued WorkOrder:\n', 1)[1])
def find_input(value):
    if isinstance(value, dict):
        if value.get('kind') == 'RepairStep' and 'repairDirective' in value:
            return value
        for child in value.values():
            found = find_input(child)
            if found is not None:
                return found
    if isinstance(value, list):
        for child in value:
            found = find_input(child)
            if found is not None:
                return found
scope = find_input(work)
assert scope is not None
assert '--restricted' in sys.argv
assert sys.argv[sys.argv.index('--tools') + 1] == 'Read,Edit,Write'
with open(""" + "'" + trace.toString + "'" + """, 'a') as log:
    log.write('launched\n')
for name in ('RepairExample.scala', 'RepairSupport.scala'):
    file = pathlib.Path('src/main/scala') / name
    previous = file.read_text()
    assert '17' in previous
    file.write_text(previous.replace('17', '42'))
issues = [{'issueIdentity': i['identity'], 'disposition': 'FIXED', 'rationale': 'Restore both linked source values.'}
          for i in scope['issues']['issues']]
result = {'outcome': 'completed', 'summary': 'Restore the expected values in both sources.', 'findings': [],
          'issueReport': {'dispositions': issues}}
print(json.dumps({'type': 'result', 'subtype': 'success', 'is_error': False, 'structured_output': result}))
""")
    } else if (root.getFileName.toString.startsWith("grouped-claude-review-adverse-")) {
      Files.writeString(fake, """#!/bin/sh
cat >/dev/null
printf 'launched\n' >> '""" + trace.toString + """'
printf '%s\n' '{"type":"result","subtype":"success","is_error":false,"structured_output":{"outcome":"decision-needed","summary":"Independent review requires a decision.","findings":[]}}'
""")
    } else if (root.getFileName.toString.startsWith("claude-compiler-prelaunch-") || root.getFileName.toString.startsWith("claude-compiler-launch-uncertain-")) {
      Files.writeString(fake, "#!/bin/sh\nprintf 'unexpected launch\\n' >> '" + trace.toString + "'\nexit 1\n")
    } else if (root.getFileName.toString.startsWith("claude-compiler-refused-")) {
      Files.writeString(fake, "#!/bin/sh\ncat >/dev/null\nprintf 'launched\\n' >> '" + trace.toString + "'\nexit 1\n")
    } else if (root.getFileName.toString.startsWith("claude-compiler-") || groupedClaudeRepairOnly) {
      Files.writeString(fake, """#!/usr/bin/python3
import json, sys
request = json.load(sys.stdin)
prompt = request['prompt']
packet = json.loads(prompt.split('\n')[-1])
if 'sourceRanges' not in packet:
    sys.exit(1)
if 'claude-compiler-' in sys.argv[0]:
    tool_evidence = packet['repairToolEvidence']
    assert tool_evidence['candidate'] == packet['candidate']
    assert tool_evidence['observations']
    with open(""" + "'" + root.resolve("claude-compiler-packet.json").toString + "'" + """, 'w') as captured:
        json.dump(packet, captured)
with open(""" + "'" + trace.toString + "'" + """, 'a') as trace:
    trace.write(packet['sourceRanges'][0]['path'] + '\n')
if 'grouped-claude-repair-refused-' in sys.argv[0]:
    sys.exit(1)
source = packet['sourceRanges'][0]
issues = [{'issueIdentity': i['identity'], 'disposition': 'FIXED', 'rationale': 'Correct the compiler type error.'} for i in packet['assignedIssues']]
edit = {k: source[k] for k in ('path', 'blob', 'firstLine', 'lastLine')}
edit['expected'] = source['text']
edit['replacement'] = source['text'].replace('"broken"', '42').replace('17', '42')
if """ + (if (formattingOnly) "True" else "False") + """:
    edit['replacement'] = edit['replacement'].replace('= 42', '=42')
result = {'outcome': 'completed', 'summary': 'Correct the typed value.', 'files': [edit], 'issues': issues}
print(json.dumps({'type': 'result', 'subtype': 'success', 'is_error': False, 'structured_output': result}))
""")
    } else Files.writeString(fake, "#!/bin/sh\npayload=$(cat)\nprintf '%s' \"$payload\" | /usr/bin/shasum -a 256 >> '" +
      trace.toString + "'\nprintf '%s\\n' '{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"structured_output\":{\"outcome\":\"accept\",\"summary\":\"Independent fixture review accepted.\",\"findings\":[]}}'\n")
    require(fake.toFile.setExecutable(true))
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
      "terminationGraceMillis" -> 1000L, "stdinBytes" -> 524288L, "stdoutBytes" -> 1048576L,
      "stderrBytes" -> 65536L, "argumentCount" -> 1L, "argumentBytes" -> 1L,
      "artifactCount" -> 1L, "artifactBytes" -> 1L, "workAreaBytes" -> 4194304L)
      .map((key, value) => key -> Json.fromLong(value))*)
    val program = Json.obj("capability" -> Json.fromString(capability),
      "identity" -> Json.fromString("fixture-claude-review"),
      "executable" -> Json.fromString(if (assigned) bridge.toString else fake.toString),
      "fixedArguments" -> Json.fromValues((if (assigned) Vector(fake.toString, "assigned-edit")
        else Vector.empty).map(Json.fromString)),
      "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
      "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")), "allowedArtifacts" -> Json.arr(),
      "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)
    val process = process_plan(root, "Goal", goal).mapObject { fields =>
      val programs = fields("programs").flatMap(_.asArray).getOrElse(Vector.empty) :+ program
      val grants = fields("grants").flatMap(_.asArray).getOrElse(Vector.empty).map { grant =>
        if (grant.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name))
          grant.mapObject(g => g.add("capabilities", Json.fromValues(
            g("capabilities").flatMap(_.asArray).getOrElse(Vector.empty) :+ Json.fromString(capability))))
        else grant
      }
      fields.add("programs", Json.fromValues(programs)).add("grants", Json.fromValues(grants))
    }
    val common = ThreeWorkflowNormalHostFixture.collection("common_evidence")
    val grant = Json.obj("componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
      "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(common))
    val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields => fields.add("records",
      Json.fromValues(fields("records").flatMap(_.asArray).getOrElse(Vector.empty) :+ grant)))
    Map("textus.subsystem.storage.plan" -> storage.noSpaces,
      "textus.subsystem.process-execution.plan" -> process.noSpaces)
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    if (referencedWorkOnly) _reference_sources("41").foreach { (name, content) =>
      val file = root.resolve("repository").resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, content)
    }
    if (root.getFileName.toString.startsWith("compiler-independent-daily-") ||
        root.getFileName.toString.startsWith("compiler-preflight-") || root.getFileName.toString.startsWith("claude-compiler-")) {
      val build = root.resolve("repository/build.sbt")
      Files.writeString(build, Files.readString(build).replace("2.12.18", "3.3.8") +
        "Compile / scalacOptions += \"-color:never\"\n")
      if (retainedCompileExcerptOnly) Files.writeString(build, Files.readString(build) + """
        |Compile / sourceGenerators += Def.task {
        |  IO.append(baseDirectory.value.getParentFile / "compile-launches.txt",
        |    java.lang.ProcessHandle.current().pid().toString + "\n")
        |  System.err.println("FIXTURE_FAILED_COMPILE_STDERR")
        |  Seq.empty[java.io.File]
        |}.taskValue
        |""".stripMargin)
      if (formattingOnly) Files.writeString(build, Files.readString(build) + """
        |Compile / sourceGenerators += Def.task {
        |  val source = IO.read(baseDirectory.value / "src/main/scala/RepairExample.scala")
        |  val snapshots = baseDirectory.value.getParentFile / "formatter-compile-inputs"
        |  IO.createDirectory(snapshots)
        |  val index = Option(snapshots.list()).toSeq.flatten.size
        |  IO.write(snapshots / (index.toString + ".scala"), source)
        |  Seq.empty[java.io.File]
        |}.taskValue
        |""".stripMargin)
    }
  }

  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
    val commands = super._setup_commands_(root, scenario)
    if (!referencedWorkOnly) commands
    else {
      val commit = commands.indexWhere(_.contains("commit"))
      require(commit >= 0)
      commands.patch(commit, Vector(Vector("-C", root.resolve("repository").toString, "add", "--") ++
        _reference_sources("41").map(_._1)), 0)
    }
  }

  override protected def _setup_files_(root: Path, scenario: String, index: Int): Unit = {
    super._setup_files_(root, scenario, index)
    if (index == 2 && (root.getFileName.toString.startsWith("compiler-independent-daily-") ||
        root.getFileName.toString.startsWith("compiler-preflight-") || root.getFileName.toString.startsWith("claude-compiler-"))) {
      val repository = root.resolve("repository")
      Files.writeString(repository.resolve("project.yaml"),
        (if (formattingOnly) "build:\n  scalaVersion: \"3.3.8\"\nvalidation:\n  sharedScalaLint: true\n"
         else "validation:\n") + s"  metals:\n    enabled: $formattingOnly\n  scalafix:\n    enabled: false\n  scalafmt:\n    enabled: $formattingOnly\n")
      if (formattingOnly) Files.writeString(repository.resolve(".scalafmt.conf"),
        "version = \"3.8.6\"\nrunner.dialect = scala3\n")
      take(_run_setup_command_(Vector("-C", repository.toString, "add", "--", "project.yaml") ++
        Option.when(formattingOnly)(".scalafmt.conf").toVector))
    }
  }

  "The ordinary native GoalPhase review route" should {
    if (!continuationOnly && !claudeOnly && !formattingOnly) {
    "preserve distinctive adopted instructions in the final API request and actual controlled CLI launch" in {
      val candidate = Json.obj("head" -> Json.fromString("a" * 40), "tree" -> Json.fromString("b" * 40))
      val snapshot = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
      val plan = Json.obj("identity" -> Json.fromString("controlled-plan"), "revision" -> Json.fromString("5"),
        "phaseChecks" -> Vector("compile", "test").asJson,
        "steps" -> Json.arr(Json.obj("identity" -> Json.fromString("one"), "checks" -> Vector("compile", "test").asJson)))
      def application(kind: String): GoalPhaseStepStrategy.Application = {
        val draft = GoalPhaseStepStrategy.Application(GoalPhaseStepStrategy.applicationSchema,
          "controlled-session", "controlled-plan", "5", kind, Option.when(kind != "ReviewPhase")("one"), 9,
          snapshot, "phase-reference", Vector("step-reference"), Vector("compile", "test"),
          Vector(GoalPhaseStepStrategy.Instruction("phase:phase-reference", "DISTINCTIVE-P33: preserve cross-Step ABI"),
            GoalPhaseStepStrategy.Instruction("step:step-reference", "DISTINCTIVE-P33: inspect evidence, outside-view defects and repair regressions"),
            GoalPhaseStepStrategy.Instruction("strategy-safeguards", GoalPhaseStepStrategy.safeguards)), "")
        draft.copy(digest = GoalPhaseStrategy.sha256(io.circe.Printer.noSpaces.copy(sortKeys = true).print(draft.asJson)))
      }
      val captured = application("ReviewStep")
      val packet = Json.obj("kind" -> Json.fromString("ReviewStep"), "candidate" -> candidate,
        "contract" -> Json.obj("selectedPlan" -> plan, "stepIdentity" -> Json.fromString("one"),
          "strategyApplication" -> captured.asJson))
      GoalPhaseNativeReviewPackage.strategyApplicationMatches(packet) shouldBe true
      val prompt = GoalPhaseApiReview.includedReviewPrompt(packet.noSpaces, 512 * 1024).toOption.get._1
      prompt should include ("DISTINCTIVE-P33")
      prompt should include (captured.digest)
      prompt should include ("Phase 30")
      val dropped = packet.mapObject(_.add("contract", packet.hcursor.downField("contract").focus.get.mapObject(
        _.add("strategyApplication", captured.copy(instructions = captured.instructions.tail).asJson))))
      GoalPhaseNativeReviewPackage.strategyApplicationMatches(dropped) shouldBe false
      GoalPhaseNativeReviewPackage.strategyApplicationMatches(packet.mapObject(_.add("candidate",
        candidate.mapObject(_.add("tree", Json.fromString("c" * 40)))))) shouldBe false

      val requests = Vector("ImplementStep", "RepairStep", "ReviewStep", "ReviewPhase").map { kind =>
        val app = application(kind)
        val work = Json.obj("kind" -> kind.asJson, "selectedPlan" -> plan, "candidate" -> candidate,
          "stepIdentity" -> app.step.asJson)
        Json.obj("kind" -> "Request".asJson, "work" -> work,
          "issued_work_context" -> Json.obj("continuation_id" -> ("controlled:" + kind).asJson,
            "run_id" -> "controlled-session".asJson, "context" -> Json.obj("strategy_context" ->
              Json.obj("session" -> "controlled-session".asJson, "generation" -> 9.asJson, "application" -> app.asJson))))
      }
      val script = """import copy, importlib.util, json, sys
        |sys.dont_write_bytecode = True
        |spec = importlib.util.spec_from_file_location('controlled_dispatch', sys.argv[1])
        |a = importlib.util.module_from_spec(spec)
        |spec.loader.exec_module(a)
        |observed = []
        |for request in json.load(sys.stdin):
        |    state = dict(status='READY', launch=None, request=request, policy={'candidates':['ordinary']},
        |                 mapping={'assignments':{'ordinary':{'model':'gpt-6.2-sol','effort':'medium'}}},
        |                 attempts=[], contract='Return only the issued typed result.', repository='/controlled-fixture', role='ordinary')
        |    prepared = a.resolve(state, [dict(model='gpt-6.2-sol', effort='medium', availability='available', source='controlled')])
        |    assert prepared['status'] == 'PREPARED'
        |    def controlled_launch(**arguments):
        |        observed.append(arguments['message'])
        |        return {'agent_id': arguments['task_name']}
        |    controlled_launch(**prepared['launch'])
        |    changed = copy.deepcopy(request)
        |    changed['work']['candidate']['tree'] = 'c' * 40
        |    try:
        |        a.issued_strategy_application(changed)
        |        raise AssertionError('stale candidate accepted')
        |    except ValueError:
        |        pass
        |print(json.dumps(observed))
        |""".stripMargin
      val process = new ProcessBuilder("uv", "run", "--no-cache", "--managed-python", "--no-python-downloads", "python",
        "-c", script, Path.of("scripts/goal-phase-dispatch.py").toAbsolutePath.toString).redirectErrorStream(true).start()
      process.getOutputStream.write(requests.asJson.noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      process.getOutputStream.close()
      val output = new String(process.getInputStream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
      withClue(output) { process.waitFor() shouldBe 0 }
      val launched = parse(output).toOption.get.as[Vector[String]].toOption.get
      launched.size shouldBe 4
      launched.foreach { message =>
        message should include ("DISTINCTIVE-P33")
        message should include ("Phase 30")
        message should include ("mandatory registered check")
      }
    }
    "enable continuation only for the selected installed member" in {
      def runner: AiRunner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = Consequence.operationInvalid("unused")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = Consequence.operationInvalid("unused")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = Consequence.operationInvalid("unused")
      }
      val selected = runner
      val other = runner
      val component = ComponentId("org.example.ContinuationFixture")
      val socket = new AiRunnerSocketSet {}
      val base = SpiMemberMetadata("ai-runner", component.name, ComponentInstanceId.default(component),
        capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.provider-routing.v1"))
      socket.installSpiMembers(Vector(ResolvedSpiMember(selected, base)))
      WorkflowAiDispatch.supportsContinuation(socket, selected) shouldBe false
      socket.installSpiMembers(Vector(ResolvedSpiMember(selected, base.copy(capabilities = base.capabilities + "textus-ai.response-continuation.v1"))))
      WorkflowAiDispatch.supportsContinuation(socket, selected) shouldBe true
      WorkflowAiDispatch.supportsContinuation(socket, other) shouldBe false
      socket.installSpiMembers(Vector(ResolvedSpiMember(selected, base), ResolvedSpiMember(other,
        base.copy(capabilities = base.capabilities + "textus-ai.response-continuation.v1"))))
      WorkflowAiDispatch.supportsContinuation(socket, selected) shouldBe false
    }
    "fence an invocation-local continuation to its exact first receipt" in {
      val scope = WorkflowAiDispatch.continuationScope("work-1", "tree-1", "criteria-1", "request-1")
      val exchange = WorkflowAiDispatch.initialContinuation(scope)
      val claim = Record.dataAuto("kind" -> "claim")
      val first = exchange.apply(claim).toOption.get
      parse(first.toJsonStringC.toOption.get).toOption.get.hcursor.get[String]("kind").toOption shouldBe Some("initial")
      exchange.apply(claim).toOption shouldBe None
      val secret = "a" * 64
      val previous = Record.dataAuto("kind" -> "previous", "work" -> scope.work.value, "candidate" -> scope.candidate.value,
        "conditions" -> scope.conditions.value, "firstRequest" -> scope.firstRequest.value, "organization" -> "org-1",
        "project" -> "project-1", "model" -> "model-1", "responseId" -> "resp_1",
        "capability" -> secret, "provider" -> "openai")
      exchange.apply(previous).toOption.nonEmpty shouldBe true
      exchange.apply(previous).toOption shouldBe None
      exchange.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_other")) shouldBe None
      val next = exchange.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_1")).get
      next.toString should not include secret
      val second = parse(next.apply(claim).toOption.get.toJsonStringC.toOption.get).toOption.get.hcursor
      second.get[String]("kind").toOption shouldBe Some("follow-up")
      second.get[String]("capability").toOption shouldBe Some(secret)
      exchange.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_1")) shouldBe None
      next.apply(Record.dataAuto("kind" -> "no-result")).toOption.nonEmpty shouldBe true
      next.completedWithoutPrevious shouldBe true
      val local = WorkflowAiDispatch.initialContinuation(scope)
      local.apply(claim).toOption.nonEmpty shouldBe true
      local.apply(Record.dataAuto("kind" -> "no-result")).toOption.nonEmpty shouldBe true
      local.completedWithoutPrevious shouldBe true
      local.followup(Map.empty) shouldBe None
      val crossed = WorkflowAiDispatch.initialContinuation(scope)
      crossed.apply(claim).toOption.nonEmpty shouldBe true
      val wrong = Record.dataAuto("kind" -> "previous", "work" -> scope.work.value, "candidate" -> ("0" * 64),
        "conditions" -> scope.conditions.value, "firstRequest" -> scope.firstRequest.value, "organization" -> "org-1",
        "project" -> "project-1", "model" -> "model-1", "responseId" -> "resp_1",
        "capability" -> secret, "provider" -> "openai")
      crossed.apply(wrong).toOption shouldBe None
      crossed.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_1")) shouldBe None
    }
    }
    val continuationModes = Vector("independent-repair", "dependent-repair", "expanded-daily-repair", "expanded-uncertain-repair")
    val originalModes = Vector("completed", "grouped-completed", "missing-acceptance", "declined", "context-incomplete", "uncertain",
      "completed-http-identity", "configuration-preflight", "configuration-no-send", "daily-uncertain", "reissue-unknown",
      "reissue-canonical-rejection", "review-repair", "generic-uncertain",
      "generic-repair-uncertain", "generic-repair-timeout", "file-effect-uncertain",
      "legacy-only", "required-generic-only", "local-repair")
    val partitionModes = Vector("many-independent-findings", "compiler-independent-daily")
    val checkpointmodes = Vector("interrupted-group-repair", "interrupted-daily-repair", "interrupted-first-followup", "generic-repair-uncertain", "generic-repair-timeout", "generic-review-timeout")
    val automaticmodes = Vector("automatic-daily-corrected", "automatic-daily-codex", "automatic-daily-uncertain",
      "automatic-daily-exhausted")
    val canonicalmodes = Vector("canonical-codex-fallback", "canonical-with-unresolved-route", "public-result-to-codex")
    val auditCaller = reviewOversizeOnly || codexObservationOnly
    val modes = if (referencedWorkOnly) Vector("file-work-review", "compiler-preflight-file-work-repair",
      "compiler-preflight-file-work-partial")
      else if (workOrderOnly) Vector("work-order-review", "work-order-large-review", "work-order-review-preflight",
      "compiler-preflight-work-order-uncertain")
      else if (_advisory_replay.nonEmpty) Vector("claude-compiler-local-success-evidence-empty")
      else if (formattingOnly) Vector("claude-compiler-local-success", "claude-compiler-openai-success",
        "claude-compiler", "claude-compiler-refused").flatMap(mode =>
          Vector(mode + "-evidence-empty", mode + "-evidence-rejected"))
      else if (auditCaller) Vector("review-package-oversize", "compiler-preflight-log-join")
      else if (retainedCompileExcerptOnly) Vector("compiler-preflight-no-policy")
      else if (preflightOnly) Vector("default-policy-review", "compiler-preflight-no-policy", "required-missing-policy",
        "compiler-preflight-local", "compiler-preflight-daily", "compiler-preflight-excluded",
        "compiler-preflight-provider-config", "configuration-no-send")
      else if (prepaidOnly) Vector("completed-http-identity", "compiler-preflight-local", "compiler-preflight-daily",
        "claude-fake-review", "claude-compiler-refused")
      else if (explicitFreeOnly) Vector("completed-http-identity")
      else if (singleFreeOnly) Vector("completed-http-identity", "local-repair")
      else if (groupedClaudeOnly) Vector("grouped-claude-review", "grouped-claude-review-first", "grouped-claude-review-both", "grouped-claude-review-adverse")
      else if (groupedClaudeRepairOnly) Vector("grouped-claude-repair", "grouped-claude-repair-refused")
      else if (groupedFreeOnly) Vector("grouped-completed", "independent-repair")
      else if (prelaunchOnly) Vector("claude-compiler-prelaunch", "claude-compiler-launch-uncertain")
      else if (assignedOnly) Vector("claude-assigned-bug", "claude-assigned-timeout", "claude-assigned-unconfirmed")
      else if (claudeOnly) Vector("claude-fake-review", "claude-compiler", "claude-compiler-refused", "claude-compiler-unadmitted") else if (retainedEmptyAcceptanceOnly) Vector("retained-empty-criteria-review") else if (canonicalFallbackOnly) canonicalmodes ++ automaticmodes else if (checkpointOnly) checkpointmodes else if (partitionOnly) partitionModes
      else if (repairPreparationOnly)
        Vector("repair-preparation-no-send", "repair-preparation-legacy", "repair-preparation-unproven",
          "repair-preparation-legacy-retry", "repair-preparation-unproven-retry", "repair-preparation-unproven-prior")
      else if (continuationOnly) continuationModes else originalModes ++ automaticmodes
    val episodes = if (codexReviewOnly) Vector(
      "caller-profile-with-generic-socket" -> Some("codex-cli"),
      "caller-profile-with-provider-socket" -> Some("codex-cli")
    ) else if (profileDefaultsOnly) Vector(
      "completed-http-identity" -> Some("mini-full"),
      "compiler-preflight-local" -> Some("mini-full"),
      "compiler-preflight-local" -> Some("mini-local"),
      "compiler-preflight-daily" -> Some("mini-api"),
      "completed-http-identity" -> Some("air-full"),
      "caller-profile-default" -> Some("codex-cli"),
      "caller-profile-override" -> Some("codex-cli"),
      "caller-role-resolution" -> Some("codex-cli")
    ) else modes.map(_ -> Option.empty[String])
    episodes.foreach { (fixture, profile) =>
      val fixtureParts = fixture.split("-evidence-", 2)
      val mode = fixtureParts.head
      val scenario = if (prepaidOnly) mode match {
        case "completed-http-identity" => "prepaid review without Claude registration"
        case "compiler-preflight-local" => "local compiler repair before prepaid credit"
        case "compiler-preflight-daily" => "prepaid compiler repair after a local decline"
        case "claude-fake-review" => "Claude review after local and prepaid declines"
        case "claude-compiler-refused" => "Codex compiler repair after local, prepaid and Claude declines"
        case _ => fixture
      } else if (explicitFreeOnly) "verified-free review with prepaid credit and an explicit free-only policy"
      else profile.fold(fixture)(name => s"$fixture with $name")
      val explicitOrigin = mode == "caller-profile-override" || codexReviewOnly
      val resolveRole = mode == "caller-role-resolution" || codexObservationOnly
      val auditRepair = mode == "compiler-preflight-log-join"
      val genericonly = mode == "caller-profile-with-generic-socket"
      val disabledproviders = genericonly || mode == "caller-profile-with-provider-socket"
      val callerOnly = mode == "caller-profile-default" || explicitOrigin || resolveRole || auditRepair || disabledproviders
      s"exercise the $scenario route without replay" in {
        Given("an isolated logical-dispatch Phase with a real candidate and a synthetic bounded OpenAI runner")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/native-review-attempt").toAbsolutePath)
        val root = Files.createTempDirectory(parent, mode + "-").toRealPath()
        if (formattingOnly) P34ControlledMetalsFixture.configure(root, "repair-route-matrix-" + fixtureParts.last)
        val defaultprofile = Set("default-policy-review", "compiler-preflight-no-policy", "required-missing-policy")(mode)
        val excluded = mode == "compiler-preflight-excluded"
        val compileconfig = mode == "compiler-preflight-provider-config"
        val shortcompile = Set("compiler-preflight-local", "compiler-preflight-daily",
          "compiler-preflight-work-order-uncertain")(mode) || mode.startsWith("compiler-preflight-file-work")
        val prepaidfallback = prepaidOnly && Set("claude-fake-review", "claude-compiler-refused")(mode)
        val groupedReview = mode == "grouped-completed" || groupedClaudeOnly
        val input = V.GoalPhaseStartInput("native-review-fixture", "sm-workflow")
        val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
        val normal = ThreeWorkflowNormalHostFixture.definition(root)
        val retainedempty = mode == "retained-empty-criteria-review"
        val configuredacceptance = mode == "missing-acceptance" || retainedempty
        val automatic = automaticmodes.contains(mode)
        val publicrejection = mode == "public-result-to-codex"
        val canonicalreissue = mode == "reissue-canonical-rejection" || canonicalmodes.contains(mode) || automatic
        val many = mode == "many-independent-findings" || mode == "interrupted-group-repair"
        val interruptedFirst = mode == "interrupted-first-followup"
        val interruptedDaily = mode == "interrupted-daily-repair" || interruptedFirst
        val interruptedGroup = mode == "interrupted-group-repair"
        val repairpreparation = mode.startsWith("repair-preparation-")
        // The provider answers, but omits the disposition of its assigned issue.
        val unadmitted = mode == "claude-compiler-unadmitted"
        val callerRepair = mode == "claude-compiler-refused" || prelaunchOnly || unadmitted
        val apiFormatRoute = Map("claude-compiler-local-success" -> "local-ollama", "claude-compiler-unadmitted" -> "local-ollama",
          "claude-compiler-openai-success" -> "openai-daily").get(mode)
        val compiler = apiFormatRoute.nonEmpty || shortcompile || compileconfig || excluded || auditRepair || mode == "compiler-preflight-no-policy" || Set("compiler-independent-daily", "claude-compiler", "claude-compiler-refused", "claude-compiler-prelaunch", "claude-compiler-launch-uncertain")(mode)
        val independent = mode == "independent-repair" || groupedClaudeRepairOnly || many
        val dependent = mode == "dependent-repair"
        val expanded = Set("expanded-daily-repair", "expanded-uncertain-repair", "interrupted-daily-repair", "interrupted-first-followup")(mode)
        val localrepair = apiFormatRoute.nonEmpty || shortcompile || Set("local-repair", "claude-compiler", "claude-compiler-refused", "claude-compiler-prelaunch", "claude-compiler-launch-uncertain",
          "claude-assigned-bug", "claude-assigned-timeout", "claude-assigned-unconfirmed")(mode) || continuationModes.contains(mode) ||
          partitionModes.contains(mode) || groupedClaudeRepairOnly || interruptedGroup || interruptedDaily
        val repairing = localrepair || repairpreparation ||
          Set("review-repair", "generic-repair-uncertain", "generic-repair-timeout", "file-effect-uncertain")(mode)
        val expected = if (referencedWorkOnly) _reference_sources("42").head._2
        else if (mode == "work-order-large-review")
          "object RepairExample { val value: Int = 42 }\n" +
            Vector.tabulate(6200)(i => "// Review statement " + i + " " + ("x" * 73) + "\n").mkString
        else if (formattingOnly)
          "import java.net.URI\n\nobject RepairExample {\n  val uri = URI.create(\"urn:fixture\")\n" +
            "  val value: Int = 42\n}\n"
        else if (independent || compiler || !repairing) "object RepairExample { val value: Int = 42 }\n"
        else "object RepairExample { val value: Int = 42 + RepairSupport.value - 42 }\n" +
          (if (expanded) ("\n" * 40) + "// Additional fixture evidence outside the first source range.\n" else "")
        val replacements = Vector(_source_path -> expected, _support_path -> "object RepairSupport { val value: Int = 42 }\n") ++
          Option.when(many)("src/main/scala/RepairThird.scala" ->
            "object RepairThird {\n  val unrelated: String = \"keep\"\n  val enabled: Boolean = true\n}\n")
        val sources = if (referencedWorkOnly) _reference_sources("42").map { (path, content) =>
          path -> (if (compiler && path == _source_path) content.replace("= 42", "= \"broken\"") else content)
        } else if (formattingOnly) Vector(_source_path ->
          expected.stripPrefix("import java.net.URI\n\n").replace("42", "\"broken\""))
          else if (compiler) (if (mode.startsWith("claude-compiler") || mode.startsWith("compiler-preflight-"))
          replacements.take(1) else replacements).map((path, text) => path -> text.replace("42", "\"broken\""))
          else if (repairing) replacements.map((path, text) => path -> text.replace("42", "17").replace("= true", "= false"))
          else if (groupedReview) replacements
          else Vector(_source_path -> expected)
        val paths = sources.map(_._1)
        val finding = s"$_source_path:1 and $_support_path:1 both return 17; restore the required value 42."
        val findings = if (independent || dependent) paths.map { path =>
          if (path.endsWith("RepairThird.scala")) s"$path:3 initializes enabled to false; restore true."
          else s"$path:1 returns 17; restore the required value 42."
        }
          else Vector(finding)
        val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
          stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
          phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
        val classification = Option.when(excluded) {
          import GoalPhaseWorkClassification.*
          val coding = Classification(Kind.CODING, Complexity.STANDARD, Domain.PROGRAMMING, Footprint.SMALL)
          Assignment(coding, coding.copy(nature = Some("parent-inline")), coding.copy(kind = Kind.REVIEW))
        }
        val plan = GoalPhaseOrderedProgression.Plan("fixture-native-review", "1", input.phaseIdentity,
          input.repositoryIdentity, Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the isolated sources with value 42",
            paths, Vector.empty, Vector(check.identity), workClassification = classification)), Vector(check.identity), repairLimit = 4,
          acceptance = Option.when(configuredacceptance)(GoalPhaseAcceptanceBoundary.Adoption("Verify the source change",
            Vector(GoalPhaseAcceptanceBoundary.Condition("source-ready", if (retainedempty) "phase" else "step",
              true, "Verify the changed source")))))
        val caller = "fixture-native-review-origin"
        if (explicitFreeOnly) And("the host configures prepaid credit and explicitly requires free routing")
        val parameters = (if (profile.nonEmpty) profile.map("textus.ai.profile" -> _).toMap
          else if (defaultprofile) Map.empty[String, String] else
          Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision,
            GoalPhaseNativeExecution.logicalOrigin.name -> caller)) ++
          Map("textus.resource.url.file.roots" -> root.resolve("repository").toString) ++
          (if (disabledproviders) Map("textus.ai.bounded-task.openai" -> "false",
            "textus.ai.bounded-task.local-ollama" -> "false") else Map.empty[String, String]) ++
          Option.when(explicitOrigin || retainedCompileExcerptOnly)(GoalPhaseNativeExecution.logicalOrigin.name -> caller) ++
          (if (Set("required-generic-only", "required-missing-policy")(mode)) Map(ThreeWorkflowRuntimeParameters.aiRoutingPolicy.name -> "local-complimentary-priority") else Map.empty[String, String]) ++
          Option.when(auditCaller && !auditRepair)(GoalPhaseApiReview.maxBytes.name -> "256") ++
          (if (workOrderOnly || auditCaller && !auditRepair) {
            val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields => fields.add("records",
              Json.fromValues(fields("records").get.asArray.get :+ Json.obj(
                "componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
                "storeName" -> Json.fromString("workflow"),
                "collection" -> Json.fromString(ThreeWorkflowNormalHostFixture.collection("common_evidence"))))))
            Map("textus.subsystem.storage.plan" -> storage.noSpaces)
          } else Map.empty[String, String]) ++
          (if (canonicalreissue) _evidence_parameters(root, host.goal) else Map.empty[String, String]) ++
          (if (claudeOnly || prepaidfallback || formattingOnly && mode.startsWith("claude-compiler"))
            _claude_parameters(root, host.goal) else Map.empty[String, String]) ++
          Option.when(prepaidOnly || explicitFreeOnly)("textus.ai.bounded-task.openai-credit-mode" -> "prepaid-no-auto-recharge") ++
          Option.when(prepaidOnly)("textus.ai.bounded-task.openai-daily-machine-share-percent" -> "0") ++
          Option.when(explicitFreeOnly)(ThreeWorkflowRuntimeParameters.aiRoutingPolicy.name -> "local-complimentary-priority")
        val provider = ComponentId("org.example.NativeReviewFixture")
        var calls = Vector.empty[AiRecordRequest]
        var sentReviews = Vector.empty[AiRecordRequest]
        var callerLocalWorks = Vector.empty[String]
        var callerRoles = Vector.empty[String]
        var callerObservations = Vector.empty[Json]
        var liverepairintents = Map.empty[String, String]
        var fixtureErrors = Vector.empty[String]
        var replayStarted = Option.empty[Long]
        var workOrders = Vector.empty[(String, Json)]
        var changedFiles = 0

        def _file_work_response_(req: AiRecordRequest): Consequence[AiRecordResponse] = {
          val contract = req.metadata("ai.task.contract")
          val ids = parse(req.metadata("ai.task.review")).toOption.get.hcursor
          val scope = parse(req.metadata("ai.task.work-order-files")).toOption.get
          val files = scope.hcursor.get[Vector[Json]]("files").toOption.get
          val original = scope.hcursor.get[Long]("originalWorkBytes").toOption.get
          val workspace = scope.hcursor.get[String]("workspaceId").toOption.get
          val isRepair = files.exists(_.hcursor.get[Boolean]("editable").contains(true))
          val request = ids.get[String]("requestId").toOption.get
          val work = ids.get[String]("workIdentity").toOption.get
          val candidate = ids.get[String]("candidateIdentity").toOption.get
          val revision = ids.get[String]("candidateRevision").toOption.get
          val worktree = root.resolve("repository")
          val inputBytes = Json.obj("contract" -> contract.asJson, "prompt" -> req.prompt.asJson, "schema" ->
            parse(req.schema.getString("schemaJson").getOrElse(req.schema.toJsonStringC.TAKE)).toOption.get,
            "files" -> files.asJson).noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
          original should be > (2L * 1024 * 1024)
          inputBytes should be < GoalPhaseCoreReview.fileWorkOrderLimit
          req.prompt should not include "The real referenced source ends here."
          workOrders :+= contract -> ids.value
          def _path_(kind: String): Path =
            worktree.resolve(files.find(_.hcursor.get[String]("kind").contains(kind)).get.hcursor.get[String]("path").toOption.get)
          val actualSource = _path_("source")
          Files.readString(actualSource) should include ("The real referenced source ends here.")
          Files.readString(_path_("diff")) should include ("val value: Int")
          val referencedSourceBytes = files.filter(_.hcursor.get[String]("kind").contains("source")).map { row =>
            Files.size(worktree.resolve(row.hcursor.get[String]("path").toOption.get))
          }.sum
          referencedSourceBytes should be > (2L * 1024 * 1024)
          val evidence = parse(Files.readString(_path_("evidence"))).toOption.get
          files.filter(_.hcursor.get[Boolean]("editable").contains(true)).map(_.hcursor.get[String]("path").toOption.get) shouldBe
            (if (isRepair) _reference_sources("42").map(_._1) else Vector.empty)
          val model = "fixture-claude"
          val callback = req.properties.find(_.name == GoalPhaseReviewRouteAdmission.property).get.value
            .asInstanceOf[java.util.function.Function[String, String]]
          val admission = Json.obj("contract" -> "textus-ai.review-state-owner.v1".asJson, "operation" -> "admit".asJson,
            "request_id" -> request.asJson, "work_identity" -> work.asJson, "candidate_identity" -> candidate.asJson,
            "candidate_revision" -> revision.asJson, "route" -> "claude-cli".asJson, "model" -> model.asJson,
            "attempt_id" -> request.asJson, "evidence_continuation" -> Json.Null,
            "workspace_id" -> workspace.asJson, "original_work_bytes" -> original.asJson, "file_scope" -> files.asJson,
            "admitted_text" -> Json.True)
          callback.apply(admission.mapObject(_.remove("admitted_text")).noSpaces) shouldBe """{"admitted":false}"""
          callback.apply(admission.noSpaces) shouldBe """{"admitted":true}"""
          val matcher = req.properties.find(_.name == GoalPhaseReferencedWork.contentMatcherProperty).get.value
            .asInstanceOf[java.util.function.BiPredicate[String, String]]
          files.foreach { row =>
            val name = row.hcursor.get[String]("path").toOption.get
            val path = worktree.resolve(name)
            val issued = Files.readString(path)
            matcher.test(name, issued) shouldBe true
            Files.writeString(path, issued + "\nchanged after admit")
            try matcher.test(name, Files.readString(path)) shouldBe false
            finally Files.writeString(path, issued)
          }
          matcher.test("unissued.txt", "outside selection") shouldBe false
          if (isRepair) {
            val previous = Files.readString(actualSource)
            previous should include ("\"broken\"")
            Files.writeString(actualSource, previous.replace("\"broken\"", "42"))
            changedFiles += 1
          }
          val partial = isRepair && mode == "compiler-preflight-file-work-partial"
          val disposition = if (partial) "uncertain" else "completed"
          callback.apply(admission.mapObject(_.add("operation", "observe".asJson).add("disposition", disposition.asJson)
            .add("receipt", Json.obj("provider" -> "claude-code".asJson, "model" -> model.asJson))).noSpaces) shouldBe
            """{"recorded":true}"""
          val changed = if (isRepair) Vector(_source_path) else Vector.empty
          val receipt = Map("ai.execution.provider" -> "claude-code", "ai.execution.model" -> model,
            "ai.execution.selected_model" -> model,
            "ai.execution.program" -> "fixture-claude-work-order", "ai.execution.exit_code" -> "0",
            "ai.execution.elapsed_millis" -> "11", "ai.task.contract" -> contract, "ai.task.id" -> request,
            "ai.task.work_identity" -> work, "ai.task.candidate_identity" -> candidate, "ai.task.candidate_revision" -> revision,
            "ai.task.attempt_id" -> request, "ai.task.route" -> "claude-cli", "ai.task.workspace_id" -> workspace,
            "ai.task.encoded_bytes" -> original.toString, "ai.task.process_input_bytes" -> inputBytes.toString,
            "ai.task.changed_paths" -> changed.asJson.noSpaces,
            "ai.task.disposition" -> (if (partial) "api-uncertain" else "completed"))
          val result = if (partial) Record.empty else if (!isRepair)
            Record.dataAuto("outcome" -> "accept", "summary" -> "Reviewed the actual referenced code and diff",
              "findings" -> Vector.empty[String])
          else {
            val issues = evidence.hcursor.get[Vector[Json]]("assignedIssues").getOrElse(Vector.empty).map { issue =>
              Record.dataAuto("issueIdentity" -> issue.hcursor.get[String]("identity").toOption.get,
                "disposition" -> "FIXED", "rationale" -> "The fixture correction repairs the type error.")
            }
            Record.dataAuto("outcome" -> "completed", "summary" -> "The managed edit corrected the actual source file.",
              "findings" -> Vector.empty[String], "issueReport" -> Record.dataAuto("dispositions" -> issues))
          }
          Consequence.success(AiRecordResponse(result, Some(model), receipt))
        }

        def _work_order_response_(req: AiRecordRequest): Consequence[AiRecordResponse] = {
          val contract = req.metadata("ai.task.contract")
          val large = contract == GoalPhaseCoreReview.largeWorkOrderCapability
          val text = if (large) req.prompt else {
            _materialize(req)
            _materialized.get(req)
          }
          val packet = parse(text).fold(error => fail(error.message), identity)
          workOrders :+= contract -> packet
          if (mode == "work-order-review-preflight")
            return Consequence.configurationInvalid("Fixture refuses the WorkOrder before route admission")
          val request = packet.hcursor.get[String]("requestId").toOption.get
          val work = packet.hcursor.get[String]("workIdentity").toOption.get
          val candidate = packet.hcursor.get[String]("candidateIdentity").toOption.get
          val revision = packet.hcursor.get[String]("candidateRevision").toOption.get
          val classification = if (large) parse(req.metadata("ai.task.work-routing")).toOption.get.hcursor else _generic(req)
          classification.get[String]("workKind") shouldBe Right(if (compiler) "compiler-repair" else "independent-review")
          val purpose = classification.get[String]("workPurpose").toOption.get
          if (!compiler && workOrders.size > 1 && purpose == "integration")
            classification.get[String]("executionClass") shouldBe Right("advanced-thinking")
          else {
            purpose shouldBe (if (compiler) "compiler-diagnostic" else "implementation")
            classification.get[String]("executionClass") shouldBe Right(if (compiler) "simple-thinking" else "standard-work")
          }
          val attempt = if (large) request else request + ":provider"
          val route = if (large) "claude-cli" else if (compiler) "openai-complimentary-monthly" else "local-ollama"
          val model = if (large) "fixture-claude" else "fixture-model"
          val provider = if (large) "claude-code" else if (compiler) "openai" else "ollama"
          val callback = req.properties.find(_.name == GoalPhaseReviewRouteAdmission.property).get.value
            .asInstanceOf[java.util.function.Function[String, String]]
          val admission = Json.obj("contract" -> "textus-ai.review-state-owner.v1".asJson, "operation" -> "admit".asJson,
            "request_id" -> request.asJson, "work_identity" -> work.asJson, "candidate_identity" -> candidate.asJson,
            "candidate_revision" -> revision.asJson, "route" -> route.asJson, "model" -> model.asJson,
            "attempt_id" -> attempt.asJson, "evidence_continuation" -> Json.Null)
          val disposition = if (compiler) "uncertain" else "completed"
          if (!large) {
            // A provider worker must hand the claim back to the dispatch owner before any send.
            val job = new java.util.concurrent.FutureTask[String](() => callback.apply(admission.noSpaces))
            new Thread(job, "fixture-ai-core-deadline").start()
            job.get(15L, java.util.concurrent.TimeUnit.SECONDS) shouldBe """{"admitted":false}"""
            callback.asInstanceOf[GoalPhaseReviewRouteAdmission.Callback].refusal shouldBe
              Some("callback-outside-dispatch-thread")
          }
          callback.apply(admission.noSpaces) shouldBe """{"admitted":true}"""
          callback.apply(admission.mapObject(_.add("operation", "observe".asJson).add("disposition", disposition.asJson)
            .add("receipt", Json.obj("provider" -> provider.asJson, "model" -> model.asJson))).noSpaces) shouldBe
            """{"recorded":true}"""
          val facts = Map("ai.execution.provider" -> provider, "ai.execution.model" -> model)
          val routes = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson,
            "request_id" -> request.asJson, "work_identity" -> work.asJson,
            "active_attempt_id" -> attempt.asJson, "attempts" -> Json.arr(Json.obj("attempt_id" -> attempt.asJson,
              "route" -> route.asJson, "disposition" -> disposition.asJson, "receipt" -> facts.asJson)))
          val metadata = facts ++ Map("ai.task.contract" -> contract, "ai.task.id" -> request,
            "ai.task.work_identity" -> work, "ai.task.encoded_bytes" -> text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toString,
            "ai.task.disposition" -> (if (compiler) "api-uncertain" else if (large) "completed" else "api-completed")) ++
            (if (large) Map("ai.task.route" -> route, "ai.task.attempt_id" -> attempt,
              "ai.task.candidate_identity" -> candidate, "ai.task.candidate_revision" -> revision)
             else Map("ai.task.route_attempts" -> routes.noSpaces, "ai.task.routing_policy" -> "verified-free-v1"))
          val result = if (compiler) Record.empty else Record.dataAuto("outcome" -> "accept",
            "summary" -> "Fixture review accepts the actual source", "findings" -> Vector.empty[String])
          Consequence.success(AiRecordResponse(result, Some(model), metadata))
        }

        def _repaired_(packet: Json, disposed: Boolean = true): Record = {
          val literal = _advisory_replay.fold("42") { case (candidate, replacement, _) =>
            packet.hcursor.get[String]("candidate").toOption shouldBe Some(candidate)
            replayStarted = Some(System.nanoTime())
            replacement
          }
          val issues = packet.hcursor.get[Vector[Json]]("assignedIssues").toOption.get
          val dispositions = issues.map { issue =>
            val identity = issue.hcursor.get[String]("identity").toOption.get
            Record.dataAuto("issueIdentity" -> identity, "disposition" -> "FIXED", "rationale" -> "The fixture literals now agree.")
          }
          val ranges = packet.hcursor.get[Vector[Json]]("sourceRanges").toOption.get
          val files = ranges.map { row =>
            val range = row.hcursor
            val path = range.get[String]("path").toOption.get
            val original = range.get[String]("text").toOption.get
            val replacement = original.replace("17", "42").replace("= false", "= true").replace("\"broken\"", literal)
            Record.dataAuto("path" -> path, "blob" -> range.get[String]("blob").toOption.get,
              "firstLine" -> range.get[Int]("firstLine").toOption.get, "lastLine" -> range.get[Int]("lastLine").toOption.get,
              "expected" -> original, "replacement" -> (if (formattingOnly) replacement.replace("= 42", "=42") else replacement))
          }
          Record.dataAuto("outcome" -> "completed", "summary" -> "Restored both bounded source values.",
            "files" -> files, "issues" -> (if (disposed) dispositions else Vector.empty[Record]))
        }
        val runner = new AiRunner {
          def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected generate")
          def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected chat")
          def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = try {
            if (req.metadata.get("ai.task.contract").contains(GoalPhaseCoreReview.fileWorkOrderCapability))
              return _file_work_response_(req)
            if (req.metadata.get("ai.task.contract").exists(
                Set(GoalPhaseCoreReview.workOrderCapability, GoalPhaseCoreReview.largeWorkOrderCapability)))
              return _work_order_response_(req)
            if (req.metadata.get("ai.task.contract").contains("textus-ai.codex-caller-observation.v1")) {
              codexObservationOnly shouldBe true
              req.prompt shouldBe empty
              req.properties shouldBe empty
              callerObservations :+= parse(req.metadata("ai.task.codex-observation")).toOption.get
              Files.writeString(root.resolve("typed-codex-observations.jsonl"),
                callerObservations.last.noSpaces + "\n", java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND)
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.codex-caller-observation.v1", "ai.task.disposition" -> "recorded")))
            }
            val wire = _generic(req)
            val typedId = _id(req)
            val thinking = wire.get[String]("thinkingModel").fold(error => fail(error.message), identity)
            // Every request names its real kind. The provider owns the order of the routes.
            wire.get[String]("workKind").toOption should not contain "scoped-analysis"
            if (wire.get[String]("callerRole").isRight) {
              wire.get[String]("contextAccess").toOption shouldBe Some("caller-local")
              wire.get[String]("callerModel").isRight shouldBe false
              wire.get[String]("callerEffort").isRight shouldBe false
              val role = wire.get[String]("callerRole").toOption.get
              callerRoles :+= role
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "caller-execution", "ai.task.reason" -> "caller role fixture",
                "ai.task.thinking_model" -> thinking, "ai.task.caller_role" -> role,
                "ai.task.caller_model" -> (if (codexObservationOnly) "gpt-6.1-terra" else "fixture-" + role),
                "ai.task.caller_effort" -> (if (codexObservationOnly) "high" else "medium"))))
            }
            val caller = thinking match {
              case "standard-thinking" => ("gpt-6.1-terra", "high")
              case "independent-technical-review" => ("gpt-6.1-sol", "high")
              case "bounded-source-correction" => ("gpt-6.1-terra", "high")
              case other => fail(s"Unexpected fixture thinking model: $other")
            }
            wire.downField("callerModel").focus shouldBe None
            wire.downField("callerEffort").focus shouldBe None
            if (wire.get[String]("contextAccess").toOption.contains("caller-local")) {
              callerLocalWorks :+= wire.get[String]("workIdentity").fold(error => fail(error.message), identity)
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "caller-execution", "ai.task.reason" -> "caller-local fixture",
                "ai.task.thinking_model" -> thinking,
                "ai.task.caller_model" -> caller._1, "ai.task.caller_effort" -> caller._2)))
            }
            calls :+= req
            // Synthetic producer: absent the policy it would select prepaid. This
            // fixture has no Claude program, and performs no provider call.
            if (singleFreeOnly) {
              val selectedRoute = if (wire.get[String]("routingPolicy").contains("verified-free-v1"))
                "openai-daily" else "openai-prepaid-credit"
              selectedRoute should not be "openai-prepaid-credit"
            }
            _materialize(req)
            val program = _isRepair(req)
            thinking shouldBe (if (program) "bounded-source-correction" else "independent-technical-review")
            if (program) {
              val checkout = root.resolve("repository").toAbsolutePath.normalize()
              val path = checkout.resolve("target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME)
              val events = Files.readString(path).linesIterator.map(line =>
                parse(line).fold(error => fail(error.message), _.hcursor)).toVector
              events.map(_.get[String]("schemaVersion").toOption).distinct shouldBe
                Vector(Some("sm-workflow.ai-opportunity-event.v1"))
              events.map(_.get[String]("workflow").toOption).distinct shouldBe Vector(Some("goal-phase"))
              events.map(_.get[String]("checkout").toOption).distinct shouldBe Vector(Some(checkout.toString))
              val dispatch = events.filter(event =>
                event.get[String]("tool").contains("included-ai") && event.get[String]("attempt").contains(typedId))
              dispatch.map(_.get[String]("event").toOption) shouldBe Vector(Some("candidate"), Some("selected"), Some("dispatch"))
              dispatch.map(_.get[String]("continuation").toOption).distinct shouldBe Vector(wire.get[String]("workIdentity").toOption)
              val evidence = dispatch.map(_.get[String]("evidence").fold(error => fail(error.message), identity))
              evidence.distinct.size shouldBe 1
              liverepairintents += typedId -> evidence.head
            }
            if (repairpreparation && program) {
              val preparation = Consequence.stateConflict[Unit]("Synthetic producer refusal").conclusion ++
                Consequence.operationIllegal[Unit]("ai.task.generic.preparation", "Synthetic route preparation").conclusion
              val dispatch = Consequence.operationIllegal[Unit]("ai.task.dispatch", "Synthetic dispatch owner").conclusion
              val proof = Consequence.operationIllegal[Unit](WorkflowAiDispatch.preparationNoSendCode,
                "Synthetic producer confirms no send").conclusion
              return Consequence.Failure(
                if (mode == "repair-preparation-unproven") preparation ++ dispatch else preparation ++ proof ++ dispatch)
            }
            if (prepaidOnly) {
              wire.downField("routingPolicy").focus shouldBe None
              wire.get[Boolean]("callerEligible").toOption shouldBe Some(false)
              return Consequence.success(_prepaid_response(req, mode == "compiler-preflight-local", prepaidfallback,
                if (program) _repaired_(_repairPacket(req)) else Record.dataAuto("outcome" -> "accept",
                  "summary" -> "The provider accepts the isolated candidate.", "findings" -> Vector.empty[String])))
            }
            if (mode == "expanded-uncertain-repair" && program && typedId.contains(":followup-1"))
              return Consequence.operationInvalid("Fixture local evidence follow-up has an unresolved send")
            if (mode == "generic-review-timeout" && calls.size == 1) {
              val attempts = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                "request_id" -> Json.fromString(typedId),
                "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                "attempts" -> Json.arr(Json.obj("attempt_id" -> Json.fromString("review-http-timeout"),
                  "route" -> Json.fromString("local-ollama"), "disposition" -> Json.fromString("uncertain"),
                  "reason" -> Json.fromString("provider-http-timeout"))))
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "api-uncertain", "ai.task.reason" -> "provider-http-timeout",
                "ai.task.thinking_model" -> thinking, "ai.task.route_attempts" -> attempts.noSpaces) ++
                wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)))
            }
            if (mode == "generic-uncertain" || (Set("generic-repair-uncertain", "generic-repair-timeout")(mode) && calls.size <= 3)) {
              val generic = parse(req.metadata("ai.task.generic")).toOption.get.hcursor
              val id = generic.get[String]("id").toOption.get
              if (Set("generic-repair-uncertain", "generic-repair-timeout")(mode) && calls.size == 1) {
                val result = Record.dataAuto("outcome" -> "repair", "summary" -> "Both values violate the required literal.",
                  "findings" -> findings)
                val observed = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                  "openai.response_id" -> "resp_generic_fixture", "ai.usage.reservation_basis" -> "verified-daily-reservation")
                val phaseroutes = Option.when(mode == "generic-repair-timeout") {
                  val receipt = Json.obj(observed.toVector.map((key, value) => key -> Json.fromString(value))*)
                  "ai.task.route_attempts" -> Json.obj(
                    "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                    "request_id" -> Json.fromString(id),
                    "work_identity" -> Json.fromString(generic.get[String]("workIdentity").toOption.get),
                    "active_attempt_id" -> Json.fromString("fixture-review-receipt"),
                    "attempts" -> Json.arr(Json.obj("attempt_id" -> Json.fromString("fixture-review-receipt"),
                      "route" -> Json.fromString("openai-daily"), "disposition" -> Json.fromString("completed"),
                      "receipt" -> receipt))).noSpaces
                }
                val facts = observed ++ phaseroutes ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1",
                  "ai.task.id" -> id, "ai.task.disposition" -> "api-completed", "ai.task.thinking_model" -> thinking) ++
                  wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
                return Consequence.success(AiRecordResponse(result, Some("gpt-6-astra"), facts))
              }
              if (mode == "generic-repair-timeout") {
                val attempts = Json.obj(
                  "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                  "request_id" -> Json.fromString(id),
                  "work_identity" -> Json.fromString(generic.get[String]("workIdentity").toOption.get),
                  "attempts" -> Json.arr(Json.obj("attempt_id" -> Json.fromString("repair-http-timeout"),
                    "route" -> Json.fromString("local-ollama"), "disposition" -> Json.fromString("declined"),
                    "reason" -> Json.fromString("provider-http-timeout"))))
                return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                  "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
                  "ai.task.disposition" -> "unavailable", "ai.task.reason" -> "provider-http-timeout",
                  "ai.task.thinking_model" -> thinking, "ai.task.route_attempts" -> attempts.noSpaces) ++
                  wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)))
              }
              if (wire.get[Boolean]("callerEligible").contains(false))
                return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                  "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
                  "ai.task.disposition" -> "api-uncertain", "ai.task.reason" -> "provider outcome unknown",
                  "ai.task.thinking_model" -> thinking, "ai.usage.reservation_basis" -> "verified-daily-reservation")))
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
                "ai.task.disposition" -> "caller-execution", "ai.task.api_disposition" -> "api-uncertain",
                "ai.task.api_result" -> Json.obj("schema_version" -> Json.fromString("textus-ai.api-observation.v1"),
                  "request_id" -> Json.fromString(id), "work_identity" -> Json.fromString(generic.get[String]("workIdentity").toOption.get),
                  "result_identity" -> Json.fromString(generic.get[String]("resultIdentity").toOption.get),
                  "disposition" -> Json.fromString("api-uncertain"), "reason" -> Json.fromString("provider outcome unknown")).noSpaces,
                "ai.task.reason" -> "provider outcome unknown", "ai.task.thinking_model" -> thinking,
                "ai.task.caller_model" -> caller._1, "ai.task.caller_effort" -> caller._2,
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8")))
            }
            if (mode == "daily-uncertain" && calls.size == 1) {
              sentReviews :+= req
              return Consequence.success(AiRecordResponse(Record.empty, Some("gpt-6-astra"), Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "api-uncertain", "ai.task.reason" -> "provider outcome unknown",
                "ai.task.thinking_model" -> thinking, "ai.execution.provider" -> "openai",
                "ai.usage.reservation_basis" -> "verified-daily-reservation")))
            }
            if (compileconfig && program || mode == "configuration-preflight" ||
                mode == "configuration-no-send") {
              val preparation = Consequence.configurationInvalid(
                "Invalid textus.ai.bounded-task.openai-groups: private-fixture-detail").conclusion ++
                Consequence.operationIllegal("ai.task.generic.preparation", "Generic task preparation failed").conclusion
              val conclusion = if (mode == "configuration-no-send" || compileconfig)
                preparation ++ Consequence.operationIllegal(WorkflowAiDispatch.preparationNoSendCode,
                  "No route dispatched this request").conclusion
              else preparation
              Consequence.Failure(conclusion)
            }
            else if (mode == "uncertain" || mode == "reissue-unknown" && calls.size <= 1)
              Consequence.operationInvalid("Fixture transport cannot establish a final response")
            else if (Set("claude-assigned-timeout", "claude-assigned-unconfirmed")(mode) && program &&
                wire.get[String]("routingPolicy").contains("verified-free-v1")) {
              val uncertain = mode == "claude-assigned-unconfirmed"
              val reason = if (uncertain) "provider-timeout-after-dispatch" else "provider-http-timeout"
              val attempts = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                "request_id" -> Json.fromString(typedId),
                "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                "attempts" -> Json.arr(Json.obj("attempt_id" -> Json.fromString("fixture-http-timeout"),
                  "route" -> Json.fromString("local-ollama"),
                  "disposition" -> Json.fromString(if (uncertain) "uncertain" else "declined"),
                  "reason" -> Json.fromString(reason))))
              Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.routing_policy" -> "verified-free-v1", "ai.task.thinking_model" -> thinking,
                "ai.task.disposition" -> (if (uncertain) "api-uncertain" else "unavailable"), "ai.task.reason" -> reason,
                "ai.task.route_attempts" -> attempts.noSpaces)))
            }
            else if (mode == "automatic-daily-uncertain" && calls.size >= 2) {
              val attempts = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                "request_id" -> Json.fromString(typedId),
                "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                "attempts" -> Json.arr(Json.obj("attempt_id" -> Json.fromString("unsolved-daily"),
                  "route" -> Json.fromString("openai-daily"), "disposition" -> Json.fromString("uncertain"))))
              Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.routing_policy" -> "verified-free-v1", "ai.task.thinking_model" -> thinking,
                "ai.task.disposition" -> "api-uncertain", "ai.task.reason" -> "provider-result-unconfirmed",
                "ai.task.route_attempts" -> attempts.noSpaces)))
            }
            else if (program && apiFormatRoute.nonEmpty) {
              val route = apiFormatRoute.get
              val local = route == "local-ollama"
              val model = if (local) "fixture-local" else "fixture-verified-free"
              val observed = Map("ai.execution.provider" -> (if (local) "ollama" else "openai"),
                "ai.execution.model" -> model) ++ (if (local) Map.empty else Map(
                "ai.usage.reservation_basis" -> "verified-daily-reservation",
                "ai.provider.http.request-id" -> "req_p34_formatting"))
              val attempt = "fixture-format-repair"
              val receipt = Json.obj(observed.toVector.map((key, value) => key -> Json.fromString(value))*)
              val completed = Json.obj("attempt_id" -> Json.fromString(attempt), "route" -> Json.fromString(route),
                "disposition" -> Json.fromString("completed"), "receipt" -> receipt)
              val prior = Option.when(!local)(Json.obj("attempt_id" -> Json.fromString("fixture-local-refused"),
                "route" -> Json.fromString("local-ollama"), "disposition" -> Json.fromString("declined"),
                "reason" -> Json.fromString("unavailable"))).toVector
              val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                "request_id" -> Json.fromString(typedId),
                "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                "active_attempt_id" -> Json.fromString(attempt), "attempts" -> Json.fromValues(prior :+ completed))
              val facts = observed ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.routing_policy" -> "verified-free-v1", "ai.task.thinking_model" -> thinking,
                "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> routes.noSpaces)
              Consequence.success(AiRecordResponse(_repaired_(_repairPacket(req), !unadmitted), Some(model), facts))
            }
            else if ((mode == "claude-fake-review" || mode == "reissue-canonical-rejection" && calls.size > 1 ||
                mode == "automatic-daily-exhausted" && calls.size == 2 ||
                (mode.startsWith("claude-compiler") || assignedOnly) && program ||
                groupedClaudeRepairOnly && program && typedId.endsWith(":repair-unit-2") ||
                groupedClaudeOnly && _packet(req).hcursor.get[String]("kind").contains("ReviewStep") &&
                  _packet(req).hcursor.downField("group").get[String]("identity").toOption.exists(group =>
                    mode == "grouped-claude-review-both" || mode == "grouped-claude-review-adverse" || group ==
                      (if (mode == "grouped-claude-review-first") "complete-context-group-1" else "complete-context-group-2")) ||
                repairing && !program && calls.size > 1) &&
                wire.get[String]("routingPolicy").contains("verified-free-v1")) {
              Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.routing_policy" -> "verified-free-v1", "ai.task.thinking_model" -> thinking,
                "ai.task.disposition" -> "unavailable", "ai.task.reason" -> "known-exhausted")))
            }
            else if (Set("declined", "reissue-unknown", "claude-fake-review")(mode) || mode == "reissue-canonical-rejection" && calls.size > 1 || repairing && !program && calls.size > 1) {
              if (wire.get[Boolean]("callerEligible").contains(false))
                Consequence.success(AiRecordResponse(Record.empty, None, Map(
                  "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                  "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted",
                  "ai.task.thinking_model" -> thinking) ++
                  wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)))
              else Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "caller-execution", "ai.task.api_disposition" -> "api-declined",
                "ai.task.api_result" -> Json.obj("schema_version" -> Json.fromString("textus-ai.api-observation.v1"),
                  "request_id" -> Json.fromString(typedId), "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                  "result_identity" -> Json.fromString(wire.get[String]("resultIdentity").toOption.get),
                  "disposition" -> Json.fromString("api-declined"), "reason" -> Json.fromString("known-exhausted")).noSpaces,
                "ai.task.reason" -> "known-exhausted", "ai.task.thinking_model" -> thinking,
                "ai.task.caller_model" -> caller._1, "ai.task.caller_effort" -> caller._2)))
            } else {
              sentReviews :+= req
              val responseid = if (program) "chatcmpl-NativeProgramRepairFixture"
                else "resp_native_review_fixture_" + typedId.split(":").last
              val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "api-completed", "ai.task.thinking_model" -> thinking, "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8",
                "ai.usage.output_tokens" -> "13", "openai.response_id" -> responseid) ++
                wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
              val result = if (repairing && program && !localrepair) {
                if (mode == "file-effect-uncertain") {
                  val sourceDir = root.resolve("repository/src/main/scala")
                  replacements.foreach { (path, _) =>
                    Files.setPosixFilePermissions(root.resolve("repository").resolve(path), PosixFilePermissions.fromString("r--r--r--"))
                  }
                  Files.setPosixFilePermissions(sourceDir, PosixFilePermissions.fromString("r-xr-xr-x"))
                }
                _repaired_(_repairPacket(req))
              } else if (repairing && !program) Record.dataAuto("outcome" -> "repair", "summary" -> "Both values violate the required literal.",
                "findings" -> findings)
              else if (mode == "context-incomplete") Record.dataAuto("outcome" -> "insufficient-context",
                "summary" -> "Fixture needs an external interface", "findings" -> Vector.empty[String])
              else if (publicrejection && calls.size == 1 || mode == "automatic-daily-codex" && calls.size == 2)
                GoalPhaseNativeMetadata.record(Json.obj(
                  "outcome" -> Json.fromString("accepted"), "summary" -> Json.fromString("Fixture invalid verdict"),
                  "findings" -> Json.arr(), "newProviderField" -> Json.fromString("future-value"), "omittedNull" -> Json.Null))
              else if (canonicalreissue && (mode != "automatic-daily-corrected" || calls.size == 1)) Record.dataAuto("outcome" -> "accept",
                "summary" -> "Fixture report includes an unrelated acceptance criterion", "findings" -> Vector.empty[String],
                "acceptance" -> Record.dataAuto("conditions" -> Vector(Record.dataAuto("identity" -> "foreign-criterion",
                  "status" -> "satisfied", "detail" -> "Fixture only")), "advisories" -> Vector.empty[String]))
              else Record.dataAuto("outcome" -> "accept", "summary" -> "Fixture review accepts the actual source",
                "findings" -> Vector.empty[String])
              if (localrepair) {
                val local = program && mode != "compiler-preflight-daily"
                val model = if (local) "fixture-local" else if (program) "gpt-5.6-terra" else "gpt-6-astra"
                val route = if (local) "local-ollama" else "openai-daily"
                val attempt = typedId.split(":").last + "-fixture-route"
                val observed = if (local) Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> model)
                  else Map("ai.execution.provider" -> "openai", "ai.execution.model" -> model,
                    "ai.usage.reservation_basis" -> "verified-daily-reservation",
                    "ai.provider.http.request-id" -> "req_repair_fixture_review")
                val evidence = Json.obj(observed.toVector.map((k, v) => k -> Json.fromString(v))*)
                val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                  "request_id" -> Json.fromString(typedId), "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                  "active_attempt_id" -> Json.fromString(attempt), "attempts" -> Json.fromValues(
                    Option.when(program && mode == "compiler-preflight-daily")(Json.obj(
                      "attempt_id" -> Json.fromString(attempt + "-local"), "route" -> Json.fromString("local-ollama"),
                      "disposition" -> Json.fromString("declined"), "reason" -> Json.fromString("no-verified-candidate"),
                      "source" -> Json.fromString("provider-preflight"))).toVector :+ Json.obj(
                      "attempt_id" -> Json.fromString(attempt), "route" -> Json.fromString(route),
                      "disposition" -> Json.fromString("completed"), "receipt" -> evidence)))
                val facts = (metadata - "openai.response_id" - "ai.usage.reservation_basis") ++ observed ++
                  Map("ai.task.route_attempts" -> routes.noSpaces)
                val localresult = if (!program) result
                  else if (shortcompile || mode == "local-repair" || independent || dependent || compiler)
                    _repaired_(_repairPacket(req))
                  else if (expanded && typedId.endsWith(":followup-1")) {
                    // This route keeps no earlier answer, so the second request has the complete input and the lines.
                    _packet(req).noSpaces should include ("Additional fixture evidence outside the first source range.")
                    _repaired_(_repairPacket(calls.find(first => _isRepair(first) && !_id(first).endsWith(":followup-1")).get))
                  }
                  else {
                    val packet = if (typedId.endsWith(":followup-1"))
                      _repairPacket(calls.find(first => _isRepair(first) && !_id(first).endsWith(":followup-1")).get).hcursor
                    else _repairPacket(req).hcursor
                    Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "The retained local result requests more context.",
                      "missingEvidence" -> Record.dataAuto("candidate" -> packet.get[String]("candidate").toOption.get,
                        "continuation" -> wire.get[String]("workIdentity").toOption.get, "reason" -> "Needs more context",
                        "ranges" -> Vector(Record.dataAuto("path" -> (if (compiler) packet.get[Vector[Json]]("sourceRanges").toOption.get.head
                          .hcursor.get[String]("path").toOption.get else _source_path),
                          "firstLine" -> (if (expanded) 42 else 1), "lastLine" -> (if (expanded) 42 else 1)))))
                  }
                return Consequence.success(AiRecordResponse(localresult, Some(model), facts))
              }
              val facts = if (!Set("completed-http-identity", "generic-repair-timeout", "generic-review-timeout")(mode) &&
                  !groupedReview && !canonicalreissue && !retainedempty) metadata else {
                val key = "ai.provider.http.request-id"
                val responseId = if (groupedReview) s"req_grouped_review_${calls.size}" else "req_original_review"
                val monthly = canonicalreissue && !automatic
                val basis = if (monthly) "verified-promotional-credit-reservation" else "verified-daily-reservation"
                val route = if (monthly) "openai-complimentary-monthly" else "openai-daily"
                val observed = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                  "ai.usage.reservation_basis" -> basis, key -> responseId)
                val receipt = Json.obj(observed.toVector.map((name, value) => name -> Json.fromString(value))*)
                val attempt = Json.obj("attempt_id" -> Json.fromString("completed-route"), "route" -> Json.fromString(route),
                  "disposition" -> Json.fromString("completed"), "receipt" -> receipt)
                val unresolved = Option.when(mode == "canonical-with-unresolved-route" && calls.size == 2)(Json.obj(
                  "attempt_id" -> Json.fromString("unresolved-local-route"), "route" -> Json.fromString("local-ollama"),
                  "disposition" -> Json.fromString("uncertain")))
                val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                  "request_id" -> Json.fromString(typedId), "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                  "active_attempt_id" -> Json.fromString("completed-route"), "attempts" -> Json.fromValues(unresolved.toVector :+ attempt))
                (metadata - "openai.response_id") ++ observed + ("ai.task.route_attempts" -> routes.noSpaces)
              }
              Consequence.success(AiRecordResponse(result, Some("gpt-6-astra"), facts))
            }
          } catch {
            case scala.util.control.NonFatal(error) =>
              fixtureErrors :+= Option(error.getMessage).getOrElse(error.getClass.getSimpleName)
              throw error
          }
        }
        _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) => scala.util.boundary[Unit] {
          var interceptedClaude = 0
          val effectiveActor = if (prelaunchOnly) {
            val local = component.scopeContext.processExecutionDriverOption.getOrElse(fail("Fixture requires the ordinary process driver"))
            val driver = new ProcessExecutionDriver {
              val safeIdentity = "fixture-claude-prelaunch-delegating"
              private def intercepted(execution: ResolvedProcessExecution): Boolean = execution.request.capability.value == ClaudeCode.capability
              private def result: Consequence[ProcessExecutionHandle] = {
                interceptedClaude += 1
                val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
                val terminal = if (mode == "claude-compiler-prelaunch") ProcessExecutionTermination.NotStarted else ProcessExecutionTermination.LaunchFailed
                Consequence.success(new ProcessExecutionHandle {
                  def awaitC = Consequence.success(ProcessExecutionResult(terminal, empty, empty, Vector.empty, 0L, "fixture-claude-review"))
                  def cancelC = Consequence.unit
                })
              }
              def startC(execution: ResolvedProcessExecution) = if (intercepted(execution)) result else local.startC(execution)
              override def startC(execution: ResolvedProcessExecution, area: ProcessExecutionWorkArea) =
                if (intercepted(execution)) result else local.startC(execution, area)
            }
            val parent = component.scopeContext
            component.withScopeContext(ScopeContext(parent.kind, "fixture-claude-process", Some(parent),
              parent.observabilityContext, processexecutiondriveroption = Some(driver)))
            actor
          } else actor
          val claudeSocket = component.port.get[ClaudeCode.StructuredSocket]
            .getOrElse(fail("The component lacks the shared Claude Code socket"))
          val claudeRunner = new AiRunner {
            def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
              Consequence.operationInvalid("The fixture accepts structured requests")
            def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
              Consequence.operationInvalid("The fixture accepts structured requests")
            override def generateRecord(req: AiRecordRequest)(using context: ExecutionContext): Consequence[AiRecordResponse] = {
              req.metadata.get("ai.task.contract") shouldBe Some(ClaudeCode.structuredContract)
              val schema = req.schema.getString("schemaJson").flatMap(parse(_).toOption).get
              val request = take(ClaudeCode.requestC(req.prompt, schema))
              val result = ProcessExecutionAdmission.resolveC(context.scope, request) match {
                case Consequence.Failure(_) => ClaudeCode.RepairObservation("not-started", "not-started", None, None, None, None)
                case Consequence.Success(resolved) =>
                  val program = resolved.definition.safeProgramIdentity
                  req.metadata("ai.task.operation") match {
                    case "preflight" => ClaudeCode.RepairObservation("ready", "ready", Some(program), None, None, None)
                    case "execute" =>
                      req.metadata.get("ai.task.expected_program") shouldBe Some(program)
                      val execution = context.unitOfWorkInterpreter(UnitOfWorkOp.ProcessExec(resolved)) match {
                        case Consequence.Success(observed) => ClaudeCode.Execution.Observed(observed)
                        case Consequence.Failure(reason) => ClaudeCode.Execution.Uncertain(reason)
                      }
                      take(ClaudeCode.repairObservationC(program, execution))
                    case operation => fail(s"Unexpected Claude Code operation $operation")
                  }
              }
              val observation = Json.obj("provider" -> Json.fromString("claude-code"),
                "disposition" -> Json.fromString(result.status), "reason" -> Json.fromString(result.reason),
                "program" -> result.program.fold(Json.Null)(Json.fromString),
                "elapsedMillis" -> result.elapsedMillis.fold(Json.Null)(Json.fromLong),
                "exitCode" -> result.exitCode.fold(Json.Null)(Json.fromInt), "output" -> result.result.getOrElse(Json.Null))
              Consequence.success(AiRecordResponse(Record.data("observationJson" -> observation.noSpaces), None,
                Map("ai.task.contract" -> ClaudeCode.structuredContract)))
            }
          }
          val claudeContract = claudeSocket.spiContract.name
          claudeSocket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](claudeRunner,
            SpiMemberMetadata(claudeContract, provider.name, ComponentInstanceId.default(provider),
              capabilities = Set(claudeContract), isDefault = true))))
          if (resolveRole) {
            val callerSocket = component.port.get[WorkflowAiDispatch.CodexCallerSelectionSocket]
              .getOrElse(fail("The component lacks the normal caller selection socket"))
            val contract = callerSocket.spiContract.name
            callerSocket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
              SpiMemberMetadata(contract, provider.name, ComponentInstanceId.default(provider),
                capabilities = Set(contract), isDefault = true))))
          }
          val socket = if (workOrderOnly || ((profileDefaultsOnly || codexObservationOnly) && !callerOnly) ||
              disabledproviders && !genericonly)
            component.port.get[WorkflowAiDispatch.ProviderRoutingSocket].getOrElse {
            fail("The standard component did not expose its provider-routing socket")
          } else component.port.entries.collectFirst {
            case value: AiRunnerSocketSet if !value.isInstanceOf[ClaudeCode.StructuredSocket] &&
              (!genericonly || value.spiContract.name == "ai-runner") => value
          }.getOrElse {
            val created = new AiRunnerSocketSet {}
            component.withPort(Component.Port.input(created).orElse(component.port))
            created
          }
          val scenariomembers = Vector(ResolvedSpiMember[AiRunner](runner,
            SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
              capabilities = Set(if (mode == "legacy-only") "textus-ai.bounded-included-task.v1"
                else "textus-ai.generic-dispatch.v1") ++
                Option.when((profileDefaultsOnly || codexObservationOnly) && !genericonly)(WorkflowAiDispatch.phaseRoutingCapability) ++
                Option.when(Set("completed-http-identity", "generic-repair-timeout", "generic-review-timeout",
                  "grouped-completed")(mode) || preflightOnly || prepaidOnly || localrepair || canonicalreissue || retainedempty || claudeOnly || workOrderOnly)(
                    WorkflowAiDispatch.phaseRoutingCapability) ++
                (if (workOrderOnly) Set(GoalPhaseCoreReview.workOrderCapability, GoalPhaseCoreReview.largeWorkOrderCapability,
                  WorkflowAiDispatch.evaluationCapability) else Set.empty[String]) ++
                Option.when(referencedWorkOnly)(GoalPhaseCoreReview.fileWorkOrderCapability),
              isDefault = true)))
          if (!callerOnly || disabledproviders) socket.installSpiMembers(scenariomembers)
          prepare(call => for {
            _ <- call.setupC(_setup_commands_(root, "Goal").size)
            selection = _goal_selection_(input, "native-review-selection", "native-review-start")
            _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
              selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
              take(ProfileSelectionJsonV1.encodeStorageC(selection))))
            _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
              take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
                selection.participantIdentity, plan)))))
          } yield ())
          def _operation_(operation: String, properties: List[Property]) = take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), effectiveActor))
          def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A =
            read_value[A](_operation_(operation, properties))
          val started = _invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
          val session = InstanceIdentity(started.sessionId)
          def _advance_() = _operation_("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session.value))

          // Each scenario begins after two actual, admitted native strategy
          // gates. Their controlled designer is isolated from the scenario's
          // routing capabilities, provider counters and model observations.
          val (phasedesign, stepdesign) = GoalPhaseStrategyDesignFixture.designs(plan)
          // A profile that selects provider routing requires its runner to stay
          // active, so the design gates see one that accepts no request.
          socket.installSpiMembers(if (profileDefaultsOnly && !callerOnly) {
            val inert = new AiRunner {
              def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
                Consequence.operationInvalid("The design gates accept no provider request")
              def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
                Consequence.operationInvalid("The design gates accept no provider request")
              def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
                Consequence.operationInvalid("The design gates accept no provider request")
            }
            Vector(ResolvedSpiMember[AiRunner](inert, SpiMemberMetadata(socket.spiContract.name, provider.name,
              ComponentInstanceId.default(provider), capabilities = Set("textus-ai.generic-dispatch.v1",
                WorkflowAiDispatch.phaseRoutingCapability), isDefault = true)))
          } else Vector.empty)
          // Without an explicit origin the runtime profile derives the caller.
          val designcaller = if (profile.nonEmpty && !explicitOrigin)
            GoalPhaseNativeExecution.defaultOrigin(effectiveActor, sys.env.get("CODEX_THREAD_ID"))
              .getOrElse(fail("The fixture participant has no default caller origin"))
          else caller
          def _strategy_history_(): Vector[HistoryEntry] = {
            var history = Vector.empty[HistoryEntry]
            prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
            history
          }
          def admitDesign(kind: String, design: Json): Unit = {
            val ready = read_value[V.GoalPhaseAdvanceResult](_advance_())
            val designer = ready.controlSummary.flatMap(_.getString("requestedDesigner"))
            if (retainedCompileExcerptOnly) {
              withClue(ready.message) { ready.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("caller-ready") }
              designer.exists(_.nonEmpty) shouldBe true
            }
            else if (repairpreparation || codexReviewOnly)
              designer.exists(_.matches("gpt-6(?:\\.[0-9]+)?-astra")) shouldBe true
            else designer shouldBe Some("gpt-6.3-astra")
            GoalPhaseStrategyDesignFixture.admit(root, session.value, designcaller, kind, design, ready,
              input => _invoke_[V.GoalPhaseStrategicClaimResult]("claimGoalPhaseStrategicAttempt",
                List(Property("input", input, None))),
              report => _invoke_[V.GoalPhaseAdvanceResult]("reportGoalPhaseStrategicObservation",
                List(Property("input", report, None))))
          }
          admitDesign("phase", phasedesign.asJson)
          val phasehistory = _strategy_history_()
          phasehistory.map(_.causation.value).takeRight(4) shouldBe
            Vector(GoalPhaseStrategy.intentCause, GoalPhaseStrategy.resultCause, GoalPhaseStrategy.resultCause, GoalPhaseStrategy.resultCause)
          admitDesign("step", stepdesign.asJson)
          val stephistory = _strategy_history_()
          stephistory.take(phasehistory.size) shouldBe phasehistory
          stephistory.drop(phasehistory.size).map(_.causation.value) shouldBe
            Vector(GoalPhaseStrategy.intentCause, GoalPhaseStrategy.resultCause, GoalPhaseStrategy.resultCause, GoalPhaseStrategy.resultCause)
          // Restore the exact original scenario binding before implementation
          // dispatch; legacy-only and refusal modes retain their own semantics.
          if (!callerOnly || disabledproviders) socket.installSpiMembers(scenariomembers)
          val implementation = read_value[V.GoalPhaseAdvanceResult](_advance_())
          implementation.work.map(_.kind) shouldBe Some("ImplementStep")
          _strategy_history_().take(stephistory.size) shouldBe stephistory
          var pending = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
          prepare(call => call.goalWorkC(session).map(value => { pending = Some(value); () }))
          val work = pending.getOrElse(fail("Fixture has no actual implementation assignment"))
          val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
          val implementationinput = order.request.input.get.value
          implementationinput.purpose shouldBe plan.steps.head.purpose
          implementationinput.purpose.exists(_.isControl) shouldBe false
          GoalPhaseNativeWork.inputCodec.encode(implementationinput).hcursor.get[String]("schemaVersion").toOption shouldBe
            Some("sm-workflow.goal-phase-native-work-request.v9")
          GoalPhaseStrategicTaskDesign.issuedMatches(implementationinput) shouldBe true
          val application = implementationinput.strategyContext.flatMap(_.application)
            .getOrElse(fail("New implementation lost its typed strategy application"))
          GoalPhaseStepStrategy.applicationMatches(application, implementationinput) shouldBe true
          GoalPhaseStrategicTaskDesign.issuedMatches(
            implementationinput.copy(purpose = implementationinput.purpose + " altered")) shouldBe false
          application.instructions.exists(_.text.contains("Use the adopted Phase strategy")) shouldBe true
          // Reconstruct this same v9 WorkOrder through ordinary pending-work
          // readback before submission; no second design or implementation is issued.
          val implementationreadback = read_value[V.GoalPhaseAdvanceResult](_advance_())
          implementationreadback.issuedWorkContext shouldBe implementation.issuedWorkContext
          _strategy_history_().take(stephistory.size) shouldBe stephistory
          val reference = ContextReference("native-review-fixture-implementation", "1")
          if (profileDefaultsOnly) {
            val disposition = order.requirement.disposition.getOrElse(fail("The default policy did not bind the work"))
            if (explicitOrigin) disposition.originContextIdentity shouldBe "fixture-native-review-origin"
            else disposition.originContextIdentity.matches(
              "(sm-workflow:principal:[0-9a-f]{64}|[0-9a-fA-F-]{36})") shouldBe true
          }
          val execution = if (defaultprofile) ExecutionEvidence(Vector(reference), Some("fixture-editor"))
            else {
              val profile = order.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatch).getOrElse(
                fail("Fixture has no captured logical profile"))
              val disposition = order.requirement.disposition.getOrElse(fail("Fixture has no implementation disposition"))
              if (!resolveRole) callerLocalWorks should not contain order.request.continuationId.value
              val executor = if (disposition.placement.value == "DELEGATED") "fixture-editor" else disposition.originContextIdentity
              ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
                disposition.placement, disposition.originContextIdentity, executor, profile.role)))
            }
          val capturedProfile = order.request.input.flatMap(_.value.operatingProfile)
          GoalPhaseOperatingProfiles.admitExecutionC(capturedProfile, execution).isSuccess shouldBe true
          if (!retainedCompileExcerptOnly) {
            val observed = execution.copy(modelIdentity = Some("foreign-model"))
            val expectedModel = capturedProfile.flatMap(_.dispatchDecision).flatMap(_.requestedModel)
            GoalPhaseOperatingProfiles.admitExecutionC(capturedProfile, observed).isSuccess shouldBe expectedModel.isEmpty
            val boundProfile = capturedProfile.map(p => p.copy(dispatchDecision = p.dispatchDecision.map(d =>
              d.copy(codexLaunch = Some(WorkflowCodexLaunch.resolve(Some("gpt-6.2-sol"), None, None, None))))))
            GoalPhaseOperatingProfiles.admitExecutionC(boundProfile, observed).isSuccess shouldBe false
          }
          val implemented = ContinuationResult(work.handle, order.request.runId, order.request.continuationId,
            order.request.expectedRevision, order.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
              GoalPhaseNativeWork.Result("completed", "Fixture implementation", Vector.empty,
                acceptance = Option.when(configuredacceptance)(GoalPhaseAcceptanceBoundary.Report(
                  if (retainedempty) Vector.empty else Vector(GoalPhaseAcceptanceBoundary.Observation(
                    "source-ready", "satisfied", "Fixture implementation provides the changed source")), Vector.empty)))),
            reference, Vector.empty, execution)
          val checkout = root.resolve("repository")
          sources.foreach { (path, text) =>
            val file = checkout.resolve(path)
            Files.createDirectories(file.getParent)
            Files.writeString(file, text)
          }
          _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
            take(NativeWorkflowOperationInputFixture.submissionC(implemented))).accepted shouldBe true

          When("ordinary Advance validates this Step and is then called again on the same Session")
          if (workOrderOnly) {
            val first = read_value[V.GoalPhaseAdvanceResult](_advance_())
            val initialOrder = workOrders.headOption.getOrElse(fail("Ordinary Advance never selected a WorkOrder"))
            val sameWork = initialOrder._2.hcursor.get[String]("workIdentity").toOption.get
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())

            Then("the issued candidate keeps one dispatch and the runtime distinguishes requested repair from review acceptance")
            withClue(s"Fixture provider errors for $mode: ") { fixtureErrors shouldBe empty }
            initialOrder._1 shouldBe (if (referencedWorkOnly) GoalPhaseCoreReview.fileWorkOrderCapability
              else if (mode == "work-order-large-review") GoalPhaseCoreReview.largeWorkOrderCapability
              else GoalPhaseCoreReview.workOrderCapability)
            first.sessionId shouldBe session.value
            second.sessionId shouldBe session.value
            workOrders.count(_._2.hcursor.get[String]("workIdentity").contains(sameWork)) shouldBe 1
            if (referencedWorkOnly && compiler) {
              changedFiles shouldBe 1
              Files.readString(checkout.resolve(_source_path)) shouldBe expected
              if (mode.endsWith("partial")) {
                first.kind shouldBe "Wait"
                second.kind shouldBe "Wait"
              } else {
                var history = Vector.empty[HistoryEntry]
                prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
                history.count(_.causation.value == "ordered-validation:validation") shouldBe 2
                history.count(_.causation.value.endsWith(":workspace-observation-result")) shouldBe 1
                history.exists(_.causation.value.endsWith(":file-result")) shouldBe false
              }
            } else if (compiler || mode == "work-order-review-preflight") {
              val pending = if (compiler) "RepairStep" else "ReviewStep"
              first.work.map(_.kind) shouldBe Some(pending)
              second.work.map(_.kind) shouldBe Some(pending)
            }
            if (compiler && !referencedWorkOnly) {
              Files.readString(checkout.resolve(_source_path)) should include ("\"broken\"")
            } else if (!compiler && mode != "work-order-review-preflight") {
              val events = Files.readString(checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl"))
                .linesIterator.map(line => parse(line).toOption.get.hcursor).toVector
              events.count(row => row.get[String]("continuation").contains(sameWork) &&
                row.get[String]("event").contains("result-admitted") && row.get[String]("reason").contains("accept")) shouldBe 1
            }
            scala.util.boundary.break(())
          }
          if (prepaidOnly) {
            val response = _advance_()
            val first = read_value[V.GoalPhaseAdvanceResult](response)
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())

            Then("the first eligible route acts once and every fallback belongs to the same opportunity")
            withClue(s"Fixture provider errors for $mode: ") { fixtureErrors shouldBe empty }
            val kind = if (compiler) "RepairStep" else "ReviewStep"
            val dispatches = calls.filter(request => if (compiler) _isRepair(request) else !_isRepair(request) &&
              _packet(request).hcursor.get[String]("kind").contains(kind))
            dispatches.size shouldBe 1
            val attempt = _id(dispatches.head)
            val log = checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl")
            val rows = Files.readString(log).linesIterator.map(line => parse(line).fold(error => fail(error.message), _.hcursor))
              .filter(row => row.get[String]("session").contains(session.value) && row.get[String]("workKind").contains(kind)).toVector
            val dispatch = rows.find(row => row.get[String]("tool").contains("included-ai") &&
              row.get[String]("event").contains("dispatch") && row.get[String]("attempt").contains(attempt))
              .getOrElse(fail("The ordinary provider dispatch was not retained"))
            val opportunity = dispatch.get[String]("opportunityId").fold(error => fail(error.message), identity)
            val events = rows.filter(_.get[String]("opportunityId").contains(opportunity))
            events.flatMap(_.get[String]("tool").toOption) should not contain "openai-daily"
            val decisions = events.flatMap { row =>
              for {
                tool <- row.get[String]("tool").toOption
                event <- row.get[String]("event").toOption
                if (Set("local-ollama", "openai-prepaid-credit", "claude-code")(tool) && Set("skip", "launched")(event)) ||
                  (tool == "codex" && event == "selected")
              } yield tool -> event
            }
            val local = "local-ollama" -> "skip"
            val credit = "openai-prepaid-credit" -> "launched"
            val declined = Vector(local, "openai-prepaid-credit" -> "skip", "claude-code" -> "launched")
            decisions shouldBe (mode match {
              case "compiler-preflight-local" => Vector("local-ollama" -> "launched")
              case "claude-fake-review" => declined
              case "claude-compiler-refused" => declined :+ ("codex" -> "selected")
              case _ => Vector(local, credit)
            })
            if (prepaidfallback) {
              Files.readAllLines(root.resolve("fake-claude-review.trace")).size should be >= 1
              events.count(row => row.get[String]("tool").contains("claude-code") &&
                row.get[String]("event").contains("route-result")) shouldBe 1
            }
            if (mode == "claude-compiler-refused") {
              first.work.map(_.kind) shouldBe Some("RepairStep")
              second.issuedWorkContext shouldBe first.issuedWorkContext
              Files.readAllLines(root.resolve("fake-claude-review.trace")).size shouldBe 1
              Files.readString(checkout.resolve(_source_path)) shouldBe sources.head._2
            } else if (compiler) {
              Files.readString(checkout.resolve(_source_path)) shouldBe expected
              prepare(call => call.goalCurrentC(session).map { current =>
                current.history.count(_.causation.value.endsWith(":file-result")) shouldBe 1
              })
            } else {
              first.work.map(_.kind) should not contain "ReviewStep"
              second.work.map(_.kind) should not contain "ReviewStep"
              val admitted = if (prepaidfallback) "claude-code" else "included-ai"
              events.count(row => row.get[String]("tool").contains(admitted) &&
                row.get[String]("event").contains("result-admitted")) shouldBe 1
              if (!prepaidfallback)
                read_control_value[V.GoalPhaseAdvanceResult](response).message should include ("allowance=provider-prepaid-balance")
            }
            scala.util.boundary.break(())
          }
          if (auditCaller) {
            val response = _advance_()
            val offered = read_value[V.GoalPhaseAdvanceResult](response)
            val kind = if (auditRepair) "RepairStep" else "ReviewStep"
            offered.work.map(_.kind) shouldBe Some(kind)
            val logs = checkout.resolve("target/sm-workflow/logs")
            def rows(file: String) = Files.readString(logs.resolve(file)).linesIterator
              .map(line => parse(line).fold(error => fail(error.message), _.hcursor)).toVector
            val events = rows("ai-opportunities.jsonl").filter(_.get[String]("workKind").contains(kind))
            val blocked = events.filter(_.get[String]("reason").contains("complete-review-package-too-large"))
            if (!auditRepair && !codexObservationOnly) {
              read_control_value[V.GoalPhaseAdvanceResult](response).message should include ("at least")
              blocked.flatMap(_.get[String]("tool").toOption).sorted shouldBe
                Vector("claude-code", "included-ai", "local-ollama", "openai-daily", "openai-prepaid-credit")
              blocked.foreach { event =>
                val details = event.downField("details")
                details.get[Long]("minimumBytes").toOption.exists(_ > 256) shouldBe true
                details.get[Long]("maximumBytes").toOption shouldBe Some(256L)
                details.get[Long]("encodedBytes").toOption shouldBe None
                details.get[Boolean]("inputSizeMeasured").toOption shouldBe Some(false)
              }
            } else if (!auditRepair) {
              val control = read_control_value[V.GoalPhaseAdvanceResult](response)
              control.message should include ("Native provider review was not dispatched")
            }
            val selected = events.find(event => event.get[String]("tool").contains("codex") &&
              event.get[String]("event").contains("selected")).getOrElse(fail(s"The Codex $kind was not issued"))
            val opportunity = selected.get[String]("opportunityId").toOption.get
            val issued = offered.issuedWorkContext.get
            def reflected = callerObservations.map(_.hcursor).filter(cursor =>
              cursor.get[String]("opportunityId").contains(opportunity))
            if (codexObservationOnly) {
              val selection = selected.downField("details").downField("codexSelection")
              selection.get[String]("model").toOption shouldBe Some("gpt-6.1-terra")
              selection.get[String]("effort").toOption shouldBe Some("high")
              selection.get[String]("source").toOption shouldBe Some("textus-ai")
              selected.downField("details").downField("confirmedCodexLaunch").succeeded shouldBe false
              reflected.map(_.get[String]("event").toOption.get) shouldBe Vector("caller-selected")
              reflected.head.downField("confirmedLaunch").succeeded shouldBe false
              Files.exists(logs.resolve("codex-ai-opportunities.jsonl")) shouldBe false
            }
            if (auditRepair) {
              opportunity should include (":ordered-validation:")
              opportunity should not be issued.continuationId
              Files.writeString(checkout.resolve(_source_path), expected)
            } else if (!codexObservationOnly)
              blocked.map(_.get[String]("opportunityId")).distinct shouldBe Vector(Right(opportunity))
            val worker = "fixture-opportunity-worker"
            var assigned = Vector.empty[GoalPhaseFixIssues.Issue]
            prepare(call => call.goalWorkC(session).map { retained =>
              val order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              assigned = GoalPhaseFixIssues.assigned(order.request.input.get.value)
            })
            if (auditRepair) assigned should not be empty
            val result = GoalPhaseNativeWork.Result(if (auditRepair) "completed" else "accept",
              "The fixture completed the issued candidate inspection.", Vector.empty,
              issueReport = Option.when(auditRepair)(GoalPhaseFixIssues.Report(assigned.map(issue =>
                GoalPhaseFixIssues.Disposition(issue.identity, "FIXED", "Corrected the compiler type error.", None)))))
            var resource = Option.empty[V.WorkflowRetainedWorkReference]
            prepare(call => WorkflowRetainedWork.confirmedC(issued, call.core).map(value => { resource = Some(value); () }))
            val detail = offered.copy(retainedWork = resource)
            val route = _offline_caller_result_(root, checkout, detail, worker, result)
            val role = route.hcursor.downField("state").downField("resolved").get[String]("candidate").toOption.get
            val origin = route.hcursor.get[String]("source").toOption.get
            val reference = ContextReference("fixture-opportunity-" + kind.toLowerCase(java.util.Locale.ROOT), "1")
            var submission = List.empty[Property]
            prepare(call => for {
              retained <- call.goalWorkC(session)
              order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              submitted = ContinuationResult(retained.handle, order.request.runId, order.request.continuationId,
                order.request.expectedRevision, order.request.context.snapshot,
                TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference, Vector.empty,
                ExecutionEvidence(Vector(reference), Some(worker), execution = Some(ExecutionObservation(
                  order.requirement.disposition.get.placement, origin, worker, role))))
              _ <- if (auditRepair) Consequence.unit else ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(
                call.core, order.request.input.get.value, submitted).flatMap(binding => call.evidenceC(
                  NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision),
                  reference, worker, binding))
              properties <- NativeWorkflowOperationInputFixture.submissionC(submitted)
            } yield { submission = properties; () })
            _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
              submission :+ Property("callerRouteObservation", GoalPhaseNativeMetadata.record(route), None)).accepted shouldBe true
            val native = rows("ai-opportunities.jsonl").filter(row => row.get[String]("opportunityId").contains(opportunity) &&
              row.get[String]("tool").contains("codex"))
            if (codexObservationOnly) {
              val admitted = native.find(_.get[String]("event").contains("result-admitted")).get
              val emitted = admitted.downField("details")
              emitted.downField("codexSelection").focus shouldBe selected.downField("details").downField("codexSelection").focus
              val launch = emitted.downField("confirmedCodexLaunch")
              launch.get[String]("model").toOption shouldBe Some("gpt-6.1-terra")
              launch.get[String]("effort").toOption shouldBe Some("high")
              launch.get[String]("executor").toOption shouldBe Some(worker)
              reflected.map(_.get[String]("event").toOption.get) shouldBe Vector("caller-selected", "caller-result-admitted")
              reflected.last.get[String]("session").toOption shouldBe Some(session.value)
              reflected.last.get[String]("continuation").toOption shouldBe Some(issued.continuationId)
              reflected.last.downField("confirmedLaunch").focus shouldBe launch.focus
            }
            native.flatMap(_.get[String]("event").toOption) should contain allOf ("selected", "result-admitted")
            val observed = rows("codex-ai-opportunities.jsonl")
            observed.map(_.get[String]("event").toOption) shouldBe Vector(Some("launched"), Some("result"))
            observed.foreach { event =>
              event.get[String]("session").toOption shouldBe Some(session.value)
              event.get[String]("opportunityId").toOption shouldBe Some(opportunity)
              event.get[String]("continuation").toOption shouldBe Some(issued.continuationId)
            }
            calls shouldBe empty
            scala.util.boundary.break(())
          }
          if (callerOnly) {
            When("the workflow advances the validated candidate to independent review")
            val offered = read_value[V.GoalPhaseAdvanceResult](_advance_())
            Then("the issued review keeps its candidate and checks and uses the authorized caller")
            offered.work.map(_.kind) shouldBe Some("ReviewStep")
            prepare(call => call.goalWorkC(session).map { retained =>
              val reviewOrder = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              reviewOrder.request.input.flatMap(_.value.operatingProfile).flatMap(_.workScope).nonEmpty shouldBe true
              reviewOrder.requirement.disposition.map(_.independence.value) shouldBe Some("REQUIRED")
              if (disabledproviders) {
                val review = reviewOrder.request.input.get.value
                review.candidate.nonEmpty shouldBe true
                review.checksReceipt.nonEmpty shouldBe true
                review.operatingProfile.flatMap(_.dispatchDecision).map(_.transport) shouldBe Some("codex")
              }
              if (resolveRole) {
                val implementation = order.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatchDecision).get
                val review = reviewOrder.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatchDecision).get
                Vector(implementation, review).foreach { decision =>
                  decision.source shouldBe Some(WorkflowAiDispatch.DecisionSource.TextusAi)
                  decision.model shouldBe ("fixture-" + decision.role)
                }
                callerRoles shouldBe Vector(implementation.role, review.role)
              }
              ()
            })
            read_value[V.GoalPhaseAdvanceResult](_advance_()).issuedWorkContext shouldBe offered.issuedWorkContext
            if (resolveRole) callerRoles.size shouldBe 2
            calls shouldBe empty
            scala.util.boundary.break(())
          }
          if ((preflightOnly && mode != "configuration-no-send") || (profileDefaultsOnly && shortcompile) || mode == "required-generic-only") {
            val result = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "advanceGoalPhase",
              properties = NativeWorkflowOperationInputFixture.advance(session.value)), effectiveActor)
            def _events_ = Files.readAllLines(checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl"))
              .toArray.toVector.flatMap(line => parse(line.toString).toOption).map(_.hcursor)
            if (compileconfig) {
              result match {
                case Consequence.Failure(conclusion) =>
                  conclusion.displayMessage should include ("repair provider configuration error")
                  conclusion.displayMessage should not include "private-fixture-detail"
                case _ => fail("Expected the retained pre-send repair configuration error")
              }
              val events = _events_.filter(_.get[String]("workKind").contains("RepairStep"))
              events.exists(item => item.get[String]("tool").contains("claude-code") &&
                item.get[String]("event").contains("not-evaluated") &&
                item.get[String]("reason").contains("provider-preflight-configuration-error")) shouldBe true
              val repeated = owner.executeOperationResponseInContext(Request.of(component = component.name,
                service = "GoalPhaseService", operation = "advanceGoalPhase",
                properties = NativeWorkflowOperationInputFixture.advance(session.value)), effectiveActor)
              repeated.isSuccess shouldBe false
              calls.filter(_isRepair).size shouldBe 1
            } else if (defaultprofile || excluded || mode == "required-generic-only") {
              val code = if (excluded) "provider-excluded-by-policy"
                else if (defaultprofile) "dispatch-policy-absent" else "required-ai-routing-runner-unavailable"
              val kind = if (compiler) "RepairStep" else "ReviewStep"
              if (Set("required-missing-policy", "required-generic-only")(mode))
                result.isSuccess shouldBe false
              else {
                val offered = read_value[V.GoalPhaseAdvanceResult](take(result))
                offered.work.map(_.kind) shouldBe Some(kind)
                if (!retainedCompileExcerptOnly) {
                  offered.message should include (code)
                  offered.message should include (GoalPhaseDispatchPolicy.declaration.name)
                }
                read_value[V.GoalPhaseAdvanceResult](_advance_()).issuedWorkContext shouldBe offered.issuedWorkContext
                if (retainedCompileExcerptOnly) {
                  val failed = offered.work.get.checkFailure.get.validation
                  val control = read_control_value[V.GoalPhaseAdvanceResult](take(result))
                  val validationref = control.retainedMaterials.find(_.fieldName == "validation").get.reference
                  val bytes = V.WorkflowRetainedCaptureRange("compile", "stderr", 0L, 16384, None)
                  val output = read_control_value[V.WorkflowRetainedSnapshotReadResult](take(owner.executeOperationResponseInContext(
                    Request.of(component = component.name, service = WorkflowRetainedWork.serviceName,
                      operation = WorkflowRetainedSnapshot.readOperation, properties = List(
                        Property("input", validationref.toRecord(), None), Property("outputRange", bytes.toRecord(), None))),
                    effectiveActor))).material
                  new String(java.util.Base64.getDecoder.decode(output.getString("contentBase64").get),
                    java.nio.charset.StandardCharsets.UTF_8) should include("FIXTURE_FAILED_COMPILE_STDERR")
                  val validation = s"${session.value}:ordered-validation:${failed.sourceRevision}:validation"
                  var retained = Option.empty[V.WorkflowRetainedWorkReference]
                  prepare(call => WorkflowRetainedWork.confirmedC(offered.issuedWorkContext.get, call.core)
                    .map(value => { retained = Some(value); () }))
                  val reference = retained.get
                  def excerpt(input: V.WorkflowRetainedWorkReference, check: String, stream: String, firstLine: Int = 1,
                    source: String = validation) = owner.executeOperationResponseInContext(
                    Request.of(component = component.name, service = WorkflowRetainedWork.serviceName,
                      operation = WorkflowRetainedWork.readOperation, properties = List(
                        Property("input", input.toRecord(), None),
                        Property("view", ReviewCheckEvidence.view, None),
                        Property("range", Json.obj("check" -> check.asJson, "stream" -> stream.asJson,
                          "firstLine" -> firstLine.asJson, "lastLine" -> firstLine.asJson,
                          "validationReceipt" -> source.asJson).noSpaces, None))), effectiveActor)
                  def content(check: String, stream: String, firstLine: Int = 1, source: String = validation): Record =
                    read_value[V.WorkflowRetainedWorkReadResult](take(excerpt(reference, check, stream, firstLine, source))).response

                  val history = _strategy_history_()
                  val launches = root.resolve("compile-launches.txt")
                  val snapshot = Files.readAllLines(launches)
                  snapshot.size shouldBe 1
                  val stdout = content("compile", "stdout")
                  stdout.getString("status") shouldBe Some("available")
                  stdout.getString("candidateTree") shouldBe Some(failed.candidate.tree)
                  stdout.getString("validationReceipt") shouldBe Some(validation)
                  stdout.getString("text").exists(_.nonEmpty) shouldBe true
                  content("compile", "stdout") shouldBe stdout
                  val stderr = (1 to 8).iterator.map(line => content("compile", "stderr", line))
                    .find(_.getString("text").exists(_.contains("FIXTURE_FAILED_COMPILE_STDERR"))).get
                  stderr.getString("stream") shouldBe Some("stderr")
                  stderr.getString("status") shouldBe Some("available")
                  content("compile", "stdout", 10000).getString("status") shouldBe Some("unavailable")
                  content("another-check", "stdout").getString("status") shouldBe Some("unavailable")
                  content("compile", "stdout", source = validation + "-foreign").getString("status") shouldBe Some("unavailable")
                  val actual = take(WorkflowRetainedWork.fromPublicC(reference))
                  val crossed = Vector(actual.copy(revision = (actual.revision.toLong + 1).toString),
                    actual.copy(sessionId = "different-fixture-session"))
                  crossed.foreach(value => excerpt(WorkflowRetainedWork.publicReference(value), "compile", "stdout").isSuccess shouldBe false)
                  excerpt(reference, "compile", "different-stream").isSuccess shouldBe false
                  _strategy_history_() shouldBe history
                  Files.readAllLines(launches) shouldBe snapshot
                  Files.writeString(root.resolve("retained-compile-reference.json"),
                    take(reference.toRecord().toJsonStringC))
                  calls shouldBe empty
                  scala.util.boundary.break(())
                }
              }
              val blocked = _events_.filter(e => e.get[String]("reason").contains(code) &&
                e.get[String]("event").contains("not-evaluated") && e.get[String]("workKind").contains(kind))
              blocked.flatMap(_.get[String]("tool").toOption).sorted shouldBe
                Vector("claude-code", "local-ollama", "openai-daily", "openai-prepaid-credit")
              blocked.flatMap(_.get[String]("opportunityId").toOption).distinct.size shouldBe 1
              if (defaultprofile) blocked.foreach { event =>
                val details = event.downField("details")
                details.get[String]("setting").toOption shouldBe Some(GoalPhaseDispatchPolicy.declaration.name)
                details.get[String]("prerequisiteSource").toOption shouldBe Some("absent")
                details.get[String]("profileSource").toOption shouldBe Some("default")
                details.get[Boolean]("inputSizeMeasured").toOption shouldBe Some(false)
              }
              if (excluded) blocked.foreach(_.downField("details").get[String]("prerequisiteSource").toOption
                .exists(_ != "absent") shouldBe true)
              calls shouldBe empty
            } else {
              result.isSuccess shouldBe true
              val repair = calls.filter(_isRepair)
              repair.size shouldBe 1
              val text = _materialized.get(repair.head)
              text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length should be < 100000
              val failure = _repairPacket(repair.head).hcursor.downField("failedCheck")
              Vector("diagnostic", "stdout", "stderr").flatMap(failure.get[String](_).toOption).mkString("\n") should include ("[E007]")
              val events = _events_.filter(_.get[String]("workKind").contains("RepairStep"))
              val dispatch = events.find(_.get[String]("event").contains("dispatch")).get
              dispatch.downField("details").get[Long]("encodedBytes").toOption shouldBe
                Some(text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong)
              val selected = if (mode == "compiler-preflight-local") "local-ollama" else "openai-daily"
              val launched = events.find(e => e.get[String]("tool").contains(selected) && e.get[String]("event").contains("launched")).get
              launched.get[String]("opportunityId") shouldBe dispatch.get[String]("opportunityId")
              events.exists(e => e.get[String]("tool").contains(selected) && e.get[String]("event").contains("route-result")) shouldBe true
              if (mode == "compiler-preflight-daily") {
                val excludedlocal = events.find(e => e.get[String]("tool").contains("local-ollama") &&
                  e.get[String]("event").contains("skip")).get
                excludedlocal.get[String]("reason").toOption shouldBe Some("no-verified-candidate")
                excludedlocal.get[String]("opportunityId") shouldBe dispatch.get[String]("opportunityId")
              }
              Files.readString(checkout.resolve(_source_path)) shouldBe expected
            }
            scala.util.boundary.break(())
          }
          if (mode == "claude-assigned-unconfirmed") {
            val first = read_value[V.GoalPhaseAdvanceResult](_advance_())
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())
            first.kind shouldBe "Wait"
            second.kind shouldBe "Wait"
            calls.count(_isRepair) shouldBe 1
            Files.exists(root.resolve("fake-claude-review.trace")) shouldBe false
            sources.foreach { (path, text) => Files.readString(checkout.resolve(path)) shouldBe text }
            scala.util.boundary.break(())
          }
          if (assignedOnly) {
            _advance_()
            val trace = root.resolve("fake-claude-review.trace")
            Files.readAllLines(trace).size shouldBe 1
            replacements.foreach { (path, text) => Files.readString(checkout.resolve(path)) shouldBe text }
            val repairCalls = calls.filter(_isRepair)
            repairCalls.size shouldBe 1
            parse(repairCalls.head.metadata("ai.task.generic")).toOption.get.hcursor
              .get[String]("routingPolicy").toOption shouldBe Some("verified-free-v1")
            var history = Vector.empty[HistoryEntry]
            prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
            history.count(_.causation.value.endsWith(":file-result")) shouldBe 1
            _advance_()
            Files.readAllLines(trace).size shouldBe 1
            calls.count(_isRepair) shouldBe 1
            val log = checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl")
            val events = Files.readAllLines(log).toArray.toVector.flatMap(row => parse(row.toString).toOption)
              .map(_.hcursor).filter(c => c.get[String]("session").contains(session.value) &&
                c.get[String]("workKind").contains("RepairStep") && c.get[String]("tool").contains("claude-code"))
            events.flatMap(_.get[String]("event").toOption) shouldBe
              Vector("candidate", "selected", "launched", "route-result", "result-admitted")
            events.flatMap(_.get[String]("attempt").toOption).distinct.size shouldBe 1
            scala.util.boundary.break(())
          }
          if (mode.startsWith("claude-compiler")) {
            def compilerInputs(): Vector[String] = {
              val inputs = Files.list(root.resolve("formatter-compile-inputs"))
              try inputs.toArray.map(_.asInstanceOf[Path]).toVector
                .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
            }
            def verifyFormattedRepair(observed: V.GoalPhaseAdvanceResult): Unit = {
              val formattedSource = Files.readString(checkout.resolve(_source_path))
              formattedSource shouldBe expected
              observed.work.map(_.kind) shouldBe Some("ReviewStep")
              var staged = ""
              prepare(call => WorkflowManagedProcessExecution.executeGitC(call.core,
                org.goldenport.cncf.processexecution.GitOperation.IndexTree).flatMap(_.valueC).map { tree =>
                  staged = tree.value
                  ()
                })
              observed.work.flatMap(_.candidate).map(_.tree) shouldBe Some(staged)
              observed.work.flatMap(_.review).toVector.flatMap(_.checks).map(c => c.identity -> c.exitCode) shouldBe
                Vector("compile" -> Some(0))
              compilerInputs().lastOption shouldBe Some(formattedSource)
              formattedSource should not include "=42"
            }
            val first = read_value[V.GoalPhaseAdvanceResult](_advance_())
            val replayReady = System.nanoTime()
            val after = Files.readString(checkout.resolve(_source_path))
            if (mode == "claude-compiler-launch-uncertain") {
              first.kind shouldBe "Wait"
              val second = read_value[V.GoalPhaseAdvanceResult](_advance_())
              second.kind shouldBe "Wait"
              interceptedClaude shouldBe 1
              Files.exists(root.resolve("fake-claude-review.trace")) shouldBe false
              after shouldBe sources.head._2
              var history = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
              history.count(_.causation.value.endsWith(":file-result")) shouldBe 0
              scala.util.boundary.break(())
            }
            if (!callerRepair) {
              after shouldBe expected
              if (formattingOnly) verifyFormattedRepair(first)
            }
            else {
              if (formattingOnly) {
                compilerInputs().lastOption shouldBe Some(after)
                after should include ("\"broken\"")
              } else after shouldBe sources.head._2
              first.work.map(_.kind) shouldBe Some("RepairStep")
            }
            val trace = root.resolve("fake-claude-review.trace")
            if (prelaunchOnly || apiFormatRoute.nonEmpty) Files.exists(trace) shouldBe false
            else Files.readAllLines(trace).size shouldBe 1
            if (prelaunchOnly) interceptedClaude shouldBe 1
            val repairCalls = calls.filter(_isRepair)
            repairCalls.size shouldBe 1
            val repairPacket = _repairPacket(repairCalls.head).hcursor
            val toolEvidence = repairPacket.downField("repairToolEvidence")
              .as[GoalPhaseNativeWork.RepairToolEvidence].fold(error => fail(error.message), identity)
            repairPacket.get[String]("candidate").toOption shouldBe Some(toolEvidence.candidate)
            toolEvidence.observations should not be empty
            toolEvidence.observations.map(_.reference).distinct.size shouldBe toolEvidence.observations.size
            toolEvidence.observations.foreach { observation =>
              observation.reference should not be empty
              observation.outcome should not be empty
            }
            if (formattingOnly) {
              val observations = toolEvidence.observations
              val suggestions = if (fixtureParts.last == "empty") Vector.empty else Vector("Observed fixture suggestion")
              observations.filter(o => o.tool == "metals" && o.outcome == "no-action").map(_.suggestions) shouldBe Vector(suggestions)
              observations.exists(o => o.tool == "scalafix" && o.outcome == "skipped") shouldBe true
              val applied = observations.find(_.revalidation.nonEmpty).getOrElse(fail("Missing failed tool recompile"))
              applied.diagnostic.exists(_.contains("URI")) shouldBe true
              val revalidation = applied.revalidation.get
              revalidation.candidate shouldBe toolEvidence.candidate
              revalidation.exitCode shouldBe Some(1)
              revalidation.restored shouldBe false
              revalidation.diagnostic.exists(_.contains("[E007]")) shouldBe true
            }
            if (callerRepair) {
              // The caller receives the actual evidence that was materialized for
              // the provider, including its identity and outcome, not a summary.
              val callerEvidence = first.work.flatMap(_.repairToolEvidence).map(record =>
                NativeCallerExecutionFixture.json(record).as[GoalPhaseNativeWork.RepairToolEvidence]
                  .fold(error => fail(error.message), identity))
              callerEvidence shouldBe Some(toolEvidence)
            } else if (apiFormatRoute.isEmpty) {
              val claudePacket = parse(Files.readString(root.resolve("claude-compiler-packet.json")))
                .fold(error => fail(error.message), identity).hcursor
              claudePacket.downField("repairToolEvidence").as[GoalPhaseNativeWork.RepairToolEvidence]
                .fold(error => fail(error.message), identity) shouldBe toolEvidence
              claudePacket.get[String]("candidate").toOption shouldBe Some(toolEvidence.candidate)
            }
            parse(repairCalls.head.metadata("ai.task.generic")).toOption.get.hcursor
              .get[String]("routingPolicy").toOption shouldBe Some("verified-free-v1")
            var history = Vector.empty[HistoryEntry]
            prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
            history.count(_.causation.value.endsWith(":file-result")) shouldBe (if (!callerRepair) 1 else 0)
            if (formattingOnly && mode == "claude-compiler-refused") {
              var pending = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
              prepare(call => call.goalWorkC(session).map(value => { pending = Some(value); () }))
              val assigned = pending.getOrElse(fail("Missing retained Codex compiler repair"))
              val order = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              val work = order.request.input.get.value
              val decision = work.operatingProfile.flatMap(_.dispatchDecision).getOrElse(fail("Caller route is absent"))
              decision.transport shouldBe "codex"
              val disposition = order.requirement.disposition.get
              val reference = ContextReference("fixture-codex-compiler-repair", "1")
              val worker = "fixture-codex-compiler"
              val evidence = ExecutionEvidence(Vector(reference), Some(worker), execution = Some(
                ExecutionObservation(disposition.placement, disposition.originContextIdentity, worker, decision.role)))
              val issues = GoalPhaseFixIssues.assigned(work).map(issue =>
                GoalPhaseFixIssues.Disposition(issue.identity, "FIXED", "Corrected the compiler type error.", None))
              val repaired = ContinuationResult(assigned.handle, order.request.runId, order.request.continuationId,
                order.request.expectedRevision, order.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
                  GoalPhaseNativeWork.Result("completed", "Corrected the compiler type error.", Vector.empty,
                    issueReport = Some(GoalPhaseFixIssues.Report(issues)))), reference, Vector.empty, evidence)
              Files.writeString(checkout.resolve(_source_path), expected.replace("= 42", "=42"))
              _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
                take(NativeWorkflowOperationInputFixture.submissionC(repaired))).accepted shouldBe true
              verifyFormattedRepair(read_value[V.GoalPhaseAdvanceResult](_advance_()))
              val events = Files.readAllLines(checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl"))
              events.toArray.toVector.flatMap(row => parse(row.toString).toOption).map(_.hcursor)
                .count(event => event.get[String]("workKind").contains("RepairStep") &&
                  event.get[String]("tool").contains("claude-code") && event.get[String]("event").contains("launched")) shouldBe 1
              calls.count(_isRepair) shouldBe 1
              scala.util.boundary.break(())
            }
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())
            if (callerRepair) second.issuedWorkContext shouldBe first.issuedWorkContext
            if (prelaunchOnly || apiFormatRoute.nonEmpty) Files.exists(trace) shouldBe false
            else Files.readAllLines(trace).size shouldBe 1
            calls.count(_isRepair) shouldBe 1
            _advisory_replay.foreach { case (before, replacement, output) =>
              val candidate = first.work.flatMap(_.candidate).getOrElse(fail("Replay has no validated candidate"))
              val elapsed = (replayReady - replayStarted.getOrElse(fail("Replay did not apply the measured proposal"))) / 1000000
              Files.writeString(output, Json.obj("sourceCandidate" -> Json.fromString(before),
                "validatedCandidate" -> Json.fromString(candidate.tree), "replacement" -> Json.fromString(replacement),
                "elapsedMillis" -> Json.fromLong(elapsed), "reviewReady" -> Json.True).noSpaces + "\n")
            }
            scala.util.boundary.break(())
          }
          if (mode == "claude-fake-review") {
            // The fixed fixture executable returns one typed review object; the
            // native workflow owns candidate checks, admission and replay.
            _advance_()
            val tracePath = root.resolve("fake-claude-review.trace")
            Files.exists(tracePath) shouldBe true
            val originalTrace = Files.readAllLines(tracePath).toArray.toVector.map(_.toString)
            originalTrace should not be empty
            val firstInputHash = originalTrace.head
            def history(): Vector[HistoryEntry] = {
              var current = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { current = value.history; () }))
              current
            }
            def events(): Vector[Json] = {
              val log = checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl")
              if (!Files.exists(log)) Vector.empty
              else Files.readAllLines(log).toArray.toVector.flatMap(line => parse(line.toString).toOption)
            }
            val before = history()
            val stepResults = events().filter { event =>
              val c = event.hcursor
              c.get[String]("session").contains(session.value) && c.get[String]("step").contains("step-1") &&
                c.get[String]("tool").contains("claude-code") && c.get[String]("event").contains("result-admitted")
            }
            stepResults.size shouldBe 1
            val admitted = stepResults.head.hcursor
            val continuation = admitted.get[String]("continuation").fold(error => fail(error.message), identity)
            val candidate = admitted.get[String]("candidate").fold(error => fail(error.message), identity)
            val stepReview = calls.find { request =>
              _packet(request).hcursor.get[String]("kind").contains("ReviewStep")
            }.getOrElse(fail("The preceding retained review attempt is absent"))
            candidate shouldBe _packet(stepReview).hcursor.downField("candidate").get[String]("tree")
              .fold(error => fail(error.message), identity)
            before.count(_.causation.value == "ordered-validation:validation") should be >= 1
            _advance_()
            val after = history()
            after.take(before.size) shouldBe before
            val admittedAgain = events().filter { event =>
              val c = event.hcursor
              c.get[String]("session").contains(session.value) && c.get[String]("continuation").contains(continuation) &&
                c.get[String]("tool").contains("claude-code") && c.get[String]("event").contains("result-admitted")
            }
            admittedAgain.size shouldBe 1
            Files.readAllLines(tracePath).toArray.toVector.map(_.toString).count(_ == firstInputHash) shouldBe 1
            scala.util.boundary.break(())
          }
          if (retainedempty) {
            def _sqlite_(sql: String): Unit = {
              val connection = java.sql.DriverManager.getConnection(s"jdbc:sqlite:${root.resolve("operation.sqlite")}")
              try {
                val statement = connection.createStatement()
                try { val _ = statement.execute(sql) } finally statement.close()
              } finally connection.close()
            }
            Vector("INSERT", "UPDATE").foreach { operation =>
              _sqlite_(s"""CREATE TRIGGER retain_review_$operation BEFORE $operation ON continuations
                WHEN NEW.completionPayload IS NOT NULL
                BEGIN SELECT RAISE(ABORT, 'fixture retained provider review'); END""")
            }
            try {
              val interrupted = owner.executeOperationResponseInContext(Request.of(component = component.name,
                service = "GoalPhaseService", operation = "advanceGoalPhase",
                properties = NativeWorkflowOperationInputFixture.advance(session.value)), actor)
              interrupted.isSuccess shouldBe false
            } finally Vector("INSERT", "UPDATE").foreach(operation => _sqlite_(s"DROP TRIGGER retain_review_$operation"))
            calls.size shouldBe 1
            var current = Option.empty[InstanceRecord]
            prepare(call => call.goalCurrentC(session).map(value => { current = Some(value); () }))
            val retained = current.getOrElse(fail("Expected the persisted review frontier"))
            val causes = retained.history.map(_.causation.value)
            Then("the provider has completed and the exact review is issued, with only result admission pending")
            causes.count(_ == GoalPhaseNativeReviewAttempt.resultCause) shouldBe 1
            causes.count(_ == "ordered-validation:validation") shouldBe 1
            causes.last should startWith ("ordered-review-issued:")
            retained.suspension.nonEmpty shouldBe true
            val proof = Json.obj("sessionId" -> Json.fromString(session.value),
              "attempt" -> Json.fromString(_id(calls.head)), "revision" -> Json.fromLong(retained.revision.value),
              "candidate" -> _packet(calls.head).hcursor.downField("candidate").focus.get)
            Files.writeString(root.resolve("retained-acceptance.json"), proof.noSpaces)
            scala.util.boundary.break(())
          }
          if (mode == "configuration-preflight") {
            def history() = {
              var entries = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { entries = value.history; () }))
              entries
            }
            def advanceFailure() = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "advanceGoalPhase",
              properties = NativeWorkflowOperationInputFixture.advance(session.value)), actor) match {
              case Consequence.Failure(conclusion) => conclusion
              case _ => fail("Expected a typed provider configuration error")
            }
            val first = advanceFailure()
            val retained = history()
            val second = advanceFailure()
            Then("the configuration cause is visible without repeating the dispatch, validation or assigning a fallback")
            Vector(first, second).foreach { conclusion =>
              conclusion.causes.exists(_.observation.taxonomy.category ==
                org.goldenport.observation.Taxonomy.Category.Configuration) shouldBe true
              conclusion.causes.map(_.displayMessage).mkString(" ") should include ("textus.ai.bounded-task.openai-groups")
              conclusion.causes.map(_.displayMessage).mkString(" ") should not include ("private-fixture-detail")
            }
            val causes = retained.map(_.causation.value)
            causes.count(_ == GoalPhaseNativeReviewAttempt.resultCause) shouldBe 1
            causes should not contain GoalPhaseNativeReviewAttempt.followupIntentCause
            sentReviews shouldBe empty
            calls.size shouldBe 1
            history() shouldBe retained
            scala.util.boundary.break(())
          }
          if (mode == "configuration-no-send") {
            val first = read_value[V.GoalPhaseAdvanceResult](_advance_())
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())
            Then("the attested preparation stop issues the independent alternate once without exposing its configuration")
            first.work.map(_.kind) shouldBe Some("ReviewStep")
            first.message should include ("provider-preparation-not-dispatched")
            first.message should not include ("private-fixture-detail")
            second.issuedWorkContext shouldBe first.issuedWorkContext
            calls.size shouldBe 1
            sentReviews shouldBe empty
            prepare(call => call.goalCurrentC(session).map { state =>
              val causes = state.history.map(_.causation.value)
              // This route records its reserved follow-up slots without a second call.
              Vector(GoalPhaseNativeReviewAttempt.resultCause, GoalPhaseNativeReviewAttempt.followupIntentCause,
                GoalPhaseNativeReviewAttempt.followupResultCause).map(cause => causes.count(_ == cause)) shouldBe Vector(1, 1, 1)
              ()
            })
            scala.util.boundary.break(())
          }
          if (mode == "daily-uncertain") {
            val stopped = read_value[V.GoalPhaseAdvanceResult](_advance_())
            _advance_()
            calls.size shouldBe 1
            stopped.kind shouldBe "Wait"
            stopped.message should include ("provider-result-unconfirmed")
            scala.util.boundary.break(())
          }
          if (independent) {
            val initial = read_value[V.GoalPhaseAdvanceResult](_advance_())
            initial.work.map(_.kind) shouldBe Some("ReviewStep")
            var actual = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
            prepare(call => call.goalWorkC(session).map(value => { actual = Some(value); () }))
            val reviewWork = actual.getOrElse(fail("Fixture has no review assignment"))
            val reviewOrder = reviewWork.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
            val reviewDisposition = reviewOrder.requirement.disposition.get
            val reviewRole = reviewOrder.request.input.get.value.operatingProfile.get.dispatch.get.role
            val reviewRef = ContextReference("fixture-independent-two-finding-review", "1")
            val reviewed = ContinuationResult(reviewWork.handle, reviewOrder.request.runId, reviewOrder.request.continuationId,
              reviewOrder.request.expectedRevision, reviewOrder.request.context.snapshot,
              TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
                GoalPhaseNativeWork.Result("repair", "Independent fixture review identifies two literal errors", findings)),
              reviewRef, Vector.empty, ExecutionEvidence(Vector(reviewRef), Some("fixture-independent-reviewer"),
                execution = Some(ExecutionObservation(reviewDisposition.placement, reviewDisposition.originContextIdentity,
                  "fixture-independent-reviewer", reviewRole))))
            prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core,
              reviewOrder.request.input.get.value, reviewed).flatMap(binding => call.evidenceC(
                NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reviewRef.identity, reviewRef.revision),
                reviewRef, "fixture-independent-reviewer", binding)))
            _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
              take(NativeWorkflowOperationInputFixture.submissionC(reviewed))).accepted shouldBe true
          }
          if (interruptedGroup || interruptedDaily) {
            val nextIntent = if (interruptedGroup) "repair-unit-2%3Aintent"
              else if (interruptedFirst) "followup-intent" else "repair-daily-1%3Aintent"
            def _sqlite_(sql: String): Unit = {
              val connection = new org.sqlite.JDBC().connect("jdbc:sqlite:" + root.resolve("operation.sqlite"),
                new java.util.Properties())
              scala.util.Using.resource(connection) { connection =>
                scala.util.Using.resource(connection.createStatement())(_.execute(sql))
              }
            }
            _sqlite_(s"""CREATE TRIGGER fixture_interrupt_next_repair BEFORE INSERT ON continuations
              WHEN NEW.id LIKE '%phase-repair%${nextIntent}@1'
              BEGIN SELECT RAISE(ABORT, 'fixture interrupted the next repair checkpoint'); END""")
            try {
              owner.executeOperationResponseInContext(Request.of(component = component.name, service = "GoalPhaseService",
                operation = "advanceGoalPhase", properties = NativeWorkflowOperationInputFixture.advance(session.value)),
                actor).isSuccess shouldBe false
              calls.count(_isRepair) shouldBe (if (interruptedGroup || interruptedFirst) 1 else 2)
              var retained = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { retained = value.history; () }))
              retained.last.causation.value should endWith (if (interruptedGroup) ":repair-daily-1:result"
                else if (interruptedFirst) ":result" else ":followup-result")
              retained.exists(_.causation.value.endsWith(":file-result")) shouldBe false
            } finally _sqlite_("DROP TRIGGER fixture_interrupt_next_repair")
          }
          if (mode == "grouped-claude-repair-refused") {
            val first = read_value[V.GoalPhaseAdvanceResult](_advance_())
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())
            first.work.map(_.kind) shouldBe Some("RepairStep")
            second.issuedWorkContext shouldBe first.issuedWorkContext
            calls.count(_isRepair) shouldBe 2
            Files.readAllLines(root.resolve("fake-claude-review.trace")).toArray.toVector shouldBe Vector(_support_path)
            sources.foreach((path, text) => Files.readString(checkout.resolve(path)) shouldBe text)
            var pending = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
            prepare(call => call.goalWorkC(session).map(value => { pending = Some(value); () }))
            val assigned = pending.getOrElse(fail("Missing retained grouped caller assignment"))
            val order = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
            val source = order.request.input.get.value
            val decision = source.operatingProfile.flatMap(_.dispatchDecision).get
            decision.transport shouldBe "codex"
            val packet = parse(order.request.context.summary.linesIterator.toVector.last).toOption.get.hcursor
            def paths(key: String) =
              packet.get[Vector[Json]](key).toOption.get.flatMap(_.hcursor.get[String]("path").toOption)
            paths("retainedReplacements") shouldBe Vector(_source_path)
            paths("unresolvedUnits") shouldBe Vector(_support_path)
            val disposition = order.requirement.disposition.get
            val reference = ContextReference("fixture-grouped-codex-repair", "1")
            val worker = "fixture-grouped-codex"
            val evidence = ExecutionEvidence(Vector(reference), Some(worker), execution = Some(
              ExecutionObservation(disposition.placement, disposition.originContextIdentity, worker, decision.role)))
            val issues = GoalPhaseFixIssues.assigned(source).map(issue =>
              GoalPhaseFixIssues.Disposition(issue.identity, "FIXED", "The independently scoped source value was corrected.", None))
            val repaired = ContinuationResult(assigned.handle, order.request.runId, order.request.continuationId,
              order.request.expectedRevision, order.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
                GoalPhaseNativeWork.Result("completed", "Reconcile the retained and unresolved repair units.", Vector.empty,
                  issueReport = Some(GoalPhaseFixIssues.Report(issues)))), reference, Vector.empty, evidence)
            val submission = take(NativeWorkflowOperationInputFixture.submissionC(repaired))
            replacements.foreach((path, text) => Files.writeString(checkout.resolve(path), text))
            Files.writeString(checkout.resolve(_source_path), expected.replace("42", "43"))
            owner.executeOperationResponseInContext(Request.of(component = component.name, service = "GoalPhaseService",
              operation = "submitGoalPhaseWorkResult", properties = submission), effectiveActor).isSuccess shouldBe false
            Files.writeString(checkout.resolve(_source_path), expected)
            _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", submission).accepted shouldBe true
            val reviewed = read_value[V.GoalPhaseAdvanceResult](_advance_())
            reviewed.work.map(_.kind) shouldBe Some("ReviewStep")
            calls.count(_isRepair) shouldBe 2
            var history = Vector.empty[HistoryEntry]
            prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
            history.count(_.causation.value == "ordered-validation:validation") shouldBe 2
            history.exists(_.causation.value.endsWith(":file-result")) shouldBe false
            scala.util.boundary.break(())
          }
          if (Set("generic-review-timeout", "generic-repair-timeout")(mode)) {
            When("the native provider returns an HTTP timeout")
            val first = read_value[V.GoalPhaseAdvanceResult](_advance_())
            Then("ordinary Advance issues one fallback assignment in the same Session")
            val kind = if (mode == "generic-repair-timeout") "RepairStep" else "ReviewStep"
            first.work.map(_.kind) shouldBe Some(kind)
            first.message should include ("timeout")
            val observedcalls = calls.map(_id)
            observedcalls.size shouldBe (if (kind == "RepairStep") 2 else 1)
            val second = read_value[V.GoalPhaseAdvanceResult](_advance_())
            second.issuedWorkContext shouldBe first.issuedWorkContext
            calls.map(_id) shouldBe observedcalls
            prepare(call => call.goalCurrentC(session).map { state =>
              val causes = state.history.map(_.causation.value)
              causes.exists(_.endsWith(":file-result")) shouldBe false
            })
            scala.util.boundary.break(())
          }
          if (repairpreparation) {
            import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
            import org.goldenport.cncf.workflow.{ContinuationIdentity, StateMachineRevision, WorkflowComponentStorage, WorkflowWorkOrderJsonV1}
            val retry = mode.endsWith("-retry") || mode.endsWith("-prior")
            val legacy = mode == "repair-preparation-legacy" || retry
            def _state_(read: (Setup => Consequence[Unit]) => Unit): InstanceRecord = {
              var state = Option.empty[InstanceRecord]
              read(call => call.goalCurrentC(session).map(value => { state = Some(value); () }))
              state.get
            }
            def _sqlite_(sql: String): Int =
              scala.util.Using.resource(java.sql.DriverManager.getConnection(s"jdbc:sqlite:${root.resolve("operation.sqlite")}")) { connection =>
                scala.util.Using.resource(connection.createStatement()) { statement =>
                  if (statement.execute(sql)) 0 else statement.getUpdateCount
                }
              }
            def _retained_(attempt: String): Json = {
              val key = take(WorkflowMechanicalTransition.keyC(WorkflowMechanicalTransition.Reference(attempt + ":result", "1")))
              scala.util.Using.resource(java.sql.DriverManager.getConnection(s"jdbc:sqlite:${root.resolve("operation.sqlite")}")) { connection =>
                scala.util.Using.resource(connection.prepareStatement("SELECT mechanicalPayload FROM continuations WHERE id = ?")) { statement =>
                  statement.setString(1, key)
                  scala.util.Using.resource(statement.executeQuery()) { rows =>
                    rows.next() shouldBe true
                    val raw = rows.getString(1).stripPrefix("cncf.workflow-json.v1:")
                    parse(raw).toOption.get.hcursor.downField("payload").downField("value").downField("payload").focus.get
                  }
                }
              }
            }
            def _replace_outcome_(attempt: String, outcome: Json): Unit = {
              val key = take(WorkflowMechanicalTransition.keyC(WorkflowMechanicalTransition.Reference(attempt + ":result", "1")))
              scala.util.Using.resource(java.sql.DriverManager.getConnection(s"jdbc:sqlite:${root.resolve("operation.sqlite")}")) { connection =>
                scala.util.Using.resource(connection.prepareStatement(
                  """UPDATE continuations SET mechanicalPayload = 'cncf.workflow-json.v1:' ||
                    json_set(substr(mechanicalPayload, length('cncf.workflow-json.v1:') + 1), '$.payload.value.payload.outcome', json(?))
                    WHERE id = ?""")) { statement =>
                  statement.setString(1, outcome.noSpaces)
                  statement.setString(2, key)
                  statement.executeUpdate() shouldBe 1
                }
              }
            }

            When("the first provider attempt returns the preparation conclusion")
            var secondattempt = Option.empty[String]
            var previousprogress = Option.empty[GoalPhaseRepairProgress.Snapshot]
            if (legacy) {
              Vector("INSERT", "UPDATE").foreach { operation =>
                _sqlite_(s"""CREATE TRIGGER fixture_interrupt_repair_assignment_$operation BEFORE $operation ON continuations
                  WHEN NEW.issuedWorkPayload IS NOT NULL AND EXISTS (
                    SELECT 1 FROM continuations WHERE mechanicalPayload LIKE '%provider-preparation-not-dispatched%')
                  BEGIN SELECT RAISE(ABORT, 'fixture interrupts before a caller repair is issued'); END""")
              }
              try owner.executeOperationResponseInContext(Request.of(component = component.name,
                service = "GoalPhaseService", operation = "advanceGoalPhase",
                properties = NativeWorkflowOperationInputFixture.advance(session.value)), effectiveActor).isSuccess shouldBe false
              finally Vector("INSERT", "UPDATE").foreach(operation => _sqlite_(s"DROP TRIGGER fixture_interrupt_repair_assignment_$operation"))
              // Simulate the historical wire in the isolated fixture before
              // exercising the ordinary reader and continuation.
              _sqlite_("""UPDATE continuations SET mechanicalPayload =
                replace(replace(mechanicalPayload, 'provider-preparation-not-dispatched', 'provider-result-unconfirmed'),
                  '"not-dispatched"', '"uncertain"')
                WHERE mechanicalPayload LIKE '%provider-preparation-not-dispatched%'""") shouldBe 1
              val firstid = _id(calls.find(_isRepair).get)
              val first = _retained_(firstid)
              first.hcursor.downField("outcome").get[String]("status") shouldBe Right("uncertain")
              if (retry) {
                // Recreate the second historical intent/result through the native
                // transition writer, with the same fixture candidate and work.
                val firstbinding = first.hcursor.downField("binding")
                val continuation = firstbinding.get[String]("continuation").toOption.get
                val outcome = first.hcursor.downField("outcome").focus.get
                prepare(call => for {
                  catalog <- GoalPhaseRuntimeCatalog.loadC()
                  storage <- WorkflowComponentStorage.bindC(
                    ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
                    SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition),
                    _collection_("instances"), _collection_("continuations"))
                  reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
                  started <- reader.loadRetainedC(GoalPhaseNativeRun.reference(session.value))(using call.core.executionContext)
                  current = started.get.current
                  found <- NativeIncludedWorkAttempt.retainedC(storage, GoalPhaseNativeRun.advanceOperation, call.core,
                    current, GoalPhaseNativeProgramRepair.kind, continuation)
                  prior = found.get
                  material <- GoalPhaseNativeProgramRepair.materialC(prior)
                  anticipated <- GoalPhaseNativeProgramRepair.anticipatedC(current, material.followupSlotsVersion)
                  captured <- GoalPhaseNativeProgramRepair.workC(material)
                  order = captured.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
                  nextid = GoalPhaseNativeProgramRepair.continuation(current, material.followupSlotsVersion)
                  revision = anticipated.revision.value.toString
                  payload = order.request.input.map { value =>
                    val input = value.value
                    val profile = input.operatingProfile.map { operating =>
                      val scope = operating.workScope.map(work => work.copy(identity = nextid,
                        evidence = work.evidence.map(value =>
                          if (value == s"${session.value}@${input.sourceRevision}") s"${session.value}@$revision" else value)))
                      operating.copy(workScope = scope)
                    }
                    value.copy(value = input.copy(sourceRevision = revision, operatingProfile = profile,
                      strategyContext = input.strategyContext.map(_.copy(sourceRevision = revision))))
                  }
                  context = order.request.context
                  request = order.request.copy(continuationId = ContinuationIdentity(nextid),
                    expectedRevision = StateMachineRevision(anticipated.revision.next.value.toString),
                    input = payload, context = context.copy(snapshot = context.snapshot.copy(evidenceRevision = Some(revision))))
                  work <- WorkflowWorkOrderJsonV1.encodeC(captured.copy(current = order.copy(request = request)),
                    GoalPhaseNativeWork.inputCodec)
                  binding = prior.binding.copy(sourceRevision = current.revision.value,
                    continuation = nextid, input = material.copy(work = work).asJson)
                  saved <- NativeIncludedWorkAttempt.startC(storage, GoalPhaseNativeRun.advanceOperation,
                    _configuration_, call.core, current, binding, Left("bounded-runner-unavailable"))
                } yield {
                  secondattempt = Some(NativeIncludedWorkAttempt.identity(saved.binding))
                  previousprogress = order.request.input.flatMap(_.value.repairProgress)
                  prior.record.revision shouldBe current.revision
                  saved.record.revision.value shouldBe current.revision.value + 2
                  ()
                })
                val unproven = outcome.mapObject(_.add("evidence", Json.Null))
                _replace_outcome_(secondattempt.get, if (mode == "repair-preparation-unproven-retry") unproven else outcome)
                if (mode == "repair-preparation-unproven-prior") _replace_outcome_(firstid, unproven)
              }
            }
            def _observe_(advance: () => org.goldenport.protocol.operation.OperationResponse,
                read: (Setup => Consequence[Unit]) => Unit): Unit = {
              val before = _state_(read)
                val original = secondattempt.map(attempt =>
                  Vector(_retained_(_id(calls.find(_isRepair).get)), _retained_(attempt)))
              val first = read_value[V.GoalPhaseAdvanceResult](advance())
              val attempts = Vector(_id(calls.find(_isRepair).get)) ++ secondattempt.toVector
              val saved = attempts.map(_retained_)
              val ended = _state_(read)
              val next = read_value[V.GoalPhaseAdvanceResult](advance())
              Then("ordinary Advance reuses the original proof and issues at most one bound fallback")
              // Without a proof that nothing was sent, the work stops, and the request is not sent again.
              calls.count(_isRepair) shouldBe 1
              _state_(read).history shouldBe ended.history
              ended.history.take(before.history.size) shouldBe before.history
              original.foreach(saved shouldBe _)
              attempts.map(_retained_) shouldBe saved
              attempts.foreach { attempt =>
                ended.history.count(_.causation.value == attempt + ":intent") shouldBe 1
                ended.history.count(_.causation.value == attempt + ":result") shouldBe 1
              }
              ended.history.count(_.causation.value == "ordered-validation:validation") shouldBe 1
              first.repairProgress shouldBe next.repairProgress
              sources.foreach((path, original) => Files.readString(checkout.resolve(path)) shouldBe original)
              if (mode == "repair-preparation-unproven") {
                first.kind shouldBe "Wait"
                next.work shouldBe None
                saved.last.hcursor.downField("outcome").get[String]("reason") shouldBe Right("provider-result-unconfirmed")
              } else {
                withClue(first.message) { first.work.map(_.kind) shouldBe Some("RepairStep") }
                next.issuedWorkContext shouldBe first.issuedWorkContext
                first.sessionId shouldBe session.value
                val outcome = if (legacy) "uncertain" else "not-dispatched"
                saved.foreach(_.hcursor.downField("outcome").get[String]("status") shouldBe Right(outcome))
                read(call => call.goalWorkC(session).map { retained =>
                  val order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
                  val input = order.request.input.get.value
                  input.review.toVector.flatMap(_.priorReviews).map(_.candidate.tree).distinct shouldBe
                    saved.last.hcursor.downField("binding").get[String]("candidate").toOption.toVector
                  input.operatingProfile.flatMap(_.dispatchDecision).map(_.transport) shouldBe Some("codex")
                  if (retry) {
                    input.sourceRevision shouldBe before.revision.value.toString
                    ended.revision.value shouldBe before.revision.value + 1
                    previousprogress should not be empty
                    input.repairProgress shouldBe previousprogress
                    first.repairProgress shouldBe previousprogress.map(GoalPhaseRepairProgress.publicSnapshot)
                  }
                })
              }
            }
            if (legacy) {
              _with_runtime_(root, "Goal", Some(host), parameters) { (reopened, selected, context, read) =>
                selected.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.get
                  .installSpiMembers(scenariomembers)
                def _resumed_() = reopened.executeOperationResponseInContext(Request.of(component = selected.name,
                  service = "GoalPhaseService", operation = "advanceGoalPhase",
                  properties = NativeWorkflowOperationInputFixture.advance(session.value)), context)
                if (retry && mode.startsWith("repair-preparation-unproven")) {
                  val before = _state_(read)
                  val attempts = Vector(_id(calls.find(_isRepair).get), secondattempt.get)
                  val records = attempts.map(_retained_)
                  Then("unconfirmed execution in either attempt prevents a new assignment or provider call")
                  Vector.fill(2)(_resumed_()).foreach {
                    case Consequence.Failure(conclusion) =>
                      conclusion.observation.getMessage.exists(_.contains("Retained program repair")) shouldBe true
                    case _ => fail("Expected the ambiguous repair chain to remain closed")
                  }
                  val after = _state_(read)
                  after.definition.workflowIdentity shouldBe before.definition.workflowIdentity
                  after.definition.workflowRevision shouldBe before.definition.workflowRevision
                  after.copy(definition = before.definition) shouldBe before
                  attempts.map(_retained_) shouldBe records
                  calls.count(_isRepair) shouldBe 1
                } else _observe_(() => take(_resumed_()), read)
              }
            } else {
              _observe_(() => _advance_(), prepare)
            }
            scala.util.boundary.break(())
          }
          val response = _advance_()
          val control = read_control_value[V.GoalPhaseAdvanceResult](response)
          val first = read_value[V.GoalPhaseAdvanceResult](response)
          val nextResponse = _advance_()
          val nextControl = read_control_value[V.GoalPhaseAdvanceResult](nextResponse)
          val second = read_value[V.GoalPhaseAdvanceResult](nextResponse)
          withClue(s"Fixture provider errors for $mode: ") { fixtureErrors shouldBe empty }
          if (mode == "declined") {
            var resource = Option.empty[String]
            prepare(call => for {
              current <- call.goalWorkC(session)
              reviewmode <- NativeWorkflowIssuedWorkContext.goalModeC("ReviewStep")
              issued <- NativeWorkflowIssuedWorkContext.fromIssuedC(current, reviewmode, GoalPhaseNativeWork.inputCodec)
              reference <- WorkflowRetainedWork.referenceC(issued, call.core)
            } yield { resource = Some(WorkflowRetainedWork.resource(reference)); () })
            val publicInput = V.GoalPhaseApiReviewInput(session.value,
              resource.getOrElse(fail("Current retained review reference is absent")),
              "second-attempt", "file:///tmp/unused-review-package.json", Some(false))
            val rejected = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "runGoalPhaseApiReview",
              properties = List(Property("input", publicInput, None))), actor)
            rejected.isSuccess shouldBe false
            rejected match {
              case Consequence.Failure(conclusion) =>
                conclusion.observation.getMessage shouldBe
                  Some("GoalPhase native run: legacy API review requires an externally issued review without native routing")
              case _ => fail("Expected the API review ownership rejection")
            }
            calls.size shouldBe 1
          }
          var history = Vector.empty[HistoryEntry]
          prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
          Then("the dispatch seen by the repair runner refers to its persisted intent before any result event")
          liverepairintents.keySet shouldBe calls.filter(_isRepair).map(_id).toSet
          liverepairintents.foreach { case (attempt, evidence) =>
            val cause = if (attempt.endsWith(":followup-1")) attempt.stripSuffix(":followup-1") + ":followup-intent"
              else attempt + ":intent"
            val intent = history.find(_.causation.value == cause)
              .getOrElse(fail("The observed program repair dispatch has no retained intent"))
            evidence shouldBe (session.value + "@" + intent.revision.value)
          }
          var retainedReason = Option.empty[String]
          val repairDispatched = calls.exists(_isRepair)
          if (repairing && !repairDispatched) {
            if (second.work.nonEmpty) {
              prepare(call => call.goalWorkC(session).map { value =>
                retainedReason = value.current match {
                  case order: WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request] => order.presentation.reason
                  case _ => None
                }
              })
            }
            fail(s"Program repair was not dispatched; retained WorkOrder presentation.reason=$retainedReason; " +
              s"first=${first.kind}: ${first.message}, work=${first.work.map(_.kind)}, control=$control; " +
              s"second=${second.kind}: ${second.message}, work=${second.work.map(_.kind)}, control=$nextControl")
          }

          Then("the direct provider attempt is bound to this Step review and its retained outcome owns continuation")
          if (Set("legacy-only", "required-generic-only")(mode)) {
            calls shouldBe empty
            first.work.map(_.kind) shouldBe Some("ReviewStep")
            second.work.map(_.kind) shouldBe Some("ReviewStep")
            second.issuedWorkContext shouldBe first.issuedWorkContext
            val reason = if (mode == "required-generic-only") "required-ai-routing-runner-unavailable" else "typed-dispatch-runner-unavailable"
            first.message should include (reason)
            second.message should include (reason)
          } else if (mode == "generic-repair-uncertain") {
            first.kind shouldBe "Wait"
            first.work shouldBe None
            first.message should include ("provider-result-unconfirmed")
            val repairs = calls.filter(_isRepair).map(_id)
            repairs.size shouldBe 1
            val causes = history.map(_.causation.value)
            causes.count(_ == repairs.head + ":result") shouldBe 1
            causes.count(_.endsWith(":file-result")) shouldBe 0
            second.kind shouldBe "Wait"
            second.work.map(_.kind) should not contain "RepairStep"
          } else if (mode == "generic-uncertain") {
            calls.size shouldBe 1
            Vector(first, second).foreach { result =>
              result.kind shouldBe "Wait"
              result.work shouldBe None
              result.message should include ("UNKNOWN")
            }
          } else if (mode == "file-effect-uncertain") {
            val attempt = _id(calls.find(_isRepair).getOrElse(fail("The typed repair was not dispatched")))
            first.kind shouldBe "Wait"
            second.kind shouldBe "Wait"
            first.work shouldBe None
            second.work shouldBe None
            second.message should include ("uncertain")
            calls.map(_isRepair) shouldBe Vector(false, true)
            val causes = history.map(_.causation.value)
            causes.count(_ == attempt + ":file-intent") shouldBe 1
            causes.count(_ == attempt + ":file-result") shouldBe 1
            var storedStatus = Option.empty[String]
            prepare { call =>
              given ExecutionContext = call.core.executionContext
              for {
                catalog <- GoalPhaseRuntimeCatalog.loadC()
                storage <- org.goldenport.cncf.workflow.WorkflowComponentStorage.bindC(
                  org.goldenport.cncf.component.ComponentCreate(call.core.component.get.subsystem.get,
                    org.goldenport.cncf.component.ComponentOrigin.Builtin),
                  org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId, _configuration_,
                  Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
                reader <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation,
                  GoalPhaseNativeProgramRepair.applicationCodec)
                saved <- reader.loadRetainedC(org.goldenport.cncf.workflow.WorkflowMechanicalTransition.Reference(
                  attempt + ":file-result", "1"))
              } yield { storedStatus = saved.flatMap(_.receipt.payload.value.status); () }
            }
            storedStatus shouldBe Some("uncertain")
            sources.foreach { (path, text) => Files.readString(checkout.resolve(path)) shouldBe text }
            val sourceDir = checkout.resolve("src/main/scala")
            Files.setPosixFilePermissions(sourceDir, PosixFilePermissions.fromString("rwxr-xr-x"))
            sources.foreach { (path, _) =>
              Files.setPosixFilePermissions(checkout.resolve(path), PosixFilePermissions.fromString("rw-r--r--"))
            }
          } else {
          withClue(s"mode=$mode; provider kinds=${calls.map(_.metadata.get("ai.task.kind"))}; first=${first.kind}: ${first.message}; second=${second.kind}: ${second.message}: ") {
          if (mode == "review-repair")
            calls.map(_isRepair) should contain (true)
          val stepcalls = calls.filter(req => !_isRepair(req) &&
            _packet(req).hcursor.get[String]("kind").toOption.contains("ReviewStep"))
          stepcalls.size shouldBe (if (compiler) 1 else if (independent) 3
            else if (automatic) 2
            else if (mode == "expanded-uncertain-repair") 1
            else if (repairing || groupedReview) 2 else 1)
          if (mode != "completed" && !automatic && !groupedReview && !repairing) calls.size shouldBe 1
          if (singleFreeOnly) {
            val scoped = calls.filter(req => _isRepair(req) ||
              _packet(req).hcursor.get[String]("kind").toOption.contains("ReviewStep"))
            scoped.nonEmpty shouldBe true
            scoped.foreach(req => _generic(req).get[String]("routingPolicy").toOption shouldBe Some("verified-free-v1"))
            if (repairing) calls.exists(_isRepair) shouldBe true
          }
          val request = stepcalls.head
          request.metadata("ai.task.contract") shouldBe "textus-ai.generic-dispatch.v1"
          if (mode == "review-repair") {
            val originalPrompt = _materialized.get(request)
            originalPrompt should include (GoalPhaseApiReview.stepReviewPurpose(false))
            originalPrompt should not include GoalPhaseApiReview.stepReviewPurpose(true)
            val original = _packet(request).hcursor
            original.downField("candidate").get[String]("tree").toOption.exists(_.nonEmpty) shouldBe true
            original.get[String]("checksReceipt").toOption.exists(_.nonEmpty) shouldBe true
          }
          if (!compiler) _materialized.get(request) should include ("object RepairExample")
          val continuation = _generic(request).get[String]("workIdentity").fold(error => fail(error.message), identity)
          continuation should include (session.value)
          if (!groupedReview && !independent && !compiler) {
            val workrevision = history.find(_.causation.value == GoalPhaseNativeReviewAttempt.resultCause)
              .getOrElse(fail("Review result was not retained")).revision.value + 1L
            val effects = history.filter(entry => Set(workrevision - 2, workrevision - 1)(entry.revision.value))
            effects.map(_.causation.value) shouldBe Vector(GoalPhaseNativeReviewAttempt.intentCause, GoalPhaseNativeReviewAttempt.resultCause)
          }
          val causes = history.map(_.causation.value)
          val completion = _id(request) + ":result"
          mode match {
            case "grouped-completed" | "grouped-claude-review" | "grouped-claude-review-first" | "grouped-claude-review-both" | "grouped-claude-review-adverse" =>
              stepcalls.map(_generic(_).get[String]("routingPolicy").toOption) shouldBe
                Vector.fill(2)(Some("verified-free-v1"))
              val packets = stepcalls.map(_packet)
              val candidates = packets.map(_.hcursor.downField("candidate").focus)
              val receipts = packets.map(_.hcursor.get[String]("checksReceipt").toOption)
              val resources = packets.map(_.hcursor.get[String]("workResource").toOption)
              candidates.distinct.size shouldBe 1
              receipts.distinct.size shouldBe 1
              resources.distinct.size shouldBe 1
              stepcalls.map(_id).distinct.size shouldBe 2
              val allocated = packets.flatMap(_.hcursor.downField("group").get[Vector[String]]("paths").toOption.get)
              allocated.toSet shouldBe paths.toSet
              allocated.distinct.size shouldBe allocated.size
              packets.foreach { packet =>
                packet.hcursor.downField("review").get[Vector[String]]("changedPaths").toOption.get.toSet shouldBe paths.toSet
                packet.hcursor.downField("review").get[String]("diff").toOption.get should include ("RepairExample")
                packet.hcursor.downField("group").get[String]("instructions").toOption.get should include ("interactions")
              }
              causes should contain (GoalPhaseNativeReviewAttempt.groupedIntentCause)
              if (mode == "grouped-claude-review-adverse") {
                first.work.map(_.kind) shouldBe Some("ReviewStep")
                second.work.map(_.kind) shouldBe Some("ReviewStep")
                second.issuedWorkContext shouldBe first.issuedWorkContext
                Files.readAllLines(root.resolve("fake-claude-review.trace")).size shouldBe 2
              } else {
                first.work.map(_.kind) should not contain "ReviewStep"
                second.work.map(_.kind) should not contain "ReviewStep"
              }
              if (groupedClaudeOnly) {
                val log = checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl")
                val events = Files.readAllLines(log).toArray.toVector
                  .map(line => parse(line.toString).toOption.get.hcursor)
                  .filter(c => c.get[String]("tool").contains("claude-code") && c.get[String]("workKind").contains("ReviewStep"))
                val attempts = events.filterNot(_.get[String]("event").contains("not-evaluated"))
                  .groupBy(_.get[String]("attempt").toOption.get)
                attempts.size shouldBe (if (Set("grouped-claude-review-both", "grouped-claude-review-adverse")(mode)) 2 else 1)
                attempts.values.foreach { attempt =>
                  attempt.flatMap(_.get[String]("event").toOption) shouldBe
                    (if (mode == "grouped-claude-review-adverse") Vector("candidate", "selected", "launched", "route-result")
                     else Vector("candidate", "selected", "launched", "route-result", "result-admitted"))
                }
                if (mode == "grouped-claude-review-adverse") {
                  control.message should include ("could not be reconciled")
                  nextControl.message should include ("could not be reconciled")
                  val codexSelections = Files.readAllLines(log).toArray.toVector
                    .map(line => parse(line.toString).toOption.get.hcursor)
                    .filter(c => c.get[String]("tool").contains("codex") && c.get[String]("event").contains("selected") &&
                      c.get[String]("reason").contains("grouped-review-verdict-not-reconciled"))
                  codexSelections.size shouldBe 1
                  var fallback = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
                  prepare(call => call.goalWorkC(session).map(value => { fallback = Some(value); () }))
                  val assigned = fallback.getOrElse(fail("Missing retained independent Codex review"))
                  val order = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
                  val work = order.request.input.get.value
                  val decision = work.operatingProfile.flatMap(_.dispatchDecision).get
                  decision.transport shouldBe "codex"
                  val disposition = order.requirement.disposition.get
                  val worker = "fixture-grouped-adverse-codex"
                  val reference = ContextReference("fixture-grouped-adverse-codex-review", "1")
                  val evidence = ExecutionEvidence(Vector(reference), Some(worker), execution = Some(
                    ExecutionObservation(disposition.placement, disposition.originContextIdentity, worker, decision.role)))
                  val result = GoalPhaseNativeWork.Result("repair", "The independent review confirmed a candidate defect.",
                    Vector(s"$_source_path:1 needs a correction."))
                  val completion = ContinuationResult(assigned.handle, order.request.runId, order.request.continuationId,
                    order.request.expectedRevision, order.request.context.snapshot,
                    TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference, Vector.empty, evidence)
                  prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, work, completion).flatMap(binding =>
                    call.evidenceC(NativeExternalEvidence.Purpose.GoalReview,
                      ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision), reference, worker, binding)))
                  _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
                    take(NativeWorkflowOperationInputFixture.submissionC(completion))).accepted shouldBe true
                  Files.readAllLines(root.resolve("fake-claude-review.trace")).size shouldBe 2
                  calls.size shouldBe 2
                }
              }
            case "expanded-uncertain-repair" =>
              calls.map(_isRepair) shouldBe Vector(false, true, true)
              _id(calls.last) should endWith (":followup-1")
              causes.filter(_.endsWith(":file-result")) shouldBe empty
              causes.count(_ == "ordered-validation:validation") shouldBe 1
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              sources.foreach((path, original) => Files.readString(checkout.resolve(path)) shouldBe original)
            case "review-repair" | "local-repair" |
                "independent-repair" | "dependent-repair" | "expanded-daily-repair" |
                "grouped-claude-repair" |
                "many-independent-findings" | "compiler-independent-daily" | "interrupted-group-repair" |
                "interrupted-daily-repair" | "interrupted-first-followup" =>
              Then("the bounded repair applies both source replacements once and revalidates the changed candidate for fresh review")
              calls.map(_isRepair) shouldBe (if (compiler) Vector(true, true, false)
                else if (many) Vector(false, false, true, true, true, false)
                else if (independent) Vector(false, false, true, true, false)
                else if (expanded) Vector(false, true, true, false) else Vector(false, true, false))
              if (independent || dependent) {
                if (independent) calls.filter(_isRepair).map(_generic(_).get[String]("routingPolicy").toOption) shouldBe
                  Vector.fill(paths.size)(Some("verified-free-v1"))
                val packets = calls.filter(_isRepair).map(_repairPacket)
                packets.map(_.hcursor.get[Vector[Json]]("assignedIssues").toOption.get.size) shouldBe
                  (if (independent) Vector.fill(paths.size)(1) else Vector(2))
                packets.map(_.hcursor.get[Vector[String]]("findings").toOption.get) shouldBe
                  (if (independent) findings.map(Vector(_)) else Vector(findings))
                if (independent) {
                  packets.flatMap(_.hcursor.get[Vector[Json]]("sourceRanges").toOption.get)
                    .map(_.hcursor.get[String]("path").toOption.get) shouldBe paths
                  _id(calls.filter(_isRepair).last) should endWith (s":repair-unit-${paths.size}")
                }
              }
              if (expanded) _id(calls.filter(_isRepair).last) should endWith (":followup-1")
              val repair = calls.find(_isRepair).getOrElse(fail("The native repair request was not retained"))
              repair.metadata("ai.task.contract") shouldBe "textus-ai.generic-dispatch.v1"
              val originaltree = if (compiler) _repairPacket(repair).hcursor.get[String]("candidate").toOption.get
                else _packet(request).hcursor.downField("candidate").get[String]("tree").fold(error => fail(error.message), identity)
              if (compiler) {
                val packets = calls.filter(_isRepair).map(_repairPacket(_).hcursor)
                packets.map(_.get[String]("candidate").toOption.get).distinct shouldBe Vector(originaltree)
                packets.map(_.get[Vector[Json]]("assignedIssues").toOption.get.size) shouldBe Vector(1, 1)
                packets.map(_.get[Vector[Json]]("sourceRanges").toOption.get.size) shouldBe Vector(1, 1)
                val diagnostics = packets.map(_.downField("failedCheck").get[String]("diagnostic").toOption.get)
                diagnostics.foreach(_ should include ("[E007]"))
                paths.foreach(path => diagnostics.count(_.contains(path)) shouldBe 1)
                packets.foreach(_.downField("failedCheck").downField("stdout").focus shouldBe None)
                first.repairProgress.map(_.automaticCount) shouldBe Some(1)
              }
              _repairPacket(repair).hcursor.get[String]("candidate").toOption shouldBe Some(originaltree)
              replacements.foreach((path, text) => Files.readString(checkout.resolve(path)) shouldBe text)
              val attempt = _id(repair)
              val successor = if (expanded) ":followup-1"
                else if (compiler) ":repair-unit-2"
                else if (groupedClaudeRepairOnly) s":repair-claude-group-${paths.size}"
                else if (independent) s":repair-unit-${paths.size}"
                else ""
              val filecommit = attempt + successor + ":file-result"
              causes.count(_ == filecommit) shouldBe 1
              if (groupedClaudeRepairOnly) {
                Files.readAllLines(root.resolve("fake-claude-review.trace")).toArray.toVector shouldBe Vector(_support_path)
                val log = checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl")
                val events = Files.readAllLines(log).toArray.toVector.map(line => parse(line.toString).toOption.get.hcursor)
                  .filter(c => c.get[String]("tool").contains("claude-code") && c.get[String]("workKind").contains("RepairStep"))
                events.flatMap(_.get[String]("event").toOption) shouldBe
                  Vector("skip", "candidate", "selected", "launched", "route-result", "result-admitted")
              }
              if (!independent && !compiler) causes.count(_ == completion) shouldBe 1
              val validations = causes.zipWithIndex.collect { case (cause, index) if cause == "ordered-validation:validation" => index }
              validations.size shouldBe 2
              causes.indexOf(filecommit) should be > validations.head
              causes.indexOf(filecommit) should be < validations.last
              Vector(first, second).foreach(response => response.work.map(_.kind) should not contain "RepairStep")
              val rereview = _packet(stepcalls.last)
              val newtree = rereview.hcursor.downField("candidate").get[String]("tree").fold(error => fail(error.message), identity)
              newtree should not be originaltree
              second.work.map(_.kind) shouldBe Some("ReviewStep")
              first.issuedWorkContext shouldBe second.issuedWorkContext
              second.work.flatMap(_.candidate).map(_.tree) shouldBe Some(newtree)
              second.work.flatMap(_.review).toVector.flatMap(_.checks).map(check => check.identity -> check.exitCode) shouldBe
                Vector("compile" -> Some(0))
              var rereviewWork = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
              prepare(call => call.goalWorkC(session).map(value => { rereviewWork = Some(value); () }))
              val rereviewOrder = rereviewWork.getOrElse(fail("Fresh review was not retained")).current
                .asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              val retainedReview = rereviewOrder.request.input.map(_.value).getOrElse(fail("Fresh review request was not retained"))
              if (independent || dependent) {
                val retainedIssues = retainedReview.issues.toVector.flatMap(_.issues)
                retainedIssues.map(_.summary).toSet shouldBe findings.toSet
                retainedIssues.map(_.latestDisposition) shouldBe Vector.fill(findings.size)(Some("FIXED"))
              }
              if (compiler) {
                retainedReview.issues.toVector.flatMap(_.issues).map(issue => issue.source -> issue.latestDisposition) shouldBe
                  Vector("TEST" -> Some("FIXED"))
                second.repairProgress.map(_.automaticCount) shouldBe Some(1)
                scala.util.boundary.break(())
              }
              val purposeContract = retainedReview.purposeRepair.getOrElse(fail("Step purpose contract was not retained"))
              retainedReview.review.flatMap(_.intervening).nonEmpty shouldBe true
              GoalPhasePurposeRepair.validateRequestC(retainedReview).isSuccess shouldBe true
              GoalPhaseNativeWork.inputCodec.decode(GoalPhaseNativeWork.inputCodec.encode(retainedReview)).toOption shouldBe Some(retainedReview)
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(purpose = purposeContract.purpose)).isSuccess shouldBe false
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(purpose = retainedReview.purpose + " altered")).isSuccess shouldBe false
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(purposeRepair = Some(
                purposeContract.copy(ownedPaths = purposeContract.ownedPaths :+ "unowned.scala")))).isSuccess shouldBe false
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(review = None)).isSuccess shouldBe false
              // The verified-free policy names the refusal of its candidate; the other policies name the declined allowance.
              rereviewOrder.presentation.reason.getOrElse("") should include (
                if (_generic(calls.last).get[String]("routingPolicy").contains("verified-free-v1")) "known-exhausted"
                else "included-allowance-declined")
              if (mode == "review-repair") {
                val focused = stepcalls.last
                val focusedPrompt = _materialized.get(focused)
                focusedPrompt should include (GoalPhaseApiReview.stepReviewPurpose(true))
                focusedPrompt should not include GoalPhaseApiReview.stepReviewPurpose(false)
                val focusedPacket = _packet(focused).hcursor
                focusedPacket.downField("candidate").get[String]("tree").toOption shouldBe Some(newtree)
                focusedPacket.get[String]("checksReceipt").toOption shouldBe retainedReview.checksReceipt
                retainedReview.review.toVector.flatMap(_.priorReviews).flatMap(_.result.findings) should contain allElementsOf findings
                rereviewOrder.request.context.summary should include (GoalPhaseApiReview.stepReviewPurpose(true))
                val disposition = rereviewOrder.requirement.disposition.get
                val role = retainedReview.operatingProfile.get.dispatch.get.role
                val ref = ContextReference("fixture-focused-review-result", "1")
                val resolved = retainedReview.issues.toVector.flatMap(_.issues)
                  .filter(issue => issue.source == "REVIEW")
                  .map(issue => GoalPhaseFixIssues.Disposition(issue.identity, "RESOLVED", "The corrected candidate addresses the finding.", None))
                val result = GoalPhaseNativeWork.Result("accept", "Reviewed the repaired candidate and its retained checks.", Vector.empty,
                  issueReport = Some(GoalPhaseFixIssues.Report(resolved)))
                val submitted = ContinuationResult(rereviewWork.get.handle, rereviewOrder.request.runId,
                  rereviewOrder.request.continuationId, rereviewOrder.request.expectedRevision,
                  rereviewOrder.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result),
                  ref, Vector.empty, ExecutionEvidence(Vector(ref), Some("fixture-focused-reviewer"),
                    execution = Some(ExecutionObservation(disposition.placement, disposition.originContextIdentity,
                      "fixture-focused-reviewer", role))))
                prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, retainedReview, submitted)
                  .flatMap(binding => call.evidenceC(NativeExternalEvidence.Purpose.GoalReview,
                    ThreeWorkflowExternalEvidencePorts.key(ref.identity, ref.revision), ref, "fixture-focused-reviewer", binding)))
                _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
                  take(NativeWorkflowOperationInputFixture.submissionC(submitted))).accepted shouldBe true
              }
            case "completed" | "completed-http-identity" =>
              first.work.map(_.kind) should not contain "ReviewStep"
              second.work.map(_.kind) should not contain "ReviewStep"
              causes.count(_ == completion) shouldBe 1
              control.message should include ("allowance=verified-daily-reservation")
              control.message should include ("input tokens=8")
              val log = checkout.resolve("target/sm-workflow/logs/ai-opportunities.jsonl")
              val events = Files.readAllLines(log).toArray.toVector.map(line => parse(line.toString).toOption.get.hcursor)
                .filter(c => c.get[String]("tool").contains("included-ai") && c.get[String]("workKind").contains("ReviewStep"))
              val providerResult = events.filter(_.get[String]("event").contains("result"))
              val admitted = events.filter(_.get[String]("event").contains("result-admitted"))
              providerResult.size shouldBe 1
              admitted.size shouldBe 1
              for (field <- Vector("session", "candidate", "continuation", "attempt"))
                admitted.head.get[String](field) shouldBe providerResult.head.get[String](field)
              admitted.head.get[String]("reason").toOption shouldBe Some("accept")
              admitted.head.get[String]("evidence").toOption should not be empty
            case "declined" =>
              first.work.map(_.kind) shouldBe Some("ReviewStep")
              var issued = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
              prepare(call => call.goalWorkC(session).map(value => { issued = Some(value); () }))
              val originalOrder = issued.get.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              originalOrder.request.context.summary should include (GoalPhaseApiReview.stepReviewPurpose(false))
              originalOrder.request.context.summary should not include GoalPhaseApiReview.stepReviewPurpose(true)
              val profile = first.work.flatMap(_.operatingProfile).map(DevelopmentOperationalView.json)
                .getOrElse(fail("GoalPhase review operating profile is absent"))
              val opportunity = profile.hcursor.downField("aiOpportunity")
              opportunity.get[String]("opportunityId").toOption shouldBe Some(continuation)
              opportunity.get[String]("workflow").toOption shouldBe Some("goal-phase")
              opportunity.get[String]("checkout").toOption shouldBe Some(checkout.toAbsolutePath.normalize().toString)
              opportunity.get[String]("continuation").toOption shouldBe first.issuedWorkContext.map(_.continuationId)
              control.message should include ("included-allowance-declined")
              first.message should include ("included-allowance-declined")
              second.message should include ("included-allowance-declined")
              first.message.sliding("included-allowance-declined".length).count(_ == "included-allowance-declined") shouldBe 1
              second.message.sliding("included-allowance-declined".length).count(_ == "included-allowance-declined") shouldBe 1
              second.issuedWorkContext shouldBe first.issuedWorkContext
              causes should not contain completion
            case "context-incomplete" =>
              first.work.map(_.kind) shouldBe Some("ReviewStep")
              control.message should include ("review-context-incomplete")
              control.message should include ("output tokens=13")
              second.issuedWorkContext shouldBe first.issuedWorkContext
              causes should not contain completion
            case "missing-acceptance" =>
              _materialized.get(request) should include ("For a review verdict, return acceptance")
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              second.message should include ("typed-result-not-admitted")
              calls.size shouldBe 1
              causes should not contain completion
              owner.executeOperationResponseInContext(Request.of(component = component.name,
                service = "GoalPhaseService", operation = "advanceGoalPhase",
                properties = NativeWorkflowOperationInputFixture.advance(session.value) :+
                  Property("reissueUnknownReview", _id(calls.head), None)), actor).isSuccess shouldBe false
              calls.size shouldBe 1
            case "automatic-daily-corrected" | "automatic-daily-codex" | "automatic-daily-uncertain" |
                "automatic-daily-exhausted" =>
              val successor = stepcalls(1)
              val attempt = _id(request)
              val reissue = "ordered-native-review-api:reissue-returned-daily"
              val retried = causes.indexOf(reissue)
              causes.count(_ == reissue) shouldBe 1
              causes should not contain "ordered-native-review-api:reissue-unknown"
              causes.take(retried).lastOption shouldBe Some(GoalPhaseNativeReviewAttempt.followupResultCause)
              causes.slice(retried + 1, retried + 3) shouldBe
                Vector(GoalPhaseNativeReviewAttempt.intentCause, GoalPhaseNativeReviewAttempt.resultCause)
              _id(successor) should not be attempt
              _materialized.get(successor) should include ("Use only IDs listed for this issued review")
              stepcalls.map(_generic(_).get[String]("routingPolicy").toOption) shouldBe
                Vector.fill(stepcalls.size)(Some("verified-free-v1"))
              _packet(successor).hcursor.downField("candidate").focus shouldBe _packet(request).hcursor.downField("candidate").focus
              _packet(successor).hcursor.get[String]("checksReceipt").toOption shouldBe _packet(request).hcursor.get[String]("checksReceipt").toOption
              second.repairProgress shouldBe first.repairProgress
              causes should not contain completion
              if (mode == "automatic-daily-corrected") {
                causes.count(_ == (_id(successor) + ":result")) shouldBe 1
                second.work.map(_.kind) should not contain "ReviewStep"
              } else {
                calls.size shouldBe 2
                causes.drop(retried).count(_ == GoalPhaseNativeReviewAttempt.intentCause) shouldBe 1
                causes.drop(causes.indexOf(GoalPhaseNativeReviewAttempt.intentCause)).exists(
                  _.startsWith("ordered-validation")) shouldBe false
                second.issuedWorkContext shouldBe first.issuedWorkContext
                if (mode == "automatic-daily-uncertain") {
                  first.kind shouldBe "Wait"
                  second.kind shouldBe "Wait"
                  second.work shouldBe None
                  second.message should include ("UNKNOWN")
                } else {
                  first.work.map(_.kind) shouldBe Some("ReviewStep")
                  if (mode == "automatic-daily-exhausted") {
                    sentReviews.map(_id) shouldBe Vector(attempt)
                    second.message should include ("known-exhausted")
                  } else {
                    sentReviews.map(_id) shouldBe stepcalls.map(_id)
                    second.message should include ("retained independent Codex assignment")
                    second.message should include (attempt)
                    second.message should include (_id(successor))
                    second.message should include ("rejection stage=public-result")
                    second.message should include ("rejection reason=invalid-public-outcome")
                  }
                  causes.drop(retried).count(_.startsWith("ordered-review-issued:")) shouldBe 1
                  prepare(call => call.goalWorkC(session).map { value =>
                    val order = value.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
                    val assigned = order.request.input.getOrElse(fail("Expected the retained Codex review input")).value
                    assigned.candidate.map(_.tree) shouldBe _packet(successor).hcursor.downField("candidate").get[String]("tree").toOption
                    assigned.checksReceipt shouldBe _packet(successor).hcursor.get[String]("checksReceipt").toOption
                    assigned.operatingProfile.flatMap(_.dispatchDecision).map(_.transport) shouldBe Some("codex")
                    order.requirement.disposition.map(_.placement.value) shouldBe Some("DELEGATED")
                    order.requirement.disposition.map(_.independence.value) shouldBe Some("REQUIRED")
                    ()
                  })
                }
              }
            case "reissue-unknown" | "reissue-canonical-rejection" | "canonical-codex-fallback" |
                "canonical-with-unresolved-route" | "public-result-to-codex" =>
              val before = 1
              first.kind shouldBe "Wait"
              second.message should include (if (canonicalreissue) "returned an unusable review" else "UNKNOWN")
              calls.size shouldBe before
              val attempt = _id(calls.head)
              if (canonicalreissue) {
                second.message should include (if (publicrejection) "rejection stage=public-result" else "rejection stage=canonical-result")
                second.message should include (if (publicrejection) "rejection reason=invalid-public-outcome" else "rejection reason=unexpected-condition-ids")
                second.message should include (attempt)
                val reference = "evidence:(?:[A-Za-z0-9_-]+)".r.findFirstIn(second.message).getOrElse(
                  fail("Expected managed rejection Evidence reference: " + second.message))
                val result = read_value[V.EvidenceReadResult](take(owner.executeOperationResponseInContext(
                  Request.of(component = component.name, service = "EvidenceService", operation = "readEvidence",
                    properties = List(Property("input", V.EvidenceReadInput(reference, Some("1")).toRecord(), None))), actor)))
                result.status shouldBe "found"
                val retained = parse(result.text.get).toOption.get
                retained.hcursor.get[String]("attempt").toOption shouldBe Some(attempt)
                retained.hcursor.get[Vector[String]]("expectedCriteria").toOption shouldBe Some(Vector.empty)
                retained.hcursor.get[String]("candidate").toOption shouldBe _packet(calls.head).hcursor.downField("candidate").get[String]("tree").toOption
                val record = retained.hcursor.downField("record")
                if (publicrejection) {
                  record.get[String]("outcome").toOption shouldBe Some("accepted")
                  record.get[String]("newProviderField").toOption shouldBe Some("future-value")
                  record.downField("omittedNull").focus shouldBe None
                  second.message should not include ("Fixture invalid verdict")
                } else record.downField("acceptance").downField("conditions").downArray
                  .get[String]("identity").toOption shouldBe Some("foreign-criterion")
              }
              def reissue(identity: String, caller: ExecutionContext = actor) = owner.executeOperationResponseInContext(Request.of(component = component.name,
                service = "GoalPhaseService", operation = "advanceGoalPhase",
                properties = NativeWorkflowOperationInputFixture.advance(session.value) :+
                  Property("reissueUnknownReview", identity, None)), caller)
              reissue(attempt + "-wrong").isSuccess shouldBe false
              if (canonicalreissue) {
                reissue(attempt, ExecutionContext.withSecurityContext(actor, actor.security.copy())).isSuccess shouldBe false
                val file = checkout.resolve(_source_path)
                val checked = Files.readString(file)
                def _stage_() = take(_run_setup_command_(Vector("-C", checkout.toString, "add", "--", _source_path)))
                Files.writeString(file, checked + "// another candidate\n")
                _stage_()
                reissue(attempt).isSuccess shouldBe false
                Files.writeString(file, checked)
                _stage_()
              }
              calls.size shouldBe before
              val fresh = read_value[V.GoalPhaseAdvanceResult](take(reissue(attempt)))
              calls.size shouldBe before + 1
              if (canonicalreissue)
                _materialized.get(calls.last) should include (if (publicrejection) "Use exactly one of accept, repair or decision-needed"
                  else "Use only IDs listed for this issued review")
              _id(calls.last) should not be attempt
              _packet(calls.last).hcursor.downField("candidate").focus shouldBe
                _packet(calls.head).hcursor.downField("candidate").focus
              _packet(calls.last).hcursor.get[String]("checksReceipt").toOption shouldBe
                _packet(calls.head).hcursor.get[String]("checksReceipt").toOption
              reissue(attempt).isSuccess shouldBe false
              val reloaded = read_value[V.GoalPhaseAdvanceResult](_advance_())
              reloaded.issuedWorkContext shouldBe fresh.issuedWorkContext
              if (mode == "canonical-with-unresolved-route") {
                fresh.kind shouldBe "Wait"
                fresh.work shouldBe None
                fresh.message should include ("rejection stage=canonical-result")
                reloaded.work shouldBe None
              } else {
                fresh.kind shouldBe "Request"
                fresh.work.map(_.kind) shouldBe Some("ReviewStep")
              }
              calls.size shouldBe before + 1
              var continued = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { continued = value.history; () }))
              continued.take(history.size) shouldBe history
              val added = continued.drop(history.size).map(_.causation.value)
              added.count(_ == "ordered-native-review-api:reissue-unknown") shouldBe 1
              added.exists(_.startsWith("ordered-validation")) shouldBe false
              fresh.repairProgress shouldBe first.repairProgress
              if (mode == "canonical-codex-fallback" || publicrejection) {
                fresh.message should include ("retained independent Codex assignment")
                fresh.message should include (attempt)
                fresh.message should include (_id(calls.last))
                added.count(_ == GoalPhaseNativeReviewAttempt.resultCause) shouldBe 1
                added.count(_.startsWith("ordered-review-issued:")) shouldBe 1
                var fallback = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
                prepare(call => call.goalWorkC(session).map(value => { fallback = Some(value); () }))
                val assigned = fallback.getOrElse(fail("Expected retained independent Codex WorkOrder"))
                val review = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
                val decision = review.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatchDecision)
                  .getOrElse(fail("Expected retained Codex decision"))
                decision.transport shouldBe "codex"
                val independent = review.requirement.disposition.getOrElse(fail("Independent disposition missing"))
                independent.placement.value shouldBe "DELEGATED"
                independent.independence.value shouldBe "REQUIRED"
                val reference = ContextReference("canonical-fallback-independent-review", "1")
                val evidence = ExecutionEvidence(Vector(reference), Some("fixture-independent-codex"), execution = Some(
                  ExecutionObservation(independent.placement, independent.originContextIdentity, "fixture-independent-codex", decision.role)))
                val accepted = ContinuationResult(assigned.handle, review.request.runId, review.request.continuationId,
                  review.request.expectedRevision, review.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
                    GoalPhaseNativeWork.Result("accept", "Independent fixture review accepts the verified candidate", Vector.empty)),
                  reference, Vector.empty, evidence)
                val submission = take(NativeWorkflowOperationInputFixture.submissionC(accepted))
                val unverified = owner.executeOperationResponseInContext(Request.of(component = component.name,
                  service = "GoalPhaseService", operation = "submitGoalPhaseWorkResult", properties = submission), actor)
                unverified.isSuccess shouldBe false
                prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core,
                  review.request.input.get.value, accepted).flatMap(binding => call.evidenceC(
                    NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision),
                    reference, "fixture-independent-codex", binding)))
                _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", submission).accepted shouldBe true
                var admitted = Vector.empty[HistoryEntry]
                prepare(call => call.goalCurrentC(session).map(value => { admitted = value.history; () }))
                admitted.take(continued.size) shouldBe continued
                admitted.size shouldBe continued.size + 1
                val _ = owner.executeOperationResponseInContext(Request.of(component = component.name,
                  service = "GoalPhaseService", operation = "submitGoalPhaseWorkResult", properties = submission), actor)
                prepare(call => call.goalCurrentC(session).map(value => { continued = value.history; () }))
                continued shouldBe admitted
                calls.size shouldBe before + 1
              }
            case _ =>
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              first.work shouldBe None
              second.work shouldBe None
              causes should not contain completion
          }
          }
          }
        }}
      }
    }
  }
}
