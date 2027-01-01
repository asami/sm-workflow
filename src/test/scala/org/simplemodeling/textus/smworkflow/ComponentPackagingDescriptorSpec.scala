package org.simplemodeling.textus.smworkflow

import java.nio.file.{Files, Paths}
import java.util.zip.ZipFile
import io.circe.Json
import io.circe.parser.parse
import org.goldenport.Consequence
import org.goldenport.record.{Record, RecordFormat}
import org.goldenport.record.io.RecordSourceLoader
import org.goldenport.cncf.component.{ComponentDescriptorLoader, ComponentId}
import org.goldenport.cncf.validation.ValidationMetadataV1.Declaration
import org.goldenport.cncf.workflow.WorkflowProtocolV1.CapabilityRequirement
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration
import org.simplemodeling.textus.smworkflow.value as V
import scala.util.Using

/** Declare the prepared CAR required by the generated ABI assertions. */
final class ComponentPackagingTestDeclaration extends LocalTestDeclaration {
  override def declaration: Declaration = {
    val local = super.declaration
    local.copy(executionRequirement = local.executionRequirement.map(requirement =>
      requirement.copy(capabilities = requirement.capabilities :+ CapabilityRequirement("sm-workflow.packaged-car"))))
  }
}

/**
 * @since   Oct.  2, 2026
 *  version Oct. 28, 2026
 *  version Nov. 30, 2026
 * @version Dec. 30, 2026
 * @author  ASAMI, Tomoharu
 */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[ComponentPackagingTestDeclaration])
final class ComponentPackagingDescriptorSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _generated_abi_path = "target/cozy/abi-manifest.json"

  private def _read_generated_abi(): Json = readJson(_generated_abi_path)

  private def readJson(path: String): Json =
    parse(Files.readString(Paths.get(path))).fold(error => fail(error.message), identity)

  private def array(value: Json, field: String): Vector[Json] =
    value.hcursor.downField(field).as[Vector[Json]].fold(error => fail(error.message), identity)

  private def text(value: Json, field: String): String =
    value.hcursor.downField(field).as[String].fold(error => fail(error.message), identity)

  "The authored packaging descriptor" should {
    "accept the emitted retained importer reference directly as the generated detail input" in {
      Given("a compact preparation result carrying the exact participant, Component, source and Evidence revisions")
      val reference = V.WorkflowPreparedImportReference("sm-workflow.prepared-import.v1",
        "spec-component", "spec-participant", "prepareEvidence",
        V.WorkflowArtifactReference("spec-source", "7"), V.EvidenceReference("spec-evidence", "3"))
      val preparation = V.WorkflowPreparationResult(Some("stored"), Some("Prepared importer retained"),
        Some(reference), Vector.empty)
      val emitted = preparation.toRecord().getRecord("retainedImport").getOrElse(fail("Missing retained importer reference"))

      When("the generated public detail input reader consumes that emitted reference without a replacement envelope")
      val decoded = summon[org.goldenport.convert.ValueReader[V.WorkflowPreparedImportReference]].readC(emitted)

      Then("the same required input fields reach the detail Operation without dropping or substituting owner revisions")
      withClue(s"The emitted retained importer must decode as the detail input: $decoded. ") {
        decoded.isSuccess shouldBe true
      }
      val input = decoded.toOption.getOrElse(fail("Missing decoded retained importer"))
      input shouldBe reference
      input.componentInstance shouldBe "spec-component"
      input.participantIdentity shouldBe "spec-participant"
      input.operation shouldBe "prepareEvidence"
      input.sourceReference shouldBe V.WorkflowArtifactReference("spec-source", "7")
      input.evidence shouldBe V.EvidenceReference("spec-evidence", "3")
    }

    "E67 expose the bounded native chain and optional closed Step field in the generated ABI and public values" in {
      Given("the generated ABI and public value constructors for R8 E67 in docs/spec/goal-phase-closure-recovery.md")
      val exports = _read_generated_abi().hcursor.downField("abi").downField("exports")
        .focus.getOrElse(fail("Missing exports"))
      val types = array(exports, "types")
      val chain = types.find(v => text(v, "name") == "GoalPhaseStepCommitChain").getOrElse(fail("Missing Step commit chain"))
      val closed = types.find(v => text(v, "name") == "GoalPhaseClosedStep").getOrElse(fail("Missing closed Step"))
      When("the declared shape and ordinary absent optional constructor are consumed")
      val fields = array(chain, "fields")
      val closedFields = array(closed, "fields")
      val optional = closedFields.find(v => text(v, "name") == "partialCompletion").getOrElse(fail("Missing partial completion"))
      val ordinary = V.GoalPhaseClosedStep("S1", V.GoalPhaseNativeCommit("d", "p", "t"), Some("review"), None, None,
        qualifiedCheckpoint = None)
      val legacy = summon[org.goldenport.convert.ValueReader[V.GoalPhaseClosedStep]].readC(
        org.goldenport.record.Record.data("step" -> "S1", "commit" -> ordinary.commit.toRecord()))
      val publicchain = V.GoalPhaseStepCommitChain(V.GoalPhaseNativeSnapshot("p", "pt"),
        V.GoalPhaseNativeCommit("c", "p", "ct"), V.GoalPhaseNativeCommit("d", "c", "t"))
      Then("the new field is optional while every native chain member is required and ordinary absence remains representable")
      fields.map(v => text(v, "name")) shouldBe Vector("originalParent", "partial", "completion")
      fields.forall(_.hcursor.downField("required").as[Boolean].contains(true)) shouldBe true
      closedFields.map(field => (text(field, "name"), text(field, "type"), text(field, "multiplicity"),
        field.hcursor.downField("required").as[Boolean].fold(error => fail(error.message), identity))) shouldBe Vector(
        ("step", "string", "1", true),
        ("commit", "GoalPhaseNativeCommit", "1", true),
        ("review", "string", "?", false),
        ("admission", "org.goldenport.record.Record", "?", false),
        ("partialCompletion", "GoalPhaseStepCommitChain", "?", false),
        ("qualifiedCheckpoint", "Record", "?", false))
      optional.hcursor.downField("required").as[Boolean] shouldBe Right(false)
      text(optional, "type") shouldBe "GoalPhaseStepCommitChain"
      ordinary.partialCompletion shouldBe None
      ordinary.qualifiedCheckpoint shouldBe None
      ordinary.copy(partialCompletion = Some(publicchain)).partialCompletion shouldBe Some(publicchain)
      withClue(s"Legacy ClosedStep without optional fields must decode: $legacy. ") { legacy.isSuccess shouldBe true }
      val legacystep = legacy.toOption.getOrElse(fail("Missing decoded legacy closed Step"))
      legacystep.review shouldBe None
      legacystep.admission shouldBe None
      legacystep.partialCompletion shouldBe None
      legacystep.qualifiedCheckpoint shouldBe None
      val admission = org.goldenport.record.Record.data("policy" -> "specification-passive-admission")
      val withAdmission = ordinary.copy(admission = Some(admission))
      summon[org.goldenport.convert.ValueReader[V.GoalPhaseClosedStep]].readC(withAdmission.toRecord())
        .toOption.getOrElse(fail("Missing decoded closed Step admission")).admission shouldBe Some(admission)
    }

    "provide the canonical project identity and import only the Claude WorkOrder capabilities" in {
      Given("the style-less CML project and its canonical schema-3 CAR descriptor")
      val source = Paths.get("src/main/car/component-descriptor.json")

      When("the framework loads the actual descriptor through its standard loader")
      val descriptors = ComponentDescriptorLoader.load(source) match {
        case Consequence.Success(value) => value
        case failure => fail(s"Packaging descriptor rejected: $failure")
      }

      Then("exactly the project Component identity and version are retained")
      descriptors.size shouldBe 1
      val descriptor = descriptors.headOption.getOrElse(fail("Missing project descriptor"))
      descriptor.schemaVersion shouldBe Some(3)
      descriptor.componentId shouldBe Some(ComponentId("org.simplemodeling.textus.SmWorkflow"))
      descriptor.version shouldBe Some(PackagingInputs.version)

      And("the sole binding imports Sonnet and Opus in order from the installed AiRuntime Claude WorkOrder group")
      val bindings = descriptor.extensionBindings.toJsonStringC.toOption.getOrElse(fail("Invalid extension bindings"))
      parse(bindings).fold(error => fail(error.message), identity) shouldBe Json.obj(
        "processProgramImports" -> Json.arr(Json.obj(
          "provider" -> Json.fromString("org.simplemodeling.textus.AiRuntime"),
          "group" -> Json.fromString("claude-work-order"),
          "capabilities" -> Json.arr(
            Json.fromString("textus-ai-claude-file-work-order-sonnet-v2"),
            Json.fromString("textus-ai-claude-file-work-order-opus-v2")
          )
        ))
      )

      And("the descriptor leaves settings, other extensions and component style absent")
      descriptor.config shouldBe Map.empty
      descriptor.extensions shouldBe Map.empty
      descriptor.componentStyleSnapshot shouldBe None
    }
  }

  "The generated ABI manifest" must afterWord("in spec:repository-sync-native-merge-repair, example:C1, rules:R5,R6") {
    "match the development evidence, packaged ABI bytes and complete generated service surface" in {
      Given("the development runtime manifest, the packaged CAR and the current generated model metadata")
      val development = readJson("target/cncf.d/car-runtime-manifest.json")
      val car = Paths.get(Files.readString(Paths.get("target/sm-workflow/packaged-test-car.txt")).trim)
      val metadata = readJson("target/cozy/model-metadata.json")
        .hcursor.downField("surface").downField("component").focus.getOrElse(fail("Missing model metadata component"))

      When("the packaged root ABI and both service and Operation projections are read")
      val packaged = Using.resource(new ZipFile(car.toFile)) { archive =>
        val entry = Option(archive.getEntry("abi-manifest.json")).getOrElse(fail("Missing CAR root abi-manifest.json"))
        Using.resource(archive.getInputStream(entry))(_.readAllBytes())
      }
      val exports = _read_generated_abi().hcursor.downField("abi").downField("exports")
        .focus.getOrElse(fail("Missing exports"))
      val expectedservices = array(metadata, "services")
      val actualservices = array(exports, "services").map(service => text(service, "name"))
      val expectedoperations = expectedservices.flatMap { service =>
        val name = text(service, "name")
        array(service, "operations").map { operation =>
          (name, text(operation, "name"), text(operation, "operationType"), text(operation, "inputType"), text(operation, "outputType"))
        }
      }
      val actualoperations = array(exports, "operations").map { operation =>
        (text(operation, "service"), text(operation, "name"), text(operation, "kind"), text(operation, "input"), text(operation, "output"))
      }

      Then("development declares only the generated ABI and the CAR contains exactly its bytes")
      text(development, "schemaVersion") shouldBe "cncf.car-development-runtime-manifest.v2"
      val abipaths = Set("src/main/car/abi-manifest.json", _generated_abi_path)
      array(development, "evidence").map(entry => text(entry, "path")).filter(abipaths) shouldBe Vector(_generated_abi_path)
      packaged.toVector shouldBe Files.readAllBytes(Paths.get(_generated_abi_path)).toVector

      And("the ABI exports every model service and full Operation signature exactly once")
      actualservices should not be empty
      actualoperations should not be empty
      actualservices.distinct shouldBe actualservices
      val operationkeys = actualoperations.map { case (service, name, _, _, _) => (service, name) }
      operationkeys.distinct shouldBe operationkeys
      actualservices should contain theSameElementsAs expectedservices.map(service => text(service, "name"))
      actualoperations should contain theSameElementsAs expectedoperations
    }

    "retain current Task, standalone, preparation and delivery CML signatures in the distributed contract" in {
      Given("the current consumer CML and the generated ABI selected for CAR packaging")
      val cml = Files.readString(Paths.get("src/main/cozy/sm-workflow.cml"))
      val pattern = "(?ms)^## (\\w+)\\n(.*?)(?=^## |\\z)".r
      val sections = Map.from(pattern.findAllMatchIn(cml).map(m => m.group(1) -> m.group(2)))
      val exports = _read_generated_abi().hcursor.downField("abi").downField("exports")
        .focus.getOrElse(fail("Missing exports"))
      val services = Vector("StandaloneFixService", "StandaloneFixRepairService", "StandaloneFixReviewService",
        "StandaloneFixSemanticAdmissionService", "GoalTaskService", "GoalTaskRepairService", "GoalTaskReviewService",
        "GoalTaskSemanticAdmissionService", "GoalTaskImplementationService", "NativeWorkflowPreparationService",
        "DelegateTaskService", "DelegateTaskRepairService", "DelegateTaskReviewService",
        "DelegateTaskSemanticAdmissionService", "DelegateTaskImplementationService", "DelegateTaskDeliveryService", "WorkflowForceClosureService")

      When("the complete selected public Operation signatures are compared with their source declarations")
      services.foreach { service =>
        array(exports, "services").count(value => text(value, "name") == service) shouldBe 1
        val expected = "(?ms)^#### (\\w+)\\n(.*?)(?=^#### |\\z)".r.findAllMatchIn(sections(service)).map { m =>
          val body = m.group(2)
          def _declaration_(label: String): String = {
            val nested = if (label == "TYPE") "" else "###### TYPE\\n\\s*"
            ("(?m)^##### " + label + "\\n\\s*" + nested + "(\\w+)").r.findFirstMatchIn(body)
              .map(_.group(1)).getOrElse(fail(s"Missing CML $label for $service.${m.group(1)}"))
          }
          Json.obj("service" -> Json.fromString(service), "name" -> Json.fromString(m.group(1)),
            "kind" -> Json.fromString(_declaration_("TYPE")), "input" -> Json.fromString(_declaration_("INPUT")),
            "output" -> Json.fromString(_declaration_("OUTPUT")))
        }.toVector
        expected should not be empty
        array(exports, "operations").filter(op => text(op, "service") == service) should contain theSameElementsAs expected
      }

      Then("every related value retains field order, types, multiplicity and requiredness without an extra envelope")
      val values = Vector("StandaloneFix", "GoalTask", "DelegateTask").flatMap(prefix =>
        Vector("Input", "AdvanceInput", "WorkRequest", "Condition", "WorkResult", "View").map(prefix + _)) ++
        Vector("StandaloneReviewFixInput", "StandaloneReviewFixFinding", "StandaloneReviewFixDisposition",
          "WorkflowStandaloneFixStartPreparationInput", "WorkflowStandaloneReviewFixStartPreparationInput",
          "WorkflowRequirementSource", "WorkflowAdoptedRequirement", "WorkflowProposalApproval", "WorkflowRequirementAdoption",
          "GoalTaskWorkUnit", "GoalTaskRelatedRepository", "GoalTaskComposition", "GoalTaskRelatedDeliverySession",
          "GoalTaskRelatedDeliveryInput", "GoalTaskRepositoryOutcome", "GoalTaskRelatedDeliveryReport",
          "CommitExistingInput", "WorkflowCommitExistingStartPreparationInput",
          "StartReviewedCommitInput", "StartDirectCommitInput",
          "PrepareReviewedCommitStartInput", "PrepareDirectCommitStartInput",
          "WorkflowGoalTaskStartPreparationInput", "WorkflowCallerExecutionPrepareInput", "WorkflowCallerExecutionRecordInput",
          "WorkflowCallerExecutionState", "WorkflowTaskFixDeliveryPreparationInput", "WorkflowTaskFixDelivery",
          "WorkflowTaskFixAdoptionPreparationInput", "WorkflowTaskFixAdoption", "DelegateTaskContract",
          "DelegateTaskObservationInput", "DelegateTaskAdoptionContext", "WorkflowDelegateTaskStartPreparationInput",
          "WorkflowForceClosureDescriptionInput", "WorkflowForceClosureAnswer", "DescribeWorkflowForceClosureInput",
          "ForceCloseWorkflowInput", "WorkflowForceClosureView",
          "GoalPhaseDevelopmentReconstructionInput", "DelegateTaskScopeCorrectionDescriptionInput",
          "DelegateTaskScopeCorrectionInput", "DelegateTaskScopeCorrectionView",
          "WorkflowDelegateTaskScopeCorrectionPreparationInput",
          "DelegateTaskCandidateContinuationDescriptionInput", "DelegateTaskCandidateContinuationInput",
          "DelegateTaskCandidateContinuationView", "WorkflowDelegateTaskCandidateContinuationPreparationInput",
          "DelegateTaskValidationRecoveryDescriptionInput", "DelegateTaskValidationRecoveryInput", "DelegateTaskValidationRecoveryView",
          "GoalTaskValidationContinuationInput", "GoalTaskValidationContinuationDescriptionResult",
          "BoundedValidationContinuationDescriptionInput", "BoundedValidationContinuationInput", "BoundedValidationContinuationView",
          "DelegateTaskSemanticContinuationInput", "DelegateTaskDeliveryQualification", "DelegateTaskManagementCompletion",
          "StandaloneFixCompatibilityReviewBinding", "StandaloneFixCompatibilityCheckBinding")
      values.foreach { name =>
        val fields = "(?m)^\\| (\\w+) \\| ([\\w.]+) \\| ([1?*+]) \\|".r.findAllMatchIn(sections(name)).map { m =>
          Json.obj("name" -> Json.fromString(m.group(1)), "type" -> Json.fromString(m.group(2)),
            "multiplicity" -> Json.fromString(m.group(3)), "required" -> Json.fromBoolean(Set("1", "+").contains(m.group(3))))
        }.toVector
        fields should not be empty
        array(exports, "types").filter(value => text(value, "name") == name) shouldBe Vector(
          Json.obj("name" -> Json.fromString(name), "kind" -> Json.fromString("value"), "fields" -> Json.fromValues(fields)))
      }
    }

    "describe the minimal participant Operations and genuine capability contracts" in {
      Given("the generated schema-v2 ABI used for CAR distribution")
      val abi = _read_generated_abi()

      When("a consumer reads the exported Operations and value fields")
      val exports = abi.hcursor.downField("abi").downField("exports").focus.getOrElse(fail("Missing exports"))
      val operations = array(exports, "operations")
      val types = array(exports, "types")
      def names(service: String): Vector[String] =
        operations.filter(op => text(op, "service") == service).map(op => text(op, "name"))
      def valueFields(name: String): Vector[String] =
        array(types.find(value => text(value, "name") == name && text(value, "kind") == "value")
          .getOrElse(fail(s"Missing value $name")), "fields").map(field => text(field, "name"))
      def operation(service: String, name: String): Json =
        operations.find(op => text(op, "service") == service && text(op, "name") == name)
          .getOrElse(fail(s"Missing Operation $service.$name"))

      Then("the distribution identifies this component and retains the specified Phase, Split and Repository participant Operations")
      text(abi, "format") shouldBe "cozy.car.abi-manifest.v2"
      abi.hcursor.downField("component").downField("namespace").as[String] shouldBe Right("org.simplemodeling.textus")
      abi.hcursor.downField("component").downField("id").as[String] shouldBe Right("SmWorkflow")
      abi.hcursor.downField("component").downField("version").as[String] shouldBe Right(PackagingInputs.version)
      abi.hcursor.downField("abi").downField("version").as[Int] shouldBe Right(1)
      names("GoalPhaseService") should contain allElementsOf Vector(
        "startGoalPhase", "advanceGoalPhase", "submitGoalPhaseWorkResult", "submitGoalPhaseOrderedDecision", "submitGoalPhaseFindingRecording",
        "describeGoalPhaseStepReview", "requestGoalPhaseStepReview",
        "recordGoalPhaseWeeklyUsage", "claimGoalPhaseStrategicAttempt", "reportGoalPhaseStrategicObservation",
        "describeGoalPhaseReleaseRepairContinuation", "recoverGoalPhaseReleaseRepairContinuation",
        "describeGoalPhaseFailedPhaseRepair", "adoptGoalPhaseFailedPhaseRepair",
        "describeGoalPhaseValidationRepair", "adoptGoalPhaseValidationRepair", "reconstructGoalPhaseDevelopment")
      names("SplitPhaseService") should contain theSameElementsAs Vector(
        "startSplitPhase", "advanceSplitPhase", "submitPartitionSemanticResult",
        "submitHandoffScopeResult", "submitReasoningResult", "submitSplitHumanDirection")
      names("RepositorySyncService") should contain allElementsOf Vector(
        "startRepositorySync", "advanceRepositorySync", "submitRepositorySyncWorkResult",
        "submitNativeMergeReview", "submitNativeMergeRepair", "submitRepositoryConflictDecision", "submitRepositoryPurposeResult",
        "describeRepositorySyncPushContinuation", "adoptRepositorySyncPushContinuation",
        "syncRepositoryDirectories", "readRepositoryDirectoryResult", "refreshRepositoryDirectoryConfiguration")

      names("StandaloneFixService") should contain theSameElementsAs Vector(
        "startStandaloneFix", "startStandaloneReviewFix", "startReviewedCommit", "startDirectCommit",
        "advanceStandaloneFix", "submitStandaloneFixWorkResult", "resolveStandaloneFixDiagnosticInformation",
        "describeStandaloneFixRepairContinuation", "resumeStandaloneFixRepair",
        "describeStandaloneFixValidationRecovery", "recoverStandaloneFixValidation")

      And("passive import, execution, delivery and caller-information Operations expose distinct concrete inputs and outputs")
      val preparation = Map("prepareStandaloneFixStart" -> "WorkflowStandaloneFixStartPreparationInput", "prepareGoalStart" -> "WorkflowGoalStartPreparationInput",
        "prepareStandaloneReviewFixStart" -> "WorkflowStandaloneReviewFixStartPreparationInput",
        "prepareReviewedCommitStart" -> "PrepareReviewedCommitStartInput",
        "prepareDirectCommitStart" -> "PrepareDirectCommitStartInput", "prepareGoalTaskStart" -> "WorkflowGoalTaskStartPreparationInput",
        "prepareDelegateTaskStart" -> "WorkflowDelegateTaskStartPreparationInput",
        "prepareGoalTaskScopeCorrection" -> "WorkflowGoalTaskScopeCorrectionPreparationInput",
        "prepareDelegateTaskScopeCorrection" -> "WorkflowDelegateTaskScopeCorrectionPreparationInput",
        "prepareDelegateTaskCandidateContinuation" -> "WorkflowDelegateTaskCandidateContinuationPreparationInput",
        "prepareRepositoryStart" -> "WorkflowRepositoryStartPreparationInput", "prepareSplitStart" -> "WorkflowSplitStartPreparationInput",
        "prepareRepositoryEffect" -> "WorkflowRepositoryEffectPreparationInput", "prepareAuthority" -> "WorkflowAuthorityPreparationInput",
        "prepareEvidence" -> "WorkflowEvidencePreparationInput")
      val callerinformation = Map(
        "prepareExecution" -> ("WorkflowCallerExecutionPrepareInput", "WorkflowCallerExecutionState"),
        "recordExecution" -> ("WorkflowCallerExecutionRecordInput", "WorkflowCallerExecutionState"),
        "prepareTaskFixDelivery" -> ("WorkflowTaskFixDeliveryPreparationInput", "WorkflowTaskFixDelivery"),
        "prepareTaskFixAdoption" -> ("WorkflowTaskFixAdoptionPreparationInput", "WorkflowTaskFixAdoption"),
        "prepareCallerInformation" -> ("WorkflowCallerInformationPrepareInput", "WorkflowCallerInformationRequest"),
        "recordCallerInformation" -> ("WorkflowCallerInformationRecordInput", "WorkflowCallerInformationResult"),
        "readPreparedImport" -> ("WorkflowPreparedImportReference", "WorkflowPreparedImport"),
        "projectSemanticWorkResult" -> ("WorkflowSemanticResultProjectionInput", "WorkflowSemanticResultProjection"))
      names("NativeWorkflowPreparationService") should contain theSameElementsAs (preparation.keys ++ callerinformation.keys).toVector
      preparation.foreach { (name, input) =>
        text(operation("NativeWorkflowPreparationService", name), "kind") shouldBe "COMMAND"
        text(operation("NativeWorkflowPreparationService", name), "input") shouldBe input
        text(operation("NativeWorkflowPreparationService", name), "output") shouldBe "WorkflowPreparationResult"
      }
      callerinformation.foreach { entry =>
        val (name, (input, output)) = entry
        text(operation("NativeWorkflowPreparationService", name), "kind") shouldBe "COMMAND"
        text(operation("NativeWorkflowPreparationService", name), "input") shouldBe input
        text(operation("NativeWorkflowPreparationService", name), "output") shouldBe output
      }
      valueFields("WorkflowPreparationResult") shouldBe Vector("status", "message", "retainedImport", "datastore")
      valueFields("WorkflowPreparedImportReference") shouldBe Vector("schemaVersion", "componentInstance", "participantIdentity", "operation", "sourceReference", "evidence")
      valueFields("WorkflowPreparedImport") shouldBe Vector("datastore")
      valueFields("WorkflowPreparedImportCollection") shouldBe Vector("collection", "records")
      valueFields("WorkflowPreparedImportRow") shouldBe Vector("id", "selectionPayload", "selectedPlanPayload", "nativeExternalEvidencePayload")
      valueFields("WorkflowGoalStartPreparationInput") shouldBe Vector("input", "plan", "selectionId", "participant", "origin",
        "idempotencyKey", "selectionCollection", "planCollection")
      valueFields("WorkflowEvidencePreparationInput") shouldBe Vector("family", "kind", "request", "result", "reference",
        "executionEvidence", "issuer", "occurredAt", "collection", "participant")

      And("nominal input types describe the consumed business values, not additional control envelopes")
      val participantServices = Vector("GoalPhaseService", "SplitPhaseService", "RepositorySyncService")
      val participants = operations.iterator.filter(op => participantServices.exists(_.equals(text(op, "service"))))
      val participantInputs = Map.from(participants.map(op => text(op, "name") -> op.hcursor.downField("input").as[Option[String]]
        .fold(error => fail(error.message), identity)))
      val expectedinputs = Map(
        "advanceGoalPhase" -> "GoalPhaseAdvanceInput",
        "reconstructGoalPhaseDevelopment" -> "GoalPhaseDevelopmentReconstructionInput",
        "describeGoalPhaseStepReview" -> "GoalPhaseStepReviewDescriptionInput",
        "requestGoalPhaseStepReview" -> "GoalPhaseStepReviewRequestInput",
        "recordGoalPhaseWeeklyUsage" -> "GoalPhaseWeeklyUsageInput",
        "claimGoalPhaseStrategicAttempt" -> "GoalPhaseStrategicClaimInput",
        "reportGoalPhaseStrategicObservation" -> "GoalPhaseStrategicObservationInput",
        "describeGoalPhaseFailedPhaseRepair" -> "GoalPhaseFailedPhaseRepairDescriptionInput",
        "adoptGoalPhaseFailedPhaseRepair" -> "GoalPhaseFailedPhaseRepairAdoptionInput",
        "describeGoalPhaseValidationRepair" -> "GoalPhaseValidationRepairDescriptionInput",
        "adoptGoalPhaseValidationRepair" -> "GoalPhaseValidationRepairAdoptionInput",
        "advanceSplitPhase" -> "SplitPhaseAdvanceInput",
        "advanceRepositorySync" -> "RepositorySyncAdvanceInput",
        "describeRepositorySyncPushContinuation" -> "RepositorySyncPushContinuationDescriptionInput",
        "adoptRepositorySyncPushContinuation" -> "RepositorySyncPushContinuationAdoptionInput",
        "syncRepositoryDirectories" -> "RepositoryDirectorySyncInput",
        "readRepositoryDirectoryResult" -> "RepositoryDirectoryResultReadInput",
        "refreshRepositoryDirectoryConfiguration" -> "RepositoryDirectoryConfigurationRefreshInput",
        "startGoalPhase" -> "GoalPhaseStartInput",
        "describeGoalPhaseReleaseRepairContinuation" -> "GoalPhaseReleaseRepairContinuationDescriptionInput",
        "recoverGoalPhaseReleaseRepairContinuation" -> "GoalPhaseReleaseRepairContinuationRecoveryInput",
        "submitGoalPhaseWorkResult" -> "GoalPhaseWorkResult",
        "submitGoalPhaseFindingRecording" -> "GoalPhaseFindingRecordingResult",
        "submitGoalPhaseOrderedDecision" -> "GoalPhaseOrderedDecisionAnswer",
        "startSplitPhase" -> "SplitPhaseStartInput",
        "submitPartitionSemanticResult" -> "SplitPhasePartitionSemanticResult",
        "submitHandoffScopeResult" -> "SplitPhaseScopeSemanticResult",
        "submitReasoningResult" -> "SplitPhaseReasoningSemanticResult",
        "submitSplitHumanDirection" -> "SplitPhaseHumanDirectionAnswer",
        "startRepositorySync" -> "RepositorySyncStartInput",
        "submitRepositorySyncWorkResult" -> "RepositorySyncConflictResult",
        "submitNativeMergeReview" -> "RepositorySyncNativeMergeReviewResult",
        "submitNativeMergeRepair" -> "RepositorySyncNativeMergeRepairResult",
        "submitRepositoryPurposeResult" -> "RepositorySyncPurposeResult",
        "submitRepositoryConflictDecision" -> "RepositorySyncHumanConflictAnswer")
        .view.mapValues(value => Some(value)).toMap
      participantInputs.filter { case (name, _) => expectedinputs.contains(name) } shouldBe expectedinputs
      And("precommit review, purpose completion and push continuation retain their concrete participant output and value contracts")
      Vector(
        ("GoalPhaseService", "describeGoalPhaseStepReview", "GoalPhaseStepReviewDescriptionResult"),
        ("GoalPhaseService", "requestGoalPhaseStepReview", "GoalPhaseStepReviewRequestResult"),
        ("RepositorySyncService", "submitRepositoryPurposeResult", "RepositorySyncConflictSubmissionResult"),
        ("RepositorySyncService", "describeRepositorySyncPushContinuation", "RepositorySyncPushContinuationDescriptionResult"),
        ("RepositorySyncService", "adoptRepositorySyncPushContinuation", "RepositorySyncPushContinuationAdoptionResult")
      ).foreach { signature =>
        val (service, name, output) = signature
        text(operation(service, name), "kind") shouldBe "COMMAND"
        text(operation(service, name), "output") shouldBe output
      }
      valueFields("RepositorySyncPushContinuationDescriptionInput") shouldBe Vector("sessionId")
      valueFields("RepositorySyncPushContinuationDescriptionResult") shouldBe
        Vector("sessionId", "outcome", "message", "componentInstance", "target", "availableChoices", "adoptionOperation")
      valueFields("RepositorySyncPushContinuationAnswer") shouldBe
        Vector("choice", "rationale", "priorExecutionEnded", "acceptOriginalUncertainty")
      valueFields("RepositorySyncPushContinuationAdoptionInput") shouldBe
        Vector("sessionId", "target", "choice", "rationale", "directionReference", "priorExecutionEnded", "acceptOriginalUncertainty", "executionEvidence")
      valueFields("RepositorySyncPushContinuationAdoptionResult") shouldBe Vector("sessionId", "accepted", "outcome", "message")
      valueFields("GoalPhaseStepReviewDescriptionInput") shouldBe Vector("sessionId")
      valueFields("GoalPhaseStepReviewDescriptionResult") shouldBe Vector("sessionId", "outcome", "message", "target", "requestOperation")
      valueFields("GoalPhaseStepReviewRequestInput") shouldBe Vector("sessionId", "target", "reason")
      valueFields("GoalPhaseStepReviewRequestResult") shouldBe Vector("sessionId", "accepted", "outcome", "message")
      valueFields("GoalPhaseAdvanceInput") should contain theSameElementsAs
        Vector("sessionId", "sourceHistoryObservationResource", "reviewEvidenceRecovery")
      valueFields("GoalPhaseReleaseRepairContinuationDescriptionInput") shouldBe Vector("sessionId")
      valueFields("GoalPhaseReleaseRepairContinuationDescriptionResult") shouldBe
        Vector("sessionId", "outcome", "message", "target", "choices", "recoveryOperation", "componentInstance")
      valueFields("GoalPhaseReleaseRepairContinuationRecoveryInput") shouldBe Vector("sessionId", "target", "choice", "rationale", "reference")
      valueFields("GoalPhaseReleaseRepairContinuationRecoveryResult") shouldBe Vector("sessionId", "accepted", "outcome", "message")
      Vector("GoalPhaseWorkRequest", "GoalPhaseWorkView").foreach { name =>
        val value = types.find(value => text(value, "name") == name).getOrElse(fail(s"Missing $name"))
        val field = array(value, "fields").find(value => text(value, "name") == "releaseRepairContract")
          .getOrElse(fail(s"Missing $name.releaseRepairContract"))
        text(field, "type") shouldBe "string"
        text(field, "multiplicity") shouldBe "?"
      }
      valueFields("GoalPhaseValidationRepairDescriptionInput") shouldBe Vector("sessionId", "proposal", "priorInvocation")
      valueFields("GoalPhaseValidationRepairDescriptionResult") shouldBe Vector("sessionId", "outcome", "message", "componentInstance", "target", "choices", "adoptionOperation")
      valueFields("GoalPhaseValidationRepairAdoptionInput") shouldBe Vector("sessionId", "target", "proposal", "choice", "rationale", "reference")
      valueFields("GoalPhaseValidationRepairAdoptionResult") shouldBe Vector("sessionId", "accepted", "outcome", "message")
      valueFields("GoalPhaseNativeCheckReceipt") should contain ("processObservation")
      valueFields("RepositorySyncNativeValidationReceipt") should contain ("processObservation")
      valueFields("GoalPhaseStartInput") should contain theSameElementsAs Vector("phaseIdentity", "repositoryIdentity")
      valueFields("SplitPhaseStartInput") should contain theSameElementsAs Vector(
        "sourcePhaseIdentity", "invocationMode", "proposalReference")
      valueFields("RepositorySyncStartInput") should contain theSameElementsAs Vector(
        "repositoryIdentity", "localBranch", "trackingRemote", "trackingBranch", "remoteEndpointIdentity", "syncMode",
        "mainIntegration", "uncommittedPolicy")
      val syncstartfields = array(types.find(value => text(value, "name") == "RepositorySyncStartInput")
        .getOrElse(fail("Missing RepositorySyncStartInput")), "fields")
      Vector("mainIntegration", "uncommittedPolicy").foreach { name =>
        val field = syncstartfields.find(value => text(value, "name") == name).getOrElse(fail(s"Missing $name"))
        text(field, "type") shouldBe "string"
        text(field, "multiplicity") shouldBe "?"
        field.hcursor.downField("required").as[Boolean] shouldBe Right(false)
      }
      types.map(value => text(value, "name")) should not contain "GoalPhaseStartCommand"
      types.map(value => text(value, "name")) should not contain "SplitPhaseStartCommand"
      types.map(value => text(value, "name")) should not contain "RepositorySyncStartCommand"

      And("semantic, Human and deterministic admission contracts retain their actual request and result types")
      val semantic = operation("SplitSemanticService", "assessPartitionSemanticInputs")
      text(semantic, "input") shouldBe "SplitPhasePartitionSemanticRequest"
      text(semantic, "output") shouldBe "SplitPhasePartitionSemanticResult"
      text(operation("SplitHumanService", "presentReasoningHumanDirection"), "input") shouldBe "SplitPhaseReasoningHumanDirectionRequest"
      text(operation("RepositoryConflictService", "resolveRepositoryMergeConflicts"), "output") shouldBe "RepositorySyncConflictResult"
      text(operation("RepositoryConflictService", "groupRepositoryPurposes"), "input") shouldBe "RepositorySyncPurposeRequest"
      text(operation("RepositoryConflictService", "groupRepositoryPurposes"), "output") shouldBe "RepositorySyncPurposeResult"
      text(operation("RepositorySyncSemanticAdmissionService", "admitRepositoryPurposes"), "input") shouldBe "RepositorySyncPurposeRequest"
      text(operation("RepositorySyncSemanticAdmissionService", "admitRepositoryPurposes"), "output") shouldBe "RepositorySyncConflictSubmissionResult"
      text(operation("RepositorySyncSemanticAdmissionService", "admitNativeMergeReview"), "input") shouldBe "RepositorySyncNativeMergeReviewRequest"
      text(operation("RepositorySyncSemanticAdmissionService", "admitNativeMergeRepair"), "input") shouldBe "RepositorySyncNativeMergeRepairRequest"
      text(operation("MergeRepairService", "repairNativePendingMerge"), "output") shouldBe "RepositorySyncNativeMergeRepairResult"
      text(operation("RepositorySyncService", "submitNativeMergeRepair"), "output") shouldBe "RepositorySyncNativeMergeRepairSubmissionResult"
      valueFields("RepositorySyncNativeMergeRepairRequest") shouldBe Vector("review", "findings", "files", "validationFailure")
      valueFields("RepositorySyncNativeMergeRepairResult") shouldBe Vector("decision", "rationale", "replacements", "purposeContinuation")
      valueFields("RepositorySyncNativeMergeRepairFile") shouldBe Vector("path", "text")
      text(operation("GoalPhaseSemanticAdmissionService", "admitOrderedStepReview"), "output") shouldBe "GoalPhaseWorkSubmissionResult"
      And("the recording Required/Provided contracts and current Goal fields remain concrete distribution exports")
      text(operation("GoalPhaseFindingRecordingService", "recordGoalFindings"), "input") shouldBe "GoalPhaseFindingRecordingRequest"
      text(operation("GoalPhaseFindingRecordingService", "recordGoalFindings"), "output") shouldBe "GoalPhaseFindingRecordingResult"
      text(operation("GoalPhaseService", "submitGoalPhaseFindingRecording"), "output") shouldBe "GoalPhaseFindingRecordingSubmissionResult"
      valueFields("GoalPhaseFindingRecordingRequest") shouldBe Vector("instanceIdentity", "sourceRevision", "batchIdentity",
        "selectedPlan", "originalBase", "completed", "stepIdentity", "items", "requiredIssues", "repairProgress")
      valueFields("GoalPhaseFindingRecordingItem") shouldBe Vector("sourceReference", "sourceKind", "stepIdentity", "observation", "destination")
      valueFields("GoalPhaseFindingRecordingItemResult") shouldBe Vector("sourceReference", "identity", "outcome", "records", "rationale")
      valueFields("GoalPhaseFindingRecordingResult") shouldBe Vector("outcome", "summary", "items")
      valueFields("GoalPhaseFindingRecordingState") shouldBe Vector("pending", "request", "completed", "journaled")
      valueFields("GoalPhaseFindingRecordingCompleted") shouldBe Vector("request", "resultReference", "result")
      valueFields("GoalPhaseFindingRecordingSubmissionResult") shouldBe Vector("sessionId", "accepted", "outcome", "message", "journalRecording")
      valueFields("GoalPhaseWorkResult") shouldBe Vector("outcome", "summary", "findings", "acceptance", "fixAssessment",
        "issueReport", "planRevision", "reviewObservations", "dependencyProposal", "completionConditions", "repairFindingSources",
        "dependencyValidation", "diagnosticRepair", "contextAssessment")
      valueFields("GoalPhaseAdvanceResult").takeRight(5) shouldBe
        Vector("localPublication", "retainedWork", "controlSummary", "retainedMaterials", "invocationMetrics")
      names("LocalPublicationService") should contain theSameElementsAs Vector("ensureLocalPublication", "collectLocalPublication",
        "collectLatestLocalPublication", "describeLocalPublicationRecovery", "admitLocalPublicationRecovery", "advanceLocalPublicationRecovery")
      text(operation("LocalPublicationService", "ensureLocalPublication"), "input") shouldBe "LocalPublicationInput"
      text(operation("LocalPublicationService", "collectLocalPublication"), "input") shouldBe "LocalPublicationCollectionInput"
      Vector("ensureLocalPublication", "collectLocalPublication").foreach { name =>
        text(operation("LocalPublicationService", name), "output") shouldBe "LocalPublicationResult"
      }
      Vector(
        "describeLocalPublicationRecovery" -> "DescribeLocalPublicationRecoveryInput",
        "admitLocalPublicationRecovery" -> "AdmitLocalPublicationRecoveryInput",
        "advanceLocalPublicationRecovery" -> "AdvanceLocalPublicationRecoveryInput"
      ).foreach { (name, input) =>
        text(operation("LocalPublicationService", name), "input") shouldBe input
      }

      And("Advance, merge repair, protected history, delivery conditions and Human decisions retain their typed field shapes")
      def _field_shape_(field: Json): (String, String, String, Boolean) =
        (text(field, "name"), text(field, "type"), text(field, "multiplicity"),
          field.hcursor.downField("required").as[Boolean].fold(error => fail(error.message), identity))
      def _value_shapes_(name: String): Vector[(String, String, String, Boolean)] = {
        val entries = types.filter(value => text(value, "name") == name)
        entries.size shouldBe 1
        val entry = entries.headOption.getOrElse(fail(s"Missing value $name"))
        text(entry, "kind") shouldBe "value"
        array(entry, "fields").map(_field_shape_)
      }
      Vector("SplitPhaseAdvanceInput", "RepositorySyncAdvanceInput").foreach { name =>
        _value_shapes_(name) shouldBe Vector(("sessionId", "string", "1", true))
      }
      _value_shapes_("RepositorySyncNativeMergeRepairRequest").filter(_._1 == "validationFailure") shouldBe
        Vector(("validationFailure", "string", "?", false))
      _value_shapes_("RepositorySyncNativeMergeRepairResult").filter(_._1 == "purposeContinuation") shouldBe
        Vector(("purposeContinuation", "record", "?", false))
      _value_shapes_("StandaloneFixInput").filter(_._1 == "compatibilityReview") shouldBe
        Vector(("compatibilityReview", "StandaloneFixCompatibilityReviewBinding", "?", false))
      _value_shapes_("DelegateTaskSemanticContinuationInput").filter { field =>
        Set("deliveryQualification", "revisedConditions").contains(field._1)
      } shouldBe Vector(("deliveryQualification", "DelegateTaskDeliveryQualification", "?", false),
        ("revisedConditions", "string", "*", false))
      _value_shapes_("GoalPhaseOrderedDecisionContext") shouldBe Vector(
        ("requestingResult", "GoalPhaseWorkResult", "1", true), ("choice", "string", "1", true),
        ("rationale", "string", "1", true), ("decisionReference", "WorkflowArtifactReference", "?", false),
        ("inventoryContinuation", "Record", "?", false), ("deliveryRoute", "Record", "?", false),
        ("advisorySelection", "GoalPhaseReviewAdvisorySelection", "?", false))
      _value_shapes_("SplitPhaseHumanDirectionRequest").filter(_._1 == "frontier") shouldBe
        Vector(("frontier", "org.goldenport.record.Record", "1", true))
      text(operation("SplitPhaseService", "submitSplitHumanDirection"), "input") shouldBe "SplitPhaseHumanDirectionAnswer"

      And("the ordinary development observation ABI exports two bounded typed inputs without storage selectors")
      names("DevelopmentObservationService") should contain theSameElementsAs Vector("readDevelopmentState", "readDevelopmentHistory")
      Vector("readDevelopmentState" -> "DevelopmentStateReadInput", "readDevelopmentHistory" -> "DevelopmentHistoryReadInput").foreach {
        (name, input) =>
          text(operation("DevelopmentObservationService", name), "input") shouldBe input
          text(operation("DevelopmentObservationService", name), "output") shouldBe "DevelopmentObservationResult"
          text(operation("DevelopmentObservationService", name), "kind") shouldBe "COMMAND"
      }
      valueFields("DevelopmentCar") shouldBe Vector("group", "artifact", "version")
      valueFields("DevelopmentSubject") shouldBe Vector("car", "producerComponentId", "producerInstanceId", "workflow",
        "sessionId", "repositoryIdentity", "phaseIdentity")
      valueFields("DevelopmentStateReadInput") shouldBe Vector("schemaVersion", "subject")
      valueFields("DevelopmentHistoryReadInput") shouldBe Vector("schemaVersion", "subject", "limit")
      valueFields("DevelopmentObservationResult") shouldBe Vector("schemaVersion", "status", "observedAt", "subject", "state",
        "events", "coverage", "returned", "truncated", "ownerDetailsUrl")
    }
  }
}

/** Derive expected artifact names independently of the CAR descriptors under test.
  */
private[smworkflow] object PackagingInputs {
  private lazy val project = RecordSourceLoader.load(
    Files.readString(Paths.get("project.yaml")), RecordFormat.Yaml
  ).toOption.getOrElse(sys.error("Invalid project.yaml"))

  private def required(path: String*): String =
    path.foldLeft(Option(project): Option[Any]) {
      case (Some(record: Record), key) => record.getAny(key)
      case _ => None
    }.collect { case value: String if value.trim.nonEmpty => value }
      .getOrElse(sys.error("Missing project.yaml value: " + path.mkString(".")))

  lazy val version = required("project", "component", "version")
  private lazy val scalaVersion = required("build", "scalaVersion")
  lazy val jar = Paths.get(s"target/scala-$scalaVersion/textus-sm-workflow_3-$version.jar")
  lazy val skills = Paths.get(s"target/sm-workflow-skills-$version.zip")
}
