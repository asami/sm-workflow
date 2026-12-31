package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId, ComponentInstanceId, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse, AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import org.simplemodeling.textus.smworkflow.caller.NativeWorkflowCallerExecution
import org.goldenport.cncf.workflow.{ContinuationIdentity as WorkIdentity}
import SplitPhaseExplicitPartitionFixture.take
import RepositorySyncNativeMergeRepair as M
import RepositorySyncNativeMergeReview as R
import RepositorySyncNativeProgressStore as N

/** Normal production Operations, SQLite and real owned Git. Setup creates
  * specification-owned inputs/evidence and reads actual native records. This
  * is no genuine AI review, live task repair or Phase acceptance evidence.
  * @since   Oct. 15, 2026
  *  version Oct. 24, 2026
  *  version Nov. 29, 2026
  * @version Dec. 31, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class RepositorySyncNativeMergeRepairContinuationSpec extends AnyWordSpec with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  // Fixture-only explicit selection retains successful cases in qualification.
  override def run(testName: Option[String], args: org.scalatest.Args): org.scalatest.Status =
    sys.props.get("smworkflow.spec.mergeRepairOnly").filter(_.nonEmpty) match {
      case None => super.run(testName, args)
      case Some("intent-only") =>
        val selected = testNames.filter(_.endsWith("accept a passing check whose output contains NUL and issue the new review once"))
        require(selected.size == 1, "intent-only selection requires exactly one registered test")
        require(testName.forall(selected.contains), "supplied test name must match the intent-only selection")
        super.run(selected.headOption, args)
      case Some(value @ ("api-route" | "api-route-uncertain")) =>
        val suffix = if (value == "api-route") _api_route_case else _api_uncertain_case
        val selected = testNames.filter(_.endsWith(suffix))
        require(selected.size == 1, s"$value selection requires exactly one registered test")
        require(testName.forall(selected.contains), s"supplied test name must match the $value selection")
        super.run(selected.headOption, args)
      case Some(value) =>
        throw new IllegalArgumentException("unsupported smworkflow.spec.mergeRepairOnly value: " + value)
    }

  private val _replacement = "repaired shared line\n"
  private val _intermediate = "partially repaired shared line\n"
  private val _api_route_case = "resume a declined API review then admit the included repair and fresh review through the ordinary workflow"
  private val _api_uncertain_case = "keep an unbound API review pending across repeated ordinary Advance calls"
  private val _generic_contract = "textus-ai.generic-dispatch.v1"

  private final case class ProviderCall(request: AiRecordRequest, materialized: String) {
    val prompt: String = {
      val envelope = io.circe.parser.parse(materialized).fold(error => fail(error.message), identity)
      val content = envelope.hcursor.get[Vector[String]]("content").fold(error => fail(error.message), identity)
      content.size shouldBe 1
      content.head
    }
    val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor
    val kind: String = wire.get[String]("resultIdentity").fold(error => fail(error.message), identity) match {
      case "RepositorySyncReviewResult" => "independent-review"
      case "RepositorySyncRepairResult" => "program-repair"
      case other => fail(s"Unexpected fixture result identity: $other")
    }
    def id: String = wire.get[String]("id").fold(error => fail(error.message), identity)
    def continuation: String = wire.get[String]("workIdentity").fold(error => fail(error.message), identity)
  }

  private final class OfflineProvider(uncertain: Boolean = false) extends AiRunner {
    private var _calls = Vector.empty[ProviderCall]
    def calls: Vector[ProviderCall] = _calls
    def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
      Consequence.operationInvalid("Unexpected unstructured fixture generate")
    def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
      Consequence.operationInvalid("Unexpected unstructured fixture chat")
    def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
      val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
        .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
      val prompt = supplier.get().toOption.getOrElse(fail("Typed content could not be materialized"))
      val call = ProviderCall(request, prompt)
      _calls :+= call
      val base = Map("ai.task.contract" -> _generic_contract, "ai.task.id" -> call.id) ++
        call.wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
      if (!uncertain && _calls.size == 1)
        Consequence.success(AiRecordResponse(Record.empty, None, base ++ Map(
          "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted")))
      else {
        val record = if (call.kind == "program-repair")
          Record.dataAuto("decision" -> "repaired", "rationale" -> "Correct the reported shared text",
            "replacements" -> Vector(Record.dataAuto("path" -> "shared.txt", "text" -> _replacement)))
        else if (!uncertain && _calls.size == 2)
          Record.dataAuto("decision" -> "repair", "rationale" -> "The first repair leaves a shared text defect",
            "findings" -> Vector(Record.dataAuto("identity" -> "fixture-followup",
              "affectedPaths" -> Vector("shared.txt"), "rationale" -> "Complete the shared explanation")))
        else Record.dataAuto("decision" -> "accept", "rationale" -> "The repaired text and selected checks support acceptance",
          "findings" -> Vector.empty[Record])
        // The non-phase fixture binding selects this model even when the generic
        // request carries only the abstract thinking model.
        val model = call.wire.get[String]("requestedModel").toOption.getOrElse("gpt-6-astra")
        val metadata = base ++ Map("ai.task.disposition" -> "api-completed",
          "ai.execution.provider" -> "openai", "ai.execution.model" -> model,
          "ai.usage.allowance_admission" -> "verified-included", "ai.usage.reservation_basis" -> "verified-daily-reservation",
          "ai.usage.input_tokens" -> "19", "ai.usage.output_tokens" -> "8")
        val bound = if (uncertain) metadata else metadata + ("openai.response_id" -> s"chatcmpl-SyncFixture${_calls.size}")
        Consequence.success(AiRecordResponse(record, Some(model), bound))
      }
    }
  }

  /** Answers only the compiler repair. Independent review stays with its caller. */
  private final class CompilerProvider extends AiRunner {
    private var _calls = Vector.empty[ProviderCall]
    def repairs: Vector[ProviderCall] = _calls.filter(_.kind == "program-repair")
    def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
      Consequence.operationInvalid("Unexpected unstructured fixture generate")
    def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
      Consequence.operationInvalid("Unexpected unstructured fixture chat")
    def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
      val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
        .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
      val call = ProviderCall(request, take(supplier.get()))
      _calls :+= call
      val base = Map("ai.task.contract" -> _generic_contract, "ai.task.id" -> call.id) ++
        call.wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
      if (call.kind != "program-repair") Consequence.success(AiRecordResponse(Record.empty, None, base ++ Map(
        "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted")))
      else {
        val model = call.wire.get[String]("requestedModel").toOption.getOrElse("gpt-6-astra")
        Consequence.success(AiRecordResponse(Record.dataAuto("decision" -> "repaired",
          "rationale" -> "Use the merged operation name", "edits" -> Vector(Record.dataAuto("path" -> _compiler_path,
            "firstLine" -> _compiler_line, "lastLine" -> _compiler_line, "expected" -> "original(1)", "replacement" -> "renamed(1)"))),
          Some(model), base ++ Map("ai.task.disposition" -> "api-completed", "ai.execution.provider" -> "openai",
            "ai.execution.model" -> model, "ai.usage.allowance_admission" -> "verified-included",
            "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "19",
            "ai.usage.output_tokens" -> "8", "openai.response_id" -> "chatcmpl-SyncCompiler1")))
      }
    }
  }

  private val _compiler_scenario = "ConflictCompiler"
  private val _compiler_path = "src/main/scala/Shared.scala"
  private val _compiler_marker = "UNRELATED_SOURCE_OUTSIDE_THE_REPAIR_CONTEXT"
  private val _compiler_line = 43
  private val _compiler_text = "// " + _compiler_marker + "\n" + "// unrelated line\n" * 40 +
    "object Shared {\n  val result: Int = original(1)\n  def renamed(value: Int): Int = value\n}\n"
  override protected def conflict_path(scenario: String): Option[String] =
    if (scenario == _compiler_scenario) Some(_compiler_path) else super.conflict_path(scenario)
  override protected def _setup_files_(directory: Path, scenario: String, index: Int): Unit = {
    if (scenario == _compiler_scenario) Vector("repository", "peer").map(directory.resolve).filter(Files.isDirectory(_))
      .foreach(value => Files.createDirectories(value.resolve(_compiler_path).getParent))
    super._setup_files_(directory, scenario, index)
  }
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    if (scenario != _compiler_scenario) super.process_plan(root, scenario, goal)
    else TypedSbtHostPlanFixture.plan(root, root.resolve("fixture-check"), Vector(1), Some(TypedGitHostPlanFixture.plan(
      org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target(root.resolve("repository"), "main", "origin", "main", root.resolve("upstream.git").toString),
      conflictPaths = conflict_path(scenario).toSet)), operation = SbtOperation.Compile)
  /** The check reports the compiler output that belongs to the current source. */
  private def _compiler_program(root: Path): Unit = {
    val file = root.resolve("fixture-check")
    Files.writeString(file, s"""#!/bin/sh
      |set -eu
      |echo compile >> ../check-invocations
      |if grep -q 'original(1)' $_compiler_path; then
      |  echo "[error] -- [E006] Not Found Error: $$(pwd -P)/$_compiler_path:$_compiler_line:20 "
      |  echo "[error] $_compiler_line |  val result: Int = original(1)"
      |  echo "[error]    |                    ^^^^^^^^"
      |  echo "[error]    |                    Not found: original"
      |  echo "[error] one error found"
      |  echo "[error] (Compile / compileIncremental) Compilation failed"
      |  exit 1
      |fi
      |exit 0
      |""".stripMargin)
    file.toFile.setExecutable(true) shouldBe true
  }

  private def _provider_packet(request: ProviderCall): Json =
    io.circe.parser.parse(request.prompt.linesIterator.drop(1).mkString("\n")).fold(error => fail(error.message), identity)

  private def _canonical_snapshot(value: InstanceRecord): String =
    take(WorkflowInstanceRecordJsonV1.encodeC(value))

  private def _repair_mode(root: Path): String =
    Vector("failed", "indeterminate", "intent-only").find(mode => root.getFileName.toString.startsWith(mode + "-"))
      .getOrElse("connected")
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit =
    if (!Files.exists(root.resolve("repository/build.sbt"))) {
      TypedSbtHostPlanFixture.buildRepair(root, _repair_mode(root))
      if (root.getFileName.toString.matches("api-route-[0-9]+")) {
        val check = root.resolve("repository/src/test/scala/ProductCheck.scala")
        val source = Files.readString(check)
        val expected = "assert(shared == \"resolved shared line\\n\" || shared == \"repaired shared line\\n\", \"actual shared input differs\")"
        require(source.indexOf(expected) >= 0 && source.indexOf(expected) == source.lastIndexOf(expected),
          "Expected exactly one original product check template")
        val extended = "assert(shared == \"resolved shared line\\n\" || shared == \"repaired shared line\\n\" || shared == \"partially repaired shared line\\n\", \"actual shared input differs\")"
        Files.writeString(check, source.replace(expected, extended))
      }
    }
  override protected def _sbt_execution_timeout_millis_(root: Path, scenario: String): Long =
    if (_repair_mode(root) == "indeterminate") 90000L else 180000L

  private final class Episode(val root: Path, val input: V.RepositorySyncStartInput,
    call: (String, List[Property]) => Consequence[OperationResponse], prepare: (Setup => Consequence[Unit]) => Unit,
    existingIdentity: Option[InstanceIdentity] = None,
    execution: Option[(WorkflowExecutionProfileMapping, GoalPhaseNativeExecution.Origin)] = None, scenario: String = "Conflict") {
    private var _identity: Option[InstanceIdentity] = existingIdentity
    def identity: InstanceIdentity = _identity.get
    def text: String = Files.readString(root.resolve("repository/shared.txt"))
    def invoke[A: org.goldenport.convert.ValueReader](operation: String, fields: List[Property]): A =
      read_value[A](take(call(operation, fields)))
    def advance(): V.RepositorySyncAdvanceResult = invoke("advanceRepositorySync", NativeWorkflowOperationInputFixture.advance(identity.value))
    def advanceC(): Consequence[OperationResponse] = call("advanceRepositorySync", NativeWorkflowOperationInputFixture.advance(identity.value))
    def current(): InstanceRecord = {
      var actual = Option.empty[InstanceRecord]
      prepare(_.currentC(identity).map(value => { actual = Some(value); () }))
      actual.get
    }
    def work[A](operation: StateMachineOperationIdentity, codec: WorkflowResultJsonV1.PayloadCodec[A]): WorkflowInteraction[A, Nothing] = {
      var actual = Option.empty[WorkflowInteraction[A, Nothing]]
      prepare(_.repositoryWorkC(identity, operation, codec).map(value => { actual = Some(value); () }))
      actual.get
    }
    def result[A, B <: NativeWorkflowResultInput.Value](work: WorkflowInteraction[A, Nothing], value: B,
      reference: String, worker: String = "specification-worker"): ContinuationResult[B] = {
      val assigned = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[A]]
      val order = assigned.request
      val ref = ContextReference(reference, order.expectedRevision.value)
      val evidence = if (assigned.requirement.disposition.isEmpty) ExecutionEvidence(Vector(ref), Some(worker)) else {
        Given("E6: the actual mapped pending Repository issue and its original canonical host snapshot; all executor observations are specification-owned")
        val (mapping, origin) = execution.get
        val before = current().revision
        When("normal pending Advance supplies its public context for the host prepare record and completion bridge")
        val issued = advance().issuedWorkContext.get
        val prepared = take(NativeWorkflowCallerExecution.prepareC(issued, mapping, origin.current))
        val observed = RepositoryExecutionFixture.evidence(prepared, ref, worker)
        Then("the bridge consumes the actual assignment and preserves the pending revision while supplying only generic execution evidence")
        issued.continuationId shouldBe order.continuationId.value
        issued.expectedRevision shouldBe order.expectedRevision.value
        prepared.session.requirement shouldBe assigned.requirement
        prepared.session.mappingIdentity shouldBe mapping.identity
        prepared.session.mappingRevision shouldBe mapping.revision
        observed.execution.get.originContextIdentity shouldBe origin.current.contextIdentity
        current().revision shouldBe before
        observed
      }
      ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision, order.context.snapshot,
        TypedValue(order.resultType.get.value, value), ref, Vector.empty, evidence)
    }
    def submitC[B <: NativeWorkflowResultInput.Value](operation: String, result: ContinuationResult[B]): Consequence[OperationResponse] =
      call(operation, take(NativeWorkflowOperationInputFixture.submissionC(result)))
    def submitRepair(result: ContinuationResult[M.Result]): V.RepositorySyncNativeMergeRepairSubmissionResult =
      read_value(take(submitC("submitNativeMergeRepair", result)))
    def stage(key: String): Option[N.Stage] = {
      var actual = Option.empty[N.Stage]
      prepare(_.nativeStageC(input, identity, root, key).map(value => { actual = value; () }))
      actual
    }
    private def _storage_c(call: Setup): Consequence[WorkflowComponentStorage] = for {
      definition <- RepositorySyncDefinitionBinding.bindC
      storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
        SmWorkflowComponent.componentId, _configuration_, Vector(definition), _collection_("instances"), _collection_("continuations"))
    } yield storage
    def savedWork[A](assigned: WorkflowInteraction[A, Nothing], operation: StateMachineOperationIdentity,
      codec: WorkflowResultJsonV1.PayloadCodec[A]): Option[WorkflowInteraction[A, Nothing]] = {
      var actual = Option.empty[WorkflowInteraction[A, Nothing]]
      val id = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[A]].request.continuationId
      prepare(call => _storage_c(call).flatMap(_.bindIssuedC(operation, codec)).flatMap(
        _.loadC(id)(using call.executionContext)).map(value => { actual = value; () }))
      actual
    }
    def savedCompletion[A, B](assigned: WorkflowInteraction[A, Nothing], operation: StateMachineOperationIdentity,
      request: WorkflowResultJsonV1.PayloadCodec[A], result: WorkflowResultJsonV1.PayloadCodec[B],
      closing: StateMachineResultTypeReference): Option[WorkflowCompletionRecordJsonV1.Record[B]] = {
      val id = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[A]].request.continuationId
      completion(id, operation, request, result, closing)
    }
    def completion[A, B](id: WorkIdentity, operation: StateMachineOperationIdentity,
      request: WorkflowResultJsonV1.PayloadCodec[A], result: WorkflowResultJsonV1.PayloadCodec[B],
      closing: StateMachineResultTypeReference): Option[WorkflowCompletionRecordJsonV1.Record[B]] = {
      var actual = Option.empty[WorkflowCompletionRecordJsonV1.Record[B]]
      prepare(call => _storage_c(call).flatMap(_.bindCompletionC(operation, request, result, closing,
        (_, _) => Consequence.success(Vector.empty))).flatMap(_.loadRetainedC(id)(using call.executionContext))
        .map(value => { actual = value.map(_.completion); () }))
      actual
    }
    def reviewEvidence(work: WorkflowInteraction[R.Request, Nothing], result: ContinuationResult[R.Result]): Unit =
      prepare(_.reviewEvidenceC(work.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].request.input.get.value, result))
    def resolveConflict(text: String = "resolved shared line\n"): Unit = {
      Given("the real tracked repair build and an original conflict whose resolved text must pass ordinary SBT")
      val selection = _repository_selection_(input, "specification-repair-selection", "specification-repair-start")
      prepare(call => call.setupC(_setup_commands_(root, scenario).size, Some(root), scenario)
        .flatMap(_ => _prepare_input_(call, input, selection, root, merged = true, provisionEffects = false)))
      val started = invoke[V.RepositorySyncStartResult]("startRepositorySync", NativeWorkflowOperationInputFixture.repository(input))
      _identity = Some(InstanceIdentity(started.sessionId))
      val conflictresponse = advance()
      conflictresponse.kind shouldBe "Request"
      val conflict = work(RepositorySyncNativeConflictContinuation.completionOperation, RepositorySyncConflictSemantic.inputCodec)
      val selected = conflict.current.asInstanceOf[WorkflowContinuation.WorkOrder[RepositorySyncNativeConflictInput.Request]].request.input.get.value
      val resolved = result(conflict, RepositorySyncConflictSemantic.Result("resolved", selected.conflicts.map(c =>
        RepositorySyncConflictSemantic.Resolution(c.identity, text)), "Specification-owned conflict resolution"), "specification-conflict")
      read_value[V.RepositorySyncConflictSubmissionResult](take(submitC("submitRepositorySyncWorkResult", resolved))).accepted shouldBe true
    }
    /** The complete streams of one receipt, read from their managed SBT owner. */
    def output(receipt: RepositorySyncNativeMergeValidation.Receipt): (String, String) =
      receipt.managedSbt.fold(receipt.stdout -> receipt.stderr) { reference =>
        var streams = Option.empty[(String, String)]
        prepare(call => WorkflowSbtCompletion.diagnosticsC(call.core, reference, 262144)
          .map(value => { streams = Some(value); () }))
        streams.getOrElse(fail("The managed SBT output is unavailable"))
      }
    def originalReview(): WorkflowInteraction[R.Request, Nothing] = {
      resolveConflict()
      When("owning Advance validates the actual original resolved candidate before independent review")
      val response = advance()
      Then("the original resolved candidate passes actual ordinary SBT with its checkout cwd and external PID")
      response.kind shouldBe "Request"
      response.review.get.changedPaths shouldBe Vector("shared.txt")
      val issued = work(RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec)
      val input = take(NativeWorkflowOperationOutput.workInputC(issued))
      input.checks shouldBe empty
      val encoded = take(WorkflowWorkOrderJsonV1.encodeC(issued, R.inputCodec))
      encoded should not include "contentBase64"
      val validation = stage("merge-validated").get
      val actual = take(input.restoreValidationC(validation))
      _assert_product_check_(root, output(actual.checks.last)._1)
      input.copy(indexTree = "0" * 40).restoreValidationC(validation).isSuccess shouldBe false
      Files.readString(root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 1
      issued
    }
    def completeRepairReview(review: WorkflowInteraction[R.Request, Nothing],
      paths: Vector[String] = Vector("shared.txt")): ContinuationResult[R.Result] = {
      val submitted = result(review, R.Result("repair", "Specification review found an affected text defect",
        Vector(R.Finding("fixture-repair", paths, "Use the intended shared explanation"))),
        "specification-original-review", "specification-reviewer")
      reviewEvidence(review, submitted)
      read_value[V.RepositorySyncNativeMergeReviewSubmissionResult](take(submitC("submitNativeMergeReview", submitted))).accepted shouldBe true
      submitted
    }
    def repairWork(): WorkflowInteraction[M.Request, Nothing] = work(RepositorySyncNativeMergeRepairContinuation.completionOperation, M.inputCodec)
    def repaired(work: WorkflowInteraction[M.Request, Nothing]): ContinuationResult[M.Result] = {
      val input = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]].request.input.get.value
      result(work, M.Result("repaired", "Specification-owned affected-file replacement",
        input.files.map(file => M.File(file.path, _replacement))), "specification-repair")
    }
  }

  private def _with_episode(mode: String = "connected", hostparameters: Map[String, String] = Map.empty,
    runner: Option[AiRunner] = None, scenario: String = "Conflict",
    host: Path => Option[ThreeWorkflowRuntimeParameters.Definition] = _ => None)(task: Episode => Unit): Unit = {
    val owned = Files.createDirectories(Path.of("target/sm-workflow/work/native-merge-repair").toAbsolutePath.normalize)
    val root = Files.createTempDirectory(owned, mode + "-")
    val input = ThreeWorkflowNormalHostFixture.definition(root).repository.input
    _with_runtime_(root, scenario, host = host(root), hostParameters = hostparameters) { (owner, component, actor, prepare) =>
      runner.foreach { ai =>
        val provider = ComponentId("org.example.RepositorySyncFixture")
        val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
          val created = new AiRunnerSocketSet {}
          component.withPort(Component.Port.input(created).orElse(component.port))
          created
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](ai,
          SpiMemberMetadata("ai-runner", provider.name, ComponentInstanceId.default(provider),
            capabilities = Set(_generic_contract), isDefault = true))))
      }
      val call = (operation: String, fields: List[Property]) => owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "RepositorySyncService", operation = operation, properties = fields), actor)
      val execution = if (!hostparameters.contains(RepositorySyncNativeExecution.declaration.name)) None else Some((
        take(WorkflowExecutionProfileParameters.resolveC(component.initializationParameters)).get,
        take(GoalPhaseNativeExecution.resolveOriginC(component.initializationParameters)).get))
      task(new Episode(root, input, call, prepare, execution = execution, scenario = scenario))
    }
  }

  "RepositorySync compiler repair" should {
    "send the shared cause, install its edit and compile the merged candidate again before independent review" in {
      Given("a resolved merge whose selected Compile check fails and an included provider")
      val provider = new CompilerProvider
      val parameters = RepositoryExecutionFixture.parameters(conflict = Some(RepositoryExecutionFixture.classifications.repair))
      def _host_(root: Path): Option[ThreeWorkflowRuntimeParameters.Definition] = {
        _compiler_program(root)
        val original = ThreeWorkflowNormalHostFixture.definition(root)
        Some(original.copy(repository = original.repository.copy(validation = original.repository.validation.copy(
          checks = Vector(RepositorySyncNativeMergeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)),
          assessment = Some(RepositorySyncMergeAssessment.Policy("required", "not-applicable", "not-applicable",
            "The fixture selects Compile and independent review", Vector.empty))))))
      }
      _with_episode("compiler", parameters, Some(provider), _compiler_scenario, _host_) { episode =>
        episode.resolveConflict(_compiler_text)
        val source = episode.root.resolve("repository").resolve(_compiler_path)
        When("ordinary Advance continues until the merge needs independent review")
        val responses = Iterator.continually(episode.advance()).take(6).toVector
        val response = responses.find(_.review.nonEmpty)
          .getOrElse(fail(s"No independent review was issued: ${responses.map(r => r.kind -> r.message)}"))
        Then("one bounded request carried the cause without the complete file")
        provider.repairs.size shouldBe 1
        val prompt = provider.repairs.head.prompt
        prompt should include ("compilerCause")
        prompt should include ("Not found: original")
        prompt should not include _compiler_marker
        And("only the reported line changed, and the original check passed on that candidate")
        Files.readString(source) shouldBe _compiler_text.replace("original(1)", "renamed(1)")
        Files.readString(episode.root.resolve("check-invocations")).linesIterator.toVector shouldBe Vector("compile", "compile")
        response.submitOperation shouldBe Some("submitNativeMergeReview")
        response.review.get.changedPaths shouldBe Vector(_compiler_path)
      }
    }
  }

  "RepositorySync included provider routing" should {
    _api_route_case in {
      Given("an owned merge with a real product check, a mapped independent reviewer and an offline included-only provider")
      val runner = new OfflineProvider()
      val parameters = RepositoryExecutionFixture.parameters(conflict = Some(RepositoryExecutionFixture.classifications.repair))
      _with_episode("api-route", parameters, Some(runner)) { episode =>
        episode.resolveConflict()
        When("the first ordinary review is refused before send and its alternative is read again")
        val fallback = episode.advance()
        val pending = episode.current()
        val reread = episode.advance()
        val original = episode.work(RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec)
        val validated = episode.stage("merge-validated").get
        Then("the same actual independent assignment retains the exhaustion reason before it can be executed")
        fallback.kind shouldBe "Request"
        fallback.submitOperation shouldBe Some("submitNativeMergeReview")
        fallback.message should include("not-dispatched (known-exhausted)")
        reread.message shouldBe fallback.message
        reread.issuedWorkContext shouldBe fallback.issuedWorkContext
        _canonical_snapshot(episode.current()) shouldBe _canonical_snapshot(pending)
        runner.calls.map(_.kind) shouldBe Vector("independent-review")
        runner.calls.head.continuation shouldBe fallback.issuedWorkContext.get.continuationId
        val issuedReview = original.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].request.input.get.value
        val initialPrompt = runner.calls.head.prompt
        val initialPacket = _provider_packet(runner.calls.head).hcursor.downField("payload")
        initialPrompt should include ("Assess cross-parent interactions")
        initialPrompt should include ("If evidence is insufficient")
        initialPacket.get[String]("localTip").toOption shouldBe Some(issuedReview.localTip)
        initialPacket.get[String]("remoteTip").toOption shouldBe Some(issuedReview.remoteTip)
        initialPacket.get[String]("localDiff").toOption shouldBe Some(issuedReview.localDiff)
        initialPacket.get[String]("remoteDiff").toOption shouldBe Some(issuedReview.remoteDiff)
        initialPacket.get[String]("indexTree").toOption shouldBe Some(issuedReview.indexTree)
        initialPacket.downField("checks").focus.flatMap(_.asArray).map(_.size) shouldBe Some(issuedReview.validationProof.get.checks.size)
        val gap = "Fixture evidence gap: unexamined binary content"
        val triagePrompt = RepositorySyncNativeMergeReviewContinuation.reviewPrompt(
          issuedReview.copy(judgmentMode = "triage", uncertainties = Vector(gap)))
        triagePrompt should include ("triage only the recorded uncertainties")
        triagePrompt should include (gap)
        triagePrompt should include ("both parent diffs")
        triagePrompt should include ("If evidence is insufficient")
        val purposePrompt = RepositorySyncNativeMergeReviewContinuation.reviewPrompt(
          issuedReview.copy(remoteTip = issuedReview.localTip))
        purposePrompt should include ("single-parent purpose candidate")
        _assert_product_check_(episode.root, episode.output(validated.payload.validation.get.receipts.last)._1)

        When("the independently evidenced review returns a finding and ordinary Advance evaluates its exact repair")
        val finding = episode.completeRepairReview(original)
        val savedfinding = episode.savedCompletion(original, RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec,
          R.resultCodec, RepositorySyncNativeMergeReviewContinuation.closingType).get.result
        val reviewed = episode.current()
        val namespace = "repair-" + reviewed.revision.value
        val assignedResponse = episode.advance()
        val assigned = episode.repairWork()
        val order = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]]
        assignedResponse.kind shouldBe "Request"
        order.requirement.disposition.get.placement shouldBe ExecutionPlacement.Inline
        order.request.input.get.value.review.priorReview shouldBe None
        runner.calls.size shouldBe 1
        episode.submitRepair(episode.result(assigned, M.Result("repaired", "First bounded correction",
          Vector(M.File("shared.txt", _intermediate))), "specification-intermediate-repair")).accepted shouldBe true
        episode.text shouldBe "resolved shared line\n"
        val intermediateReview = episode.advance()
        val intermediate = episode.stage(N.candidateKey(namespace, "merge-validated")).get
        withClue(s"Intermediate review response: $intermediateReview; calls: ${runner.calls.map(_.kind)}") {
          intermediateReview.kind shouldBe "Wait"
          intermediateReview.condition shouldBe Some("repair")
          runner.calls.size shouldBe 2
        }
        val intermediateCall = runner.calls(1)
        val intermediateResult = episode.completion(WorkIdentity(intermediateCall.continuation),
          RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec, R.resultCodec,
          RepositorySyncNativeMergeReviewContinuation.closingType).get
        intermediateResult.result.result.value.decision shouldBe "repair"
        episode.text shouldBe _intermediate
        intermediate.payload.indexTree should not be validated.payload.indexTree
        _assert_product_check_(episode.root, episode.output(intermediate.payload.validation.get.receipts.last)._1)
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 2
        val followupNamespace = "repair-" + episode.current().revision.value
        val proposed = episode.advance()
        withClue(s"Follow-up repair response: $proposed; calls: ${runner.calls.map(_.kind)}") {
          runner.calls.size shouldBe 3
        }
        val repaircall = runner.calls(2)
        val captured = M.inputCodec.decode(_provider_packet(repaircall)).fold(fail(_), identity)
        val repaired = episode.completion(WorkIdentity(repaircall.continuation),
          RepositorySyncNativeMergeRepairContinuation.completionOperation, M.inputCodec, M.resultCodec,
          RepositorySyncNativeMergeRepairContinuation.closingType).get
        Then("the included proposal is admitted once against the exact assigned files without issuing an alternative or executing the repair")
        savedfinding.result shouldBe finding.result
        savedfinding.resultReference shouldBe finding.resultReference
        proposed.kind shouldBe "Progress"
        proposed.submitOperation shouldBe None
        proposed.issuedWorkContext shouldBe None
        proposed.message should include("verified-daily-reservation")
        captured.review.indexTree shouldBe intermediate.payload.indexTree.get
        captured.review.priorReview should not be None
        captured.findings shouldBe intermediateResult.result.result.value.findings
        captured.files shouldBe Vector(M.File("shared.txt", _intermediate))
        repaired.result.result.value.replacements shouldBe Vector(M.File("shared.txt", _replacement))
        repaired.result.evidence.workerIdentity shouldBe Some("openai:chatcmpl-SyncFixture3")
        episode.current().currentProgression shouldBe Some(ProgressionReference("sync.RepairProposalAdmitted"))
        episode.text shouldBe _intermediate
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 2

        When("the next ordinary Advance applies and stages the repair, verifies the changed candidate and requests a fresh independent review")
        val accepted = episode.advance()
        val fresh = episode.stage(N.candidateKey(followupNamespace, "merge-validated")).get
        withClue(s"Final review response: $accepted; calls: ${runner.calls.map(_.kind)}") {
          runner.calls.size shouldBe 4
        }
        val reviewcall = runner.calls(3)
        val reviewpacket = _provider_packet(reviewcall).hcursor.downField("payload")
        val review = episode.completion(WorkIdentity(reviewcall.continuation),
          RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec, R.resultCodec,
          RepositorySyncNativeMergeReviewContinuation.closingType).get
        Then("the repaired tree has its own actual checks and included independent acceptance, while the old candidate and finding remain attributable")
        accepted.kind shouldBe "Wait"
        accepted.submitOperation shouldBe None
        accepted.issuedWorkContext shouldBe None
        episode.current().currentProgression shouldBe Some(ProgressionReference("sync.ReviewAccepted"))
        episode.current().suspension shouldBe None
        episode.text shouldBe _replacement
        fresh.payload.indexTree should not be validated.payload.indexTree
        reviewpacket.get[String]("indexTree").toOption shouldBe fresh.payload.indexTree
        reviewpacket.downField("priorReview").get[String]("repairDelta").toOption.get should include(_replacement.trim)
        reviewcall.prompt should include ("assess its original findings and complete repairDelta")
        reviewcall.prompt should include ("cross-parent interactions")
        reviewpacket.downField("priorReview").downField("context").downField("findings").focus.flatMap(_.asArray).map(_.size) shouldBe Some(1)
        fresh.payload.validation.get.receipts.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
        _assert_product_check_(episode.root, episode.output(fresh.payload.validation.get.receipts.last)._1)
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 3
        review.result.result.value.decision shouldBe "accept"
        review.result.evidence.workerIdentity shouldBe Some("openai:chatcmpl-SyncFixture4")
        review.result.evidence.execution.get.placement shouldBe ExecutionPlacement.Delegated
        review.result.evidence.execution.get.originContextIdentity shouldBe RepositoryExecutionFixture.origin.current.contextIdentity
        val retained = episode.stage("merge-validated").get
        _canonical_snapshot(retained.record) shouldBe _canonical_snapshot(validated.record)
        retained.payload shouldBe validated.payload
        episode.savedCompletion(original, RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec,
          R.resultCodec, RepositorySyncNativeMergeReviewContinuation.closingType).get.result shouldBe savedfinding
        episode.stage("commit-intent") shouldBe None
        And("each bounded task has one exact request and the provider does not receive additional work")
        runner.calls.map(_.kind) shouldBe Vector("independent-review", "independent-review", "program-repair", "independent-review")
        runner.calls.map(_.id).distinct.size shouldBe 4
        runner.calls.foreach { request =>
          request.request.metadata("ai.task.contract") shouldBe _generic_contract
          request.id should not be empty
          request.continuation should startWith(episode.identity.value + ":")
        }
      }
    }

    _api_uncertain_case in {
      Given("a completed merge check and an included provider response with no attributable execution identity")
      val runner = new OfflineProvider(uncertain = true)
      val parameters = RepositoryExecutionFixture.parameters(conflict = Some(RepositoryExecutionFixture.classifications.repair))
      _with_episode("api-route-uncertain", parameters, Some(runner)) { episode =>
        episode.resolveConflict()
        When("ordinary Advance records the unbound response and the same Session is advanced again")
        val first = episode.advance()
        val pending = episode.current()
        val again = episode.advance()
        Then("the retained uncertainty prevents both a repeated call and an alternative review assignment")
        first.kind shouldBe "Wait"
        first.message should include("provider-result-unbound")
        again.kind shouldBe first.kind
        again.message shouldBe first.message
        Vector(first, again).foreach { response =>
          response.submitOperation shouldBe None
          response.issuedWorkContext shouldBe None
        }
        _canonical_snapshot(episode.current()) shouldBe _canonical_snapshot(pending)
        pending.suspension shouldBe None
        runner.calls.map(_.kind) shouldBe Vector("independent-review")
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 1
      }
    }
  }

  "Mapped Repository repair" should afterWord("in spec:repository-sync-native-execution, example:E6, rules:R1,R2,R3,R4,R5") {
    "complete mapped repository execution repair through separate Submit Advance fresh SBT and newly mapped review" in {
      Given("an owned real conflict, normal SQLite Operations, paired review/repair classifications with explicit conflict CODING and specification-owned canonical execution observations")
      _with_episode(hostparameters = RepositoryExecutionFixture.parameters(
        conflict = Some(RepositoryExecutionFixture.classifications.repair))) { episode =>
        When("normal Start conflict completion and owning Advance build and actually SBT-validate the original resolved candidate")
        val original = episode.originalReview()
        val oldorder = original.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]]
        val oldinput = oldorder.request.input.get.value
        val oldvalidated = episode.stage("merge-validated").get
        val sharedReview = RepositorySyncNativeMergeReviewContinuation
        take(sharedReview.reviewStageC(oldvalidated, oldinput, "repair", "actual-review")) shouldBe "ReviewRepairRequired"
        sharedReview.reviewStageC(oldvalidated, oldinput.copy(indexTree = "e" * 40), "repair", "actual-review").isSuccess shouldBe false
        Then("the actual first review is ReviewStandard with required separately scoped execution")
        oldorder.requirement.reasoningClass shouldBe Some(ReasoningClassReference("ReviewStandard"))
        oldorder.requirement.disposition shouldBe Some(ExecutionDisposition(ExecutionPlacement.Delegated, ExecutionIndependence.Required,
          RepositoryExecutionFixture.origin.current.contextIdentity))
        When("the actual independently evidenced mapped review is submitted with a repair finding")
        val reviewresult = episode.completeRepairReview(original)
        val reviewed = episode.current()
        val namespace = "repair-" + reviewed.revision.value
        Then("only the original review completion is saved before repair issuance")
        reviewed.currentProgression shouldBe Some(ProgressionReference("sync.ReviewRepairRequired"))
        reviewed.suspension shouldBe None
        When("separate owning Advance issues the genuine affected-file repair and pending Advance displays it again")
        val response = episode.advance()
        val assigned = episode.repairWork()
        val order = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]]
        val revision = episode.current().revision
        val pending = episode.advance()
        Then("actual stored and public CodingProgrammingStandard repair selects current INLINE and retains its original findings scope and issue")
        response.kind shouldBe "Request"
        response.issuedWorkContext.get.thinkingMode shouldBe "implementation"
        response.issuedWorkContext.get.executionRequirement.getString("reasoningClass") shouldBe Some("CodingProgrammingStandard")
        response.issuedWorkContext.get.continuationId shouldBe order.request.continuationId.value
        response.issuedWorkContext.get.expectedRevision shouldBe order.request.expectedRevision.value
        order.requirement.reasoningClass shouldBe Some(ReasoningClassReference("CodingProgrammingStandard"))
        order.requirement.disposition shouldBe Some(ExecutionDisposition(ExecutionPlacement.Inline, ExecutionIndependence.Optional,
          RepositoryExecutionFixture.origin.current.contextIdentity))
        order.request.input.get.value.findings shouldBe reviewresult.result.value.findings
        order.request.input.get.value.files.map(_.text) shouldBe Vector("resolved shared line\n")
        pending.issuedWorkContext shouldBe response.issuedWorkContext
        episode.repairWork().current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]].requirement shouldBe order.requirement
        episode.current().revision shouldBe revision
        val before = episode.text
        val proposed = episode.repaired(assigned)
        Given("the actual repair result with a bridge observation and variants missing or contradicting it")
        When("normal repair Submit consumes missing and mismatched observations")
        val bad = Vector(proposed.copy(evidence = proposed.evidence.copy(execution = None)), proposed.copy(evidence = proposed.evidence.copy(
          execution = proposed.evidence.execution.map(_.copy(executorContextIdentity = "foreign-inline-executor")))))
        val refused = bad.map(episode.submitC("submitNativeMergeRepair", _))
        Then("generic observation admission refuses both without appending or materializing")
        refused.foreach(_.isSuccess shouldBe false)
        episode.current().revision shouldBe revision
        episode.text shouldBe before
        When("semantic repair Submit admits only the exact selected observed proposal")
        episode.submitRepair(proposed).accepted shouldBe true
        Then("Submit saves the proposal without file index validation or next-review effects")
        episode.current().currentProgression shouldBe Some(ProgressionReference("sync.RepairProposalAdmitted"))
        episode.text shouldBe before
        episode.stage(N.candidateKey(namespace, "pending-merge")) shouldBe None
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 1
        When("a separate owning Advance applies stages and freshly SBT-validates the candidate before issuing another independent review")
        val responsefresh = episode.advance()
        val fresh = episode.work(RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec)
        val freshorder = fresh.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]]
        val freshinput = freshorder.request.input.get.value
        val candidate = episode.stage(N.candidateKey(namespace, "pending-merge")).get
        val validated = episode.stage(N.candidateKey(namespace, "merge-validated")).get
        Then("the new full ReviewStandard belongs to the changed index and real fresh check while original issue and completion records remain readable")
        episode.text shouldBe _replacement
        responsefresh.kind shouldBe "Request"
        responsefresh.repair shouldBe None
        responsefresh.issuedWorkContext.get.thinkingMode shouldBe "review"
        responsefresh.issuedWorkContext.get.executionRequirement.getString("reasoningClass") shouldBe Some("ReviewStandard")
        freshorder.requirement.reasoningClass shouldBe Some(ReasoningClassReference("ReviewStandard"))
        freshorder.requirement.disposition shouldBe oldorder.requirement.disposition
        freshorder.request.continuationId should not be oldorder.request.continuationId
        freshinput.indexTree should not be oldinput.indexTree
        freshinput.indexTree shouldBe candidate.payload.indexTree.get
        freshinput.validatedRevision shouldBe validated.record.revision.value.toString
        freshinput.localDiff should include(_replacement.trim)
        freshinput.remoteDiff should include(_replacement.trim)
        validated.payload.validation.get.sourceRevision shouldBe candidate.record.revision.value.toString
        validated.payload.validation.get.receipts.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
        _assert_product_check_(episode.root, episode.output(validated.payload.validation.get.receipts.last)._1)
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 2
        episode.stage("merge-validated").get.record.revision shouldBe oldvalidated.record.revision
        episode.savedWork(original, RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec).get
          .current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].requirement shouldBe oldorder.requirement
        episode.savedWork(assigned, RepositorySyncNativeMergeRepairContinuation.completionOperation, M.inputCodec).get
          .current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]].requirement shouldBe order.requirement
        episode.savedCompletion(original, RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec,
          R.resultCodec, RepositorySyncNativeMergeReviewContinuation.closingType).get.result.result.value.decision shouldBe "repair"
        episode.savedCompletion(assigned, RepositorySyncNativeMergeRepairContinuation.completionOperation, M.inputCodec,
          M.resultCodec, RepositorySyncNativeMergeRepairContinuation.closingType).get.result.result.value shouldBe proposed.result.value
      }
    }
  }

  "C1 connected actual repair candidate" should afterWord(
    "in spec:repository-sync-native-merge-repair, example:C1, rules:R1,R2,R3,R5,R6"
  ) {
    "issue, submit, apply, stage and freshly validate before a new independent full review" in {
      Given("a production normal host, SQLite, real owned conflict and specification-owned independent review evidence")
      _with_episode() { episode =>
        val original = episode.originalReview()
        val oldinput = original.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].request.input.get.value
        val oldvalidated = episode.stage("merge-validated").get
        val reviewresult = episode.completeRepairReview(original)
        val completed = episode.current()
        val namespace = "repair-" + completed.revision.value
        When("normal Advance issues the affected repair from that actual paired review completion")
        val response = episode.advance()
        val assigned = episode.repairWork()
        val order = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]]
        val input = order.request.input.get.value
        Then("the Request and its real native issued context use implementation mode and exact original findings/texts")
        response.kind shouldBe "Request"
        response.resultType shouldBe Some("RepositorySyncNativeMergeRepairResult")
        response.repair.get.files.map(_.path) shouldBe Vector("shared.txt")
        input.findings shouldBe reviewresult.result.value.findings
        input.files.map(_.text) shouldBe Vector("resolved shared line\n")
        order.request.continuationId.value shouldBe episode.identity.value + ":native-repair:" + completed.revision.value
        order.requirement.reviewRequired shouldBe false
        response.issuedWorkContext.get.thinkingMode shouldBe "implementation"
        response.issuedWorkContext.get.continuationId shouldBe order.request.continuationId.value
        response.issuedWorkContext.get.expectedRevision shouldBe order.request.expectedRevision.value
        response.review shouldBe None
        val forwarded = NativeWorkflowOperationOutput.goalChild("specification-owned-outer", response)
        forwarded.sessionId shouldBe "specification-owned-outer"
        forwarded.submitSessionId shouldBe Some(episode.identity.value)
        forwarded.repositoryRepair shouldBe response.repair
        forwarded.issuedWorkContext.get.continuationId shouldBe order.request.continuationId.value
        When("pending Advance displays the genuine retained issue and Submit saves only its replacement proposal")
        episode.advance().repair.get.files.map(_.text) shouldBe input.files.map(_.text)
        val before = episode.text
        val submitted = episode.repaired(assigned)
        episode.submitRepair(submitted).accepted shouldBe true
        Then("Submit performs no file, index, validation or subsequent review effect")
        episode.text shouldBe before
        episode.current().currentProgression shouldBe Some(ProgressionReference("sync.RepairProposalAdmitted"))
        episode.stage(N.candidateKey(namespace, "pending-merge")) shouldBe None
        When("a separate owning Advance materializes, stages and executes the new candidate's actual checks")
        val fresh = episode.advance()
        val pending = episode.stage(N.candidateKey(namespace, "pending-merge")).get
        pending.payload.requiredLint shouldBe None
        pending.payload.formalFailure shouldBe None
        pending.payload.mergeCheckContinuation shouldBe None
        pending.payload.reviewInputs shouldBe None
        pending.payload.validationPreparation shouldBe None
        pending.payload.formatting shouldBe None
        val validated = episode.stage(N.candidateKey(namespace, "merge-validated")).get
        val newreview = episode.work(RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec)
        val neworder = newreview.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]]
        val newinput = neworder.request.input.get.value
        Then("the current full review belongs to the changed index and actual new SBT cwd/pass/PID while original records remain readable")
        episode.text shouldBe _replacement
        fresh.kind shouldBe "Request"
        fresh.repair shouldBe None
        newinput.indexTree should not be oldinput.indexTree
        newinput.indexTree shouldBe pending.payload.indexTree.get
        newinput.localDiff should include(_replacement.trim)
        newinput.remoteDiff should include(_replacement.trim)
        newinput.validatedRevision shouldBe validated.record.revision.value.toString
        validated.payload.validation.get.sourceRevision shouldBe pending.record.revision.value.toString
        validated.payload.validation.get.receipts.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
        _assert_product_check_(episode.root, episode.output(validated.payload.validation.get.receipts.last)._1)
        Files.readString(episode.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 2
        Files.exists(episode.root.resolve("repaired-check-entered.txt")) shouldBe false
        neworder.request.continuationId.value shouldBe episode.identity.value + ":native-review:" + validated.record.revision.value
        neworder.requirement.reviewRequired shouldBe true
        episode.stage("merge-validated").get.record.revision shouldBe oldvalidated.record.revision
        episode.savedWork(original, RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec).get
          .current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].request.input.get.value.indexTree shouldBe oldinput.indexTree
        episode.savedCompletion(original, RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec,
          R.resultCodec, RepositorySyncNativeMergeReviewContinuation.closingType).get.result.result.value.decision shouldBe "repair"
        episode.savedCompletion(assigned, RepositorySyncNativeMergeRepairContinuation.completionOperation, M.inputCodec,
          M.resultCodec, RepositorySyncNativeMergeRepairContinuation.closingType).get.result.result.value shouldBe submitted.result.value
        episode.stage(N.candidateKey(namespace, "stage-result-0")) should not be empty
      }
    }
  }

  "C2 actual assignment result boundaries" should afterWord(
    "in spec:repository-sync-native-merge-repair, example:C2, rules:R1,R2,R3,R4,R6"
  ) {
    "refuse unissued, crossed, foreign, incomplete, duplicate and no-op proposals without effects" in {
      Given("an original full review followed by its genuine affected-file repair issue")
      var saved = Option.empty[(Path, V.RepositorySyncStartInput, InstanceIdentity, String, String)]
      var savedAssignment = Option.empty[WorkflowInteraction[M.Request, Nothing]]
      var savedResult = Option.empty[ContinuationResult[M.Result]]
      _with_episode() { episode =>
        val review = episode.originalReview()
        val originalorder = review.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].request
        val unissued = episode.result(review, M.Result("repaired", "No repair assignment", Vector(M.File("shared.txt", _replacement))), "unissued")
        When("repair Submit is attempted against the pending review instead of a repair assignment")
        val refused = episode.submitC("submitNativeMergeRepair", unissued)
        Then("no repair is admitted")
        refused.isSuccess shouldBe false
        episode.completeRepairReview(review)
        episode.advance()
        val assigned = episode.repairWork()
        val input = assigned.current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]].request.input.get.value
        val good = episode.repaired(assigned)
        val before = episode.text
        val revision = episode.current().revision
        val invalid = Vector(good.copy(result = TypedValue(good.result.typeIdentity, good.result.value.copy(replacements = Vector.empty))),
          good.copy(result = TypedValue(good.result.typeIdentity, good.result.value.copy(replacements = input.files))),
          good.copy(result = TypedValue(good.result.typeIdentity, good.result.value.copy(replacements = Vector(M.File("foreign.txt", _replacement))))),
          good.copy(result = TypedValue(good.result.typeIdentity, good.result.value.copy(replacements = good.result.value.replacements ++ good.result.value.replacements))),
          good.copy(result = TypedValue(good.result.typeIdentity, good.result.value.copy(decision = "decision-needed"))))
        When("normal Submit consumes each invalid current repair result and a foreign execution session")
        val actual = invalid.map(episode.submitC("submitNativeMergeRepair", _))
        val foreign = good.copy(handle = good.handle.copy(instanceIdentity = InstanceIdentity("foreign-repair-instance")))
        val crossed = episode.submitC("submitNativeMergeReview", good)
        Then("scope, coverage and target refusals precede every file effect or native append")
        actual.foreach(_.isSuccess shouldBe false)
        episode.submitC("submitNativeMergeRepair", foreign).isSuccess shouldBe false
        crossed.isSuccess shouldBe false
        episode.current().revision shouldBe revision
        episode.text shouldBe before
        When("one valid proposal is admitted and submitted again after its suspension is closed")
        episode.submitRepair(good).accepted shouldBe true
        val duplicate = episode.submitC("submitNativeMergeRepair", good)
        Then("a duplicate cannot replay its issue or materialize effects")
        duplicate.isSuccess shouldBe false
        episode.text shouldBe before
        saved = Some((episode.root, episode.input, episode.identity, episode.current().revision.value.toString, before))
        savedAssignment = Some(assigned)
        savedResult = Some(good)
      }
      val (root, input, identity, revision, before) = saved.get
      (1 to 2).foreach { _ =>
        _with_runtime_(root, "Conflict") { (owner, component, actor, prepare) =>
          val call = (operation: String, fields: List[Property]) => owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "RepositorySyncService", operation = operation, properties = fields), actor)
          val reopened = new Episode(root, input, call, prepare, Some(identity))
          reopened.savedCompletion(savedAssignment.get, RepositorySyncNativeMergeRepairContinuation.completionOperation,
            M.inputCodec, M.resultCodec, RepositorySyncNativeMergeRepairContinuation.closingType)
            .get.result.result.value shouldBe savedResult.get.result.value
          reopened.submitC("submitNativeMergeRepair", savedResult.get).isSuccess shouldBe false
          reopened.current().revision.value.toString shouldBe revision
          reopened.text shouldBe before
        }
      }
    }
    "keep decision-needed as a nonterminal Wait requiring actual Human handling" in {
      Given("a genuine repair assignment with an unresolved semantic decision")
      _with_episode() { episode =>
        episode.completeRepairReview(episode.originalReview())
        episode.advance()
        val assigned = episode.repairWork()
        val before = episode.text
        When("Submit admits decision-needed with rationale and no replacements, followed by explicit Advance")
        episode.submitRepair(episode.result(assigned, M.Result("decision-needed", "An actual policy decision is required", Vector.empty), "decision-needed"))
          .accepted shouldBe true
        val response = episode.advance()
        Then("the result stays nonterminal and grants neither consent nor file effects")
        response.kind shouldBe "Wait"
        response.condition shouldBe Some("RepairDecisionRequired")
        response.human shouldBe None
        episode.current().lifecycle shouldBe Lifecycle.Active
        episode.text shouldBe before
      }
    }
    "refuse absent capture and intervening file edits without overwrite or apply replay" in {
      for (whenEdited <- Vector("before-issue", "after-submit")) {
        Given("a genuine repair review and an absent or independently edited assigned path")
        _with_episode() { episode =>
          episode.completeRepairReview(episode.originalReview())
          if (whenEdited == "before-issue") Files.delete(episode.root.resolve("repository/shared.txt"))
          else {
            episode.advance()
            episode.submitRepair(episode.repaired(episode.repairWork()))
            Files.writeString(episode.root.resolve("repository/shared.txt"), "independent user edit\n")
          }
          When("owning Advance consumes the actual pending application preconditions")
          val actual = episode.advanceC()
          Then("it stops before overwriting or issuing a new review")
          actual.isSuccess shouldBe false
          episode.current().suspension shouldBe None
          if (whenEdited == "before-issue") Files.exists(episode.root.resolve("repository/shared.txt")) shouldBe false
          else episode.text shouldBe "independent user edit\n"
        }
      }
    }
    "refuse an actual changed-path finding outside the currently explicit text policy before capture" in {
      Given("a genuine completed repair review whose affected path was reviewed in the original normal host")
      var saved = Option.empty[(Path, V.RepositorySyncStartInput, InstanceIdentity, String)]
      _with_episode() { episode =>
        episode.completeRepairReview(episode.originalReview())
        saved = Some((episode.root, episode.input, episode.identity, episode.current().revision.value.toString))
      }
      val (root, input, identity, revision) = saved.get
      val original = ThreeWorkflowNormalHostFixture.definition(root)
      val selected = original.copy(target = original.target.copy(root = root.resolve("repository").toString),
        repository = original.repository.copy(conflicts = RepositorySyncNativeConflictInput.Policy(Set("unconfigured.txt"))))
      When("a normal host reopens the real stored completion under an explicit nonempty policy that does not allow that path")
      _with_runtime_(root, "Conflict", hostParameters = Map(
        "sm-workflow.runtime.definition" -> ThreeWorkflowRuntimeParameters.encode(selected).noSpaces)) {
        (owner, component, actor, prepare) =>
          val call = (operation: String, fields: List[Property]) => owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "RepositorySyncService", operation = operation, properties = fields), actor)
          val episode = new Episode(root, input, call, prepare, Some(identity))
          val actual = episode.advanceC()
          Then("the actual finding remains retained and no capture, repair issue or file effect is admitted")
          actual.isSuccess shouldBe false
          episode.current().revision.value.toString shouldBe revision
          episode.current().suspension shouldBe None
          episode.current().currentProgression shouldBe Some(ProgressionReference("sync.ReviewRepairRequired"))
          episode.text shouldBe "resolved shared line\n"
      }
    }
    "refuse review findings outside actual changed-path coverage before repair issuance" in {
      Given("the real independently reviewed shared path and a proposed foreign finding")
      _with_episode() { episode =>
        val review = episode.originalReview()
        val foreign = episode.result(review, R.Result("repair", "Foreign finding", Vector(
          R.Finding("foreign", Vector("unconfigured.txt"), "Outside the original review"))), "foreign-finding", "specification-reviewer")
        episode.reviewEvidence(review, foreign)
        When("the normal independent review completion consumes its finding coverage")
        val actual = episode.submitC("submitNativeMergeReview", foreign)
        Then("foreign findings cannot supply a repair capture or replace the genuine current issue")
        actual.isSuccess shouldBe false
        episode.current().suspension should not be empty
        episode.text shouldBe "resolved shared line\n"
      }
    }
  }

  "C3 fresh independent review and separate effect authority" should afterWord(
    "in spec:repository-sync-native-merge-repair, example:C3, rules:R1,R6"
  ) {
    "refuse old or missing reviewer evidence and require separate current convergence grants after fresh acceptance" in {
      Given("a genuine repaired candidate whose original review evidence is retained separately")
      _with_episode() { episode =>
        val original = episode.originalReview()
        val originalresult = episode.completeRepairReview(original)
        episode.advance()
        episode.submitRepair(episode.repaired(episode.repairWork()))
        episode.advance()
        val fresh = episode.work(RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec)
        val accepted = episode.result(fresh, R.Result("accept", "Specification-owned fresh full review", Vector.empty),
          "specification-fresh-review", "specification-independent-reviewer")
        val before = episode.current().revision
        When("the new review attempts acceptance with missing evidence and then the old review's evidence reference")
        val missing = episode.submitC("submitNativeMergeReview", accepted)
        val old = episode.submitC("submitNativeMergeReview", accepted.copy(resultReference = originalresult.resultReference,
          evidence = originalresult.evidence))
        Then("neither evidence source accepts the new candidate or appends its result")
        missing.isSuccess shouldBe false
        old.isSuccess shouldBe false
        episode.current().revision shouldBe before
        When("fresh separately prepared specification review evidence admits only this actual new review")
        episode.reviewEvidence(fresh, accepted)
        read_value[V.RepositorySyncNativeMergeReviewSubmissionResult](take(episode.submitC("submitNativeMergeReview", accepted))).accepted shouldBe true
        Then("fresh acceptance remains before current separately authorized convergence effects")
        episode.current().currentProgression shouldBe Some(ProgressionReference("sync.ReviewAccepted"))
        val beforeadvance = episode.current().revision
        When("Advance attempts convergence without any specification effect grant")
        val response = episode.advanceC()
        Then("no commit/push or Terminal is inferred from review acceptance")
        response.isSuccess shouldBe false
        episode.current().revision shouldBe beforeadvance
        episode.stage("commit-intent") shouldBe None
        episode.text shouldBe _replacement
      }
    }
  }

  "C4 changed candidate check uncertainty" should afterWord(
    "in spec:repository-sync-native-merge-repair, example:C4, rules:R6"
  ) {
    "accept a passing check whose output contains NUL and issue the new review once" in {
      Given("a tracked ordinary SBT build whose repaired text prints NUL and exits normally")
      var saved = Option.empty[(Path, V.RepositorySyncStartInput, InstanceIdentity, String, String, String, V.RepositorySyncAdvanceResult, N.Stage)]
      _with_episode("intent-only") { episode =>
        episode.completeRepairReview(episode.originalReview())
        val namespace = "repair-" + episode.current().revision.value
        episode.advance()
        episode.submitRepair(episode.repaired(episode.repairWork()))
        When("separate Advance executes the fresh selected check")
        val output = episode.advance()
        val executions = Files.readString(episode.root.resolve("sbt-executions.txt"))
        Then("exit 0 with complete managed streams is a passing receipt")
        val receipts = episode.stage(N.candidateKey(namespace, "validation-result-2")).get.payload.validation.get.receipts
        receipts.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
        receipts.last.termination shouldBe "exited"
        receipts.last.exitCode shouldBe Some(0)
        receipts.last.managedSbt.map(_.stdoutComplete) shouldBe Some(true)
        episode.output(receipts.last)._1 should include("\u0000")
        episode.stage(N.candidateKey(namespace, "merge-validated")) should not be empty
        And("the independent review of the new candidate is issued without another check")
        output.review should not be empty
        episode.advance().review shouldBe output.review
        Files.readString(episode.root.resolve("sbt-executions.txt")) shouldBe executions
        saved = Some((episode.root, episode.input, episode.identity, namespace,
          episode.current().revision.value.toString, executions, output,
          episode.stage(N.candidateKey(namespace, "validation-result-2")).get))
      }
      val (root, input, identity, namespace, revision, executions, output, originalStage) = saved.get
      (1 to 2).foreach { _ =>
        _with_runtime_(root, "Conflict") { (owner, component, actor, prepare) =>
          val call = (operation: String, fields: List[Property]) => owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "RepositorySyncService", operation = operation, properties = fields), actor)
          val reopened = new Episode(root, input, call, prepare, Some(identity))
          val restored = reopened.stage(N.candidateKey(namespace, "validation-result-2")).get
          restored.record.revision shouldBe originalStage.record.revision
          restored.payload.indexTree shouldBe originalStage.payload.indexTree
          restored.payload.after shouldBe originalStage.payload.after
          restored.payload.validation shouldBe originalStage.payload.validation
          val retained = restored.payload.validation.get.receipts
          retained.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
          retained.last.exitCode shouldBe Some(0)
          reopened.advance().review shouldBe output.review
          reopened.current().revision.value.toString shouldBe revision
          Files.readString(root.resolve("sbt-executions.txt")) shouldBe executions
        }
      }
    }
    for (mode <- Vector("failed", "indeterminate")) {
      s"retain the actual $mode new check and never replay it or issue a new review" in {
        Given("a tracked ordinary SBT build whose actual resolved shared text passes and whose repaired text selects " + mode)
        var saved = Option.empty[(Path, V.RepositorySyncStartInput, InstanceIdentity, String, String, String, String, N.Stage)]
        _with_episode(mode) { episode =>
          episode.completeRepairReview(episode.originalReview())
          val revision = episode.current().revision
          val namespace = "repair-" + revision.value
          episode.advance()
          episode.submitRepair(episode.repaired(episode.repairWork()))
          When("separate Advance applies the replacement and executes the fresh selected check")
          val actual = episode.advanceC()
          val marker = episode.root.resolve("repaired-check-entered.txt")
          val entered = Files.readString(marker)
          val executions = Files.readString(episode.root.resolve("sbt-executions.txt"))
          val result = episode.stage(N.candidateKey(namespace, "validation-result-2"))
          Then("two actual external SBT entries retain the real failure or timeout before any new review")
          val pids = executions.linesIterator.map(_.toLong).toVector
          pids.size shouldBe 2
          pids.distinct shouldBe pids
          pids.last shouldBe entered.toLong
          pids.foreach { pid =>
            pid should be > 0L
            pid should not be ProcessHandle.current().pid()
          }
          val checkintent = episode.stage(N.candidateKey(namespace, "validation-intent-2")).get
          checkintent.payload.validation.get.receipts.map(_.identity) shouldBe Vector("index-local", "index-remote")
          val output = read_value[V.RepositorySyncAdvanceResult](take(actual))
          output.kind shouldBe "Wait"
          output.review shouldBe None
          episode.stage(N.candidateKey(namespace, "merge-validated")) shouldBe None
          val receipts = result.get.payload.validation.get.receipts
          receipts.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
          if (mode == "failed") {
            val (stdout, stderr) = episode.output(receipts.last)
            stdout should include("PRODUCT_CHECK_ENTERED " + episode.root.resolve("repository"))
            stdout should not include "PRODUCT_CHECK_PASSED"
            receipts.last.termination shouldBe "exited"
            receipts.last.exitCode shouldBe Some(1)
            (stdout + stderr) should include("actual repaired product input fails")
          } else {
            // The PID marker above proves the entry. A timed-out stream stays
            // incomplete, so its owner refuses it as diagnostic text.
            receipts.last.managedSbt.map(_.stdoutComplete) shouldBe Some(false)
            receipts.last.managedSbt.exists(_.stdoutBytes > 0L) shouldBe true
            receipts.last.termination shouldBe "timed-out"
            receipts.last.exitCode shouldBe None
          }
          val retained = episode.current().revision
          When("a later explicit Advance consumes the retained check boundary")
          val again = episode.advance()
          Then("the actual check PID markers and native revision remain unchanged and no review is issued")
          again.kind shouldBe "Wait"
          again.review shouldBe None
          episode.current().revision shouldBe retained
          Files.readString(marker) shouldBe entered
          Files.readString(episode.root.resolve("sbt-executions.txt")) shouldBe executions
          saved = Some((episode.root, episode.input, episode.identity, namespace,
            retained.value.toString, executions, entered, result.get))
        }
        val (root, input, identity, namespace, revision, executions, entered, originalStage) = saved.get
        (1 to 2).foreach { _ =>
          _with_runtime_(root, "Conflict") { (owner, component, actor, prepare) =>
            val call = (operation: String, fields: List[Property]) => owner.executeOperationResponseInContext(
              Request.of(component = component.name, service = "RepositorySyncService", operation = operation, properties = fields), actor)
            val reopened = new Episode(root, input, call, prepare, Some(identity))
            val restored = reopened.stage(N.candidateKey(namespace, "validation-result-2")).get
            restored.record.revision shouldBe originalStage.record.revision
            restored.payload.indexTree shouldBe originalStage.payload.indexTree
            restored.payload.after shouldBe originalStage.payload.after
            restored.payload.validation shouldBe originalStage.payload.validation
            val receipts = restored.payload.validation.get.receipts
            receipts.map(_.identity) shouldBe Vector("index-local", "index-remote", "test")
            receipts.last.termination shouldBe (if (mode == "failed") "exited" else "timed-out")
            receipts.last.exitCode shouldBe (if (mode == "failed") Some(1) else None)
            val replay = reopened.advance()
            replay.kind shouldBe "Wait"
            replay.review shouldBe None
            reopened.current().revision.value.toString shouldBe revision
            Files.readString(root.resolve("repaired-check-entered.txt")) shouldBe entered
            Files.readString(root.resolve("sbt-executions.txt")) shouldBe executions
          }
        }
      }
    }
  }
}
