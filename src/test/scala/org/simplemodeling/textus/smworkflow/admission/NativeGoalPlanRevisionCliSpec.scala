package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardOpenOption}
import java.time.Instant
import org.goldenport.Consequence
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.RecordPresentable
import org.goldenport.record.io.RecordDecoder
import org.scalatest.{GivenWhenThen}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import NativeWorkflowCliFixture as F
import GoalPhasePlanRevision as R
import GoalPhaseOrderedProgression as O

/** Ordinary native commands with explicitly SPECIFICATION-OWNED semantics and
  * Human answers. These examples claim no genuine Human/provider adoption,
  * external reviewer provenance or Phase acceptance. E4 exercises an actual
  * scoped Step commit after independently admitted specification-owned review.
  * @since   Oct. 18, 2026
  *  version Oct. 27, 2026
  *  version Nov. 28, 2026
  * @version Dec. 31, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalPlanRevisionCliSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import NativeCallerExecutionFixture.{json, take}

  private final case class Selected(scenario: F.Scenario, task: Path,
    initial: V.GoalPhaseAdvanceResult, proposal: R.Proposal, question: Option[V.GoalPhaseAdvanceResult],
    questionresult: Option[F.Result])
  private val _purpose = "Implement the explicitly revised expected-newline requirement"
  private val _document_acceptance = "Produce expected followed by exactly one newline under the revised current-Step requirement"
  private val _participant = "participant"
  private val _provenance = "SPECIFICATION-OWNED answer; no genuine Human adoption claim"

  "E3 ordinary revision versus explicit inventory registration" should afterWord(
    "in spec:goal-phase-remaining-plan-adoption, example:E3, rules:R13,R14,R15, phase:P67-T4-INV01") {
    "keep legacy remaining targets readable and refuse an inventory description without literal host registration" in {
      Given("docs/spec/goal-phase-remaining-plan-adoption.md R13–R15 E3: a real unanswered ordinary revision and SPECIFICATION-OWNED proposal")
      val selected = _selected("inventory-registration-refusal")
      val scenario = selected.scenario
      val session = selected.initial.sessionId
      When("the existing description operation describes an ordinary unchanged-scope remaining proposal")
      val described = scenario.call("command", GoalPhaseRemainingPlanAdoption.describeOperation, Vector("--input", json(
        V.GoalPhaseRemainingPlanDescriptionInput(session, R.publicProposal(Some(selected.proposal)).get).toRecord()).noSpaces))
      val description = described.business[V.GoalPhaseRemainingPlanDescriptionResult]
      val target = take(GoalPhaseRemainingPlanAdoption.targetC(description.target))
      Then("legacy target encoding omits inventory and the same decoder still reads the original target")
      target.currentInventory shouldBe None
      val wire = target.asJson
      wire.hcursor.downField("currentInventory").focus shouldBe None
      wire.as[GoalPhaseRemainingPlanAdoption.Target] shouldBe Right(target)
      wire.mapObject(_.add("currentInventory", Json.Null)).as[GoalPhaseRemainingPlanAdoption.Target].isLeft shouldBe true
      When("a complete proposal appends the ABI path that the actual finite host has never registered")
      val prior = scenario.plan
      val inventory = prior.copy(revision = "inventory-2", steps = prior.steps.updated(0,
        prior.steps.head.copy(ownedPaths = prior.steps.head.ownedPaths :+ "src/main/car/abi-manifest.json")))
      val proposed = R.publicProposal(Some(R.Proposal("spec-inventory", "1", "SPECIFICATION-OWNED inventory scope gap", inventory))).get
      val refused = scenario.call("command", GoalPhaseRemainingPlanAdoption.describeOperation, Vector("--input", json(
        V.GoalPhaseRemainingPlanDescriptionInput(session, proposed).toRecord()).noSpaces))
      Then("Plan direction cannot invent a host staging registration or supersede the old question")
      refused.exitCode should not be 0
      scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult] shouldBe selected.question.get
      _executions(scenario) shouldBe empty
    }
  }

  private def _executions(scenario: F.Scenario): Vector[Long] = {
    val marker = scenario.root.resolve("sbt-executions.txt")
    if (Files.exists(marker)) Files.readString(marker, UTF_8).linesIterator.map(_.toLong).toVector else Vector.empty
  }
  private def _progress(request: V.GoalPhaseAdvanceResult): Unit =
    request.repairProgress shouldBe Some(V.GoalPhaseRepairProgress(0, 0, 2, Some("sm-workflow.repair-trend.v1"), Some(2), Some(2)))
  private def _reference(name: String): V.WorkflowArtifactReference =
    V.WorkflowArtifactReference("specification-plan-revision-" + name, "1")
  private def _save(scenario: F.Scenario, name: String, value: String): String = {
    val path = scenario.root.resolve(name + ".json")
    Files.writeString(path, value, UTF_8, StandardOpenOption.CREATE_NEW)
    path.toUri.toASCIIString
  }
  private def _submit(scenario: F.Scenario, request: V.GoalPhaseAdvanceResult,
    result: V.GoalPhaseWorkResult, name: String, decisionOnly: Boolean = false): V.GoalPhaseWorkSubmissionResult = {
    val reference = _reference(name)
    val execution = if (decisionOnly) {
      val disposition = DevelopmentOperationalView.json(request.issuedWorkContext.get.executionRequirement)
        .hcursor.downField("disposition")
      val dispatch = DevelopmentOperationalView.json(request.work.get.operatingProfile.get).hcursor.downField("dispatch")
      val executor = "specification-owned-implementer"
      val observation = V.WorkflowExecutionObservation(disposition.get[String]("placement").toOption.get,
        disposition.get[String]("origin_context_identity").orElse(disposition.get[String]("originContextIdentity")).toOption.get,
        executor, dispatch.get[String]("role").toOption.get)
      Vector("--executionEvidence", json(V.WorkflowExecutionEvidence(Vector(reference), Some(executor), None,
        Some(observation)).toRecord()).noSpaces)
    } else Vector.empty
    val accepted = scenario.call("command", request.submitOperation.get,
      Vector("--sessionId", request.submitSessionId.get, "--result", json(result.toRecord()).noSpaces,
        "--resultReference", json(reference.toRecord()).noSpaces) ++ execution).business[V.GoalPhaseWorkSubmissionResult]
    accepted.accepted shouldBe true
    accepted.outcome shouldBe "accepted"
    accepted.message.trim should not be empty
    accepted.sessionId shouldBe request.sessionId
    accepted
  }
  private val _strategyCaller = "strategy-fixture-caller"

  /** Consume only actual caller-ready design requests in the isolated decision fixture. */
  private def _designedAdvance(scenario: F.Scenario, task: Path, remaining: Int = 4): (F.Result, V.GoalPhaseAdvanceResult) = {
    val actual = scenario.advance(task)
    val response = scenario.readGoalPhaseResult(actual)
    val control = response.controlSummary.map { record =>
      val value = parse(take(record.toJsonStringC)).toOption.get
      GoalPhaseNativeMetadata.record(GoalPhaseNativeMetadata.normalizePublicJson(value).toOption.get)
    }
    val ready = response.copy(controlSummary = control)
    val kind = ready.controlSummary.filter(_.getString("disposition").contains("caller-ready"))
      .flatMap(_.getString("strategyKind"))
    kind match {
      case None => (actual, response)
      case Some(selected) =>
        remaining should be > 0
        GoalPhaseStrategyCallerFixture.adopt(scenario.root, selected, ready, _strategyCaller) { (operation, parameters) =>
          val input = parameters.head.value.asInstanceOf[RecordPresentable]
          val result = scenario.call("command", operation, Vector("--input", json(input.toRecord()).noSpaces))
          if (result.exitCode != 0) Consequence.stateConflict(result.boundedDiagnostic)
          else new RecordDecoder().json(Files.readString(result.invocation.stdout, UTF_8))
            .map(OperationResponse.RecordResponse(_))
        }
        _designedAdvance(scenario, task, remaining - 1)
    }
  }
  private def _selected(name: String, check: String = "test", issuequestion: Boolean = true,
    remainingpurpose: Boolean = false, decisionOnly: Boolean = false): Selected = {
    Given("a fresh isolated Phase 1, two owned Steps and a fixed normal typed SBT policy; all semantic inputs are SPECIFICATION-OWNED")
    val scenario = F.fresh(name, sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable), repairContinuation = true)
    if (decisionOnly && !sys.props.contains("smworkflow.spec.installedCommand")) {
      // This isolated development-classpath decision fixture does not use Scala tools.
      scenario.selectOfflineAiRuntime(isolateHome = true)
      val config = scenario.root.resolve(".textus/config.json")
      val settings = parse(Files.readString(config, UTF_8)).toOption.get.mapObject(_
        .add("textus.subsystem.process-execution.packaged-scala-tools", Json.fromString("[]"))
        .add("textus.ai.profile", Json.fromString("codex-cli"))
        .add("textus.ai.bounded-task.openai", Json.False)
        .add("textus.ai.bounded-task.local-ollama", Json.False))
      Files.writeString(config, settings.noSpaces, UTF_8)
    }
    if (decisionOnly) {
      scenario.enablePreparedImportRetention()
      val config = scenario.root.resolve(".textus/config.json")
      val settings = parse(Files.readString(config, UTF_8)).toOption.get
      Files.writeString(config, settings.mapObject(_.add(GoalPhaseNativeExecution.logicalOrigin.name,
        Json.fromString(_strategyCaller))).noSpaces, UTF_8)
    }
    if (remainingpurpose && sys.props.get("smworkflow.spec.installedCommand").exists(_.trim.nonEmpty)) {
      val config = scenario.root.resolve(".textus/config.json")
      val settings = parse(Files.readString(config, UTF_8)).toOption.get
      val descriptor = Json.fromString(scenario.root.resolve(".textus/assembly.yaml").toAbsolutePath.toString)
      settings.hcursor.downField("textus.assembly.descriptor").focus.foreach(_ shouldBe descriptor)
      Files.writeString(config, settings.mapObject(_.add("textus.assembly.descriptor", descriptor)).noSpaces, UTF_8)
    }
    val task = scenario.ownTask("plan-revision-task")
    When("separate ordinary Start and Advance commands select the initial implementation")
    val started = scenario.start().business[V.GoalPhaseStartResult]
    scenario.retain(task, started)
    val initial = if (decisionOnly) _designedAdvance(scenario, task)._2
      else scenario.advance(task).business[V.GoalPhaseAdvanceResult]
    Then("the original two-Step Plan and base are retained with no checks or completed Step")
    scenario.host.goal.input.phaseIdentity shouldBe "1"
    initial.sessionId shouldBe started.sessionId
    initial.work.get.kind shouldBe "ImplementStep"
    initial.work.get.completed shouldBe empty
    initial.work.get.selectedPlan.steps.map(_.identity) shouldBe Vector("step-1", "step-2")
    initial.work.get.selectedPlan.steps.head.ownedPaths shouldBe Vector("value.txt", "docs/phase.md")
    _progress(initial)
    _executions(scenario) shouldBe empty

    Given("the issued implementation and an explicit raw complete bounded revision of only its purpose and literal check selection")
    val revised = if (remainingpurpose) scenario.plan.copy(revision = "2", steps = scenario.plan.steps.map(
      step => step.copy(purpose = "Remaining purpose " + step.identity)))
      else scenario.plan.copy(revision = "2", steps = scenario.plan.steps.updated(0,
        scenario.plan.steps.head.copy(purpose = _purpose, checks = Vector(check))))
    val proposed = R.Proposal("specification-plan-proposal", "1", "SPECIFICATION-OWNED explicit requirement/design gap", revised)
    val result = V.GoalPhaseWorkResult("decision-needed", "Explicit current-Step design decision", Vector.empty,
      None, None, None, R.publicProposal(Some(proposed)), None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
    When("a separate ordinary semantic Submit reports that proposal without changing source or executing checks")
    _submit(scenario, initial, result, "proposal", decisionOnly = decisionOnly)
    Then("the requesting semantic result is accepted and grants no consent, check or Plan adoption")
    _executions(scenario) shouldBe empty
    Files.readString(Path.of(scenario.host.target.root).resolve("value.txt"), UTF_8) shouldBe "initial\n"
    val selected = Selected(scenario, task, initial, proposed, None, None)
    if (issuequestion) {
      Given("the actual decision-needed proposal awaits explicit Human direction")
      When("a separate ordinary Advance captures and saves its actual revision question")
      val actual = scenario.advance(task)
      val question = if (decisionOnly) scenario.readGoalPhaseResult(actual)
        else actual.business[V.GoalPhaseAdvanceResult]
      val captured = _captured(question)
      Then("only adoption rejection defer and cancel are offered with saved complete capture host context and unchanged counts")
      question.kind shouldBe "Human"
      question.sessionId shouldBe initial.sessionId
      question.human.get.choices shouldBe Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
      question.human.get.humanDecisionContext should not be empty
      if (decisionOnly) {
        // The Human retains the source Work projection, without the live
        // invocation's AI opportunity telemetry. All other fields must match.
        val saved = question.human.get.work
        val issued = initial.work.get
        saved.copy(operatingProfile = None) shouldBe issued.copy(operatingProfile = None)
        val issuedProfile = DevelopmentOperationalView.json(issued.operatingProfile.get)
        val savedProfile = DevelopmentOperationalView.json(saved.operatingProfile.get)
        issuedProfile.hcursor.downField("ai_opportunity").focus should not be empty
        savedProfile.hcursor.downField("ai_opportunity").focus shouldBe None
        issuedProfile.mapObject(_.remove("ai_opportunity")) shouldBe savedProfile
      } else question.human.get.work shouldBe initial.work.get
      captured.proposal shouldBe proposed
      captured.plan.copy(effectiveAcceptance = None) shouldBe proposed.plan
      _progress(question)
      _executions(scenario) shouldBe empty
      selected.copy(question = Some(question), questionresult = Some(actual))
    } else selected
  }

  /** Exercise only the decision interval using independently prepared fixture evidence. */
  private[admission] def exerciseS07OwnerRevision(): Unit = {
    Vector("RejectPlanRevision", "AdoptPlanRevision").foreach { choice =>
      val selected = _selected("s07-owner-" + choice.toLowerCase, decisionOnly = true)
      val scenario = selected.scenario
      val original = selected.initial.work.get
      val question = selected.question.get
      val source = Path.of(scenario.host.target.root).resolve("value.txt")
      val before = Files.readAllBytes(source).toVector
      val capture = _captured(question)
      capture.proposal shouldBe selected.proposal
      val questionReference = selected.questionresult.get.business[V.GoalPhaseAdvanceResult].retainedWork
      questionReference should not be empty
      Vector.fill(2)(scenario.advance(selected.task)).foreach { repeated =>
        repeated.business[V.GoalPhaseAdvanceResult].retainedWork shouldBe questionReference
        val saved = scenario.readGoalPhaseResult(repeated)
        saved.copy(invocationMetrics = None) shouldBe question.copy(invocationMetrics = None)
        _captured(saved) shouldBe capture
        _progress(saved)
      }
      _executions(scenario) shouldBe empty
      val answer = _answer(selected, choice)
      _accepted(selected, _answer_submit(selected, answer))
      val (successorResult, successor) = _designedAdvance(scenario, selected.task)
      val successorReference = successorResult.business[V.GoalPhaseAdvanceResult].retainedWork
      successorReference should not be empty
      val work = successor.work.get
      work.kind shouldBe "ImplementStep"
      _retained(work, original)
      work.selectedPlan.effectiveAcceptance shouldBe original.selectedPlan.effectiveAcceptance
      work.candidate shouldBe original.candidate
      work.checksReceipt shouldBe original.checksReceipt
      successor.issuedWorkContext should not be selected.initial.issuedWorkContext
      work.decisionContext.get.choice shouldBe choice
      work.decisionContext.get.rationale shouldBe _provenance
      if (choice == "RejectPlanRevision") {
        work.selectedPlan shouldBe original.selectedPlan
        work.purpose shouldBe original.purpose
      } else {
        work.selectedPlan.revision shouldBe selected.proposal.plan.revision
        work.purpose shouldBe _purpose
        work.selectedPlan.acceptance shouldBe original.selectedPlan.acceptance
      }
      _progress(successor)
      Vector.fill(2)(scenario.advance(selected.task)).foreach { repeated =>
        repeated.business[V.GoalPhaseAdvanceResult].retainedWork shouldBe successorReference
        val saved = scenario.readGoalPhaseResult(repeated)
        saved.copy(invocationMetrics = None) shouldBe successor.copy(invocationMetrics = None)
        _progress(saved)
      }
      _executions(scenario) shouldBe empty
      Files.readAllBytes(source).toVector shouldBe before
    }
    Vector("ResumeAssignedWork", "AdoptPlanRevision").foreach { choice =>
      val selected = _selected("s07-owner-refuse-" + choice.toLowerCase, decisionOnly = true)
      _answer_submit(selected, _answer(selected, choice, prepare = choice == "ResumeAssignedWork")).exitCode should not be 0
      val questionReference = selected.questionresult.get.business[V.GoalPhaseAdvanceResult].retainedWork
      questionReference should not be empty
      Vector.fill(2)(selected.scenario.advance(selected.task)).foreach { repeated =>
        repeated.business[V.GoalPhaseAdvanceResult].retainedWork shouldBe questionReference
        val saved = selected.scenario.readGoalPhaseResult(repeated)
        saved.copy(invocationMetrics = None) shouldBe selected.question.get.copy(invocationMetrics = None)
        _progress(saved)
      }
      _executions(selected.scenario) shouldBe empty
    }
  }

  "E4 CBD12-PLAN-HUMAN-409 installed remaining-purpose continuation" should afterWord(
    "in spec:goal-phase-plan-revision, example:E4, rules:R17,R18,R19, phase:CBD12-PLAN-HUMAN-409") {
    "issue and retain one scoped Human after accepted Submit and adopt it through the dedicated installed command" in {
      Given("docs/spec/goal-phase-plan-revision.md R17–R19 E4: an explicitly selected dedicated installed command and normal suite flags; all answers are SPECIFICATION-OWNED")
      sys.props.get("smworkflow.spec.installedCommand").filter(_.trim.nonEmpty)
        .getOrElse(cancel("Select smworkflow.spec.installedCommand for installed remaining-purpose qualification"))
      val selected = _selected("cbd12-remaining-purpose-installed", issuequestion = false, remainingpurpose = true)
      val scenario = selected.scenario
      When("a separate ordinary Advance consumes the accepted result without another semantic Submit")
      val result = scenario.advance(selected.task)
      val question = result.business[V.GoalPhaseAdvanceResult]
      val captured = _captured(question)
      val pending = selected.copy(question = Some(question), questionresult = Some(result))
      Then("the real saved Human exposes remaining-purpose and the same raw proposal with unchanged counts")
      question.kind shouldBe "Human"
      question.sessionId shouldBe selected.initial.sessionId
      question.human.get.choices shouldBe Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
      captured.revisionScope shouldBe Some(R.remainingPurposeScope)
      captured.proposal shouldBe selected.proposal
      captured.documents shouldBe None
      GoalPhaseAcceptanceBoundary.publicEffective(captured.plan.effectiveAcceptance) shouldBe selected.initial.work.get.selectedPlan.effectiveAcceptance
      val scope = take(R.normalizeJsonC(json(question.human.get.humanDecisionContext.get.question)))
      scope.hcursor.downField("source").downField("planRevision").as[R.Captured] shouldBe Right(captured)
      scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult] shouldBe question
      _progress(question)
      _executions(scenario) shouldBe empty
      Given("the exact scoped question and separately prepared independent fixture Human answer")
      When("normal prepareEvidence/import and ordinary Human Submit adopt the saved target")
      val answer = _answer(pending, "AdoptPlanRevision")
      _accepted(pending, _answer_submit(pending, answer))
      _answer_submit(pending, answer).exitCode should not be 0
      val implementation = scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult]
      val work = implementation.work.get
      Then("only a separate Advance issues the same Step under the complete saved remaining-purpose Plan")
      implementation.sessionId shouldBe selected.initial.sessionId
      work.kind shouldBe "ImplementStep"
      work.stepIdentity shouldBe selected.initial.work.get.stepIdentity
      work.selectedPlan shouldBe selected.initial.work.get.selectedPlan.copy(revision = selected.proposal.plan.revision,
        steps = selected.initial.work.get.selectedPlan.steps.zip(selected.proposal.plan.steps).map { (prior, next) =>
          prior.copy(purpose = next.purpose)
        })
      work.completed shouldBe selected.initial.work.get.completed
      work.originalBase shouldBe selected.initial.work.get.originalBase
      work.issues shouldBe selected.initial.work.get.issues
      implementation.repairProgress shouldBe selected.initial.repairProgress
      work.selectedPlan.steps.map(_.checks) shouldBe selected.initial.work.get.selectedPlan.steps.map(_.checks)
      work.selectedPlan.steps.map(_.ownedPaths) shouldBe selected.initial.work.get.selectedPlan.steps.map(_.ownedPaths)
      scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult] shouldBe implementation
      _executions(scenario) shouldBe empty

      Given("only the fixture-owned value correction and an honest completed response for the adopted current Step")
      Files.writeString(Path.of(scenario.host.target.root).resolve("value.txt"), "expected\n", UTF_8)
      When("ordinary semantic Submit and Advance perform actual selected checks before independent review")
      _submit(scenario, implementation, V.GoalPhaseWorkResult("completed", "SPECIFICATION-OWNED remaining-purpose implementation",
        Vector.empty, None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None), "remaining-implementation")
      val checked = scenario.advance(selected.task)
      val review = checked.business[V.GoalPhaseAdvanceResult]
      Then("one real successful Test is retained and the current Step still requires independent acceptance")
      review.work.get.kind shouldBe "ReviewStep"
      review.work.get.selectedPlan shouldBe work.selectedPlan
      review.work.get.completed shouldBe work.completed
      val receipt = review.work.get.review.get.checks.head
      receipt.exitCode shouldBe Some(0)
      receipt.sbt.get.outcome shouldBe "succeeded"
      receipt.stdout should include("PRODUCT_CHECK_PASSED")
      _executions(scenario).size shouldBe 1
      scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult] shouldBe review

      Given("a separately observed SPECIFICATION-OWNED independent acceptance of this exact candidate and its successful checks")
      val reviewresult = V.GoalPhaseWorkResult("accept", "SPECIFICATION-OWNED independent remaining-purpose acceptance",
        Vector.empty, None, None, review.work.get.issues.map(_ => V.GoalPhaseIssueReport(Vector.empty, Vector.empty)), None, None, None, None, None,
        dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val reviewreference = _reference("remaining-review")
      val reviewexecution = V.WorkflowExecutionEvidence(Vector(reviewreference), Some("specification-independent-reviewer"), None, None)
      When("normal review preparation/import and semantic Submit retain the independent review")
      val prepared = scenario.prepareHostInput("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review",
        checked.invocation.stdout.toUri.toASCIIString,
        _save(scenario, "remaining-review-result", json(reviewresult.toRecord()).noSpaces),
        _save(scenario, "remaining-review-reference", json(reviewreference.toRecord()).noSpaces),
        _save(scenario, "remaining-review-execution", json(reviewexecution.toRecord()).noSpaces),
        "normal-development-host", Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", None).toRecord())
      prepared.exitCode shouldBe 0
      scenario.selectPreparedImport(prepared)
      scenario.call("command", review.submitOperation.get, Vector("--sessionId", review.submitSessionId.get,
        "--result", json(reviewresult.toRecord()).noSpaces, "--resultReference", json(reviewreference.toRecord()).noSpaces,
        "--executionEvidence", json(reviewexecution.toRecord()).noSpaces)).business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val waiting = scenario.advance(selected.task)
      val authority = waiting.business[V.GoalPhaseAdvanceResult]
      Then("actual Step closure waits for its independent authority without rerunning checks")
      authority.authorityContext.get.purpose shouldBe NativeExternalEvidence.Purpose.StepClosure.identity
      _executions(scenario).size shouldBe 1

      Given("the exact pending Step closure and separately supplied specification-owned source authority")
      When("normal authority preparation/import permits the existing native scoped Step commit")
      val permission = scenario.prepareHostInput("prepareAuthority", V.WorkflowAuthorityPreparationInput(
        waiting.invocation.stdout.toUri.toASCIIString,
        _save(scenario, "remaining-step-authority", json(_reference("remaining-step-authority").toRecord()).noSpaces),
        "participant", "normal-development-host", Instant.now().minusSeconds(60).toString,
        "entity:smworkflow.cli.host_evidence").toRecord())
      permission.exitCode shouldBe 0
      scenario.selectPreparedImport(permission)
      val next = scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult]
      Then("the same Session issues only the next unaccepted Step after a real commit with preserved base and counts")
      next.sessionId shouldBe selected.initial.sessionId
      next.work.get.kind shouldBe "ImplementStep"
      next.work.get.stepIdentity shouldBe Some("step-2")
      next.work.get.selectedPlan shouldBe work.selectedPlan
      next.work.get.originalBase shouldBe work.originalBase
      next.work.get.completed.size shouldBe work.completed.size + 1
      next.work.get.completed.head.step shouldBe "step-1"
      next.work.get.completed.head.commit.identity shouldBe scenario.candidateHead
      next.work.get.completed.head.commit.parent shouldBe work.originalBase.head
      next.repairProgress shouldBe implementation.repairProgress
      scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult] shouldBe next
      _executions(scenario).size shouldBe 1
      scenario.invocations.count(_.argv.exists(_.endsWith(".submitGoalPhaseWorkResult"))) shouldBe 3
    }
  }
  private def _captured(question: V.GoalPhaseAdvanceResult): R.Captured = {
    val record = question.human.get.planRevision.get
    val parsed = parse(take(record.toJsonStringC)).toOption.get
    take(R.normalizeJsonC(parsed)).as[R.Captured].toOption.get
  }
  private def _write_documents(scenario: F.Scenario, plan: O.Plan): GoalPhaseDocumentSource.Bound = {
    val envelope = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.phase-plan.v1"),
      "plan" -> plan.asJson, "bindings" -> Json.arr(
        Json.obj("step" -> Json.fromString("step-1"), "items" -> Json.arr(Json.fromString("ITEM-1"))),
        Json.obj("step" -> Json.fromString("step-2"), "items" -> Json.arr(Json.fromString("ITEM-2")))))
    val phase = "# Explicit specification-owned document revision\n\n```sm-workflow-plan\n" + envelope.spaces2 + "\n```\n"
    val checklist = "# Owned checklist acceptance\n\n- [ ] ITEM-1: " + _document_acceptance +
      "\n- [ ] ITEM-2: Append the next guide entry\n"
    val repository = Path.of(scenario.host.target.root)
    Files.writeString(repository.resolve("docs/phase.md"), phase, UTF_8)
    Files.writeString(repository.resolve("docs/checklist.md"), checklist, UTF_8)
    val imported = take(GoalPhaseDocumentPlan.decodeC(phase, checklist))
    GoalPhaseDocumentSource.Bound(GoalPhaseDocumentSource.Source("docs/phase.md", "docs/checklist.md"),
      imported.bindings, imported.items)
  }
  private final case class AnswerInput(answer: V.GoalPhaseOrderedDecisionAnswer,
    reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence)
  private def _answer(selected: Selected, choice: String, prepare: Boolean = true): AnswerInput = {
    val scenario = selected.scenario
    val question = selected.question.get
    val answer = V.GoalPhaseOrderedDecisionAnswer(choice, _provenance)
    val reference = _reference("answer-" + choice)
    val execution = V.WorkflowExecutionEvidence(Vector(reference), Some("specification-owned-human-answer"), None, None)
    val requesturi = _save(scenario, "actual-question-" + choice,
      json(question.toRecord()).noSpaces)
    val resulturi = _save(scenario, "answer-" + choice, json(answer.toRecord()).noSpaces)
    val referenceuri = _save(scenario, "reference-" + choice, json(reference.toRecord()).noSpaces)
    val executionuri = _save(scenario, "execution-" + choice, json(execution.toRecord()).noSpaces)
    if (prepare) {
      val input = V.WorkflowEvidencePreparationInput("GoalPhase", "human", requesturi, resulturi,
        referenceuri, executionuri, "normal-development-host", Instant.now().minusSeconds(60).toString,
        "entity:smworkflow.cli.host_evidence", Some(_participant))
      val prepared = scenario.prepareHostInput("prepareEvidence", input.toRecord())
      prepared.exitCode shouldBe 0
      scenario.selectPreparedImport(prepared)
    }
    AnswerInput(answer, reference, execution)
  }
  private def _answer_submit(selected: Selected, input: AnswerInput): F.Result = {
    val question = selected.question.get
    selected.scenario.call("command", question.submitOperation.get,
      Vector("--sessionId", question.submitSessionId.get, "--answer", json(input.answer.toRecord()).noSpaces,
        "--resultReference", json(input.reference.toRecord()).noSpaces,
        "--executionEvidence", json(input.execution.toRecord()).noSpaces))
  }
  private def _accepted(selected: Selected, result: F.Result): Unit = {
    val accepted = result.business[V.GoalPhaseOrderedDecisionSubmissionResult]
    accepted.accepted shouldBe true
    accepted.outcome shouldBe "accepted"
    accepted.message.trim should not be empty
    accepted.sessionId shouldBe selected.initial.sessionId
  }
  private def _retained(work: V.GoalPhaseWorkView, original: V.GoalPhaseWorkView): Unit = {
    work.originalBase shouldBe original.originalBase
    work.completed shouldBe original.completed
    work.stepIdentity shouldBe original.stepIdentity
    work.selectedPlan.identity shouldBe original.selectedPlan.identity
    work.selectedPlan.phase shouldBe original.selectedPlan.phase
    work.selectedPlan.repository shouldBe original.selectedPlan.repository
    work.selectedPlan.repairLimit shouldBe original.selectedPlan.repairLimit
    work.selectedPlan.steps.map(_.ownedPaths) shouldBe original.selectedPlan.steps.map(_.ownedPaths)
    work.selectedPlan.steps.tail shouldBe original.selectedPlan.steps.tail
    work.issues shouldBe original.issues
  }

  "Ordinary explicit current-Step Plan revision" should {
    "adopt saved document acceptance through ordinary fixture evidence and issue one real typed Test without rereading a pending question" in {
      Given("a fresh document-bound two-Step fixture using only the existing normal SBT continuation and SPECIFICATION-OWNED semantics")
      val scenario = F.fresh("goal-plan-revision-documents", sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable),
        repairContinuation = true, documentRevision = true)
      val task = scenario.ownTask("document-plan-revision-task")
      val repository = Path.of(scenario.host.target.root)
      When("ordinary Start loads its selected source declaration and separate Advance issues actual implementation")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      val initial = scenario.advance(task).business[V.GoalPhaseAdvanceResult]
      Then("the real selected document Plan retains both document paths in both Steps and value.txt only in the first")
      initial.sessionId shouldBe started.sessionId
      initial.work.get.kind shouldBe "ImplementStep"
      initial.work.get.completed shouldBe empty
      scenario.host.goal.candidatePaths shouldBe Vector("value.txt", "docs/phase.md", "docs/checklist.md")
      initial.work.get.selectedPlan.steps.map(_.ownedPaths) shouldBe Vector(
        Vector("value.txt", "docs/phase.md", "docs/checklist.md"), Vector("docs/phase.md", "docs/checklist.md"))
      initial.issuedWorkContext.get.context.getString("summary").get should include("Correct the product input to the selected newline")
      _progress(initial)
      _executions(scenario) shouldBe empty

      Given("the actual issued Step and an explicit raw rev2 Plan changing only its current purpose plus ITEM-1 acceptance")
      val revised = scenario.plan.copy(revision = "2", steps = scenario.plan.steps.updated(0,
        scenario.plan.steps.head.copy(purpose = _purpose)))
      val proposed = R.Proposal("specification-document-proposal", "1", "SPECIFICATION-OWNED current document requirement gap", revised)
      When("the fixture authors the two owned business documents and ordinary decision-needed Submit supplies that complete proposal")
      val documents = _write_documents(scenario, revised)
      _submit(scenario, initial, V.GoalPhaseWorkResult("decision-needed", "Explicit current document requirement decision",
        Vector.empty, None, None, None, R.publicProposal(Some(proposed)), None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None), "document-proposal")
      Then("the ordinary semantic result grants no adoption or execution and leaves the fixture product uncorrected")
      Files.readString(repository.resolve("value.txt"), UTF_8) shouldBe "initial\n"
      _executions(scenario) shouldBe empty

      Given("the explicit decision-needed proposal and the exact proposed documents await independent Human direction")
      When("a separate ordinary Advance uses the existing File UoW owner to save the actual question")
      val questionresult = scenario.advance(task)
      val question = questionresult.business[V.GoalPhaseAdvanceResult]
      val captured = _captured(question)
      val selected = Selected(scenario, task, initial, proposed, Some(question), Some(questionresult))
      val phase = Files.readString(repository.resolve("docs/phase.md"), UTF_8)
      val checklist = Files.readString(repository.resolve("docs/checklist.md"), UTF_8)
      Then("the question contains the exact typed Bound and captured Plan with only the four revision choices")
      question.kind shouldBe "Human"
      question.sessionId shouldBe initial.sessionId
      question.human.get.work shouldBe initial.work.get
      question.human.get.humanDecisionContext should not be empty
      question.human.get.choices shouldBe Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
      captured.proposal shouldBe proposed
      captured.plan.copy(effectiveAcceptance = None) shouldBe revised
      captured.documents shouldBe Some(documents)
      _progress(question)
      _executions(scenario) shouldBe empty

      Given("the saved question remains unanswered and current source text can no longer be parsed as its proposal")
      When("the fixture temporarily changes both files and two ordinary Advance commands redisplay the pending question")
      Files.writeString(repository.resolve("docs/phase.md"), "Temporary pending-question text without a Plan block\n", UTF_8)
      Files.writeString(repository.resolve("docs/checklist.md"), "Temporary pending-question acceptance\n", UTF_8)
      val repeated = Vector.fill(2)(scenario.advance(task).business[V.GoalPhaseAdvanceResult])
      Then("the exact actual question and saved document capture persist without file reread effects or SBT")
      repeated.foreach(_ shouldBe question)
      repeated.map(_captured).foreach(_.documents shouldBe Some(documents))
      _executions(scenario) shouldBe empty

      Given("the saved document question and explicit SPECIFICATION-OWNED answer files under the existing admitted root")
      When("normal prepareEvidence selects its actual import and ordinary Human Submit adopts while current files remain temporarily changed")
      _accepted(selected, _answer_submit(selected, _answer(selected, "AdoptPlanRevision")))
      Then("atomic completion consumes the saved target with no reread, test or automatic successor")
      _executions(scenario) shouldBe empty
      Files.readString(repository.resolve("docs/phase.md"), UTF_8) shouldBe "Temporary pending-question text without a Plan block\n"

      Given("the independently admitted fixture answer and the proposed business documents restored for the next fresh frontier, with no seal claim")
      When("the fixture restores those exact documents and a separate ordinary Advance issues same-Session implementation")
      Files.writeString(repository.resolve("docs/phase.md"), phase, UTF_8)
      Files.writeString(repository.resolve("docs/checklist.md"), checklist, UTF_8)
      val implementation = scenario.advance(task).business[V.GoalPhaseAdvanceResult]
      val work = implementation.work.get
      Then("the new assignment carries saved purpose Plan and document acceptance with original base completed history ownership and counts")
      implementation.sessionId shouldBe initial.sessionId
      work.kind shouldBe "ImplementStep"
      work.purpose shouldBe _purpose
      work.selectedPlan.revision shouldBe "2"
      work.selectedPlan.effectiveAcceptance shouldBe initial.work.get.selectedPlan.effectiveAcceptance
      work.selectedPlan.steps.head.checks shouldBe Vector("test")
      _retained(work, initial.work.get)
      work.candidate shouldBe None
      work.checksReceipt shouldBe None
      work.decisionContext.get.choice shouldBe "AdoptPlanRevision"
      work.decisionContext.get.rationale shouldBe _provenance
      implementation.issuedWorkContext.get.continuationId should not be initial.issuedWorkContext.get.continuationId
      implementation.issuedWorkContext.get.context.getString("summary").get should include(_document_acceptance)
      _captured(question).documents shouldBe Some(documents)
      _progress(implementation)
      _executions(scenario) shouldBe empty

      Given("only the fixture-owned value.txt correction and an honest completed result for the adopted document Plan")
      When("ordinary completed Submit precedes a separate Advance that performs its selected typed SBT Test")
      Files.writeString(repository.resolve("value.txt"), "expected\n", UTF_8)
      _submit(scenario, implementation, V.GoalPhaseWorkResult("completed", "SPECIFICATION-OWNED document requirement correction",
        Vector.empty, None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None), "document-implementation")
      _executions(scenario) shouldBe empty
      val checked = scenario.advance(task)
      val review = checked.business[V.GoalPhaseAdvanceResult]
      val receipt = review.work.get.review.get.checks.head
      val pids = _executions(scenario)
      Then("one real successful typed Test precedes pending independent ReviewStep with the saved Plan and unchanged counts")
      review.work.get.kind shouldBe "ReviewStep"
      review.sessionId shouldBe initial.sessionId
      review.work.get.selectedPlan shouldBe work.selectedPlan
      _retained(review.work.get, initial.work.get)
      review.work.get.completed shouldBe empty
      review.completion shouldBe None
      receipt.identity shouldBe "test"
      receipt.termination shouldBe "exited"
      receipt.exitCode shouldBe Some(0)
      receipt.sbt.get.kind shouldBe "test"
      receipt.sbt.get.outcome shouldBe "succeeded"
      receipt.stdout should include("PRODUCT_CHECK_PASSED")
      pids.size shouldBe 1
      pids.distinct.size shouldBe 1
      pids should not contain ProcessHandle.current().pid()
      pids should not contain checked.invocation.pid
      pids.foreach(pid => scenario.invocations.map(_.pid) should not contain pid)
      _progress(review)

      Given("the actual independent review is pending with no fabricated review acceptance or Step commit")
      When("two further ordinary Advance commands redisplay its retained frontier")
      val retained = Vector.fill(2)(scenario.advance(task).business[V.GoalPhaseAdvanceResult])
      Then("the identical review and single actual Test remain without replay or closure")
      retained.foreach(_ shouldBe review)
      _executions(scenario) shouldBe pids
      scenario.invocations.map(_.pid).distinct.size shouldBe scenario.invocations.size
      println("P62_H3_PROVENANCE=" + _provenance)
      println("P62_H3_ROOT=" + scenario.root)
    }

    "adopt only the saved proposal through independently prepared fixture evidence and reach one real typed Test before independent review" in {
      val selected = _selected("goal-plan-revision-adopt")
      val scenario = selected.scenario
      val question = selected.question.get
      Given("the actual saved Human question remains unanswered and all answer provenance is SPECIFICATION-OWNED")
      When("two separate ordinary Advance commands redisplay the pending question")
      val repeated = Vector.fill(2)(scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult])
      Then("the exact question and capture persist without any SBT execution or automatic adoption")
      repeated.foreach(_ shouldBe question)
      _executions(scenario) shouldBe empty

      Given("the actual question has already captured its original acceptance before later host defaults change")
      When("the isolated fixture adds a later project requirement and ordinary Advance reads the pending question")
      val config = scenario.root.resolve(".textus/config.json")
      val settings = parse(Files.readString(config, UTF_8)).toOption.get
      val later = Json.obj("schemaVersion" -> Json.fromString(GoalPhaseAcceptanceBoundary.schemaVersion),
        "conditions" -> Json.arr(Json.obj("identity" -> Json.fromString("later"), "scope" -> Json.fromString("step"),
          "required" -> Json.True, "description" -> Json.fromString("Later host default, outside the saved approval target"))))
      Files.writeString(config, settings.mapObject(_.add("sm-workflow.acceptance.project", Json.fromString(later.noSpaces))).noSpaces, UTF_8)
      val saved = scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult]
      Then("the exact saved question stays usable without recapturing later defaults or running SBT")
      saved shouldBe question
      _captured(saved) shouldBe _captured(question)
      _executions(scenario) shouldBe empty

      Given("explicit fixture-owned answer reference and execution files inside the existing allowed isolated root")
      When("normal prepareEvidence supplies the selected managed import and ordinary Human Submit adopts the saved Plan")
      val answer = _answer(selected, "AdoptPlanRevision")
      _accepted(selected, _answer_submit(selected, answer))
      Then("ordinary atomic completion acknowledges the fixture answer and executes no test or subsequent work")
      _executions(scenario) shouldBe empty

      Given("the accepted explicit adoption with original Session base ownership completed history and repair counts")
      When("a separate ordinary Advance issues implementation through the existing Required SPI")
      val implementation = scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult]
      val work = implementation.work.get
      Then("the new generation carries the new Plan purpose and adoption context with every protected original boundary")
      implementation.sessionId shouldBe selected.initial.sessionId
      work.kind shouldBe "ImplementStep"
      work.purpose shouldBe _purpose
      work.selectedPlan.revision shouldBe "2"
      work.selectedPlan.effectiveAcceptance shouldBe selected.initial.work.get.selectedPlan.effectiveAcceptance
      work.selectedPlan.steps.head.checks shouldBe Vector("test")
      _retained(work, selected.initial.work.get)
      work.candidate shouldBe None
      work.checksReceipt shouldBe None
      work.decisionContext.get.choice shouldBe "AdoptPlanRevision"
      work.decisionContext.get.rationale shouldBe _provenance
      work.decisionContext.get.requestingResult.planRevision should not be empty
      implementation.issuedWorkContext should not be selected.initial.issuedWorkContext
      _progress(implementation)
      _executions(scenario) shouldBe empty

      Given("only the fixture-owned value.txt correction and an honest completed semantic result for the adopted Plan")
      When("ordinary semantic Submit precedes a separate Advance that executes the actual selected typed SBT Test")
      Files.writeString(Path.of(scenario.host.target.root).resolve("value.txt"), "expected\n", UTF_8)
      _submit(scenario, implementation, V.GoalPhaseWorkResult("completed", "SPECIFICATION-OWNED expected-newline correction",
        Vector.empty, None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None), "implementation")
      _executions(scenario) shouldBe empty
      val checked = scenario.advance(selected.task)
      val review = checked.business[V.GoalPhaseAdvanceResult]
      val receipt = review.work.get.review.get.checks.head
      val pids = _executions(scenario)
      Then("one real positive typed Test receipt precedes pending independent ReviewStep with unchanged Plan and counts")
      review.work.get.kind shouldBe "ReviewStep"
      review.sessionId shouldBe selected.initial.sessionId
      review.work.get.selectedPlan shouldBe work.selectedPlan
      _retained(review.work.get, selected.initial.work.get)
      review.work.get.completed shouldBe empty
      review.completion shouldBe None
      receipt.identity shouldBe "test"
      receipt.termination shouldBe "exited"
      receipt.exitCode shouldBe Some(0)
      receipt.sbt.get.kind shouldBe "test"
      receipt.sbt.get.outcome shouldBe "succeeded"
      receipt.stdout should include("PRODUCT_CHECK_PASSED")
      pids.size shouldBe 1
      pids.distinct.size shouldBe 1
      pids should not contain ProcessHandle.current().pid()
      pids should not contain checked.invocation.pid
      pids.foreach(pid => scenario.invocations.map(_.pid) should not contain pid)
      _progress(review)

      Given("the actual independent ReviewStep is pending with no fabricated reviewer or Step commit")
      When("two further ordinary Advance commands read the same frontier")
      val retained = Vector.fill(2)(scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult])
      Then("the identical pending review and single Test PID remain without replay or closure")
      retained.foreach(_ shouldBe review)
      _executions(scenario) shouldBe pids
      scenario.invocations.map(_.pid).distinct.size shouldBe scenario.invocations.size
      scenario.invocations.foreach { invocation =>
        invocation.argv should contain("org.goldenport.cncf.CncfMain")
        invocation.argv should contain("command")
      }
      println("P62_H2_PROVENANCE=" + _provenance)
      println("P62_H2_ROOT=" + scenario.root)
    }

    "reject a proposal through ordinary fixture evidence and resume the original Plan with explicit rejection context" in {
      val selected = _selected("goal-plan-revision-reject")
      Given("an actual saved revision question and an explicit SPECIFICATION-OWNED RejectPlanRevision answer")
      When("normal preparation and ordinary Human Submit retain the rejection before explicit Advance")
      val answer = _answer(selected, "RejectPlanRevision")
      _accepted(selected, _answer_submit(selected, answer))
      Then("answer completion executes no SBT and the following Advance supplies the original same-work Plan")
      _executions(selected.scenario) shouldBe empty
      val resumed = selected.scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult]
      resumed.sessionId shouldBe selected.initial.sessionId
      resumed.work.get.kind shouldBe "ImplementStep"
      resumed.work.get.selectedPlan shouldBe selected.initial.work.get.selectedPlan
      resumed.work.get.purpose shouldBe selected.initial.work.get.purpose
      _retained(resumed.work.get, selected.initial.work.get)
      resumed.work.get.decisionContext.get.choice shouldBe "RejectPlanRevision"
      resumed.work.get.decisionContext.get.rationale shouldBe _provenance
      _progress(resumed)
      _executions(selected.scenario) shouldBe empty
    }

    "retain paused defer and cancel directions without dispatch checks or losing the saved decision" in {
      Vector("Defer", "Cancel").foreach { choice =>
        val selected = _selected("goal-plan-revision-" + choice.toLowerCase)
        Given("the actual saved proposal question and a SPECIFICATION-OWNED " + choice + " answer")
        When("normal preparation and ordinary Human Submit retain the chosen paused direction")
        _accepted(selected, _answer_submit(selected, _answer(selected, choice)))
        val paused = Vector.fill(2)(selected.scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult])
        Then("both readbacks remain paused with retained counts, no work and no SBT or closure")
        paused.foreach { value =>
          value.kind shouldBe "Wait"
          value.sessionId shouldBe selected.initial.sessionId
          value.work shouldBe None
          value.completion shouldBe None
          value.condition shouldBe Some("phase.Decision")
          value.message.toLowerCase should include(if (choice == "Defer") "deferred" else "cancelled")
          _progress(value)
        }
        paused.distinct.size shouldBe 1
        _executions(selected.scenario) shouldBe empty
        Files.readString(Path.of(selected.scenario.host.target.root).resolve("value.txt"), UTF_8) shouldBe "initial\n"
      }
    }

    "refuse a nonoffered resume choice missing independent evidence and an unknown proposed host check without consent or SBT" in {
      Vector("ResumeAssignedWork", "AdoptPlanRevision").foreach { choice =>
        val selected = _selected("goal-plan-revision-refuse-" + choice.toLowerCase)
        Given("an actual revision question with " + (if (choice == "ResumeAssignedWork") "independent fixture evidence for a nonoffered choice"
          else "a fixture answer with no independent evidence import"))
        When("ordinary Human Submit attempts the forbidden or independently unproved direction")
        val result = _answer_submit(selected, _answer(selected, choice, prepare = choice == "ResumeAssignedWork"))
        Then("submission fails and repeated Advance retains the exact unanswered revision question without SBT")
        result.exitCode should not be 0
        selected.scenario.advance(selected.task).business[V.GoalPhaseAdvanceResult] shouldBe selected.question.get
        _executions(selected.scenario) shouldBe empty
      }
      val unknown = _selected("goal-plan-revision-unknown-check", check = "unknown-configured-check", issuequestion = false)
      Given("an accepted semantic proposal whose literal check has no declared host-policy binding")
      When("ordinary Advance attempts to create its first Human question")
      val refused = unknown.scenario.advance(unknown.task)
      Then("fresh eligibility refuses the proposal before issuing a question, consent or SBT")
      refused.exitCode should not be 0
      refused.invocation.logs should include("Plan revision checks must match")
      _executions(unknown.scenario) shouldBe empty
    }
  }
}
