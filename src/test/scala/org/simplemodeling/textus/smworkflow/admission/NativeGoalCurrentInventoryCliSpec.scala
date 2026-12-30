package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardOpenOption}
import java.sql.DriverManager
import java.time.Instant
import org.goldenport.Consequence
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.cncf.subsystem.GenericSubsystemDescriptor
import org.goldenport.record.{Record, RecordPresentable}
import org.goldenport.record.io.RecordDecoder
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import NativeWorkflowCliFixture as F
import GoalPhasePlanRevision as R
import GoalPhaseCurrentInventoryContinuation as C
import GoalPhaseAcceptanceBoundary as A
import GoalPhaseNativeWork as S
import SplitPhaseExplicitPartitionFixture.take

/** Small isolated normal host, actual native Operations, ordinary Compile/Test
  * and Git closure. All semantic/review/closure inputs are specification-owned.
  * The same scenario uses the selected installed command without source fallback.
  * @since   Nov.  3, 2026
  * @version Nov. 28, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
class NativeGoalCurrentInventoryCliSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  protected def isolated_review_inventory: Boolean = false
  protected def isolated_human_inventory: Boolean = false
  protected def isolated_review_inventory_adoption: Boolean = false
  protected def isolated_mixed_inventory: Boolean = false
  private val _source = "src/main/scala/NeededInventory.scala"
  private val _added = Vector("build.sbt", _source)
  override protected def goal_selected_paths(goal: ThreeWorkflowRuntimeParameters.Goal): Vector[Vector[String]] =
    if (goal.candidatePaths == Vector("value.txt", "docs/phase.md") &&
        goal.closure.programs.map(_.step) == Vector("step-1", "step-2"))
      Vector(goal.candidatePaths, Vector("docs/phase.md"))
    else super.goal_selected_paths(goal)
  private def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)
  private def _read(path: Path): Json = parse(Files.readString(path, UTF_8)).toOption.get
  private def _normal(scenario: F.Scenario): Unit = {
    val path = scenario.root.resolve(".textus/config.json")
    Files.writeString(path, _read(path).mapObject(_.remove("sm-workflow.runtime.definition")
      .add("textus.assembly.descriptor", Json.fromString(scenario.root.resolve(".textus/assembly.yaml").toString))).noSpaces, UTF_8)
  }
  private def _fresh(name: String, normal: Boolean = true, configured: Boolean = false,
    paths: Option[Vector[String]] = None, acceptance: Option[A.Adoption] = None): F.Scenario = {
    val scenario = F.fresh(name, sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable), repairContinuation = true,
      selectedGoalPaths = paths, acceptance = acceptance, bootstrapSelectedInput = paths.isEmpty)
    scenario.selectOfflineAiRuntime(isolateHome = true)
    // The actual packaged normal repository profile supports runtime selections;
    // initial setup adds only the selected ordinary Test effect and its grants.
    val path = scenario.root.resolve(".textus/config.json")
    val config = _read(path)
    val descriptor = take(GenericSubsystemDescriptor.loadComponentArchive(Path.of("src/main/car").toAbsolutePath))
    val template = parse(descriptor.config("textus.subsystem.process-execution.plan")).toOption.get
    val values = Map("runtime.root" -> scenario.root.resolve("repository").toString, "runtime.parent" -> scenario.root.toString,
      "repository.root" -> scenario.root.resolve("repository").toString, "git.branch" -> "main",
      "git.remote" -> "origin", "git.remote-branch" -> "main", "git.endpoint" -> scenario.root.resolve("upstream.git").toString,
      "git.user-name" -> "Fixture", "git.user-email" -> "fixture@example.invalid",
      "environment.path" -> "/usr/bin:/bin", "environment.java-home" -> "", "environment.ssh-auth-sock" -> "")
    def _expand_(value: Json): Json = value.mapString(text => values.foldLeft(text) { case (prior, (key, value)) =>
      prior.replace("${" + key + "}", value) }).mapArray(_.map(_expand_)).mapObject(_.mapValues(_expand_))
    def _array_(value: Json, key: String): Vector[Json] = value.hcursor.get[Vector[Json]](key).toOption.get
    val selected = _expand_(template)
    val sbt = TypedSbtHostPlanFixture.plan(scenario.root, TypedSbtHostPlanFixture.normalExecutable, Vector(1),
      operation = SbtOperation.Test)
    val removedcapabilities = _array_(selected, "sbtPrograms").map(_.hcursor.get[Json]("capability").toOption.get).toSet
    val grants = _array_(selected, "grants").map { grant =>
      val owner = grant.hcursor.get[String]("componentId").toOption.get
      val capabilities = _array_(grant, "capabilities").filterNot(removedcapabilities)
      val added = _array_(sbt, "grants").filter(_.hcursor.get[String]("componentId").contains(owner))
        .flatMap(_array_(_, "capabilities"))
      grant.mapObject(_.add("capabilities", Json.fromValues((capabilities ++ added).distinct)))
    }
    // Replacing product SBT declarations must retain the existing evidence
    // binding that F.fresh already created for public prepared-import storage.
    val original = parse(config.hcursor.get[String]("textus.subsystem.process-execution.plan").toOption.get).toOption.get
    val evidence = parse(config.hcursor.get[String](CommonEvidence.declaration.name).toOption.get).toOption.get
    val evidenceworkspace = evidence.hcursor.get[String]("workspaceIdentity").toOption.get
    val evidenceworkspaces = _array_(original, "workspaces").filter(_.hcursor.get[String]("identity").contains(evidenceworkspace))
    val evidencegrants = _array_(original, "workspaceGrants").filter(row =>
      row.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name) &&
        row.hcursor.get[String]("workspaceId").contains(evidenceworkspace) &&
        row.hcursor.get[String]("access").contains("manage"))
    val process = selected.mapObject(_.add("sbtPrograms", Json.fromValues(_array_(sbt, "sbtPrograms")))
      .add("workspaces", Json.fromValues((_array_(selected, "workspaces") ++ _array_(sbt, "workspaces") ++ evidenceworkspaces).distinct))
      .add("workspaceGrants", Json.fromValues((_array_(selected, "workspaceGrants") ++ _array_(sbt, "workspaceGrants") ++ evidencegrants).distinct))
      .add("grants", Json.fromValues(grants)))
    Files.writeString(path, config.mapObject(_.add("textus.subsystem.process-execution.plan",
       Json.fromString(Phase69ConfiguredRepositoryFixture.withInitializationSources(process).noSpaces))
      .add("textus.subsystem.process-execution.packaged-scala-tools", Json.fromString("[]"))
      .add("textus.ai.profile", Json.fromString("codex-cli"))
      .add("textus.ai.bounded-task.openai", Json.False)
      .add("textus.ai.bounded-task.local-ollama", Json.False)
      .add("textus.assembly.descriptor",
      Json.fromString(scenario.root.resolve(".textus/assembly.yaml").toString))).noSpaces, UTF_8)
    if (configured) Files.writeString(path, _read(path).mapObject(_.add(A.declaration.name,
      Json.fromString(Json.obj("schemaVersion" -> Json.fromString(A.schemaVersion), "conditions" -> Json.arr(
        Json.obj("identity" -> Json.fromString("behavior"), "scope" -> Json.fromString("all"),
          "required" -> Json.fromBoolean(true), "description" -> Json.fromString("Implement the same selected product")))).noSpaces))).noSpaces, UTF_8)
    if (normal) _normal(scenario)
    scenario
  }
  private def _start(scenario: F.Scenario): Path = {
    val task = scenario.ownTask("current-inventory")
    scenario.retain(task, scenario.start().business[V.GoalPhaseStartResult])
    task
  }
  private def _advance(scenario: F.Scenario, task: Path): V.GoalPhaseAdvanceResult =
    _advance(scenario, scenario.advance(task))

  private def _observed_resource(result: F.Result): String =
    result.business[V.GoalPhaseAdvanceResult].retainedWork.map(_.resource)
      .getOrElse(result.invocation.stdout.toUri.toASCIIString)

  /** Keep the original invocation when its log is also a public evidence input. */
  private def _advance(scenario: F.Scenario, result: F.Result): V.GoalPhaseAdvanceResult = {
    val control = result.business[V.GoalPhaseAdvanceResult]
    val work = control.retainedWork match {
      case None => control.toRecord()
      case Some(reference) =>
        val retained = scenario.readRetainedWork(reference).business[V.WorkflowRetainedWorkReadResult]
        retained.availability shouldBe "available"
        retained.reference shouldBe reference
        reference.sessionId shouldBe control.submitSessionId.getOrElse(control.sessionId)
        val detail = take(V.GoalPhaseAdvanceResult.createC(retained.response))
        detail.sessionId shouldBe control.sessionId
        detail.kind shouldBe control.kind
        detail.submitOperation shouldBe control.submitOperation
        detail.submitSessionId shouldBe control.submitSessionId
        detail.resultType shouldBe control.resultType
        detail.issuedWorkContext shouldBe control.issuedWorkContext
        detail.repairProgress shouldBe control.repairProgress
        detail.issuedWorkContext.foreach { context =>
          context.runId shouldBe reference.sessionId
          context.continuationId shouldBe reference.identity
          context.expectedRevision shouldBe reference.revision
          context.completionOperation.getString("operation") shouldBe Some(reference.completionOperation)
        }
        retained.response
    }
    val complete = control.retainedMaterials.foldLeft(work) { (prior, field) =>
      val retained = scenario.readRetainedSnapshot(field.reference).business[V.WorkflowRetainedSnapshotReadResult]
      retained.availability shouldBe "available"
      retained.reference shouldBe field.reference
      val overlay = control.controlSummary.flatMap(_.getRecord(field.fieldName)).getOrElse(Record.empty)
      val material = Record.createFull(retained.material.fields.filterNot(value => overlay.getAny(value.key).nonEmpty)
        .map(value => value.key -> value.value.single)) ++ overlay
      Record.createFull(prior.fields.filterNot(_.key == field.fieldName)
        .map(value => value.key -> value.value.single)) ++ Record.data(field.fieldName -> material)
    }
    take(V.GoalPhaseAdvanceResult.createC(complete))
  }

  private def _proposal(scenario: F.Scenario): R.Proposal = R.Proposal("needed-inventory", "1",
    "SPECIFICATION-OWNED: the retained product requires its existing build definition and one concrete new compiled source",
    scenario.plan.copy(revision = "inventory-2", steps = scenario.plan.steps.updated(0,
      scenario.plan.steps.head.copy(ownedPaths = scenario.plan.steps.head.ownedPaths ++ _added))))
  private def _result(outcome: String, proposal: Option[R.Proposal] = None): V.GoalPhaseWorkResult =
    V.GoalPhaseWorkResult(outcome, "SPECIFICATION-OWNED " + outcome, Vector.empty,
      None, None, None, R.publicProposal(proposal), None, None, None, None,
      dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
  private val _findings = Vector("SPECIFICATION-OWNED: the existing build and new source are required for the selected product",
    "SPECIFICATION-OWNED: implementation and its validation remain incomplete")
  private def _configuredResult(outcome: String, proposal: Option[R.Proposal] = None): V.GoalPhaseWorkResult =
    _result(outcome, proposal).copy(findings = if (outcome == "decision-needed") _findings else Vector.empty,
      acceptance = A.publicReport(Some(A.Report(Vector(A.Observation("behavior",
        if (outcome == "decision-needed") "unsatisfied" else "satisfied",
        if (outcome == "decision-needed") "Required product behavior is not yet validated" else "The selected product behavior was observed")),
        Vector("SPECIFICATION-OWNED observations; inventory continuation does not accept this report")))))
  private def _submit(scenario: F.Scenario, work: V.GoalPhaseAdvanceResult,
    result: V.GoalPhaseWorkResult, name: String): F.Result = scenario.call("command", work.submitOperation.get,
      Vector("--sessionId", work.submitSessionId.get, "--result", _json(result), "--resultReference",
        _json(V.WorkflowArtifactReference(name, "1"))))
  private def _file(scenario: F.Scenario, name: String, value: RecordPresentable): String = {
    val path = scenario.root.resolve(name + ".json")
    Files.writeString(path, _json(value), UTF_8, StandardOpenOption.CREATE_NEW)
    path.toUri.toASCIIString
  }
  /** Read-only retained envelopes provide provenance evidence, never fixture input. */
  private def _stored(scenario: F.Scenario): Vector[String] = {
    val connection = DriverManager.getConnection("jdbc:sqlite:" + scenario.root.resolve("workflow.sqlite").toUri.toASCIIString + "?mode=ro")
    try {
      val statement = connection.createStatement()
      try {
        val tables = statement.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")
        val names = Vector.newBuilder[String]
        try { while (tables.next()) names += tables.getString(1) } finally tables.close()
        names.result().flatMap { name =>
          val rows = statement.executeQuery("SELECT * FROM \"" + name.replace("\"", "\"\"") + "\"")
          val values = Vector.newBuilder[String]
          try { while (rows.next()) (1 to rows.getMetaData.getColumnCount).foreach { column =>
            Option(rows.getString(column)).filter(_.startsWith("cncf.workflow-json.v1:")).foreach(values += _)
          } } finally rows.close()
          values.result()
        }
      } finally statement.close()
    } finally connection.close()
  }
  /** The existing native acknowledgement hook interrupts after durable intent,
    * before its result. Production state is written only by the public Operation.
    */
  private def _unobservedStage(scenario: F.Scenario, session: String): Unit = {
    val config = scenario.root.resolve(".textus/config.json")
    val assembly = scenario.root.resolve(".textus/assembly.yaml")
    val configBytes = Files.readAllBytes(config)
    val assemblyBytes = Files.readAllBytes(assembly)
    val parameters = _read(config).asObject.get.toVector.map { (key, value) => key -> value.asString.getOrElse(value.noSpaces) }.toMap
    val point = "goal-candidate-prepared:value.txt"
    var observed = false
    val acknowledgement: String => Consequence[Unit] = current =>
      if (current == point) { observed = true; Consequence.stateConflict("SPECIFICATION-OWNED interruption after durable stage intent") }
      else Consequence.unit
    try _with_runtime_(scenario.root, "Goal", Some(scenario.host), hostParameters = parameters,
      goalAcknowledgement = Some(acknowledgement), componentInstance = "default") { (owner, component, actor, _) =>
      val result = owner.executeOperationResponseInContext(Request.of(component = component.name,
        service = "GoalPhaseService", operation = "advanceGoalPhase", properties = NativeWorkflowOperationInputFixture.advance(session)), actor)
      result.isSuccess shouldBe false
      observed shouldBe true
    } finally {
      Files.write(config, configBytes)
      Files.write(assembly, assemblyBytes)
    }
  }

  if (!isolated_review_inventory && !isolated_human_inventory && !isolated_review_inventory_adoption &&
      !isolated_mixed_inventory)
    "AUTO-FILE-GP ordinary native and installed current inventory" should afterWord(
    "in spec:goal-phase-current-inventory-continuation, example:E1, rules:R1,R2,R3,R4, phase:AUTO-FILE-GP-01") {
    "append an existing unchanged file and new source without Human and retain them through checks review and actual Step closure" in {
      Given("docs/spec/goal-phase-current-inventory-continuation.md R1–R3 E1: one small isolated normal host and specification-owned semantic inputs")
      val scenario = _fresh("auto-file-gp-native", configured = true)
      val task = _start(scenario)
      val original = _advance(scenario, task)
      val repository = Path.of(scenario.host.target.root)
      val build = Files.readString(repository.resolve("build.sbt"), UTF_8)
      val proposal = _proposal(scenario)
      Files.exists(repository.resolve(_source)) shouldBe false
      When("the actual issued implementation submits its concrete inventory-only proposal and ordinary Advance evaluates it")
      val inventoryResult = _configuredResult("decision-needed", Some(proposal))
      _submit(scenario, original, inventoryResult.copy(acceptance = None), "missing-required-report").exitCode should not be 0
      _advance(scenario, task) shouldBe original
      _submit(scenario, original, inventoryResult, "actual-inventory-source")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val old = _stored(scenario)
      val continued = _advance(scenario, task)
      Then("the same Session issues the current implementation under the appended inventory without a fresh Human grant")
      continued.kind shouldBe "Request"
      continued.human shouldBe None
      continued.work.get.kind shouldBe "ImplementStep"
      continued.sessionId shouldBe original.sessionId
      continued.work.get.stepIdentity shouldBe original.work.get.stepIdentity
      continued.work.get.originalBase shouldBe original.work.get.originalBase
      continued.work.get.completed shouldBe original.work.get.completed
      continued.repairProgress shouldBe original.repairProgress
      continued.work.get.selectedPlan shouldBe original.work.get.selectedPlan.copy(revision = "inventory-2",
        steps = original.work.get.selectedPlan.steps.updated(0, original.work.get.selectedPlan.steps.head.copy(
          ownedPaths = original.work.get.selectedPlan.steps.head.ownedPaths ++ _added)))
      Files.readString(repository.resolve("build.sbt"), UTF_8) shouldBe build
      _advance(scenario, task) shouldBe continued
      val retained = _stored(scenario)
      val semantic = old.filter(value => value.contains("actual-inventory-source") &&
        value.contains("sm-workflow.goal-phase-native-work-result.v1"))
      semantic should not be empty
      semantic.foreach(value => retained should contain(value))
      retained.exists(_.contains(C.decision)) shouldBe true
      retained.exists(_.contains(C.causation)) shouldBe true
      retained.exists(_.contains("actual-inventory-source")) shouldBe true
      _findings.foreach(finding => retained.exists(_.contains(finding)) shouldBe true)
      retained.exists(_.contains("Required product behavior is not yet validated")) shouldBe true
      retained.exists(_.contains(":ordered-human:")) shouldBe false

      Given("the actual appended source and product change, with no new host file registration")
      Files.createDirectories(repository.resolve(_source).getParent)
      Files.writeString(repository.resolve(_source), "object NeededInventory { val value = 42 }\n", UTF_8)
      Files.writeString(repository.resolve("value.txt"), "expected\n", UTF_8)
      When("ordinary Submit and Advance stage the actual candidate and execute the selected native Test")
      _submit(scenario, continued, _configuredResult("completed"), "inventory-implementation")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val checked = scenario.advance(task)
      val review = _advance(scenario, checked)
      Then("native independent review receives the appended Plan, concrete source diff and actual successful checks")
      review.work.get.kind shouldBe "ReviewStep"
      review.work.get.selectedPlan shouldBe continued.work.get.selectedPlan
      review.work.get.review.get.toString should include(_source)
      review.work.get.review.get.checks.head.exitCode shouldBe Some(0)
      review.work.get.review.get.checks.head.sbt.get.outcome shouldBe "succeeded"
      _advance(scenario, task) shouldBe review

      Given("separate specification-owned independent review evidence for this exact actual candidate")
      val result = _configuredResult("accept")
      val reference = V.WorkflowArtifactReference("inventory-independent-review", "1")
      val execution = V.WorkflowExecutionEvidence(Vector(reference), Some("specification-independent-reviewer"), None, None)
      val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review",
        _observed_resource(checked), _file(scenario, "review-result", result),
        _file(scenario, "review-reference", reference), _file(scenario, "review-execution", execution),
        "normal-development-host", Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", None).toRecord())
      scenario.selectPreparedImport(prepared)
      When("the ordinary review Submit and subsequent closure receive their separately prepared native evidence")
      scenario.call("command", review.submitOperation.get, Vector("--sessionId", review.submitSessionId.get,
        "--result", _json(result), "--resultReference", _json(reference), "--executionEvidence", _json(execution)))
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val waiting = scenario.advance(task)
      _advance(scenario, waiting).authorityContext.get.purpose shouldBe NativeExternalEvidence.Purpose.StepClosure.identity
      val authority = scenario.prepareHostInput("prepareAuthority", V.WorkflowAuthorityPreparationInput(
        _observed_resource(waiting), _file(scenario, "step-authority", V.WorkflowArtifactReference("inventory-step-authority", "1")),
        "participant", "normal-development-host", Instant.now().minusSeconds(60).toString,
        "entity:smworkflow.cli.host_evidence").toRecord())
      scenario.selectPreparedImport(authority)
      val next = _advance(scenario, task)
      Then("a real scoped Step commit contains the new source and the next Step retains original base and repair accounting")
      next.work.get.kind shouldBe "ImplementStep"
      next.work.get.stepIdentity shouldBe Some("step-2")
      next.work.get.originalBase shouldBe original.work.get.originalBase
      next.work.get.completed.size shouldBe 1
      next.work.get.completed.head.commit.identity shouldBe scenario.candidateHead
      next.work.get.completed.head.commit.parent shouldBe original.work.get.originalBase.head
      next.repairProgress shouldBe original.repairProgress
      Files.readString(repository.resolve(_source), UTF_8) should include("value = 42")
      val repeated = _advance(scenario, task)
      // The one-time commit-hygiene note is presentation; every business field stays exact.
      repeated.copy(message = next.message) shouldBe next
      scenario.candidateHead shouldBe next.work.get.completed.head.commit.identity

      Given("the completed first Step and an accepted inventory proposal for the remaining Step reusing its revision")
      val secondPlan = next.work.get.selectedPlan
      val internalplan = _proposal(scenario).plan
      val secondProposal = R.Proposal("second-inventory", "1", "SPECIFICATION-OWNED second Step needs one source",
        internalplan.copy(steps = internalplan.steps.updated(1,
          internalplan.steps(1).copy(ownedPaths = internalplan.steps(1).ownedPaths :+ "src/SecondNeeded.scala"))))
      secondProposal.plan.revision shouldBe secondPlan.revision
      val secondResult = _configuredResult("decision-needed", Some(secondProposal))
      When("the accepted repeated revision passes normal host path expansion and coverage before native target capture")
      _submit(scenario, next, secondResult, "second-colliding-inventory")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val acceptedSecond = _stored(scenario)
      val originalSecondResult = acceptedSecond.filter(value => value.contains("second-colliding-inventory") &&
        value.contains("sm-workflow.goal-phase-native-work-result.v1"))
      originalSecondResult should not be empty
      val secondContinued = _advance(scenario, task)
      Then("the original base, accepted commit chain, duties and prior history survive subsequent reentry")
      secondContinued.kind shouldBe "Request"
      secondContinued.human shouldBe None
      secondContinued.work.get.stepIdentity shouldBe next.work.get.stepIdentity
      secondContinued.work.get.originalBase shouldBe original.work.get.originalBase
      secondContinued.work.get.completed shouldBe next.work.get.completed
      secondContinued.repairProgress shouldBe next.repairProgress
      secondContinued.work.get.selectedPlan.revision should not be secondPlan.revision
      secondContinued.work.get.selectedPlan shouldBe secondPlan.copy(revision = secondContinued.work.get.selectedPlan.revision,
        steps = secondPlan.steps.updated(1, secondPlan.steps(1).copy(
          ownedPaths = secondPlan.steps(1).ownedPaths :+ "src/SecondNeeded.scala")))
      val restored = _stored(scenario)
      originalSecondResult.foreach(value => restored should contain(value))
      restored.exists(value => value.contains("revisionCorrection") && value.contains(secondPlan.revision) &&
        value.contains(secondContinued.work.get.selectedPlan.revision)) shouldBe true
      restored.exists(_.contains("second-colliding-inventory")) shouldBe true
      restored.exists(_.contains(":ordered-human:")) shouldBe false
      _advance(scenario, task) shouldBe secondContinued
    }

    "retain a purpose concern as Human and supersede only a proven unanswered inventory question without an answer" in {
      Given("docs/spec/goal-phase-current-inventory-continuation.md R3,R4 E2: an explicit purpose revision in a small normal host")
      val concern = _fresh("auto-file-gp-concern", configured = true)
      val task = _start(concern)
      val initial = _advance(concern, task)
      val purpose = R.Proposal("actual-purpose-concern", "1", "SPECIFICATION-OWNED unresolved product purpose",
        concern.plan.copy(revision = "purpose-2", steps = concern.plan.steps.updated(0,
          concern.plan.steps.head.copy(purpose = "Implement a different product requirement"))))
      When("the authentic semantic completion changes the product purpose")
      _submit(concern, initial, _configuredResult("decision-needed", Some(purpose)), "purpose-source")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val question = _advance(concern, task)
      Then("the real judgment remains an unanswered ordinary Human question")
      question.kind shouldBe "Human"
      _advance(concern, task) shouldBe question
      _stored(concern).exists(_.contains(C.decision)) shouldBe false

      Given("an unconfigured current implementation reporting a concrete inventory proposal with descriptive findings")
      val mixed = _fresh("auto-file-gp-mixed-finding")
      val mixedtask = _start(mixed)
      val mixedwork = _advance(mixed, mixedtask)
      val mixedresult = _result("decision-needed", Some(_proposal(mixed))).copy(
        findings = Vector("SPECIFICATION-OWNED the source addition needs the existing build definition"))
      val invalidproposal = mixedresult.planRevision.map(record =>
        Record.createFull(record.fields.filterNot(_.key == "reason").map(field => field.key -> field.value.single)))
      val rejected = _submit(mixed, mixedwork, mixedresult.copy(planRevision = invalidproposal), "missing-inventory-reason")
      rejected.exitCode should not be 0
      rejected.invocation.logs should include ("planRevision.reason")
      _advance(mixed, mixedtask) shouldBe mixedwork
      When("ordinary semantic Submit retains the complete result and Advance considers automatic inventory")
      _submit(mixed, mixedwork, mixedresult, "mixed-inventory-finding-source")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val continuedfinding = _advance(mixed, mixedtask)
      Then("the same Step continues automatically and the original findings remain in history")
      continuedfinding.work.map(_.kind) shouldBe Some("ImplementStep")
      continuedfinding.human shouldBe None
      continuedfinding.work.get.selectedPlan.steps.head.ownedPaths shouldBe mixed.plan.steps.head.ownedPaths ++ _added
      _advance(mixed, mixedtask) shouldBe continuedfinding
      val mixedstored = _stored(mixed)
      mixedstored.exists(_.contains("mixed-inventory-finding-source")) shouldBe true
      mixedstored.exists(_.contains(mixedresult.findings.head)) shouldBe true
      mixedstored.exists(_.contains(C.decision)) shouldBe true
      mixedstored.exists(_.contains(C.humanCausation)) shouldBe false

      Given("an actual fixed host with a missing literal capability which has already issued a file-only question")
      val pending = _fresh("auto-file-gp-unanswered", normal = false, configured = true)
      val pendingtask = _start(pending)
      val work = _advance(pending, pendingtask)
      _submit(pending, work, _configuredResult("decision-needed", Some(_proposal(pending))), "unanswered-inventory-source")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val unanswered = _advance(pending, pendingtask)
      unanswered.kind shouldBe "Human"
      val old = _stored(pending)
      When("normal standard composition admits invocation-local inventory under the original purpose")
      _normal(pending)
      val staleDescription = pending.call("command", GoalPhaseRemainingPlanAdoption.describeOperation, Vector("--input",
        _json(V.GoalPhaseRemainingPlanDescriptionInput(work.sessionId, R.publicProposal(Some(_proposal(pending))).get))))
        .business[V.GoalPhaseRemainingPlanDescriptionResult]
      val continued = _advance(pending, pendingtask)
      Then("native supersession retains the actual question and source result without manufacturing a Human answer")
      continued.work.get.kind shouldBe "ImplementStep"
      continued.human shouldBe None
      continued.work.get.selectedPlan.steps.head.ownedPaths shouldBe work.work.get.selectedPlan.steps.head.ownedPaths ++ _added
      continued.work.get.originalBase shouldBe work.work.get.originalBase
      continued.repairProgress shouldBe work.repairProgress
      _advance(pending, pendingtask) shouldBe continued
      val retained = _stored(pending)
      val semantic = old.filter(value => value.contains("unanswered-inventory-source") &&
        value.contains("sm-workflow.goal-phase-native-work-result.v1"))
      semantic should not be empty
      semantic.foreach(value => retained should contain(value))
      _findings.foreach(finding => retained.exists(_.contains(finding)) shouldBe true)
      retained.exists(_.contains("Required product behavior is not yet validated")) shouldBe true
      retained.exists(_.contains(C.humanCausation)) shouldBe true
      retained.exists(_.contains(C.decision)) shouldBe true
      retained.exists(_.contains("AdoptPlanRevision\",\"rationale")) shouldBe false
      When("the old public remaining-Plan target is used after the actual native question has been superseded")
      val stale = pending.call("command", GoalPhaseRemainingPlanAdoption.adoptionOperation, Vector("--input",
        _json(V.GoalPhaseRemainingPlanAdoptionInput(work.sessionId, staleDescription.target,
          R.publicProposal(Some(_proposal(pending))).get, "SPECIFICATION-OWNED deliberately stale target; no Human consent claimed",
          V.WorkflowArtifactReference("stale-inventory-target", "1")))))
      Then("the retired target cannot change the current work or manufacture an answer")
      stale.exitCode should not be 0
      _advance(pending, pendingtask) shouldBe continued
    }

    "retain progressing actual Repair observations and refuse stale or foreign work while pending work has no completion" in {
      Given("docs/spec/goal-phase-current-inventory-continuation.md R2,R3: a configured native host with an actual incomplete semantic assignment")
      val scenario = _fresh("auto-file-gp-repair", configured = true)
      val task = _start(scenario)
      val original = _advance(scenario, task)
      When("Advance has no completion observation, including when an external worker's progress is unreported")
      val pending = _advance(scenario, task)
      Then("the same pending work remains pending; no live/unknown worker outcome is inferred or adopted")
      pending shouldBe original
      _stored(scenario).exists(_.contains(C.decision)) shouldBe false

      Given("another authenticated owner using the same synthetic Session")
      val assembly = scenario.root.resolve(".textus/assembly.yaml")
      val normal = Files.readString(assembly, UTF_8)
      Files.writeString(assembly, normal.replace("id: participant", "id: foreign-participant"), UTF_8)
      When("the foreign owner calls the normal public Advance")
      val foreign = try scenario.advance(task) finally Files.writeString(assembly, normal, UTF_8)
      Then("ownership is refused and the original owner's current work remains exact")
      foreign.exitCode should not be 0
      _advance(scenario, task) shouldBe original

      Given("a specification-owned candidate with successful checks and an actual independent Review requiring Repair")
      Files.writeString(Path.of(scenario.host.target.root).resolve("value.txt"), "expected\n", UTF_8)
      _submit(scenario, original, _configuredResult("completed"), "actual-repair-initial")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val checked = scenario.advance(task)
      val review = _advance(scenario, checked)
      review.work.get.kind shouldBe "ReviewStep"
      val reviewResult = _configuredResult("decision-needed").copy(outcome = "repair",
        findings = Vector("Required product behavior is not yet validated"))
      val reviewReference = V.WorkflowArtifactReference("actual-repair-origin-review", "1")
      val execution = V.WorkflowExecutionEvidence(Vector(reviewReference), Some("specification-independent-reviewer"), None, None)
      val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review",
        _observed_resource(checked), _file(scenario, "repair-review-result", reviewResult),
        _file(scenario, "repair-review-reference", reviewReference), _file(scenario, "repair-review-execution", execution),
        "normal-development-host", Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", None).toRecord())
      scenario.selectPreparedImport(prepared)
      scenario.call("command", review.submitOperation.get, Vector("--sessionId", review.submitSessionId.get,
        "--result", _json(reviewResult), "--resultReference", _json(reviewReference), "--executionEvidence", _json(execution)))
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val repair = _advance(scenario, task)
      repair.work.get.kind shouldBe "RepairStep"
      repair.work.get.review should not be empty
      val assigned = repair.work.get.issues.get.issues.filter(issue => issue.repository == repair.work.get.selectedPlan.repository &&
        issue.step == repair.work.get.stepIdentity.get && issue.status != "RESOLVED" && issue.status != "DECLINED")
      assigned should not be empty
      val progressing = GoalPhaseFixAssessment.Report(GoalPhaseFixAssessment.Change("STANDARD_LOGIC", Vector("selected-product"),
        false, false, "SPECIFICATION-OWNED same-purpose repair", false, false),
        GoalPhaseFixAssessment.Convergence("PROGRESSING", "HIGH", "SPECIFICATION-OWNED inventory permits the existing correction"))
      val proposal = _proposal(scenario).copy(plan = _proposal(scenario).plan.copy(revision = repair.work.get.selectedPlan.revision))
      val result = _configuredResult("decision-needed", Some(proposal)).copy(
        fixAssessment = GoalPhaseFixAssessment.publicReport(Some(progressing)),
        issueReport = Some(V.GoalPhaseIssueReport(assigned.map(issue => V.GoalPhaseIssueDisposition(issue.identity,
          "BLOCKED", "SPECIFICATION-OWNED existing issue remains unresolved while needed files are supplied", None)), Vector.empty)))
      When("the actual Repair returns its required report, descriptive findings, retained BLOCKED issues and progressing metadata")
      _submit(scenario, repair, result, "actual-progressing-inventory")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val continued = _advance(scenario, task)
      Then("native continuation retains all original evidence and accounting without accepting or resolving the repair")
      continued.work.get.kind shouldBe "ImplementStep"
      continued.human shouldBe None
      continued.work.get.selectedPlan.revision should not be repair.work.get.selectedPlan.revision
      continued.work.get.selectedPlan.steps.head.ownedPaths shouldBe original.work.get.selectedPlan.steps.head.ownedPaths ++ _added
      continued.work.get.originalBase shouldBe original.work.get.originalBase
      continued.repairProgress shouldBe repair.repairProgress
      assigned.foreach(issue => continued.work.get.issues.get.issues.find(_.identity == issue.identity).get.status shouldBe issue.status)
      val stored = _stored(scenario)
      stored.exists(_.contains("actual-progressing-inventory")) shouldBe true
      stored.exists(_.contains("actual-repair-origin-review")) shouldBe true
      stored.exists(_.contains("revisionCorrection")) shouldBe true
      stored.exists(_.contains(progressing.convergence.rationale)) shouldBe true
      stored.exists(_.contains("PROGRESSING")) shouldBe true
      _findings.foreach(finding => stored.exists(_.contains(finding)) shouldBe true)

      _advance(scenario, task) shouldBe continued
    }

    "hold an actual unobserved stage intent without interpreting it as a completed inventory source" in {
      Given("docs/spec/goal-phase-current-inventory-continuation.md R3: configured acceptance and a native durable stage intent without its result")
      val scenario = _fresh("auto-file-gp-unknown", configured = true)
      val task = _start(scenario)
      val original = _advance(scenario, task)
      Files.writeString(Path.of(scenario.host.target.root).resolve("value.txt"), "expected\n", UTF_8)
      _submit(scenario, original, _configuredResult("completed"), "unknown-stage-implementation")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      _unobservedStage(scenario, original.sessionId)
      val before = _stored(scenario)
      before.exists(_.contains("ordered-candidate:stage-intent-0")) shouldBe true
      before.exists(_.contains("ordered-candidate:stage-result-0")) shouldBe false
      When("normal public Advance reopens an effect whose result and termination remain unknown to the runtime")
      val waiting = _advance(scenario, task)
      Then("it waits without adopting an inventory, replaying a stage or claiming that an external process ended")
      waiting.kind shouldBe "Wait"
      _advance(scenario, task) shouldBe waiting
      val after = _stored(scenario)
      after.exists(_.contains("ordered-candidate:stage-result-0")) shouldBe false
      after.exists(_.contains(C.decision)) shouldBe false
      before.foreach(value => after should contain(value))
    }
  }

  if (isolated_review_inventory_adoption) "Review Decision inventory adoption" should {
    "append 38 paths without spending a repair and resume the current Step once through the normal host" in {
      Given("a completed predecessor, a checked current Step, and twenty-four adopted Phase conditions")
      val paths = Vector("value.txt", "docs/phase.md") ++ (1 to 93).map(n => s"src/main/scala/Existing$n.scala")
      val added = paths.slice(2, 12) ++ (1 to 28).map(n => s"src/main/scala/Needed$n.scala")
      val conditions = (1 to 24).map(n => A.Condition(s"phase-$n", "phase", true, s"Retain condition $n")).toVector
      val scenario = _fresh("review-decision-inventory", paths = Some(paths),
        acceptance = Some(A.Adoption("Preserve the selected implementation", conditions)))
      val plan = scenario.plan.copy(steps = scenario.plan.steps.updated(1,
        scenario.plan.steps(1).copy(dependencies = Vector("step-1"))))
      Files.writeString(scenario.root.resolve("goal-plan.json"), plan.asJson.noSpaces, UTF_8)
      val assembly = scenario.root.resolve(".textus/assembly.yaml")
      val standard = Files.readString(Path.of("src/main/car/assembly-descriptor.yaml"), UTF_8)
      val bindings = standard.linesIterator.dropWhile(!_.startsWith("    capabilities:"))
        .takeWhile(!_.startsWith("security:")).mkString("", "\n", "\n")
      Files.writeString(assembly, Files.readString(assembly, UTF_8).replace("security:", bindings + "security:"), UTF_8)
      val config = scenario.root.resolve(".textus/config.json")
      val caller = "strategy-fixture-caller"
      Files.writeString(config, _read(config).mapObject(_.add(GoalPhaseNativeExecution.logicalOrigin.name,
        Json.fromString(caller))).noSpaces, UTF_8)
      scenario.selectPreparedImport(scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord()))
      val task = _start(scenario)
      val repository = Path.of(scenario.host.target.root)
      def _advance_designed_(remaining: Int = 2): V.GoalPhaseAdvanceResult = {
        val response = _advance(scenario, task)
        val control = response.controlSummary.map { record =>
          val json = parse(take(record.toJsonStringC)).toOption.get
          GoalPhaseNativeMetadata.record(GoalPhaseNativeMetadata.normalizePublicJson(json).toOption.get)
        }
        val ready = response.copy(controlSummary = control)
        val kind = ready.controlSummary.filter(_.getString("disposition").contains("caller-ready")).flatMap(_.getString("strategyKind"))
        kind.fold(response) { selected =>
          remaining should be > 0
          GoalPhaseStrategyCallerFixture.adopt(scenario.root, selected, ready, caller) { (operation, parameters) =>
            val input = parameters.head.value.asInstanceOf[RecordPresentable]
            val response = scenario.call("command", operation, Vector("--input", _json(input)))
            if (response.exitCode != 0) Consequence.stateConflict(response.boundedDiagnostic)
            else new RecordDecoder().json(Files.readString(response.invocation.stdout, UTF_8))
              .map(OperationResponse.RecordResponse(_))
          }
          _advance_designed_(remaining - 1)
        }
      }
      def _execution_(work: V.GoalPhaseAdvanceResult, reference: V.WorkflowArtifactReference,
        executor: String): V.WorkflowExecutionEvidence = {
        val requirement = DevelopmentOperationalView.json(work.issuedWorkContext.get.executionRequirement).hcursor.downField("disposition")
        val dispatch = DevelopmentOperationalView.json(work.work.get.operatingProfile.get).hcursor.downField("dispatch")
        val observation = V.WorkflowExecutionObservation(requirement.get[String]("placement").toOption.get,
          requirement.get[String]("origin_context_identity").orElse(requirement.get[String]("originContextIdentity")).toOption.get,
          executor, dispatch.get[String]("role").toOption.get)
        V.WorkflowExecutionEvidence(Vector(reference), Some(executor), None, Some(observation))
      }
      def _submit_implementation_(work: V.GoalPhaseAdvanceResult, name: String): Unit = {
        val reference = V.WorkflowArtifactReference(name, "1")
        val execution = _execution_(work, reference, "specification-implementer")
        scenario.call("command", work.submitOperation.get, Vector("--sessionId", work.submitSessionId.get,
          "--result", _json(_result("completed")), "--resultReference", _json(reference), "--executionEvidence", _json(execution)))
          .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      }
      val first = _advance_designed_()
      Files.writeString(repository.resolve("value.txt"), "expected\n", UTF_8)
      _submit_implementation_(first, "review-decision-prefix-implementation")
      def _review_(checked: F.Result, result: V.GoalPhaseWorkResult, name: String): Unit = {
        val work = _advance(scenario, checked)
        work.work.get.kind shouldBe "ReviewStep"
        val reference = V.WorkflowArtifactReference(name, "1")
        val execution = _execution_(work, reference, "specification-independent-reviewer")
        val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review",
          _observed_resource(checked), _file(scenario, name + "-result", result), _file(scenario, name + "-reference", reference),
          _file(scenario, name + "-execution", execution), "normal-development-host", Instant.now().minusSeconds(60).toString,
          "entity:smworkflow.cli.host_evidence", None).toRecord())
        scenario.selectPreparedImport(prepared)
        scenario.call("command", work.submitOperation.get, Vector("--sessionId", work.submitSessionId.get,
          "--result", _json(result), "--resultReference", _json(reference), "--executionEvidence", _json(execution)))
          .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      }
      _review_(scenario.advance(task), _result("accept"), "review-decision-prefix-review")
      val closure = scenario.advance(task)
      val authority = scenario.prepareHostInput("prepareAuthority", V.WorkflowAuthorityPreparationInput(
        _observed_resource(closure), _file(scenario, "review-decision-prefix-close", V.WorkflowArtifactReference("review-decision-prefix-close", "1")),
        "participant", "normal-development-host", Instant.now().minusSeconds(60).toString,
        "entity:smworkflow.cli.host_evidence").toRecord())
      scenario.selectPreparedImport(authority)
      val work = _advance_designed_()
      work.work.get.stepIdentity shouldBe Some("step-2")
      work.work.get.completed.size shouldBe 1
      val file = repository.resolve("docs/phase.md")
      val original = Files.readString(file, UTF_8) + "\nCurrent Step implementation\n"
      Files.writeString(file, original, UTF_8)
      _submit_implementation_(work, "review-decision-current-implementation")
      val checked = scenario.advance(task)
      val reviewed = _advance(scenario, checked)
      _review_(checked, _result("decision-needed").copy(findings = _findings), "review-decision-current-review")
      val question = _advance(scenario, task)
      question.kind shouldBe "Human"
      val before = _stored(scenario).filter(value => value.contains(S.resultCodec.typeIdentity) ||
        value.contains(GoalPhaseNativeValidation.codec.typeIdentity) || value.contains(GoalPhaseOrderedHumanDecision.inputCodec.typeIdentity))
      before should not be empty
      val raw = plan.copy(revision = "review-inventory-2",
        steps = plan.steps.updated(1, plan.steps(1).copy(ownedPaths = plan.steps(1).ownedPaths ++ added)))
      val proposal = R.Proposal("review-inventory", "1", "Supply the reviewed implementation files", raw)
      def _describe_(value: R.Proposal): F.Result = scenario.call("command", GoalPhaseRemainingPlanAdoption.describeOperation,
        Vector("--input", _json(V.GoalPhaseRemainingPlanDescriptionInput(work.sessionId, R.publicProposal(Some(value)).get))))
      When("the existing standard host describes the exact same-purpose append of 38 paths")
      val described = _describe_(proposal)
      val description = described.business[V.GoalPhaseRemainingPlanDescriptionResult]
      val target = take(GoalPhaseRemainingPlanAdoption.targetC(description.target))
      val inventory = target.currentInventory.get
      Then("the first 95 staging ordinals remain fixed and exactly 28 host paths are added")
      inventory.appendedPaths shouldBe added
      inventory.candidatePaths shouldBe (paths ++ added).distinct
      inventory.candidatePaths.size shouldBe 123
      inventory.review.get.candidate.tree shouldBe reviewed.work.get.candidate.get.tree
      target.captured.plan.acceptance.get.conditions shouldBe conditions
      target.captured.plan.effectiveAcceptance shouldBe target.plan.effectiveAcceptance
      target.captured.plan.steps.map(_.checks) shouldBe target.plan.steps.map(_.checks)
      target.completed.size shouldBe 1
      val altered = raw.copy(acceptance = raw.acceptance.map(a => a.copy(conditions = a.conditions.tail)))
      _describe_(proposal.copy(plan = altered)).exitCode should not be 0
      val direction = V.GoalPhaseRemainingPlanAdoptionInput(work.sessionId, description.target, R.publicProposal(Some(proposal)).get,
        "SPECIFICATION-OWNED independently authorized current Step inventory", V.WorkflowArtifactReference("review-inventory-direction", "1"))
      val execution = V.WorkflowExecutionEvidence(Vector(direction.reference), Some("participant"), None, None)
      val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput(
        "GoalPhase", "remaining-plan-adoption", described.invocation.stdout.toUri.toASCIIString,
        _file(scenario, "review-inventory-direction", direction), _file(scenario, "review-inventory-reference", direction.reference),
        _file(scenario, "review-inventory-execution", execution), "normal-development-host",
        Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", Some("participant")).toRecord())
      scenario.selectPreparedImport(prepared)
      def _adopt_(input: V.GoalPhaseRemainingPlanAdoptionInput): F.Result =
        scenario.call("command", GoalPhaseRemainingPlanAdoption.adoptionOperation, Vector("--input", _json(input)))
      val crossed = target.copy(currentInventory = Some(inventory.copy(review = inventory.review.map(r =>
        r.copy(candidate = r.candidate.copy(tree = "f" * 40))))))
      _adopt_(direction.copy(target = GoalPhaseRemainingPlanAdoption.targetRecord(crossed))).exitCode should not be 0
      Files.writeString(file, original + "Unreviewed edits\n", UTF_8)
      _adopt_(direction).exitCode should not be 0
      Files.writeString(file, original, UTF_8)
      _advance(scenario, task) shouldBe question
      When("the actual independent direction supersedes the unanswered question")
      _adopt_(direction).business[V.GoalPhaseRemainingPlanAdoptionResult].accepted shouldBe true
      val normal = _read(config)
      val reordered = inventory.candidatePaths.take(95) ++ inventory.candidatePaths.drop(95).reverse
      val mismatched = scenario.host.copy(goal = scenario.host.goal.copy(candidatePaths = reordered))
      Files.writeString(config, normal.mapObject(_.add("sm-workflow.runtime.definition",
        Json.fromString(ThreeWorkflowRuntimeParameters.encode(mismatched).noSpaces))).noSpaces, UTF_8)
      val drifted = scenario.advance(task)
      drifted.exitCode should not be 0
      drifted.invocation.logs should include ("recorded ordered candidate prefix")
      Files.writeString(config, normal.noSpaces, UTF_8)
      val continued = _advance_designed_()
      Then("the same Step is issued once with the reviewed issues and the same repair accounting")
      continued.sessionId shouldBe work.sessionId
      continued.work.get.kind shouldBe "ImplementStep"
      continued.work.get.stepIdentity shouldBe work.work.get.stepIdentity
      continued.work.get.completed shouldBe work.work.get.completed
      continued.work.get.selectedPlan.steps(1).ownedPaths shouldBe raw.steps(1).ownedPaths
      continued.repairProgress shouldBe question.repairProgress
      _findings.foreach(finding => continued.work.get.issues.get.issues.exists(_.summary == finding) shouldBe true)
      val after = _stored(scenario).map(value => parse(value.stripPrefix("cncf.workflow-json.v1:")).toOption.get)
      before.foreach { value =>
        val retained = parse(value.stripPrefix("cncf.workflow-json.v1:")).toOption.get
        val expected = if (retained.hcursor.downField("continuation").get[String]("continuationId").contains(target.questionIdentity))
          retained.mapObject(_.add("status", Json.fromString("Superseded"))) else retained
        after should contain(expected)
      }
      _adopt_(direction).exitCode should not be 0
      _advance(scenario, task) shouldBe continued
      Files.readString(file, UTF_8) shouldBe original
      Files.readString(scenario.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 2
    }
  }

  if (isolated_mixed_inventory) "A retained mixed repair inventory proposal" should {
    "adopt a scoped batch through the installed CLI with one effective Plan revision" in {
      Given("an isolated dynamic host whose other Step owns one of the eight proposed files")
      val originalpaths = Vector("value.txt", "docs/phase.md")
      val scenario = _fresh("mixed-inventory-cli", paths = Some(originalpaths))
      val originalplan = scenario.plan.copy(steps = scenario.plan.steps.updated(0,
        scenario.plan.steps.head.copy(ownedPaths = Vector(originalpaths.head))))
      Files.writeString(scenario.root.resolve("goal-plan.json"), originalplan.asJson.noSpaces, UTF_8)
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
      val executable = sys.props.get("smworkflow.spec.cncfCommand").orElse(sys.env.get("SM_WORKFLOW_SPEC_CNCF_COMMAND"))
        .map(Path.of(_)).getOrElse {
          sys.env.getOrElse("PATH", "").split(java.io.File.pathSeparator).iterator.filter(_.nonEmpty)
            .map(path => Path.of(path).toAbsolutePath.resolve("cncf"))
            .find(Files.isExecutable(_)).getOrElse(fail("The packaged fixture requires the installed CNCF CLI"))
        }
      val archive = new java.util.zip.ZipFile(car.toFile)
      val runtime = try {
        val stream = archive.getInputStream(archive.getEntry("car-runtime-manifest.json"))
        val text = try new String(stream.readAllBytes(), UTF_8) finally stream.close()
        parse(text).toOption.get.hcursor.downField("runtime").downField("cncf").get[String]("minimum").toOption.get
      } finally archive.close()
      scenario.selectPackagedInstalled(F.PackagedInstalled(executable, car, Some(runtime)))
      val config = scenario.root.resolve(".textus/config.json")
      val caller = "strategy-fixture-caller"
      val parameters = GoalPhaseStrategyCallerFixture.parameters(scenario.root, caller)
      Files.writeString(config, _read(config).mapObject(fields => parameters.foldLeft(fields) {
        case (current, (key, value)) => current.add(key, Json.fromString(value))
      }).noSpaces, UTF_8)
      _read(config).hcursor.downField("sm-workflow.runtime.definition").focus shouldBe None
      scenario.selectPreparedImport(scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord()))
      val task = _start(scenario)

      def _advance_designed_(remaining: Int = 2): (F.Result, V.GoalPhaseAdvanceResult) = {
        def _normalize_(value: Json): Json =
          GoalPhaseNativeMetadata.normalizePublicJson(value).fold(error => fail(error), identity)
        val call = scenario.advance(task)
        val response = _advance(scenario, call)
        val control = response.controlSummary.map(record =>
          GoalPhaseNativeMetadata.record(_normalize_(parse(take(record.toJsonStringC)).toOption.get)))
        control.filter(_.getString("disposition").contains("caller-ready")) match {
          case None => call -> response
          case Some(summary) =>
            withClue(call.boundedDiagnostic) { remaining should be > 0 }
            val kind = summary.getString("strategyKind").get
            GoalPhaseStrategyCallerFixture.adopt(scenario.root, kind, response.copy(controlSummary = control), caller) {
              (operation, properties) =>
                val input = properties.head.value.asInstanceOf[RecordPresentable]
                val result = scenario.call("command", operation, Vector("--input", _json(input)))
                withClue(result.boundedDiagnostic) { result.exitCode shouldBe 0 }
                val output = _read(result.invocation.stdout).mapObject { fields =>
                  Vector("controlSummary", "control_summary").foldLeft(fields) { (current, key) =>
                    current(key).fold(current)(value => current.add(key, _normalize_(value)))
                  }
                }
                new RecordDecoder().json(output.noSpaces).map(OperationResponse.RecordResponse(_))
            }
            _advance_designed_(remaining - 1)
        }
      }

      def _execution_(request: V.GoalPhaseAdvanceResult, reference: V.WorkflowArtifactReference,
        executor: String): V.WorkflowExecutionEvidence = {
        val dispatch = request.work.get.operatingProfile.flatMap { profile =>
          DevelopmentOperationalView.json(profile).hcursor.downField("dispatch").get[String]("role").toOption
        }
        val observation = dispatch.map { role =>
          val requirement = DevelopmentOperationalView.json(request.issuedWorkContext.get.executionRequirement)
            .hcursor.downField("disposition")
          V.WorkflowExecutionObservation(requirement.get[String]("placement").toOption.get,
            requirement.get[String]("origin_context_identity").orElse(requirement.get[String]("originContextIdentity")).toOption.get,
            executor, role)
        }
        V.WorkflowExecutionEvidence(Vector(reference), Some(executor), None, observation)
      }

      def _submit_mixed_(request: V.GoalPhaseAdvanceResult, result: V.GoalPhaseWorkResult,
        reference: V.WorkflowArtifactReference, evidence: V.WorkflowExecutionEvidence): Unit = {
        scenario.call("command", request.submitOperation.get, Vector("--sessionId", request.submitSessionId.get,
          "--result", _json(result), "--resultReference", _json(reference), "--executionEvidence", _json(evidence)))
          .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      }

      def _work_without_opportunity_(value: V.GoalPhaseWorkView): V.GoalPhaseWorkView =
        value.copy(operatingProfile = value.operatingProfile.map(profile => GoalPhaseNativeMetadata.record(
          DevelopmentOperationalView.json(profile).mapObject(_.remove("aiOpportunity").remove("ai_opportunity")))))

      def _same_frontier_(actual: V.GoalPhaseAdvanceResult, expected: V.GoalPhaseAdvanceResult): Unit = {
        // Reload can attach an auxiliary validation projection to the same retained frontier.
        actual.copy(controlSummary = expected.controlSummary, retainedMaterials = expected.retainedMaterials,
          validation = expected.validation, work = actual.work.map(_work_without_opportunity_)) shouldBe
          expected.copy(work = expected.work.map(_work_without_opportunity_))
      }

      val (_, original) = _advance_designed_()
      original.work.map(_.kind) shouldBe Some("ImplementStep")
      original.work.get.selectedPlan.steps.map(_.ownedPaths) shouldBe originalplan.steps.map(_.ownedPaths)
      Files.writeString(Path.of(scenario.host.target.root).resolve("value.txt"), "expected\n", UTF_8)
      val implementationRef = V.WorkflowArtifactReference("mixed-inventory-implementation", "1")
      _submit_mixed_(original, _result("completed"), implementationRef,
        _execution_(original, implementationRef, "specification-implementer"))
      val (checked, review) = _advance_designed_()
      review.work.get.kind shouldBe "ReviewStep"
      review.work.get.candidate should not be empty
      val findings = (1 to 5).map(i => s"SPECIFICATION-OWNED independent finding $i").toVector
      val reviewed = _result("repair").copy(findings = findings)
      val reviewRef = V.WorkflowArtifactReference("mixed-inventory-review", "1")
      val evidence = _execution_(review, reviewRef, "specification-independent-reviewer")
      val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput(
        "GoalPhase", "review", _observed_resource(checked), _file(scenario, "mixed-inventory-reviewed", reviewed),
        _file(scenario, "mixed-inventory-review-reference", reviewRef),
        _file(scenario, "mixed-inventory-review-execution", evidence), "normal-development-host",
        Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", None).toRecord())
      scenario.selectPreparedImport(prepared)
      _submit_mixed_(review, reviewed, reviewRef, evidence)
      val (_, repair) = _advance_designed_()
      val work = repair.work.get
      work.kind shouldBe "RepairStep"
      val assigned = work.issues.get.issues
      assigned.size shouldBe 5
      val statuses = Vector("BLOCKED", "UNRESOLVED", "FIXED", "FIXED", "FIXED")
      val dispositions = assigned.zip(statuses).map { case (issue, status) =>
        V.GoalPhaseIssueDisposition(issue.identity, status, "SPECIFICATION-OWNED repair assessment", None)
      }
      val report = V.GoalPhaseIssueReport(dispositions, Vector.empty)
      val added = Vector(originalpaths(1)) ++ _added ++ (1 to 5).map(i => s"src/main/scala/SupportingInventory$i.scala")
      val first = originalplan.steps.head
      val proposal = _proposal(scenario).copy(plan = originalplan.copy(revision = work.selectedPlan.revision,
        steps = originalplan.steps.updated(0, first.copy(ownedPaths = first.ownedPaths ++ added))))
      val raw = _result("decision-needed", Some(proposal)).copy(issueReport = Some(report))
      val repairRef = V.WorkflowArtifactReference("mixed-inventory-same-revision", "1")
      _submit_mixed_(repair, raw, repairRef, _execution_(repair, repairRef, "specification-repairer"))
      val executionLog = scenario.root.resolve("sbt-executions.txt")
      val originalExecutions = Files.readString(executionLog, UTF_8)
      val submits = scenario.invocations.count(_.argv.exists(_.endsWith(".submitGoalPhaseWorkResult")))

      When("reconstruction offers the same scope under another proposal revision and a fresh Plan revision")
      val alternative = proposal.copy(revision = "alternate-outer-revision",
        plan = proposal.plan.copy(revision = "fresh-reconstruction-plan"))
      val reconstruction = V.GoalPhaseDevelopmentReconstructionInput(repair.sessionId, "docs/phase.md", "value.txt",
        R.publicProposal(Some(alternative)).get, "SPECIFICATION-OWNED request to reconstruct the same inventory")
      val refused = scenario.call("command", GoalPhaseDevelopmentReconstruction.operation,
        Vector("--input", _json(reconstruction)))

      Then("reconstruction leaves the retained semantic Decision for ordinary Advance")
      refused.exitCode should not be 0
      val diagnostic = Files.readString(refused.invocation.stderr, UTF_8)
      diagnostic should include("status=409")
      diagnostic should include("Current inventory belongs to the retained semantic Decision. Use ordinary Advance")
      Files.readString(executionLog, UTF_8) shouldBe originalExecutions

      When("ordinary Advance reaches the accepted decision and a fresh process opens it again")
      val question = _advance(scenario, task)
      val reopened = _advance(scenario, task)

      Then("both reads retain its exact issue report and one captured revision without repeating work")
      Files.readString(executionLog, UTF_8) shouldBe originalExecutions
      originalExecutions.linesIterator.size shouldBe 1
      scenario.invocations.count(_.argv.exists(_.endsWith(".submitGoalPhaseWorkResult"))) shouldBe submits
      question.kind shouldBe "Human"
      question.sessionId shouldBe repair.sessionId
      question.repairProgress shouldBe repair.repairProgress
      _same_frontier_(reopened, question)
      val human = question.human.get
      human.rationale should include(GoalPhaseRemainingPlanAdoption.describeOperation)
      human.rationale should include(GoalPhaseRemainingPlanAdoption.adoptionOperation)
      _work_without_opportunity_(human.work.copy(issues = work.issues)) shouldBe _work_without_opportunity_(work)
      val issueState = human.work.issues.get.issues.map(issue => issue.identity -> issue).toMap
      assigned.zip(statuses).foreach { case (original, disposition) =>
        issueState(original.identity).status shouldBe original.status
        issueState(original.identity).latestDisposition shouldBe Some(disposition)
      }
      human.requestingResult.issueReport shouldBe Some(report)
      take(R.fromPublicProposalC(human.requestingResult.planRevision)) shouldBe Some(proposal)
      human.choices shouldBe Vector("RejectPlanRevision", "Defer", "Cancel")
      val json = parse(take(human.planRevision.get.toJsonStringC)).toOption.get
      val captured = take(R.normalizeJsonC(json)).as[R.Captured].toOption.get
      val source = captured.inventoryRevisionSource.get
      source.sessionId shouldBe repair.sessionId
      source.decisionRevision shouldBe (repair.issuedWorkContext.get.expectedRevision.toLong + 1L).toString
      captured.proposal shouldBe proposal
      captured.plan.revision shouldBe s"${proposal.plan.revision}-inventory-${repair.sessionId}-${source.decisionRevision}"
      captured.plan.copy(revision = proposal.plan.revision, effectiveAcceptance = None) shouldBe proposal.plan

      def _describe_(value: R.Proposal, options: Vector[String] = Vector.empty): F.Result =
        scenario.call("command", GoalPhaseRemainingPlanAdoption.describeOperation,
        Vector("--input", _json(V.GoalPhaseRemainingPlanDescriptionInput(question.sessionId,
          R.publicProposal(Some(value)).get))) ++ options)
      val registrationkey = "sm-workflow.goal-phase.current-inventory-registration"
      val registration = Json.obj(
        "sessionId" -> question.sessionId.asJson,
        "stepIdentity" -> work.stepIdentity.get.asJson,
        "currentRevision" -> work.selectedPlan.revision.asJson,
        "proposedRevision" -> captured.plan.revision.asJson,
        "base" -> Json.obj("head" -> work.originalBase.head.asJson, "tree" -> work.originalBase.tree.asJson),
        "paths" -> added.asJson)
      def _registration_options_(name: String, value: Json): Vector[String] = {
        val path = scenario.root.resolve(name)
        Files.writeString(path, Json.obj(registrationkey -> value).noSpaces, UTF_8, StandardOpenOption.CREATE_NEW)
        Vector(s"--textus.config.file=$path")
      }
      val registrationoptions = _registration_options_("current-inventory-registration.json", registration)
      val incompleteoptions = _registration_options_("incomplete-inventory-registration.json",
        registration.mapObject(_.add("paths", added.dropRight(1).asJson)))
      val effective = proposal.copy(plan = proposal.plan.copy(revision = captured.plan.revision))

      When("a description is requested without registration and with an incomplete batch")
      val unregistered = _describe_(proposal)
      val incomplete = _describe_(proposal, incompleteoptions)

      Then("the dynamic host refuses both requests without changing the pending decision")
      unregistered.exitCode should not be 0
      Files.readString(unregistered.invocation.stderr, UTF_8) should
        include("Every appended current inventory path requires explicit finite host candidatePaths registration")
      incomplete.exitCode should not be 0
      Files.readString(incomplete.invocation.stderr, UTF_8) should include("status=409")
      _same_frontier_(_advance(scenario, task), question)

      When("the same owner describes the original proposal and its effective revision with the exact batch overlay")
      val described = _describe_(proposal, registrationoptions)
      val originalTarget = described.business[V.GoalPhaseRemainingPlanDescriptionResult].target
      val effectiveTarget = _describe_(effective, registrationoptions).business[V.GoalPhaseRemainingPlanDescriptionResult].target
      val target = take(GoalPhaseRemainingPlanAdoption.targetC(originalTarget))

      Then("both descriptions retain eight Step paths and only seven new host paths in their exact order")
      effectiveTarget shouldBe originalTarget
      target.captured shouldBe captured
      val inventory = target.currentInventory.get
      inventory.appendedPaths shouldBe added
      inventory.candidatePaths shouldBe originalpaths ++ added.filterNot(originalpaths.contains)
      inventory.candidatePaths.size shouldBe originalpaths.size + 7
      _describe_(effective.copy(identity = "different-mixed-proposal"), registrationoptions).exitCode should not be 0
      _describe_(alternative, registrationoptions).business[V.GoalPhaseRemainingPlanDescriptionResult].target shouldBe originalTarget
      val step = effective.plan.steps.head
      val conflicting = effective.copy(plan = effective.plan.copy(steps = effective.plan.steps.updated(0,
        step.copy(ownedPaths = step.ownedPaths.dropRight(1) :+ "src/main/scala/DifferentInventory.scala"))))
      _describe_(conflicting, registrationoptions).exitCode should not be 0
      _same_frontier_(_advance(scenario, task), question)

      When("attributed fixture direction adopts the exact retained inventory through the scoped operation")
      val direction = V.GoalPhaseRemainingPlanAdoptionInput(question.sessionId, originalTarget,
        R.publicProposal(Some(proposal)).get, "SPECIFICATION-OWNED adopt only the eight exact inventory paths",
        V.WorkflowArtifactReference("mixed-inventory-directive", "1"))
      val execution = V.WorkflowExecutionEvidence(Vector(direction.reference), Some("participant"), None, None)
      val approval = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput(
        "GoalPhase", "remaining-plan-adoption", described.invocation.stdout.toUri.toASCIIString,
        _file(scenario, "mixed-inventory-direction", direction), _file(scenario, "mixed-inventory-reference", direction.reference),
        _file(scenario, "mixed-inventory-execution", execution), "normal-development-host",
        Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", Some("participant")).toRecord())
      scenario.selectPreparedImport(approval)
      scenario.call("command", GoalPhaseRemainingPlanAdoption.adoptionOperation,
        Vector("--input", _json(direction)) ++ registrationoptions)
        .business[V.GoalPhaseRemainingPlanAdoptionResult].accepted shouldBe true

      Then("ordinary Advance without the overlay issues one ImplementStep and preserves the open issues")
      _read(config).hcursor.downField(registrationkey).focus shouldBe None
      _read(config).hcursor.downField("sm-workflow.runtime.definition").focus shouldBe None
      val (_, continued) = _advance_designed_()
      continued.sessionId shouldBe question.sessionId
      continued.repairProgress shouldBe repair.repairProgress
      continued.human shouldBe None
      val updated = continued.work.get
      updated.kind shouldBe "ImplementStep"
      updated.stepIdentity shouldBe work.stepIdentity
      updated.originalBase shouldBe work.originalBase
      updated.completed shouldBe work.completed
      updated.issues shouldBe human.work.issues
      val selected = updated.selectedPlan
      selected.revision shouldBe captured.plan.revision
      selected.steps.head.ownedPaths shouldBe work.selectedPlan.steps.head.ownedPaths ++ added
      selected.copy(revision = work.selectedPlan.revision, steps = work.selectedPlan.steps) shouldBe work.selectedPlan
      continued.issuedWorkContext.get.continuationId should not be repair.issuedWorkContext.get.continuationId
      _same_frontier_(_advance(scenario, task), continued)
      scenario.invocations.count(_.argv.exists(_.endsWith(".submitGoalPhaseWorkResult"))) shouldBe submits
      Files.readString(executionLog, UTF_8) shouldBe originalExecutions
    }
  }

  if (isolated_review_inventory || isolated_human_inventory)
    (if (isolated_human_inventory) "Human-adopted current inventory through standard CLI processes"
      else "Review-backed current inventory through ordinary CLI processes") should {
    "retain the inventory and review observation through reopening and record it once after the reviewed commit" in {
      Given("a small isolated host with an independent blocking review and one nonblocking observation")
      val scenario = _fresh(if (isolated_human_inventory) "human-inventory-cli" else "review-inventory-cli")
      val config = scenario.root.resolve(".textus/config.json")
      val policy = DevelopmentJournal.Policy("workflow", org.goldenport.cncf.datastore.DataStore.CollectionId.EntityStore(
        org.simplemodeling.model.datatype.EntityCollectionId("smworkflow", "cli", "development_journal")))
      val journal = F.JournalHost(policy).values
      val current = _read(config)
      val storage = parse(current.hcursor.get[String]("textus.subsystem.storage.plan").toOption.get).toOption.get
      val extra = parse(journal("textus.subsystem.storage.plan")).toOption.get
      val records = (storage.hcursor.get[Vector[Json]]("records").toOption.get ++
        extra.hcursor.get[Vector[Json]]("records").toOption.get).distinct
      Files.writeString(config, current.mapObject(_.add(DevelopmentJournal.declaration.name,
        Json.fromString(journal(DevelopmentJournal.declaration.name))).add("textus.subsystem.storage.plan",
        Json.fromString(storage.mapObject(_.add("records", Json.fromValues(records))).noSpaces))).noSpaces, UTF_8)
      val task = _start(scenario)
      val original = _advance(scenario, task)
      val repository = Path.of(scenario.host.target.root)
      Files.writeString(repository.resolve("value.txt"), "expected\n", UTF_8)
      _submit(scenario, original, _result("completed"), "review-inventory-initial")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val checked = scenario.advance(task)
      val firstreview = _advance(scenario, checked)
      firstreview.work.get.kind shouldBe "ReviewStep"
      def _review_(work: V.GoalPhaseAdvanceResult, evidence: F.Result, result: V.GoalPhaseWorkResult, name: String): Unit = {
        val reference = V.WorkflowArtifactReference(name, "1")
        val execution = V.WorkflowExecutionEvidence(Vector(reference), Some("specification-independent-reviewer"), None, None)
        val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review",
          _observed_resource(evidence), _file(scenario, name + "-result", result), _file(scenario, name + "-reference", reference),
          _file(scenario, name + "-execution", execution), "normal-development-host", Instant.now().minusSeconds(60).toString,
          "entity:smworkflow.cli.host_evidence", None).toRecord())
        scenario.selectPreparedImport(prepared)
        scenario.call("command", work.submitOperation.get, Vector("--sessionId", work.submitSessionId.get,
          "--result", _json(result), "--resultReference", _json(reference), "--executionEvidence", _json(execution)))
          .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      }
      val observation = V.GoalPhaseReviewObservation("review-inventory-note", "HYGIENE", "Clarify the selected name",
        "A nonblocking observation from the original independent review")
      val first = _result("repair").copy(findings = Vector("Correct the existing selected behavior"),
        reviewObservations = Some(V.GoalPhaseReviewObservations(Vector(observation))))
      _review_(firstreview, checked, first, "review-inventory-original-review")
      val repair = _advance(scenario, task)
      repair.work.get.kind shouldBe "RepairStep"
      repair.work.get.review should not be empty
      val assigned = repair.work.get.issues.get.issues.filter(issue => issue.status != "RESOLVED" && issue.status != "DECLINED")
      val blocked = V.GoalPhaseIssueReport(assigned.map(issue => V.GoalPhaseIssueDisposition(issue.identity,
        "BLOCKED", "The original issue awaits the required inventory", None)), Vector.empty)
      val dependency = GoalPhaseDependencyScope.Proposal("specification-dependency-concern", "1", "REPAIR",
        GoalPhaseDependencyScope.Component("SmWorkflow", scenario.plan.repository, "repository"),
        GoalPhaseDependencyScope.Component("OtherComponent", "other-library", "repository"),
        org.goldenport.cncf.workflow.ContextReference("specification-usage", "1"),
        "SPECIFICATION-OWNED actual dependency concern requires independent Human direction",
        Vector("src/other.scala"), Vector("Preserve the selected product"),
        Vector(org.goldenport.cncf.workflow.ContextReference("step-1", "1")), Vector.empty)
      val inventory = if (isolated_human_inventory) _result("decision-needed").copy(issueReport = Some(blocked),
        dependencyProposal = GoalPhaseDependencyScope.publicProposal(Some(dependency)))
        else _result("decision-needed", Some(_proposal(scenario))).copy(issueReport = Some(blocked))
      When("the issued repair returns its genuine typed decision and later CLI invocations reopen it")
      _submit(scenario, repair, inventory, "review-inventory-repair-result").business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val beforeadoption = if (isolated_human_inventory) {
        val question = _advance(scenario, task)
        question.kind shouldBe "Human"
        _advance(scenario, task) shouldBe question
        val retained = _stored(scenario)
        retained.exists(_.contains(C.decision)) shouldBe false
        retained.exists(_.contains(C.humanCausation)) shouldBe false
        Given("the exact fixed expanded capability vector and independently prepared genuine Human remaining-Plan evidence")
        // Unused capability precedes the needed source deliberately: restoring
        // only Plan-owned paths would change the recorded staging ordinal.
        val paths = scenario.host.goal.candidatePaths ++ Vector("src/main/scala/UnusedCapability.scala") ++ _added
        val host = scenario.host.copy(goal = scenario.host.goal.copy(candidatePaths = paths))
        Files.writeString(config, _read(config).mapObject(_.add("sm-workflow.runtime.definition",
          Json.fromString(ThreeWorkflowRuntimeParameters.encode(host).noSpaces))).noSpaces, UTF_8)
        val proposal = R.publicProposal(Some(_proposal(scenario))).get
        val described = scenario.call("command", GoalPhaseRemainingPlanAdoption.describeOperation,
          Vector("--input", _json(V.GoalPhaseRemainingPlanDescriptionInput(repair.sessionId, proposal))))
        val description = described.business[V.GoalPhaseRemainingPlanDescriptionResult]
        val target = take(GoalPhaseRemainingPlanAdoption.targetC(description.target))
        target.currentInventory.get.candidatePaths shouldBe paths
        target.currentInventory.get.appendedPaths shouldBe _added
        target.base.head shouldBe repair.work.get.originalBase.head
        target.base.tree shouldBe repair.work.get.originalBase.tree
        target.completed.map(value => value.step -> value.commit.identity) shouldBe
          repair.work.get.completed.map(value => value.step -> value.commit.identity)
        val direction = V.GoalPhaseRemainingPlanAdoptionInput(repair.sessionId, description.target, proposal,
          "SPECIFICATION-OWNED actual Human supersedes the dependency concern with the unchanged product inventory",
          V.WorkflowArtifactReference("human-inventory-directive", "1"))
        val execution = V.WorkflowExecutionEvidence(Vector(direction.reference), Some("participant"), None, None)
        val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput(
          "GoalPhase", "remaining-plan-adoption", described.invocation.stdout.toUri.toASCIIString,
          _file(scenario, "human-inventory-direction", direction), _file(scenario, "human-inventory-reference", direction.reference),
          _file(scenario, "human-inventory-execution", execution), "normal-development-host",
          Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", Some("participant")).toRecord())
        scenario.selectPreparedImport(prepared)
        scenario.call("command", GoalPhaseRemainingPlanAdoption.adoptionOperation, Vector("--input", _json(direction)))
          .business[V.GoalPhaseRemainingPlanAdoptionResult].accepted shouldBe true
        _normal(scenario)
        _read(config).hcursor.downField("sm-workflow.runtime.definition").focus shouldBe None
        Given("the unchanged accepted proposal, the existing Phase note and product input with no checklist items")
        val reconstruction = V.GoalPhaseDevelopmentReconstructionInput(repair.sessionId, "docs/phase.md", "value.txt",
          proposal, "SPECIFICATION-OWNED reconstruct the unchanged accepted Plan from the fixture Phase note and " +
            "the item-free product input selected as checklist source; preserve the genuine Human inventory")
        When("standard composition reconstructs current development before another implementation is issued")
        val reconstructed = _advance(scenario, scenario.call("command", GoalPhaseDevelopmentReconstruction.operation,
          Vector("--input", _json(reconstruction))))
        Then("the native reconstruction waits in the same Session and retains the authenticated inventory history")
        reconstructed.kind shouldBe "Wait"
        reconstructed.sessionId shouldBe repair.sessionId
        reconstructed.repairProgress shouldBe repair.repairProgress
        _stored(scenario).exists(_.contains(GoalPhaseDevelopmentReconstruction.causation)) shouldBe true
        Some(retained.filter(value => value.contains("review-inventory-repair-result") &&
          value.contains("sm-workflow.goal-phase-native-work-result.v1")))
      } else None
      val continued = _advance(scenario, task)
      continued.work.get.kind shouldBe "ImplementStep"
      continued.repairProgress shouldBe repair.repairProgress
      continued.work.get.selectedPlan.steps.head.ownedPaths shouldBe repair.work.get.selectedPlan.steps.head.ownedPaths ++ _added
      continued.work.get.originalBase shouldBe repair.work.get.originalBase
      _advance(scenario, task) shouldBe continued
      beforeadoption.foreach { previous =>
        previous should not be empty
        val restored = _stored(scenario)
        previous.foreach(value => restored should contain(value))
        restored.exists(_.contains(C.decision)) shouldBe false
        restored.exists(_.contains(C.humanCausation)) shouldBe false
        restored.exists(_.contains("human-inventory-directive")) shouldBe true
        restored.exists(_.contains(GoalPhaseOrderedHumanDecision.inputCodec.typeIdentity)) shouldBe true
        GoalPhaseOrderedHumanDecision.choices.foreach { choice =>
          restored.exists(_.contains(choice + "\",\"rationale")) shouldBe false
        }
      }
      val key = DevelopmentJournalFinding.identity(org.goldenport.cncf.workflow.ContextReference(
        "review-inventory-original-review", "1"), observation.identity)
      scenario.readJournalEntry(V.JournalReadInput(key, None)).business[V.JournalReadResult].status shouldBe "absent"
      Files.createDirectories(repository.resolve(_source).getParent)
      Files.writeString(repository.resolve(_source), "object NeededInventory { val value = 42 }\n", UTF_8)
      _submit(scenario, continued, _result("completed"), "review-inventory-completed")
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val rechecked = scenario.advance(task)
      val rereview = _advance(scenario, rechecked)
      rereview.work.get.kind shouldBe "ReviewStep"
      rereview.work.get.selectedPlan shouldBe continued.work.get.selectedPlan
      rereview.work.get.originalBase shouldBe repair.work.get.originalBase
      rereview.repairProgress shouldBe repair.repairProgress
      rereview.work.get.review.get.toString should include(_source)
      rereview.work.get.review.get.checks.head.exitCode shouldBe Some(0)
      rereview.work.get.review.get.checks.head.sbt.get.outcome shouldBe "succeeded"
      _advance(scenario, task) shouldBe rereview
      val reviewedissues = rereview.work.get.issues.get.issues.filter(issue => issue.status != "RESOLVED" && issue.status != "DECLINED")
      val resolved = V.GoalPhaseIssueReport(reviewedissues.map(issue => V.GoalPhaseIssueDisposition(issue.identity,
        "RESOLVED", "Independent review covers the corrected behavior", None)), Vector.empty)
      _review_(rereview, rechecked, _result("accept").copy(issueReport = Some(resolved)), "review-inventory-final-review")
      val waiting = scenario.advance(task)
      val closure = _advance(scenario, waiting)
      closure.findingRecording.foreach(_.pending.map(_.observation.identity) shouldBe Vector(observation.identity))
      scenario.readJournalEntry(V.JournalReadInput(key, None)).business[V.JournalReadResult].status shouldBe "absent"
      val authority = scenario.prepareHostInput("prepareAuthority", V.WorkflowAuthorityPreparationInput(
        _observed_resource(waiting), _file(scenario, "review-inventory-authority", V.WorkflowArtifactReference("review-inventory-authority", "1")),
        "participant", "normal-development-host", Instant.now().minusSeconds(60).toString,
        "entity:smworkflow.cli.host_evidence").toRecord())
      scenario.selectPreparedImport(authority)
      val next = _advance(scenario, task)
      Then("the original review observation records once only after the accepted Step commit")
      next.work.get.stepIdentity shouldBe Some("step-2")
      val entry = scenario.readJournalEntry(V.JournalReadInput(key, None)).business[V.JournalReadResult].entry.get
      entry.sourceReference shouldBe V.WorkflowArtifactReference("review-inventory-original-review", "1")
      entry.finding.get.completed.last.commit.identity shouldBe next.work.get.completed.last.commit.identity
      next.work.get.completed.last.commit.identity should not be repair.work.get.originalBase.head
      next.work.get.completed.last.step shouldBe "step-1"
      next.work.get.originalBase shouldBe repair.work.get.originalBase
      val again = _advance(scenario, task)
      again.findingRecording shouldBe next.findingRecording
      scenario.readJournalEntry(V.JournalReadInput(key, None)).business[V.JournalReadResult].entry shouldBe Some(entry)
      val recorded = scenario.findJournalEntries(V.JournalFindInput(scenario.plan.repository, Some(scenario.plan.phase),
        Some(repair.sessionId), Some(DevelopmentJournalFinding.kind), Some(entry.sourceReference), None, None, Some(20)))
        .business[V.JournalFindResult]
      recorded.status shouldBe "found"
      recorded.entries.map(_.entry.identity) shouldBe Vector(key)
      recorded.hasMore shouldBe false
    }
  }
}

@org.scalatest.DoNotDiscover
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalReviewInventoryCliSpec extends NativeGoalCurrentInventoryCliSpec {
  override protected def isolated_review_inventory: Boolean = true
}

@org.scalatest.DoNotDiscover
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalHumanInventoryCliSpec extends NativeGoalCurrentInventoryCliSpec {
  override protected def isolated_human_inventory: Boolean = true
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalReviewInventoryAdoptionCliSpec extends NativeGoalCurrentInventoryCliSpec {
  override protected def isolated_review_inventory_adoption: Boolean = true
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeGoalMixedInventoryCliSpec extends NativeGoalCurrentInventoryCliSpec {
  override protected def isolated_mixed_inventory: Boolean = true
}
