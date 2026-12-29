package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path, StandardOpenOption}
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncNativeMergeValidation as C
import RepositorySyncPurpose as P
import RepositorySyncFormalFailureContinuation as N
import RepositorySyncNativeProgressStore as ProgressStore
import RepositorySyncRepairBudgetContinuation as B
import SplitPhaseExplicitPartitionFixture.take

/** Genuine normal SBT processes in a tiny product repository. The failure is
  * the SBT launcher's actual nonzero exit under an isolated invalid JVM launch option;
  * neither a success provider nor an authored process receipt participates.
  * @since Nov. 3, 2026
  * @version Nov. 20, 2026
  * @version Dec. 29, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeRepositoryFormalFailureContinuationCliSpec extends NativeRepositoryFormalFailureContinuationCases(false)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeRepositoryLocalFormalFailureContinuationCliSpec extends NativeRepositoryFormalFailureContinuationCases(true)

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeRepositoryLocalRepairBudgetCliSpec
    extends NativeRepositoryFormalFailureContinuationCases(localHop = true, budgetOnly = true)

private[admission] abstract class NativeRepositoryFormalFailureContinuationCases(localHop: Boolean, budgetOnly: Boolean = false)
    extends AnyWordSpec with Matchers with GivenWhenThen
    with NativeRepositoryContinuationCliFixture {
  private val _plan_key = GoalPhaseWholePhaseCandidateRecovery.processPlanKey
  private val _checks = Vector(C.Check("formal-compile", 1, WorkflowSbtValidation.Kind.Compile),
    C.Check("formal-test", 2, WorkflowSbtValidation.Kind.Test), C.Check("formal-lint", 3, WorkflowSbtValidation.Kind.FixCheck))
  private def _array(value: Json, name: String): Vector[Json] = value.hcursor.get[Vector[Json]](name).toOption.get
  private def _plan(scenario: NativeWorkflowCliFixture.Scenario, purpose: Boolean, broken: Boolean,
    breakCompile: Boolean): Json = {
    val original = (for {
      config <- parse(Files.readString(scenario.root.resolve(".textus/config.json")))
      raw <- config.hcursor.get[String](_plan_key)
      plan <- parse(raw)
    } yield plan).fold(error => fail(error.getMessage), identity)
    val base = process_plan(scenario.root, "Equal", scenario.host.goal).mapObject { fields =>
      Vector("workspaces" -> "identity", "workspaceGrants" -> "workspaceId").foldLeft(fields) {
        case (current, (key, field)) =>
          val retained = _array(original, key).filter(_.hcursor.get[String](field).toOption.contains("prepared-imports"))
          require(retained.size == 1, s"Expected exactly one prepared-imports entry in $key")
          current.add(key, current(key).get.mapArray(_ ++ retained))
      }
    }
    val selections = Vector(SbtOperation.Compile, SbtOperation.Test, SbtOperation.FixCheck).zipWithIndex.map { (operation, index) =>
      TypedSbtHostPlanFixture.plan(scenario.root, TypedSbtHostPlanFixture.normalExecutable, Vector(index + 1), operation = operation)
    }
    val programs = selections.zipWithIndex.flatMap { (selected, index) => _array(selected, "sbtPrograms").map { program =>
      val target = if (purpose) program.mapObject(_.add("target", "purpose-slot-1".asJson)) else program
      if (broken && index == (if (breakCompile) 0 else 1)) target.mapObject(fields => fields.add("environment", fields("environment").get.mapObject(
        _.add("JAVA_TOOL_OPTIONS", "-XX:SmWorkflowInvalidFixtureOption".asJson)))) else target
    }}
    val workspaces = if (purpose) _array(base, "workspaces") else
      (_array(base, "workspaces") ++ selections.flatMap(_array(_, "workspaces"))).distinct
    val grants = if (purpose) _array(base, "workspaceGrants") else
      (_array(base, "workspaceGrants") ++ selections.flatMap(_array(_, "workspaceGrants"))).distinct
    base.mapObject(fields => fields.add("sbtPrograms", programs.asJson).add("workspaces", workspaces.asJson)
      .add("workspaceGrants", grants.asJson).add("grants", fields("grants").get.mapArray(_.map(_.mapObject(grant =>
        grant.add("capabilities", grant("capabilities").get.mapArray(existing =>
          (existing ++ programs.map(_.hcursor.get[Json]("capability").toOption.get)).distinct)))))))
  }
  private def _parameters(purpose: Boolean): Map[String, String] = {
    val impact = RepositorySyncProgramImpact.Policy(_checks.map(check => RepositorySyncProgramImpact.Coverage(check,
      Vector("value.txt", "src", "build.sbt", "project"), Vector("value.txt", "src", "build.sbt", "project"),
      "Real product and build inputs require the fixed checks")), _checks,
      Vector("src", "build.sbt", "project"), "Selected build and product checks", Vector.empty)
    val slot = P.Slot("purpose-slot-1", _checks,
      GoalPhaseStepAssessment.Policy("formal-purpose", "code", "required", "off", "off", Vector.empty))
    maintenance_parameters() ++ Map("sm-workflow.repository-sync.program-inputs" -> impact.asJson.noSpaces,
      "sm-workflow.repository-sync.dirty-purposes" -> P.Policy(Vector(slot), Vector.empty).asJson.noSpaces)
  }
  private def _scenario(name: String, purpose: Boolean, localHop: Boolean = false): NativeWorkflowCliFixture.Scenario = {
    val scenario = fresh(name, checked = true)
    val repository = Path.of(scenario.host.target.root)
    Files.writeString(repository.resolve("project/plugins.sbt"), "addSbtPlugin(\"ch.epfl.scala\" % \"sbt-scalafix\" % \"0.12.1\")\n")
    Files.copy(Path.of(".scalafix.conf").toAbsolutePath, repository.resolve(".scalafix.conf"))
    Files.writeString(repository.resolve("build.sbt"), "\naddCommandAlias(\"fixCheck\", \"Test / scalafix --check\")\n", StandardOpenOption.APPEND)
    git(scenario.root, "-C", repository.toString, "add", "--", "build.sbt", "project/plugins.sbt", ".scalafix.conf")
    git(scenario.root, "-C", repository.toString, "commit", "-m", "Retain genuine isolated build and lint inputs")
    git(scenario.root, "-C", repository.toString, "push", scenario.host.target.endpoint, "HEAD:refs/heads/main")
    if (!purpose) {
      val peer = scenario.root.resolve("formal-peer")
      git(scenario.root, "clone", "--branch", "main", "--", scenario.host.target.endpoint, peer.toString)
      Files.writeString(peer.resolve("value.txt"), if (localHop) "incorrect\n" else "expected\n")
      git(scenario.root, "-C", peer.toString, "add", "--", "value.txt")
      git(scenario.root, "-C", peer.toString, "commit", "-m", "Remote product input")
      git(scenario.root, "-C", peer.toString, "push", scenario.host.target.endpoint, "HEAD:refs/heads/main")
      Files.writeString(repository.resolve("docs/formal-local.md"), "independent local document\n")
      git(scenario.root, "-C", repository.toString, "add", "--", "docs/formal-local.md")
      git(scenario.root, "-C", repository.toString, "commit", "-m", "Local independent document")
    }
    if (localHop) {
      val descriptor = scenario.root.resolve(".textus/assembly.yaml")
      val assembly = Files.readString(descriptor)
      Files.writeString(descriptor, assembly.replace("security:\n",
        """  - namespace: org.simplemodeling.textus
          |    id: AiRuntime
          |    version: 0.2.4-SNAPSHOT
          |    capabilities: [textus-ai.bounded-task.v1, textus-ai.bounded-included-task.v1]
          |security:
          |""".stripMargin))
      git(scenario.root, "-C", repository.toString, "fetch", "origin")
      git(scenario.root, "-C", repository.toString, "worktree", "add", "-b", "contribution",
        scenario.root.resolve("contribution").toString, "origin/main")
      val contribution = scenario.root.resolve("contribution")
      Files.writeString(contribution.resolve("docs/formal-contribution.md"), "Independent contribution\n")
      git(scenario.root, "-C", contribution.toString, "add", "--", "docs/formal-contribution.md")
      git(scenario.root, "-C", contribution.toString, "commit", "-m", "Local contribution document")
    }
    val parameters = _parameters(purpose) + (_plan_key -> _host_plan(scenario, purpose, localHop, broken = true).noSpaces)
    // A source-launched fixture has no CAR from which to mount Scala tool
    // recipes. This episode uses only the explicitly registered SBT programs.
    val configured = if (budgetOnly && !sys.props.contains("smworkflow.spec.installedCommand"))
      parameters + ("textus.subsystem.process-execution.packaged-scala-tools" -> "[]")
    else parameters
    configure(scenario, configured)
    scenario
  }
  private def _host_plan(scenario: NativeWorkflowCliFixture.Scenario, purpose: Boolean, localHop: Boolean, broken: Boolean,
    breakCompile: Boolean = false): Json = {
    val plan = _plan(scenario, purpose, broken, breakCompile)
    if (!localHop) plan
    else {
      val source = "sm-workflow-repository"
      val main = "formal-canonical-main"
      val capability = "formal-canonical-git"
      val component = org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name
      val repositories = _array(plan, "gitRepositories")
      val definition = repositories.find(_.hcursor.get[String]("target").contains(source)).get
      val canonical = definition.mapObject(_.add("target", main.asJson)
        .add("identity", "formal-canonical-family".asJson).add("capability", capability.asJson))
      plan.mapObject(_.add("gitRepositories", (repositories.map(value =>
          if (value == definition) value.mapObject(_.add("localBranch", "contribution".asJson)) else value) :+ canonical).asJson)
        .add("workspaces", (_array(plan, "workspaces").map(value =>
          if (value.hcursor.get[String]("identity").contains(source))
            value.mapObject(_.add("root", scenario.root.resolve("contribution").toString.asJson)) else value) :+
          Json.obj("identity" -> main.asJson, "root" -> scenario.root.resolve("repository").toString.asJson)).asJson)
        .add("workspaceGrants", (_array(plan, "workspaceGrants") :+ Json.obj(
          "componentId" -> component.asJson, "workspaceId" -> main.asJson, "access" -> "manage".asJson)).asJson)
        .add("grants", _array(plan, "grants").map(value =>
          if (value.hcursor.get[String]("componentId").contains(component))
            value.mapObject(fields => fields.add("capabilities", fields("capabilities").get.mapArray(_ :+ capability.asJson)))
          else value).asJson))
    }
  }
  private def _formal(scenario: NativeWorkflowCliFixture.Scenario, session: String): Vector[(String, C.Receipt)] =
    receipts(scenario, session).flatMap(receipt => {
      val value = receipt.payload.value
      val last = if (receipt.reference.identity.contains("validation-result-") ||
          receipt.reference.identity.matches(".*-check-[0-9]+-result"))
        value.validation.map(_.receipts).orElse(value.purposes.map(_.receipts)).flatMap(_.lastOption)
        else None
      last.filter(_.sbt.nonEmpty).map(receipt.reference.identity -> _)
    }).sortBy(_._1)

  if (!localHop) "RS-FORMAL-02 isolated public CLI" should {
    for (purpose <- Vector(true, false)) {
      s"retain the failed ${if (purpose) "Purpose" else "merge"} receipt and run one new attempt after host correction" in {
        Given("a tiny real candidate whose first product check succeeds and second SBT launcher exits nonzero under an invalid JVM launch option")
        val stage = episode_stage("formalFailure")
        val route = if (purpose) "purpose" else "merge"
        val reopened = Option.when(stage == "after")(reopen_episode("formalFailure", route))
        val scenario = reopened.fold(_scenario("formal-" + route, purpose))(_._1)
        val repository = Path.of(scenario.host.target.root)
        if (purpose && stage != "after") Files.writeString(repository.resolve("value.txt"), "expected\n")
        val session = reopened.fold(start(scenario))(_._2)
        val failedcall = if (stage == "after") None else {
          When("ordinary Advance observes the real isolated candidate")
          val first = advance(scenario, session)
          Some(if (purpose) {
            Then("the runtime requests a Purpose result")
            first.business[V.RepositorySyncAdvanceResult].submitOperation shouldBe Some("submitRepositoryPurposeResult")
            val request = purpose_inputs(scenario).head
            val result = P.Result("resolved", "Fixture-authored actual product purpose", Vector(P.Group("product-input",
              "Correct the actual product input", "fix: retain expected product input", Vector.empty,
              Vector(P.Content("value.txt", Some("expected\n"))), Vector.empty, "The isolated product consumes value.txt")),
              request.files.map(_.path).filterNot(_ == "value.txt"))
            When("the fixture submits its actual product purpose")
            val submitted = submit_purpose(scenario, session, result)
            Then("the runtime accepts the Purpose result")
            submitted.business[V.RepositorySyncConflictSubmissionResult].accepted shouldBe true
            When("ordinary Advance checks the resulting candidate under the broken host context")
            advance(scenario, session)
          } else first)
        }
        val old = current(scenario, session)
        val original = _formal(scenario, session)
        Then("the original receipts retain a successful prefix and a nonzero formal failure")
        original.map(_._2.identity).toSet shouldBe Set("formal-compile", "formal-test")
        original.find(_._2.identity == "formal-test").get._2.exitCode.exists(_ != 0) shouldBe true
        if (stage == "before") {
          When("the old installed runtime episode and its actual stdout are retained before publication")
          retain_episode("formalFailure", route, scenario, session, failedcall.get.invocation.stdout)
          Then("the retained session remains active with both original formal receipts")
          old.lifecycle shouldBe Lifecycle.Active
          original.size shouldBe 2
        } else {
          val originalrepaircount = old.history.flatMap(_.suspension).count(_.continuationIdentity.value.contains(":native-repair:"))
          val head = git(scenario.root, "-C", repository.toString, "rev-parse", "HEAD")
          val index = git(scenario.root, "-C", repository.toString, "write-tree")
          When("the host is corrected and public description observes its actual resolved context")
          val correctedplan = _plan(scenario, purpose, broken = false, breakCompile = false)
          configure(scenario, Map(_plan_key -> correctedplan.noSpaces))
          val described = describe(scenario, session)
          val description = described.business[V.RepositorySyncValidationContinuationDescriptionResult]
          val target = take(RepositorySyncValidationContinuation.anyTargetC(description.target)) match {
            case RepositorySyncValidationContinuation.FormalFailureTarget(value) => value
            case _ => fail("This fixture requires a formal failure continuation target")
          }
          Then("the target binds the immutable failed check, successful prefix and full corrected host plan")
          target.failed shouldBe original.find(_._2.identity == "formal-test").get._2
          target.successfulPrefix.last.identity shouldBe "formal-compile"
          target.processPlan shouldBe correctedplan
          When("prepared direction is submitted after the described host plan changes again")
          val input = direction(scenario, session, described, N.choices.head, target.pending.nonEmpty, target.pending.nonEmpty)
          val changedplan = correctedplan.mapObject(fields => fields.add("sbtPrograms",
            fields("sbtPrograms").get.mapArray(_.map(_.mapObject(program => program.add("limits",
              program("limits").get.mapObject(_.add("executionTimeoutMillis", Json.fromLong(179999L)))))))))
          configure(scenario, Map(_plan_key -> changedplan.noSpaces))
          val refused = adopt(scenario, input)
          Then("the changed host context is refused without changing the session")
          refused.exitCode should not be 0
          (Files.readString(refused.invocation.stdout) + Files.readString(refused.invocation.stderr)) should
            include("formal target drifted; describe again")
          current(scenario, session) shouldBe old
          When("the exact described host context is restored and its prepared direction is adopted")
          configure(scenario, Map(_plan_key -> correctedplan.noSpaces))
          val adoption = adopt(scenario, input)
          Then("adoption appends direction without replaying checks, modifying Git or incrementing repair counters")
          adoption.business[V.RepositorySyncValidationContinuationAdoptionResult].outcome shouldBe "adopted"
          _formal(scenario, session) shouldBe original
          current(scenario, session).history.flatMap(_.suspension).count(_.continuationIdentity.value.contains(":native-repair:")) shouldBe originalrepaircount
          git(scenario.root, "-C", repository.toString, "rev-parse", "HEAD") shouldBe head
          git(scenario.root, "-C", repository.toString, "write-tree") shouldBe index
          When("the same prepared direction is submitted again")
          val repeated = adopt(scenario, input)
          Then("the direction is reported as already adopted")
          repeated.business[V.RepositorySyncValidationContinuationAdoptionResult].outcome shouldBe "already-adopted"
          if (target.pending.nonEmpty) {
            val reference = V.WorkflowArtifactReference("stale-old-repair-result", "1")
            When("the old merge worker submits its superseded repair result")
            val stale = scenario.repositoryCall("submitNativeMergeRepair", Vector("--sessionId", session, "--result",
              "{\"decision\":\"decision-needed\",\"rationale\":\"Stale old worker proposal\",\"replacements\":[]}",
              "--resultReference", json(reference), "--executionEvidence",
              json(V.WorkflowExecutionEvidence(Vector(reference), Some("stale-old-worker"), None, None))))
            Then("the stale repair result is refused")
            stale.exitCode should not be 0
          }
          When("separate normal Advance uses the same candidate under the exact adopted host context")
          val next = advance(scenario, session)
          Then("only the failed check obtains a new attempt and the successful prefix and old failure are immutable")
          withClue(next.invocation.logs) {
            if (purpose) {
              next.exitCode should not be 0
              (Files.readString(next.invocation.stdout) + Files.readString(next.invocation.stderr)) should
                include("Code admission requires compilation and actually executed nonempty focused behavioral tests")
            } else {
              next.exitCode shouldBe 0
            }
          }
          val after = _formal(scenario, session)
          original.foreach(value => after should contain(value))
          after.count(_._2.identity == "formal-compile") shouldBe 1
          after.count(_._2.identity == "formal-test") shouldBe 2
          after.find(value => value._1.startsWith(session + ":native-" + N.namespace(target)) || value._1.contains("-host-" + target.frontierRevision))
            .exists(_._2.exitCode.contains(0)) shouldBe true
          if (purpose) {
            after.filter(_._2.identity == "formal-lint").map(_._2.exitCode) shouldBe Vector(Some(0))
          }
          When("the old target is submitted after the new validation attempt")
          val obsolete = adopt(scenario, input)
          Then("the obsolete target is refused")
          obsolete.exitCode should not be 0
        }
      }
    }
  }

  if (localHop && !budgetOnly) "RS-FORMAL-02 local-first public CLI" should {
    "resume the repaired local hop after a formal Compile failure and retain all earlier effects" in {
      Given("a local-first merge repair whose previous candidate passed Compile and failed Test")
      val stage = episode_stage("formalFailure")
      val reopened = Option.when(stage == "after")(reopen_episode("formalFailure", "local-repair"))
      val scenario = reopened.fold(_scenario("formal-local-repair", purpose = false, localHop = true))(_._1)
      val repository = Path.of(scenario.host.target.root)
      val session = reopened.fold(scenario.repositoryCall("startRepositorySync", Vector("--input",
        """{"repositoryIdentity":"sm-workflow-repository","syncMode":"FULL_STATE","mainIntegration":"local-first"}"""))
        .business[V.RepositorySyncStartResult].sessionId)(_._2)
      def nextRepair(): NativeWorkflowCliFixture.Result = {
        var output = advance(scenario, session)
        var result = output.businessBounded[V.RepositorySyncAdvanceResult]
        var steps = 0
        while (!result.submitOperation.contains("submitNativeMergeRepair") && steps < 8) {
          Set("Progress", "Wait") should contain(result.kind)
          output = advance(scenario, session)
          result = output.businessBounded[V.RepositorySyncAdvanceResult]
          steps += 1
        }
        withClue(output.boundedDiagnostic) { result.submitOperation shouldBe Some("submitNativeMergeRepair") }
        output
      }
      val failed = if (reopened.nonEmpty) None else {
        val first = nextRepair()
        val issued = first.businessBounded[V.RepositorySyncAdvanceResult]
        val repair = issued.retainedWork.fold(issued) { retained =>
          val full = scenario.callService("WorkflowRetainedWorkService", "readWorkflowRetainedWork", Vector("--input", json(retained)))
            .businessBounded[V.WorkflowRetainedWorkReadResult]
          take(V.RepositorySyncAdvanceResult.createC(full.response))
        }.repair.get
        repair.validationFailure shouldBe Some("formal-test")
        repair.files.exists(_.path == "value.txt") shouldBe true
        val result = V.RepositorySyncNativeMergeRepairResult("repaired", "Restore the product input.",
          repair.files.map(file => if (file.path == "value.txt") file.copy(text = "expected\n") else file), None)
        val reference = V.WorkflowArtifactReference("local-formal-repair-result", "1")
        scenario.repositoryCall("submitNativeMergeRepair", Vector("--sessionId", session, "--result", json(result),
          "--resultReference", json(reference), "--executionEvidence",
          json(V.WorkflowExecutionEvidence(Vector(reference), Some("local-formal-repair-author"), None, None))))
          .business[V.RepositorySyncNativeMergeRepairSubmissionResult].accepted shouldBe true
        // The repaired source is sound. A fixed host launcher option causes its
        // actual Compile invocation to fail before this candidate reaches Test.
        configure(scenario, Map(_plan_key -> _host_plan(scenario, purpose = false, localHop = true,
          broken = true, breakCompile = true).noSpaces))
        Some(nextRepair())
      }
      val old = current(scenario, session)
      old.history.exists(_.causation.value == "repository-local-main-phase:local") shouldBe true
      val original = _formal(scenario, session)
      original.filter(_._2.identity == "formal-compile").map(_._2.exitCode).toSet shouldBe Set(Some(0), Some(1))
      original.filter(_._2.identity == "formal-test").map(_._2.exitCode) shouldBe Vector(Some(1))
      val repairedFailure = original.find(_._1.matches(".*-local-main-local-repair-[0-9]+-validation-result-2")).get
      repairedFailure._2.identity shouldBe "formal-compile"
      When("the fixed Compile program is corrected and public description observes the same candidate")
      configure(scenario, Map(_plan_key -> _host_plan(scenario, purpose = false, localHop = true, broken = false).noSpaces))
      val described = describe(scenario, session)
      if (stage == "before") {
        described.exitCode should not be 0
        described.boundedDiagnostic should include("formal failure target is incomplete or crossed")
        retain_episode("formalFailure", "local-repair", scenario, session, failed.get.invocation.stdout)
      } else {
        val description = described.business[V.RepositorySyncValidationContinuationDescriptionResult]
        val target = take(RepositorySyncValidationContinuation.anyTargetC(description.target)) match {
          case RepositorySyncValidationContinuation.FormalFailureTarget(value) => value
          case _ => fail("Expected a formal failure continuation")
        }
        description.choices should contain("AuthorizeNewValidationAfterHostCorrection")
        target.sourceNamespace should startWith("repair-")
        target.failureReference.identity shouldBe repairedFailure._1
        target.failed shouldBe repairedFailure._2
        target.successfulPrefix.map(_.identity) shouldBe Vector("index-local", "index-remote")
        val index = git(scenario.root, "-C", repository.toString, "write-tree")
        target.indexTree shouldBe index
        val input = direction(scenario, session, described, N.choices.head, true, true)
        def remote(key: String): String = key.replace("local-main-local-", "local-main-remote-")
        def reference(key: String): ContextReference = ContextReference(session + ":native-" + key, "1")
        val otherhop = target.copy(candidateKey = remote(target.candidateKey), failureKey = remote(target.failureKey),
          intentKey = remote(target.intentKey), candidateReference = reference(remote(target.candidateKey)),
          failureReference = reference(remote(target.failureKey)), intentReference = reference(remote(target.intentKey)))
        val crossed = Vector(input.copy(target = N.publicRecord(otherhop)),
          input.copy(target = N.publicRecord(target.copy(indexTree = "f" * 40))),
          input.copy(sessionId = "unrelated-session"))
        crossed.foreach(value => adopt(scenario, value).exitCode should not be 0)
        current(scenario, session) shouldBe old
        adopt(scenario, input).business[V.RepositorySyncValidationContinuationAdoptionResult].outcome shouldBe "adopted"
        adopt(scenario, input).business[V.RepositorySyncValidationContinuationAdoptionResult].outcome shouldBe "already-adopted"
        _formal(scenario, session) shouldBe original
        current(scenario, session).history.take(old.history.size) shouldBe old.history
        Then("only a single new Compile runs for the candidate and the old receipts remain unchanged")
        val advanced = advance(scenario, session)
        withClue(advanced.boundedDiagnostic) { advanced.exitCode shouldBe 0 }
        val after = _formal(scenario, session)
        original.foreach(value => after should contain(value))
        val newCompiles = after.filter(_._2.identity == "formal-compile").filterNot(original.contains)
        newCompiles.map(_._2.exitCode) shouldBe Vector(Some(0))
        newCompiles.head._1 should include("local-main-local-formal-failure-")
        val newTests = after.filter(_._2.identity == "formal-test").filterNot(original.contains)
        newTests.map(_._2.exitCode) shouldBe Vector(Some(0))
        newTests.head._1 should include("local-main-local-formal-failure-")
        git(scenario.root, "-C", repository.toString, "write-tree") shouldBe index
        advance(scenario, session).exitCode shouldBe 0
        _formal(scenario, session) shouldBe after
      }
    }
  }

  private def _next_local_repair(scenario: NativeWorkflowCliFixture.Scenario, session: String,
    exhausted: Boolean = false): NativeWorkflowCliFixture.Result = {
    def reached(value: V.RepositorySyncAdvanceResult): Boolean =
      if (exhausted) value.condition.contains("native-repair-limit")
      else value.submitOperation.contains("submitNativeMergeRepair")
    var output = advance(scenario, session)
    var result = output.businessBounded[V.RepositorySyncAdvanceResult]
    var steps = 0
    while (!reached(result) && steps < 8) {
      Set("Progress", "Wait") should contain(result.kind)
      output = advance(scenario, session)
      result = output.businessBounded[V.RepositorySyncAdvanceResult]
      steps += 1
    }
    withClue(output.boundedDiagnostic) { reached(result) shouldBe true }
    output
  }

  private def _submit_local_repair(scenario: NativeWorkflowCliFixture.Scenario, session: String,
    issue: NativeWorkflowCliFixture.Result, text: String, suffix: String): Unit = {
    val issued = issue.businessBounded[V.RepositorySyncAdvanceResult]
    val repair = issued.retainedWork.fold(issued) { retained =>
      val full = scenario.callService("WorkflowRetainedWorkService", "readWorkflowRetainedWork", Vector("--input", json(retained)))
        .businessBounded[V.WorkflowRetainedWorkReadResult]
      take(V.RepositorySyncAdvanceResult.createC(full.response))
    }.repair.get
    repair.validationFailure shouldBe Some("formal-test")
    repair.files.exists(_.path == "value.txt") shouldBe true
    val result = V.RepositorySyncNativeMergeRepairResult("repaired", "Update the isolated product input.",
      repair.files.map(file => if (file.path == "value.txt") file.copy(text = text) else file), None)
    val reference = V.WorkflowArtifactReference("local-formal-repair-result-" + suffix, "1")
    scenario.repositoryCall("submitNativeMergeRepair", Vector("--sessionId", session, "--result", json(result),
      "--resultReference", json(reference), "--executionEvidence",
      json(V.WorkflowExecutionEvidence(Vector(reference), Some("local-formal-repair-author"), None, None))))
      .business[V.RepositorySyncNativeMergeRepairSubmissionResult].accepted shouldBe true
  }

  private def _start_local(scenario: NativeWorkflowCliFixture.Scenario): String =
    scenario.repositoryCall("startRepositorySync", Vector("--input",
      """{"repositoryIdentity":"sm-workflow-repository","syncMode":"FULL_STATE","mainIntegration":"local-first"}"""))
      .business[V.RepositorySyncStartResult].sessionId

  private def _budget_direction(scenario: NativeWorkflowCliFixture.Scenario, session: String,
    described: NativeWorkflowCliFixture.Result): V.RepositorySyncRepairBudgetContinuationAdoptionInput = {
    val description = described.businessBounded[V.RepositorySyncRepairBudgetContinuationDescriptionResult]
    val target = take(B.targetC(description.target))
    val participant = target.context.participantIdentity
    val directory = Files.createTempDirectory(scenario.root, "local-budget-direction-")
    val reference = V.WorkflowArtifactReference(directory.getFileName.toString, "1")
    val answer = V.RepositorySyncRepairBudgetContinuationAnswer("ContinueRepairs", 10, "Fixture-owned finite allowance")
    val execution = V.WorkflowExecutionEvidence(Vector(reference), Some(participant), None, None)
    val preparation = V.WorkflowEvidencePreparationInput("RepositorySync", "repair-budget-continuation",
      described.invocation.stdout.toUri.toASCIIString, save(directory, "answer.json", json(answer)),
      save(directory, "reference.json", json(reference)), save(directory, "execution.json", json(execution)),
      "normal-development-host", java.time.Instant.now().toString, "entity:smworkflow.cli.host_evidence", Some(participant))
    val prepared = scenario.prepareHostInput("prepareEvidence",
      take(new org.goldenport.record.io.RecordDecoder().json(json(preparation))))
    withClue(prepared.boundedDiagnostic) { prepared.exitCode shouldBe 0 }
    scenario.selectPreparedImport(prepared)
    V.RepositorySyncRepairBudgetContinuationAdoptionInput(session, description.target, answer.choice, 10,
      answer.rationale, reference, execution)
  }

  private def _budget_checks(scenario: NativeWorkflowCliFixture.Scenario, session: String): Vector[(String, C.Receipt)] = {
    val referencePrefix = session + ":native-"
    val causes = current(scenario, session).history.map(entry => entry.revision.value -> entry.causation.value).toMap
    val compact = stored(scenario).flatMap(raw => {
      val record = parse(raw).toOption.map(_.hcursor).get
      if (record.get[String]("schemaVersion").contains("cncf.workflow-mechanical-transition.v2") &&
          record.get[String]("instance").contains(session)) {
        val reference = record.downField("reference").get[String]("identity").toOption.get
        val stage = reference.stripPrefix(referencePrefix)
        if (reference.startsWith(referencePrefix) && stage.matches("local-main-local-(repair-[0-9]+-)?validation-result-[23]")) {
          val revision = record.get[Long]("nextRevision").toOption.get
          causes.get(revision) shouldBe Some("native-repository:" + session + ":" + stage)
          val payload = ProgressStore.codec.decode(record.downField("payload").get[Json]("value").toOption.get).toOption.get
          payload.validation.flatMap(_.receipts.lastOption).map(reference -> _)
        } else None
      } else None
    })
    (_formal(scenario, session) ++ compact).sortBy(_._1)
  }

  if (budgetOnly) "Local-first repair budget readback" should {
    "use the already adopted local-hop grant to issue exactly one repair on the retained failed candidate" in {
      val stage = episode_stage("localRepairBudget")
      val reopened = Option.when(stage == "after")(reopen_episode("localRepairBudget", "local-repair"))
      val scenario = reopened.fold(_scenario("local-repair-budget", purpose = false, localHop = true))(_._1)
      val session = reopened.fold(_start_local(scenario))(_._2)
      val repository = Path.of(scenario.host.target.root)
      val adoption = if (reopened.nonEmpty) None else {
        (1 to 3).foreach { number =>
          _submit_local_repair(scenario, session, _next_local_repair(scenario, session), s"candidate $number\n", number.toString)
        }
        _next_local_repair(scenario, session, exhausted = true)
        val described = scenario.repositoryCall(B.describeOperation, Vector("--sessionId", session))
        val input = _budget_direction(scenario, session, described)
        val target = take(B.targetC(input.target))
        target.failedCause should include("local-main-local-repair-")
        target.failedCheck.get.identity shouldBe "formal-test"
        val before = current(scenario, session)
        val result = scenario.repositoryCall(B.adoptionOperation, Vector("--input", json(input)))
        val accepted = result.businessBounded[V.RepositorySyncRepairBudgetContinuationAdoptionResult]
        (accepted.outcome, accepted.originalLimit, accepted.effectiveLimit, accepted.usedRepairs) shouldBe ("adopted", 3, 13, 3)
        val saved = current(scenario, session)
        saved.history.dropRight(1) shouldBe before.history
        saved.causation.value should endWith(":local-main-local-" + B.adoptionKey(target))
        Some(input -> result)
      }
      val original = current(scenario, session)
      val originalChecks = _budget_checks(scenario, session)
      originalChecks.count(value => value._2.identity == "formal-compile" && value._2.exitCode.contains(0)) shouldBe 4
      originalChecks.count(value => value._2.identity == "formal-test" && value._2.exitCode.contains(1)) shouldBe 4
      B.usedIdentities(original).size shouldBe 3
      val index = git(scenario.root, "-C", repository.toString, "write-tree")
      val result = advance(scenario, session)
      if (stage == "before") {
        result.exitCode should not be 0
        result.boundedDiagnostic should include("repair budget stage has no native adoption reference")
        current(scenario, session) shouldBe original
        retain_episode("localRepairBudget", "local-repair", scenario, session, adoption.get._2.invocation.stdout)
      } else {
        val issued = result.businessBounded[V.RepositorySyncAdvanceResult]
        issued.submitOperation shouldBe Some("submitNativeMergeRepair")
        val currentIssue = current(scenario, session)
        val used = B.usedIdentities(currentIssue)
        used.take(3) shouldBe B.usedIdentities(original)
        used.size shouldBe 4
        currentIssue.history.take(original.history.size) shouldBe original.history
        val repeated = advance(scenario, session).businessBounded[V.RepositorySyncAdvanceResult]
        repeated.issuedWorkContext shouldBe issued.issuedWorkContext
        current(scenario, session) shouldBe currentIssue
        adoption.foreach { case (input, _) =>
          scenario.repositoryCall(B.adoptionOperation, Vector("--input", json(input)))
            .businessBounded[V.RepositorySyncRepairBudgetContinuationAdoptionResult].outcome shouldBe "already-adopted"
          current(scenario, session) shouldBe currentIssue
        }
      }
      _budget_checks(scenario, session) shouldBe originalChecks
      git(scenario.root, "-C", repository.toString, "write-tree") shouldBe index
    }
  }
}
