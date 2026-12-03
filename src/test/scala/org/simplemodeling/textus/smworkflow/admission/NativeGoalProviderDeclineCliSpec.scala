package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.record.RecordPresentable
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import scala.sys.process.Process
import NativeWorkflowCliFixture as F
import SplitPhaseExplicitPartitionFixture.take

/** Exercises public Submit and Advance across fixed installed archives.
  * @since Dec. 4, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalProviderDeclineCliSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _origin = "specification-provider-decline-caller"

  private def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)

  private def _path(name: String): Path =
    Path.of(sys.props.getOrElse("smworkflow.spec.providerDecline." + name,
      throw new IllegalArgumentException("Missing installed fixture selection " + name))).toRealPath()

  private def _read(file: Path): Json = parse(Files.readString(file)).toOption.get

  private def _configure(scenario: F.Scenario): Unit = {
    val root = scenario.root
    val repository = root.resolve("repository")
    TypedSbtHostPlanFixture.buildMetadata(root)
    val build = repository.resolve("build.sbt")
    Files.writeString(build, Files.readString(build).replace(
      "org.simplemodeling.textus.smworkflow.admission.metafixture.SelectedMetadataFixtureSpec",
      "org.simplemodeling.textus.smworkflow.fixture.DeclineAdmissionSpec"))
    Files.writeString(repository.resolve("src/test/scala/ProductCheck.scala"), """package org.simplemodeling.textus.smworkflow.fixture
      |import java.nio.file.{Files, Path}
      |final class DeclineAdmissionDeclaration extends org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration
      |@org.goldenport.cncf.validation.annotation.ValidationSpecification(declaration = classOf[DeclineAdmissionDeclaration])
      |final class DeclineAdmissionSpec extends org.scalatest.wordspec.AnyWordSpec
      |    with org.scalatest.matchers.should.Matchers with org.scalatest.GivenWhenThen {
      |  "selected candidate" should {
      |    "preserve the Phase implementation" in {
      |      Given("the candidate value written by the fixture implementer")
      |      val value = Path.of("value.txt")
      |      When("the admitted test reads the current value")
      |      val actual = Files.readString(value)
      |      Then("the exact implemented value is retained")
      |      actual shouldBe "expected\n"
      |    }
      |  }
      |}
      |""".stripMargin)
    TypedSbtHostPlanFixture.appendAdmissionTask(repository)
    Files.createDirectories(repository.resolve("src/main/scala"))
    Files.writeString(repository.resolve("src/main/scala/FixtureCompile.scala"), "object FixtureCompile { val value: Int = 42 }\n")
    val git = Vector("/usr/bin/git", "-C", repository.toString, "-c", "core.hooksPath=/dev/null",
      "-c", "user.name=Native Workflow Fixture", "-c", "user.email=fixture@example.invalid")
    Process(git ++ Vector("add", "--", "build.sbt", "project/LabelledTests.scala",
      "src/main/scala/FixtureCompile.scala", "src/test/scala/ProductCheck.scala")).! shouldBe 0
    Process(git ++ Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Fixture Compile and Admission programs")).! shouldBe 0

    val compile = GoalPhaseNativeValidation.Check("compile", 2, WorkflowSbtValidation.Kind.Compile)
    val admission = GoalPhaseNativeValidation.Check("test", 1, testScope = Some("admission"))
    val checks = Vector(compile.identity, admission.identity)
    val plan = scenario.plan.copy(steps = scenario.plan.steps.updated(0, scenario.plan.steps.head.copy(checks = checks)))
    Files.writeString(root.resolve("goal-plan.json"), plan.asJson.noSpaces)
    val goal = scenario.host.goal
    val host = scenario.host.copy(goal = goal.copy(stepValidation =
      goal.stepValidation.copy(checks = Vector(compile, admission))))

    val file = root.resolve(".textus/config.json")
    val config = _read(file)
    val key = "textus.subsystem.process-execution.plan"
    val process = parse(config.hcursor.get[String](key).toOption.get).toOption.get
    val added = TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable,
      Vector(2), operation = SbtOperation.Compile)
    def rows(data: Json, field: String): Vector[Json] = data.hcursor.get[Vector[Json]](field).toOption.get
    val program = rows(added, "sbtPrograms").head
    val capability = program.hcursor.get[String]("capability").toOption.get
    val combined = Vector("workspaces", "workspaceGrants", "sbtPrograms").foldLeft(process) { (current, field) =>
      current.mapObject(_.add(field, (rows(process, field) ++ rows(added, field)).asJson))
    }.mapObject(_.add("grants", rows(process, "grants").map { grant =>
      grant.mapObject(_.add("capabilities", (grant.hcursor.get[Vector[String]]("capabilities").toOption.get :+ capability).asJson))
    }.asJson))
    Files.writeString(file, config.mapObject(
      _.add(key, combined.noSpaces.asJson)
        .add("sm-workflow.runtime.definition", ThreeWorkflowRuntimeParameters.encode(host).noSpaces.asJson)
        .add(GoalPhaseDispatchPolicy.declaration.name, GoalPhaseDispatchPolicy.revision.asJson)
        .add(GoalPhaseNativeExecution.logicalOrigin.name, _origin.asJson)).noSpaces)
  }

  private def _dispatch(work: V.GoalPhaseWorkView) =
    DevelopmentOperationalView.json(work.operatingProfile.get).hcursor.downField("dispatch")

  private def _route(view: V.GoalPhaseAdvanceResult, role: String): Json = {
    val issued = view.issuedWorkContext.get
    val work = view.work.get
    val candidates = _dispatch(work).get[Vector[String]]("candidates").toOption.get
    Json.obj("schemaVersion" -> "sm-workflow.caller-route-observation.v1".asJson,
      "source" -> _origin.asJson, "revision" -> issued.expectedRevision.toLong.asJson,
      "state" -> Json.obj("schema" -> "sm-workflow.caller-dispatch.v1".asJson, "status" -> "RETURNED".asJson,
        "routeSelection" -> Json.obj("schema" -> "sm-workflow.caller-route-selection.v1".asJson,
          "session" -> view.sessionId.asJson, "continuation" -> issued.continuationId.asJson,
          "kind" -> work.kind.asJson, "route" -> "codex".asJson, "disposition" -> "selected".asJson,
          "reason" -> "candidate-available".asJson),
        "request" -> Json.obj("session_id" -> view.sessionId.asJson,
          "work" -> Json.obj("kind" -> work.kind.asJson, "step_identity" -> work.stepIdentity.asJson),
          "issued_work_context" -> Json.obj("run_id" -> issued.runId.asJson,
            "continuation_id" -> issued.continuationId.asJson, "expected_revision" -> issued.expectedRevision.asJson,
            "execution_requirement" -> Json.obj("disposition" -> Json.obj("origin_context_identity" -> _origin.asJson)))),
        "policy" -> Json.obj("candidates" -> candidates.asJson), "attempts" -> Json.arr(),
        "resolved" -> Json.obj("candidate" -> role.asJson)))
  }

  "Installed delegated Step repair" should {
    "retain a plain caller-attributed decline and issue only the next captured assignment" in {
      Given("an isolated Phase using the old CAR and real Compile and ADMISSION")
      val retained = sys.props.get("smworkflow.spec.providerDecline.retainedReview").map(value => Path.of(value).toRealPath())
      val scenario = retained.fold {
        val fresh = F.fresh("p30-provider-decline", bootstrapSelectedInput = false,
          sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable), repairContinuation = true)
        _configure(fresh)
        fresh
      } { capture =>
        val root = capture.getParent.getParent
        val config = _read(root.resolve(".textus/config.json"))
        val definition = parse(config.hcursor.get[String]("sm-workflow.runtime.definition").toOption.get).toOption.get
        val host = take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(definition))
        val plan = _read(root.resolve("goal-plan.json")).as[GoalPhaseOrderedProgression.Plan].toOption.get
        F.reopenCanonicalSource(root, host, plan, 1000)
      }
      val old = _path("old")
      val current = _path("current")
      val assembly = scenario.root.resolve(".textus/assembly.yaml")
      def invoke(using executable: Path)(service: String, op: String, args: Vector[String]): F.Result =
        scenario.callInstalled(executable, service, op, args, assemblyDescriptor = Some(assembly))
      def goal(using executable: Path)(op: String, args: String*): F.Result = invoke("GoalPhaseService", op, args.toVector)
      def prepared(using executable: Path)(op: String, value: RecordPresentable): Unit = {
        val result = invoke("NativeWorkflowPreparationService", op,
          Vector("--input", _json(value), "--preparationFormat", "legacy-full"))
        withClue(result.boundedDiagnostic) { result.exitCode shouldBe 0 }
        scenario.selectPreparedImport(result)
      }
      def read(using executable: Path)(call: F.Result): V.GoalPhaseAdvanceResult =
        scenario.readGoalPhaseResult(call,
          reference => invoke("WorkflowRetainedWorkService", "readWorkflowRetainedWork", Vector("--input", _json(reference))),
          reference => invoke("WorkflowRetainedWorkService", "readWorkflowRetainedSnapshot", Vector("--input", _json(reference))))
      def file(name: String, json: String): String =
        Files.writeString(scenario.root.resolve(name + ".json"), json).toUri.toASCIIString
      def reference(name: String): V.WorkflowArtifactReference = V.WorkflowArtifactReference(name, "1")
      def evidence(view: V.GoalPhaseAdvanceResult, label: String, executor: String): V.WorkflowExecutionEvidence = {
        val issued = DevelopmentOperationalView.json(view.issuedWorkContext.get.executionRequirement)
        val binding = issued.hcursor.downField("disposition")
        val role = _dispatch(view.work.get).get[String]("role").toOption.get
        V.WorkflowExecutionEvidence(Vector(reference(label)), Some(executor), None, Some(V.WorkflowExecutionObservation(
          binding.get[String]("placement").toOption.get,
          binding.get[String]("origin_context_identity").orElse(binding.get[String]("originContextIdentity")).toOption.get,
          executor, role)))
      }
      def submit(using executable: Path)(view: V.GoalPhaseAdvanceResult, label: String, body: Json,
        observed: V.WorkflowExecutionEvidence, route: Option[Json] = None): F.Result =
        goal(view.submitOperation.get, (Vector("--sessionId", view.submitSessionId.get,
          "--resultResource", file(label + "-result", body.noSpaces), "--resultReference", _json(reference(label)),
          "--executionEvidence", _json(observed)) ++ route.toVector.flatMap(r => Vector("--callerRouteObservation", r.noSpaces))) *)
      val session = retained.map(path => _read(path).hcursor.get[String]("session_id").toOption.get).getOrElse {
        given Path = old
        prepared("prepareGoalStart", scenario.selectedGoalPreparationInput)
        goal("startGoalPhase", "--input", _json(scenario.host.goal.input)).business[V.GoalPhaseStartResult].sessionId
      }
      def advance(using executable: Path)(): F.Result = goal("advanceGoalPhase", "--sessionId", session)
      val repository = scenario.root.resolve("repository")
      val repair = {
        given Path = old
        if (retained.isEmpty) {
          val initial = read(advance())
          Files.writeString(repository.resolve("value.txt"), "expected\n")
          val implementation = Json.obj("outcome" -> "completed".asJson, "summary" -> "Fixture implementation".asJson, "findings" -> Json.arr())
          submit(initial, "implemented", implementation, evidence(initial, "implemented", "fixture-implementer"))
            .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        }
        val processmarker = scenario.root.resolve("sbt-executions.txt")
        val priorprocesses = retained.map(_ => Files.readString(processmarker))
        val reviewed = advance()
        val review = read(reviewed)
        priorprocesses.foreach { processes =>
          Files.readString(processmarker) shouldBe processes
          val original = _read(retained.get).hcursor.downField("issued_work_context").get[String]("continuation_id").toOption.get
          review.issuedWorkContext.get.continuationId shouldBe original
        }
        val checks = review.work.get.review.get.checks
        checks.map(c => c.identity -> c.exitCode) shouldBe Vector("compile" -> Some(0), "test" -> Some(0))
        checks.last.stdout should include ("CNCF-ADMISSION-V1 completed")
        val finding = "The product behavior needs a narrow correction"
        val body = Json.obj("outcome" -> "repair".asJson, "summary" -> "Fixture independent review".asJson,
          "findings" -> Vector(finding).asJson)
        val checked = evidence(review, "needs-repair", "fixture-independent-reviewer")
        val issued = reviewed.business[V.GoalPhaseAdvanceResult].retainedWork.map(_.resource)
          .getOrElse(reviewed.invocation.stdout.toUri.toASCIIString)
        prepared("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review", issued,
          file("review-evidence-result", body.noSpaces), file("review-evidence-ref", _json(reference("needs-repair"))),
          file("review-evidence-execution", _json(checked)), "normal-development-host", "2026-10-07T00:00:00Z",
          "entity:smworkflow.cli.host_evidence", None))
        submit(review, "needs-repair", body, checked).business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        read(advance())
      }
      repair.work.get.kind shouldBe "RepairStep"
      repair.work.get.issues.get.issues.map(_.status) should contain ("OPEN")
      val candidates = _dispatch(repair.work.get).get[Vector[String]]("candidates").toOption.get
      candidates shouldBe Vector("ordinary", "difficult", "hardest")
      val route = _route(repair, candidates.head)
      val decline = Json.obj("outcome" -> "declined".asJson, "summary" -> "Fixture editor returned without edits".asJson, "findings" -> Json.arr())
      val observed = evidence(repair, "declined-editor", "fixture-first-repair")
      val before = (scenario.candidateHead, scenario.candidateIndexDiff, scenario.candidateWorktreeDiff)
      val processes = Files.readString(scenario.root.resolve("sbt-executions.txt"))
      val refused = submit(using old)(repair, "declined-editor", decline, observed, Some(route))
      refused.exitCode should not be 0
      Files.readString(refused.invocation.stderr) should include ("plain attributable explanation")

      When("the same saved RepairStep is submitted to the corrected CAR")
      given Path = current
      val crossed = route.mapObject(_.add("revision", (repair.issuedWorkContext.get.expectedRevision.toLong + 1L).asJson))
      submit(repair, "declined-editor", decline, observed, Some(crossed)).exitCode should not be 0
      val uncertain = route.mapObject(_.add("state", route.hcursor.downField("state").focus.get
        .mapObject(_.add("status", "UNCERTAIN".asJson))))
      val unresolved = submit(repair, "declined-editor", decline, observed, Some(uncertain))
      unresolved.exitCode should not be 0
      Files.readString(unresolved.invocation.stderr) should include ("requires a returned caller dispatch observation")
      val source = repository.resolve("value.txt")
      val bytes = Files.readAllBytes(source)
      try {
        Files.writeString(source, "partial edit\n")
        val edited = submit(repair, "declined-editor", decline, observed, Some(route))
        edited.exitCode should not be 0
        Files.readString(edited.invocation.stderr) should include ("changed candidate or partial edits")
      } finally Files.write(source, bytes)
      submit(repair, "declined-editor", decline, observed, Some(route))
        .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val replacement = read(advance())

      Then("one successor retains the candidate, issue ledger, validation and repair accounting")
      replacement.sessionId shouldBe repair.sessionId
      replacement.repairProgress shouldBe repair.repairProgress
      val original = repair.work.get
      val next = replacement.work.get
      next.issues shouldBe original.issues
      next.repairDirective shouldBe original.repairDirective
      next.selectedPlan shouldBe original.selectedPlan
      next.completed shouldBe original.completed
      next.review shouldBe original.review
      next.checksReceipt shouldBe original.checksReceipt
      _dispatch(next).get[Vector[String]]("candidates").toOption.get shouldBe candidates.tail
      replacement.issuedWorkContext.get.continuationId should not be repair.issuedWorkContext.get.continuationId
      submit(repair, "declined-editor", decline, observed, Some(route)).exitCode should not be 0
      read(advance()).issuedWorkContext shouldBe replacement.issuedWorkContext
      (scenario.candidateHead, scenario.candidateIndexDiff, scenario.candidateWorktreeDiff) shouldBe before
      Files.readString(scenario.root.resolve("sbt-executions.txt")) shouldBe processes
      Files.writeString(scenario.root.resolve("provider-decline-fixture-passed.json"), Json.obj(
        "session" -> session.asJson, "original" -> repair.issuedWorkContext.get.continuationId.asJson,
        "successor" -> replacement.issuedWorkContext.get.continuationId.asJson,
        "originalCandidates" -> candidates.asJson, "successorCandidates" -> candidates.tail.asJson,
        "priorSbtLaunches" -> processes.linesIterator.size.asJson, "additionalSbtLaunches" -> 0.asJson).spaces2)
    }
  }
}
