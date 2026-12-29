package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import java.nio.file.{Files, Path}
import java.util.Comparator
import org.goldenport.cncf.component.{ComponentCreate, ComponentDescriptor, ComponentInstanceMetadata, ComponentOrigin}
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterKey}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.goldenport.protocol.{Property, Request}
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take
import scala.util.Using

/**
 * @since   Oct.  6, 2026
 *  version Oct. 28, 2026
 * @version Nov. 26, 2026
 * @author  ASAMI, Tomoharu
 */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class ThreeWorkflowLauncherAssemblySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val limitKey = ComponentParameterKey.requiredInt("three-workflow.host.limit")
  private val component = SmWorkflowComponent.componentId
  private def creation() = ComponentCreate(RuntimeBindingAdmissionFixture.admit(Subsystem(
    name = "native-three-workflow-host", version = None,
    configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty),
    aliasResolver = AliasResolver.empty, runMode = RunMode.Command)), ComponentOrigin.Builtin,
    Vector(ComponentDescriptor(name = Some(component.name), componentName = Some(component.name),
      version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(component), config = Map(limitKey.name -> "31"))))

  "Native three-workflow launcher composition" should {
    "expose existing candidate recovery commands to the ordinary launcher" in {
      Given("the normal generated service declarations used before native host binding")
      val services = ThreeWorkflowLauncherAssembly.deferredDeclarations
      When("the GoalPhase command surface is selected")
      val operations = services.find(_.name == "GoalPhaseService").get.operations.operations.toVector.map(_.name)
      Then("both existing candidate recovery operations are available without a custom assembly")
      operations should contain allElementsOf Vector(GoalPhaseCandidateRecovery.describeOperation,
        GoalPhaseCandidateRecovery.recoveryOperation)
    }

    for (route <- Vector("launcher", "runtime-parameters")) {
      s"admit the full explicit legacy inventory through the real $route factory without granting purpose completion" in
          new ThreeWorkflowManagedRepositoryFixture {
        val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/launcher-purpose-publication").toAbsolutePath), route + "-")
        _with_runtime_(root, "Equal") { (owner, component, actor, prepare) =>
          val input = ThreeWorkflowNormalHostFixture.definition(root).repository.input
          val selection = _repository_selection_(input, "factory-purpose-" + route, "factory-purpose-" + route)
          prepare(setup => setup.setupC(_setup_commands_(root, "Equal").size)
            .flatMap(_ => _prepare_input_(setup, input, selection, root)))
          Given("an explicit legacy runtime definition with ordinary storage and an admitted Start selection")
          val config = take(io.circe.parser.parse(Files.readString(root.resolve(".textus/config.json")))
            .flatMap(_.mapObject(_.remove(ThreeWorkflowRuntimeParameters.plannedStepCommits.name)).as[Map[String, String]])
            .fold(error => Consequence.stateConflict(error.getMessage), Consequence.success))
          val id = SmWorkflowComponent.componentId
          val creation = ComponentCreate(owner, ComponentOrigin.Builtin, Vector(ComponentDescriptor(
            name = Some(id.name), componentName = Some(id.name), version = Some("0.1.0-SNAPSHOT"),
            schemaVersion = Some(3), componentId = Some(id), config = config)))
            .withInstanceMetadata(ComponentInstanceMetadata(id.name, "repository-spec", componentId = Some(id)))
          val factory = if (route == "launcher") ThreeWorkflowLauncherAssembly.factory(
            ThreeWorkflowRuntimeParameters.declarations, Vector.empty, ThreeWorkflowRuntimeParameters).primaryFactory
            else ThreeWorkflowRuntimeParameters.factory.primaryFactory
          When("the actual production factory admits that complete configured component")
          val admitted = take(factory.createPrimaryC(creation))
          val host = take(ThreeWorkflowRuntimeParameters.decodeC(creation, admitted.initializationParameters, actor))
          Then("legacy routing stays selected while every advertised operation is actually bound")
          host.goal.repositoryClosure.get.declaration.runtimeCleanSync shouldBe false
          admitted.mcpReadyOperations shouldBe ThreeWorkflowLauncherAssembly.publishedMcpOperations
          val bound = admitted.protocol.services.services.toVector.flatMap(service =>
            service.operations.operations.toVector.map(operation => service.name + "." + operation.name)).toSet
          ThreeWorkflowLauncherAssembly.publishedMcpOperations.subsetOf(bound) shouldBe true
          bound should contain("RepositorySyncService.submitRepositoryPurposeResult")
          if (route == "runtime-parameters") {
            val ordinary = ComponentCreate(owner, ComponentOrigin.Builtin, Vector(ComponentDescriptor(
              name = Some(id.name), componentName = Some(id.name), version = Some("0.1.0-SNAPSHOT"),
              schemaVersion = Some(3), componentId = Some(id),
              config = config.removed(ThreeWorkflowRuntimeParameters.definition.name))))
              .withInstanceMetadata(ComponentInstanceMetadata(id.name, "repository-spec", componentId = Some(id)))
            val unconfigured = take(factory.createPrimaryC(ordinary))
            val surface = unconfigured.protocol.services.services.toVector.flatMap(s =>
              s.operations.operations.toVector.map(o => s.name + "." + o.name)).toSet
            bound shouldBe surface
            bound should contain allElementsOf RepositorySyncDirectoryList.operations.map("RepositorySyncService." + _)
            val legacy = take(ThreeWorkflowLauncherAssembly.bindC(creation, host)(using actor))
              .flatMap(s => s.operations.operations.toVector.map(o => s.name + "." + o.name)).toSet
            (legacy -- bound) shouldBe empty
          }
          take(owner.upsertC(Vector(admitted)))
          def call(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "RepositorySyncService", operation = operation,
              properties = properties), actor)
          val session = read_value[V.RepositorySyncStartResult](take(call("startRepositorySync",
            NativeWorkflowOperationInputFixture.repository(input)))).sessionId
          When("the published purpose operation is invoked before any purpose WorkOrder exists")
          val refused = call("submitRepositoryPurposeResult", List(Property("sessionId", session, None),
            Property("result", V.RepositorySyncPurposeResult("decision-needed", "No issued purpose work", Vector.empty, Vector.empty), None),
            Property("resultReference", V.WorkflowArtifactReference("specification-unissued-purpose", "1"), None)))
          Then("the real native result boundary refuses the unissued completion")
          refused.isSuccess shouldBe false
          refused.toString should include("result session has no pending assignment")
        }
        // The runtime has closed. Keep failed fixtures for diagnosis and release successful ones.
        Using.resource(Files.walk(root)) { paths =>
          paths.sorted(Comparator.reverseOrder[Path]()).forEach(path => Files.delete(path))
        }
      }
    }

    "publish only actual generated native operation identities rather than guessed skill-stage names" in {
      Given("the six generated CML provided-operation declarations and generated Journal, Evidence and completion-record services")
      val generated = Vector(domain.statemachine.providedapi.GoalPhaseWorkflowStateMachineProvidedApi1.workflow,
        domain.statemachine.providedapi.SplitPhaseWorkflowStateMachineProvidedApi2.workflow,
        domain.statemachine.providedapi.RepositorySyncWorkflowStateMachineProvidedApi3.workflow,
        domain.statemachine.providedapi.StandaloneFixWorkflowStateMachineProvidedApi4.workflow,
        domain.statemachine.providedapi.GoalTaskWorkflowStateMachineProvidedApi5.workflow,
        domain.statemachine.providedapi.DelegateTaskWorkflowStateMachineProvidedApi6.workflow)
      When("the native launcher publication set is compared with the generated operations")
      val declared = SmWorkflowComponent.ManagedDevelopmentServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.ManagedDevelopmentServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.DelegateTaskDeliveryServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.DelegateTaskDeliveryServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.GoalPhaseServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.GoalPhaseServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.SplitPhaseServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.SplitPhaseServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.RepositorySyncServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.RepositorySyncServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.DelegateTaskServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.DelegateTaskServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.WorkflowRetainedWorkServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.WorkflowRetainedWorkServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.GoalTaskServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.GoalTaskServiceService.name}.${o.name}").toSet ++
        SmWorkflowComponent.CompletionRecordClosureServiceService.operations.operations.toVector
        .map(o => s"${SmWorkflowComponent.CompletionRecordClosureServiceService.name}.${o.name}").toSet ++ generated.flatMap(_.providedOperations.map(o => s"${o.service}.${o.name}")).toSet ++
        SmWorkflowComponent.StandaloneFixServiceService.operations.operations.toVector.map(o =>
          s"${SmWorkflowComponent.StandaloneFixServiceService.name}.${o.name}") ++
        SmWorkflowComponent.WorkflowForceClosureServiceService.operations.operations.toVector.map(o => s"${SmWorkflowComponent.WorkflowForceClosureServiceService.name}.${o.name}") ++
        SmWorkflowComponent.JournalServiceService.operations.operations.toVector.map(o => s"${SmWorkflowComponent.JournalServiceService.name}.${o.name}") ++
        SmWorkflowComponent.EvidenceServiceService.operations.operations.toVector.map(o => s"${SmWorkflowComponent.EvidenceServiceService.name}.${o.name}") ++
        SmWorkflowComponent.DevelopmentObservationServiceService.operations.operations.toVector.map(o =>
          s"${SmWorkflowComponent.DevelopmentObservationServiceService.name}.${o.name}") ++
        SmWorkflowComponent.LocalPublicationServiceService.operations.operations.toVector.map(o =>
          s"${SmWorkflowComponent.LocalPublicationServiceService.name}.${o.name}") ++
        SmWorkflowComponent.NativeWorkflowPreparationServiceService.operations.operations.toVector.map(o =>
          s"${SmWorkflowComponent.NativeWorkflowPreparationServiceService.name}.${o.name}")
      val expected = Set(
        "DelegateTaskService.startDelegateTask", "DelegateTaskService.advanceDelegateTask",
        "DelegateTaskService.submitDelegateTaskWorkResult", "DelegateTaskService.resolveDelegateTaskDiagnosticInformation",
        "DelegateTaskDeliveryService.observeDelegateTaskDelivery", "DelegateTaskDeliveryService.describeDelegateTaskAdoption",
        "CompletionRecordClosureService.describeCompletionRecordClosure", "CompletionRecordClosureService.advanceCompletionRecordClosure",
        "WorkflowForceClosureService.describeWorkflowForceClosure", "WorkflowForceClosureService.forceCloseWorkflow",
        "GoalTaskService.startGoalTask", "GoalTaskService.advanceGoalTask",
        "GoalTaskService.submitGoalTaskWorkResult", "GoalTaskService.resolveGoalTaskDiagnosticInformation",
        "GoalTaskService.describeGoalTaskMalformedIssuedWorkRecovery", "GoalTaskService.recoverGoalTaskMalformedIssuedWork",
        "StandaloneFixService.startStandaloneFix", "StandaloneFixService.advanceStandaloneFix",
        "StandaloneFixService.submitStandaloneFixWorkResult", "StandaloneFixService.resolveStandaloneFixDiagnosticInformation",
        "GoalPhaseService.startGoalPhase", "GoalPhaseService.advanceGoalPhase", "GoalPhaseService.submitGoalPhaseWorkResult",
        "GoalPhaseService.submitGoalPhaseOrderedDecision",
        "GoalPhaseService.submitGoalPhaseFindingRecording",
        "GoalPhaseService.describeGoalPhaseValidationRecovery", "GoalPhaseService.recoverGoalPhaseValidation",
        "GoalPhaseService.describeGoalPhaseRemainingPlan", "GoalPhaseService.adoptGoalPhaseRemainingPlan",
        "GoalPhaseService.describeGoalPhaseFailedPhaseRepair", "GoalPhaseService.adoptGoalPhaseFailedPhaseRepair",
        "GoalPhaseService.describeGoalPhaseCompletionPolicy", "GoalPhaseService.adoptGoalPhaseCompletionPolicy",
        "SplitPhaseService.startSplitPhase", "SplitPhaseService.advanceSplitPhase", "SplitPhaseService.submitPartitionSemanticResult",
        "SplitPhaseService.submitHandoffScopeResult", "SplitPhaseService.submitSplitHumanDirection", "SplitPhaseService.submitReasoningResult",
        "RepositorySyncService.startRepositorySync", "RepositorySyncService.advanceRepositorySync",
        "RepositorySyncService.submitRepositorySyncWorkResult", "RepositorySyncService.submitRepositoryPurposeResult", "RepositorySyncService.submitNativeMergeReview",
        "RepositorySyncService.submitRepositoryConflictDecision", "RepositorySyncService.submitNativeMergeRepair",
        "LocalPublicationService.ensureLocalPublication", "LocalPublicationService.collectLocalPublication",
        "LocalPublicationService.collectLatestLocalPublication",
        "LocalPublicationService.describeLocalPublicationRecovery", "LocalPublicationService.admitLocalPublicationRecovery",
        "LocalPublicationService.advanceLocalPublicationRecovery",
        "JournalService.readJournalEntry", "EvidenceService.readEvidence", "EvidenceService.recordEvidenceJournal",
        "DevelopmentObservationService.readDevelopmentState", "DevelopmentObservationService.readDevelopmentHistory")
      Then("every published native operation has a generated counterpart and each owning advance has its paired Start")
      expected.subsetOf(ThreeWorkflowLauncherAssembly.publishedMcpOperations) shouldBe true
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("GoalPhaseService.submitGoalPhaseOrderedDecision")
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("GoalPhaseService.describeGoalPhaseReleaseRepairContinuation")
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("GoalPhaseService.recoverGoalPhaseReleaseRepairContinuation")
      withClue(s"Published operations missing generated declarations: ${(ThreeWorkflowLauncherAssembly.publishedMcpOperations -- declared).toVector.sorted.mkString(", " )}") {
        ThreeWorkflowLauncherAssembly.publishedMcpOperations.subsetOf(declared) shouldBe true
      }
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("RepositorySyncService.submitNativeMergeReview")
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should not contain "RepositorySyncService.submitMergeReviewResult"
    }

    "retain DelegateTask scope correction and selected-validation continuation contracts in the standard launcher" in {
      Given("the existing generated scope and selected-validation continuation contracts")
      val names = Set("describeDelegateTaskScopeCorrection", "correctDelegateTaskScope",
        "describeDelegateTaskValidationContinuation", "adoptDelegateTaskValidationContinuation")
      val generated = SmWorkflowComponent.DelegateTaskServiceService.operations.operations.toVector
        .filter(operation => names(operation.name)).map(operation => operation.name -> operation).toMap
      When("the normal launcher composes its standard deferred DelegateTask service")
      val deferred = ThreeWorkflowLauncherAssembly.deferredDeclarations
        .find(_.name == "DelegateTaskService").get.operations.operations.toVector.filter(operation => names(operation.name))
      Then("all four operations remain callable with their exact generated requests and responses")
      deferred.map(_.name).toSet shouldBe names
      deferred.size shouldBe 4
      deferred.foreach { operation =>
        operation.specification.request shouldBe generated(operation.name).specification.request
        operation.specification.response shouldBe generated(operation.name).specification.response
        ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain ("DelegateTaskService." + operation.name)
      }
    }

    "retain RepositorySync validation continuation in standard deferred declarations" in {
      Given("the generated RepositorySync validation continuation declarations")
      val generated = SmWorkflowComponent.RepositorySyncServiceService.operations.operations.toVector
        .map(operation => operation.name -> operation).toMap
      When("the normal launcher selects its standard deferred declarations")
      val deferred = ThreeWorkflowLauncherAssembly.deferredDeclarations
        .find(_.name == "RepositorySyncService").get.operations.operations.toVector
        .map(operation => operation.name -> operation).toMap
      Then("description retains the session and optional evidence policy and adoption keeps both input formats")
      val describe = deferred(RepositorySyncValidationContinuation.describeOperation)
      val adopt = deferred(RepositorySyncValidationContinuation.adoptionOperation)
      describe.specification.request.parameters.map(_.name) shouldBe List("sessionId", "purposeTestEvidencePolicy")
      adopt.specification.request.parameters.map(_.name) shouldBe List("input", "inputResource")
      Vector(describe, adopt).foreach { operation =>
        operation.specification.request shouldBe generated(operation.name).specification.request
        operation.specification.response shouldBe generated(operation.name).specification.response
      }
    }

    "retain both source-history normalization operations and their generated contracts in normal deferred declarations" in {
      Given("the generated GoalPhase source-history normalization description and adoption contracts")
      val names = Set(GoalPhaseSourceHistoryNormalization.describeOperation,
        GoalPhaseSourceHistoryNormalization.adoptionOperation)
      val generated = SmWorkflowComponent.GoalPhaseServiceService.operations.operations.toVector
        .filter(operation => names(operation.name)).map(operation => operation.name -> operation).toMap
      When("the normal launcher selects the GoalPhase service from its standard deferred inventory")
      val deferred = ThreeWorkflowLauncherAssembly.deferredDeclarations
        .find(_.name == "GoalPhaseService").get.operations.operations.toVector
        .filter(operation => names(operation.name))
      Then("both exact operations retain their generated requests and responses without entering MCP publication")
      deferred.map(_.name).toSet shouldBe names
      deferred.size shouldBe 2
      deferred.foreach { operation =>
        operation.specification.request shouldBe generated(operation.name).specification.request
        operation.specification.response shouldBe generated(operation.name).specification.response
        ThreeWorkflowLauncherAssembly.publishedMcpOperations should not contain ("GoalPhaseService." + operation.name)
      }
      deferred.find(_.name == GoalPhaseSourceHistoryNormalization.describeOperation).get
        .specification.request.parameters.map(_.name).toVector shouldBe Vector("sessionId")
      deferred.find(_.name == GoalPhaseSourceHistoryNormalization.adoptionOperation).get
        .specification.request.parameters.map(_.name).toVector shouldBe Vector("input", "inputResource")
    }

    "retain both finite repair budget operations and their generated contracts in normal deferred declarations" in {
      Given("the generated RepositorySync finite repair budget description and adoption contracts")
      val names = Set(RepositorySyncRepairBudgetContinuation.describeOperation,
        RepositorySyncRepairBudgetContinuation.adoptionOperation)
      val generated = SmWorkflowComponent.RepositorySyncServiceService.operations.operations.toVector
        .filter(operation => names(operation.name)).map(operation => operation.name -> operation).toMap
      When("the normal launcher selects the RepositorySync service from its standard deferred inventory")
      val deferred = ThreeWorkflowLauncherAssembly.deferredDeclarations
        .find(_.name == "RepositorySyncService").get.operations.operations.toVector
        .filter(operation => names(operation.name))
      Then("the exact two operations retain their generated requests and responses without entering MCP publication")
      deferred.map(_.name).toSet shouldBe names
      deferred.size shouldBe 2
      deferred.foreach { operation =>
        operation.specification.request shouldBe generated(operation.name).specification.request
        operation.specification.response shouldBe generated(operation.name).specification.response
        ThreeWorkflowLauncherAssembly.publishedMcpOperations should not contain ("RepositorySyncService." + operation.name)
      }
      deferred.find(_.name == RepositorySyncRepairBudgetContinuation.describeOperation).get
        .specification.request.parameters.map(_.name).toVector shouldBe Vector("sessionId")
      deferred.find(_.name == RepositorySyncRepairBudgetContinuation.adoptionOperation).get
        .specification.request.parameters.map(_.name).toVector shouldBe Vector("input", "inputResource")
    }

    "bind generated passive preparation signatures without adding semantic MCP publication" in {
      Given("the actual generated preparation declarations and unchanged workflow publication boundary")
      val declared = SmWorkflowComponent.NativeWorkflowPreparationServiceService
      When("the normal preparation service binds its actual generated metadata")
      val bound = NativeWorkflowPreparationServiceAssembly.bind
      Then("every actual operation retains its concrete input and output contract while publication stays workflow owned")
      bound.name shouldBe declared.name
      bound.operations.operations.map(_.name) shouldBe declared.operations.operations.map(_.name)
      bound.operations.operations.toVector.zip(declared.operations.operations.toVector).foreach { (actual, generated) =>
        actual.specification.request shouldBe generated.specification.request
        actual.specification.response shouldBe generated.specification.response
      }
      ThreeWorkflowLauncherAssembly.publishedMcpOperations.exists(_.startsWith(bound.name + ".")) shouldBe false
    }

    "decode trusted host dependencies once only after canonical parameter resolution and refuse absence" in {
      Given("a real canonical creation capsule and a trusted host decoder with no production verifiers installed")
      val create = creation()
      var observed = Vector.empty[(ComponentCreate, ComponentInitializationParameters, ExecutionContext)]
      val decoder = new ThreeWorkflowLauncherAssembly.RuntimeCompositionDecoder {
        def decodeC(c: ComponentCreate, p: ComponentInitializationParameters, context: ExecutionContext) = {
          observed :+= ((c, p, context))
          Consequence.configurationInvalid("test-only independent host evidence is not installed")
        }
      }
      val factory = ThreeWorkflowLauncherAssembly.factory(Vector(limitKey), Vector.empty, decoder).primaryFactory
      When("the canonical public factory attempts to assemble the native component")
      val result = factory.createPrimaryC(create)
      Then("absence is an error, not a legacy service or fabricated evidence fallback")
      result.isSuccess shouldBe false
      observed.map(_._1) shouldBe Vector(create)
      observed.head._2.resolve(limitKey).toOption.get.value shouldBe Some(31)
    }

    "reject an incomplete native host before attempting to bind public services" in {
      Given("an owning creation capsule without the required independent declarations or verifiers")
      val create = creation()
      given ExecutionContext = ExecutionContext.create()
      val incomplete = ThreeWorkflowLauncherAssembly.RuntimeComposition(null, null, null, null, null)
      When("the native bundle binder receives that incomplete host")
      val result = ThreeWorkflowLauncherAssembly.bindC(create, incomplete)
      Then("it fails without manufacturing storage, Human consent, review evidence or process grants")
      result.isSuccess shouldBe false
    }
  }
}
