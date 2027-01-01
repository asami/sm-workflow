package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.GivenWhenThen
import BoundedWorkRuntime.given
import DelegateTaskRepairContinuation as R

/** The facts here belong to this specification, not any real delegation.
  * @since   Nov. 12, 2026
  *  version Nov. 20, 2026
  *  version Nov. 23, 2026
  * @version Dec. 15, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
abstract class DelegateTaskRepairContinuationCodecSpec extends AnyWordSpec with org.scalatest.matchers.should.Matchers with GivenWhenThen {
  private val _contract = DelegateTask.Contract("requester", "destination", "requester", "component", "destination",
    "localized", Vector("dispatch", "implement", "validate", "commit", "return", "adopt", "review"), Vector.empty, Vector(ContextReference("authorization", "1")), None, Vector.empty, "fixture")
  private val _goal = GoalTaskRepairContinuationFixture.payload
  private val _payload = _goal.copy(state = _goal.state.copy(input = _goal.state.input.copy(delegation = Some(_contract))))
  private val _target = R.Target("component", "session", _payload.state.participant, 8L, Json.obj("fixture" -> true.asJson), _payload)

  "DelegateTask repair continuation" should {
    "offer a distinct candidate-bound review renewal and preserve cumulative second-window ancestry" in {
      val state = _payload.state
      val review = StandaloneFixExecution.Result("repair", "blocking review", Vector("finding"), Vector.empty, Vector.empty)
      val receipts = state.selected.map(check => RepositorySyncNativeMergeValidation.Receipt(check.identity,
        "exited", Some(0), "", "", Some(WorkflowSbtValidation.Facts(check.kind,
          WorkflowSbtValidation.Outcome.Succeeded, None, None))))
      val stopped = _payload.copy(state = state.copy(stage = "Human", automaticCount = 10, ordinaryCount = 10,
        generation = 13, receipts = receipts, findings = review.findings, priorReview = Some(review),
        priorReviewCandidate = state.candidate, reviewReference = Some(ContextReference("review", "1")),
        input = state.input.copy(repairLimit = 10),
        repairControl = state.repairControl.copy(selectedLimit = 10, observations = Vector.empty)))
      val first = _target.copy(business = stopped, source = Some(R.Source.WindowExhausted))
      R.decodeTarget(first.asJson) shouldBe Right(first)
      R.choicesFor(first) shouldBe Vector(R.renewWindowChoice, "Defer")
      val direction = R.Direction(first.asJson, R.renewWindowChoice, "Renew this exact reviewed candidate",
        first.participant, ContextReference("first-renewal", "1"))
      val next = first.copy(frontierRevision = 30L, business = stopped.copy(state = stopped.state.copy(
        automaticCount = 20, ordinaryCount = 20, generation = 23), delegateRepairContinuation = Some(direction)),
        source = first.source)
      R.decodeTarget(next.asJson) shouldBe Right(next)
      R.choicesFor(next) shouldBe Vector(R.renewWindowChoice, "Defer")
      val current = next.business.state
      val control = current.repairControl.observe(current.input.requestIdentity, "review@1", review.findings)
      val canonical = next.copy(source = Some(R.Source.RepairWindow), business = next.business.copy(state =
        current.copy(repairControl = control, message = control.stop.getOrElse(review.summary))))
      R.decodeTarget(canonical.asJson) shouldBe Right(canonical)
      R.choicesFor(canonical) shouldBe Vector("ContinueRepairs", "Defer")
      R.decodeTarget(canonical.copy(business = canonical.business.copy(delegateRepairContinuation = None)).asJson).isLeft shouldBe true
      R.decodeTarget(next.copy(business = next.business.copy(delegateRepairContinuation = Some(
        direction.copy(participant = "foreign")))).asJson).isLeft shouldBe true
      val crossed = first.copy(business = stopped.copy(state = stopped.state.copy(priorReviewCandidate =
        stopped.state.candidate.map(_.copy(tree = "c" * 40)))), source = first.source)
      R.decodeTarget(crossed.asJson).isLeft shouldBe true
    }
    "renew a second short window while retaining the first direction and refusing an unmatched allowance" in {
      import StandaloneFixExecution as S
      def take[A](value: org.goldenport.Consequence[A]): A = value.fold(e => fail(e.toString), identity)
      val original = _payload.state
      val policy = original.repairControl.copy(selectedLimit = 1).renewed
      def stopped(used: Int, start: Option[Int]): S.State = {
        val ready = original.copy(input = original.input.copy(repairLimit = 1), stage = "Validate",
          receipts = Vector.empty, automaticCount = used, ordinaryCount = used, generation = used.toLong + 1,
          repairControl = policy, repairWindowStart = start)
        take(S.intentC(ready).flatMap(S.observedC(_, original.receipts.last)))
      }
      val first = _target.copy(business = _payload.copy(state = stopped(1, None)), source = Some(R.Source.RepairWindow))
      val granted = R.Direction(first.asJson, "ContinueRepairs", "An admitted additional batch", first.participant,
        ContextReference("spec-first-window", "1"))
      val latest = first.copy(frontierRevision = 15L, business = first.business.copy(state = stopped(2, Some(1)),
        delegateRepairContinuation = Some(granted)))
      R.decodeTarget(latest.asJson) shouldBe Right(latest)
      R.decodeTarget(latest.copy(business = latest.business.copy(delegateRepairContinuation = None)).asJson).isLeft shouldBe true
      val successor = R.Direction(latest.asJson, "ContinueRepairs", "A fresh Human answer", latest.participant,
        ContextReference("spec-second-window", "1"))
      val checkpoint = latest.business.copy(state = latest.business.state.copy(stage = "Repair",
        repairControl = policy, repairWindowStart = Some(2)), delegateRepairContinuation = Some(successor))
      R.windowBasis(checkpoint, latest.componentInstance, latest.sessionId, 16L).toOption.flatten.map(_.resumed) shouldBe Some(checkpoint)
      checkpoint.state.effectiveRepairLimit shouldBe 3
      checkpoint.state.automaticCount shouldBe 2
      checkpoint.state.repairControl.observations shouldBe empty
      policy.limitFrom(Int.MaxValue) shouldBe None
    }
    "retain exact eligible targets while refusing other ownership and unknown failures" in {
      Given("an exact specification-owned legacy failed trend target")
      When("its legacy wire is decoded and qualification is queried")
      val decoded = R.decodeTarget(_target.asJson)
      Then("only its destination Task and eligible failed facts are retained")
      R.eligible(_payload) shouldBe true
      decoded shouldBe Right(_target)
      GoalTaskRepairContinuation.decodeTarget(_target.asJson).isLeft shouldBe true
      R.decodeTarget(GoalTaskRepairContinuationFixture.target.asJson).isLeft shouldBe true
      R.eligible(_goal) shouldBe false
      R.eligible(_payload.copy(state = _payload.state.copy(input = _payload.state.input.copy(
        delegation = Some(_contract.copy(role = "requester")))))) shouldBe false
      R.eligible(_payload.copy(state = _payload.state.copy(automaticCount = _payload.state.repairControl.effectiveLimit + 1))) shouldBe false
      R.eligible(_payload.copy(state = _payload.state.copy(pendingCheck = Some("compile")))) shouldBe false
      R.eligible(_payload.copy(state = _payload.state.copy(receipts = _payload.state.receipts.map(_.copy(termination = "unknown"))))) shouldBe false
    }
    "retain counts and history in a separately encoded Repair checkpoint" in {
      Given("the original eligible failed trend target and independent direction")
      val direction = R.Direction(_target.asJson, "ContinueRepair", "Specification direction", _target.participant,
        ContextReference("spec-human", "1"))
      val next = _payload.copy(state = _payload.state.copy(stage = "Repair"), delegateRepairContinuation = Some(direction))
      When("the successor is encoded and reopened")
      val restored = next.asJson.as[BoundedWorkRuntime.Payload].toOption.get
      Then("native accounting and all diagnostic facts remain exact")
      restored shouldBe next
      restored.state.automaticCount shouldBe _payload.state.automaticCount
      restored.state.ordinaryCount shouldBe _payload.state.ordinaryCount
      restored.state.receipts shouldBe _payload.state.receipts
      restored.state.repairControl shouldBe _payload.state.repairControl
      restored.state.generation shouldBe _payload.state.generation
      val later = _target.copy(frontierRevision = 10L, business = _payload.copy(delegateRepairContinuation = Some(direction)))
      R.decodeTarget(later.asJson) shouldBe Right(later)
    }
    "start a fresh trend after completing the acknowledged repair without refunding its allowance" in {
      Given("a reopened legacy ContinueRepair checkpoint with four acknowledged failures and one remaining batch")
      val original = _payload.state
      val legacy = original.repairControl.copy(observations =
        original.repairControl.observations.map(_.copy(findings = Set("check:compile:unclassified-failure"))))
      val before = original.copy(automaticCount = original.effectiveRepairLimit - 1, repairControl = legacy,
        message = legacy.stop.get)
      val target = _target.copy(business = _payload.copy(state = before))
      val direction = R.Direction(target.asJson, "ContinueRepair", "Address the retained test failure",
        target.participant, ContextReference("spec-continue-trend", "1"))
      val resumed = target.business.copy(state = before.copy(stage = "Repair"), delegateRepairContinuation = Some(direction))
        .asJson.as[BoundedWorkRuntime.Payload].toOption.get
      When("the authorized repair completes and the same cause is subsequently observed")
      val completed = resumed.state.copy(stage = "Inspect", generation = before.generation + 1,
        automaticCount = before.automaticCount + 1, ordinaryCount = before.ordinaryCount + 1)
      val next = BoundedWorkRuntime.afterCompletedRepair(resumed, completed)
      val scope = before.input.requestIdentity
      val findings = before.repairControl.observations.last.findings.toVector
      val fresh = next.repairControl.observe(scope, "new-1", findings)
      val repeated = fresh.observe(scope, "new-1", findings)
      Then("the old evidence is retained and only four distinct fresh observations can stop again")
      next.effectiveRepairLimit shouldBe before.effectiveRepairLimit
      next.automaticCount shouldBe before.effectiveRepairLimit
      next.ordinaryCount shouldBe completed.ordinaryCount
      R.targetC(direction.target.noSpaces).toOption.get.business.state.repairControl shouldBe before.repairControl
      repeated shouldBe fresh
      fresh.stop shouldBe None
      (2 to 4).foldLeft(fresh)((control, i) => control.observe(scope, s"new-$i", findings))
        .stop.exists(_.contains("stall")) shouldBe true
      val deferred = resumed.copy(delegateRepairContinuation = Some(direction.copy(choice = "Defer")))
      BoundedWorkRuntime.afterCompletedRepair(deferred, completed).repairControl shouldBe before.repairControl
    }
    "retain a compact successful TestOnly prefix before an inline ended full Test in preparation" in {
      Given("Compile then external successful TestOnly metadata and an inline ended Incomplete full Test")
      val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
        GoalPhaseNativeValidation.Check("test-only", 2, WorkflowSbtValidation.Kind.TestOnly),
        GoalPhaseNativeValidation.Check("test", 3, WorkflowSbtValidation.Kind.Test))
      val compile = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(0), "[success] compiled", "",
        Some(WorkflowSbtValidation.Facts(checks.head.kind, WorkflowSbtValidation.Outcome.Succeeded, None, None)))
      val association = WorkflowSbtCapture.Association(_target.componentInstance, _target.sessionId, 6L,
        _payload.state.participant, "test-only", 2, _payload.root, _payload.branch,
        _payload.state.candidate.get.head, _payload.state.candidate.get.tree)
      val reference = WorkflowSbtCapture.ExternalReference("sm-workflow-validation-artifacts", "validation/SPEC-prefix.json",
        association, 1024L, "b" * 64, 100L, 0L, false, false, "exited", Some(0))
      val selected = RepositorySyncNativeMergeValidation.Receipt("test-only", "external-unhydrated", None, "", "",
        Some(WorkflowSbtValidation.Facts(checks(1).kind, WorkflowSbtValidation.Outcome.Succeeded,
          Some(WorkflowSbtValidation.Selection(Vector(classOf[DelegateTaskRepairContinuationOperationSpec].getName), 1, 1L)), None)),
        externalCapture = Some(reference))
      val ended = TerminatedValidationFixture.receipt(checks.last)
      val state = _payload.state.copy(stage = "Wait", selected = checks, receipts = Vector(compile, selected, ended),
        input = _payload.state.input.copy(checks = checks.map(_.identity)))
      val target = _target.copy(business = _payload.copy(state = state), source = Some(R.Source.RecordedIncomplete))
      When("the public target and exact Human preparation binding are decoded")
      val decoded = R.decodeTarget(target.asJson).toOption.get
      val binding = R.bindingC(decoded.componentInstance, decoded, "RepairBeforeRetry", "SPEC correct the full Test source",
        decoded.participant, ContextReference("SPEC-mixed-capture-human", "1")).toOption.get
      import org.simplemodeling.textus.smworkflow.value as V
      val human = V.WorkflowArtifactReference("SPEC-mixed-capture-human", "1")
      val description = V.GoalTaskRepairContinuationDescriptionResult(decoded.sessionId, decoded.componentInstance,
        "decision-required", "SPEC mixed capture storage", decoded.asJson.noSpaces, R.choicesFor(decoded), R.resumeOperation)
      val answer = V.GoalTaskRepairContinuationInput(decoded.sessionId, decoded.asJson.noSpaces, "RepairBeforeRetry",
        "SPEC correct the full Test source", decoded.participant, human)
      val prepared = org.simplemodeling.textus.smworkflow.preparation.NativeReviewPreparation.delegateTaskRepairContinuationC(
        description, answer, human, V.WorkflowExecutionEvidence(Vector(human), Some(decoded.participant), None, None),
        decoded.participant, "SPEC-independent-host", java.time.Instant.now())
      Then("the target round trips with its compact prefix intact and evidence selection remains available")
      decoded shouldBe target
      decoded.asJson shouldBe target.asJson
      decoded.business.state.receipts(1).processObservation shouldBe None
      decoded.business.state.receipts.last.processObservation should not be empty
      R.selectBinding(binding) shouldBe Right(binding)
      prepared.isSuccess shouldBe true
      R.eligible(decoded.business) shouldBe false
    }
    "distinguish recorded Incomplete choices and compact capture metadata from executable process facts" in {
      Given("a specification-owned successful Compile prefix and ended TestOnly output-limit observation")
      val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
        GoalPhaseNativeValidation.Check("test-only", 2, WorkflowSbtValidation.Kind.TestOnly))
      val prefix = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(0), "[success] compiled", "",
        Some(WorkflowSbtValidation.Facts(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Outcome.Succeeded, None, None)))
      val receipt = TerminatedValidationFixture.receipt(checks.last)
      val state = _payload.state.copy(stage = "Wait", input = _payload.state.input.copy(checks = checks.map(_.identity)),
        selected = checks, receipts = Vector(prefix, receipt))
      val business = _payload.copy(state = state)
      val stopped = _target.copy(business = business, source = Some(R.Source.RecordedIncomplete))
      val association = WorkflowSbtCapture.Association(_target.componentInstance, _target.sessionId, 7L,
        state.participant, checks.last.identity, checks.last.ordinal, _payload.root, _payload.branch,
        state.candidate.get.head, state.candidate.get.tree)
      val reference = WorkflowSbtCapture.ExternalReference("sm-workflow-validation-artifacts", "validation/SPEC.json", association,
        1024L, "a" * 64, receipt.processObservation.get.stdout.byteCount, 0L, true, false, "output-limit-exceeded", None)
      val compact = stopped.copy(business = business.copy(state = state.copy(receipts = Vector(prefix,
        receipt.copy(externalCapture = Some(reference))))))
      val timeoutreceipt = receipt.copy(processObservation = None,
        externalCapture = Some(reference.copy(termination = "timed-out")))
      val timeout = compact.copy(business = business.copy(state = state.copy(receipts = Vector(prefix, timeoutreceipt))))
      When("the new target and compact external metadata are decoded")
      val decoded = R.decodeTarget(compact.asJson).toOption.get
      val timeoutdecoded = R.decodeTarget(timeout.asJson).toOption.get
      Then("metadata remains readable without pretending to have reopened the actual process")
      R.eligible(business) shouldBe true
      R.decodeTarget(stopped.asJson) shouldBe Right(stopped)
      R.choicesFor(stopped) shouldBe Vector("RepairBeforeRetry", "Defer")
      R.choicesFor(_target) shouldBe R.choices
      _target.asJson.hcursor.downField("source").focus shouldBe None
      decoded.business.state.receipts.last.processObservation shouldBe None
      R.eligible(decoded.business) shouldBe false
      timeoutdecoded.business.state.receipts.last.externalCapture.get.stdoutTruncated shouldBe true
      timeoutdecoded.business.state.receipts.last.externalCapture.get.termination shouldBe "timed-out"
      timeoutdecoded.business.state.receipts.last.processObservation shouldBe None
      R.eligible(timeoutdecoded.business) shouldBe false
      R.bindingC(stopped.componentInstance, stopped, "ContinueRepair", "SPEC", stopped.participant,
        ContextReference("SPEC-human", "1")).isSuccess shouldBe false
      R.bindingC(_target.componentInstance, _target, "RepairBeforeRetry", "SPEC", _target.participant,
        ContextReference("SPEC-human", "1")).isSuccess shouldBe false
      val binding = R.bindingC(stopped.componentInstance, stopped, "RepairBeforeRetry", "SPEC", stopped.participant,
        ContextReference("SPEC-human", "1")).toOption.get
      R.selectBinding(binding) shouldBe Right(binding)
      R.decodeTarget(stopped.copy(source = None).asJson).isLeft shouldBe true
      R.decodeTarget(compact.copy(sessionId = "foreign").asJson).isLeft shouldBe true
      R.eligible(business.copy(state = state.copy(receipts = Vector(prefix,
        TerminatedValidationFixture.receipt(checks.last,
          org.goldenport.cncf.processexecution.ProcessExecutionTermination.TerminationUnconfirmed))))) shouldBe false
      R.eligible(business.copy(state = state.copy(automaticCount = state.repairControl.effectiveLimit))) shouldBe false
      R.eligible(business.copy(state = state.copy(input = state.input.copy(kind = "validation")))) shouldBe false
      R.eligible(business.copy(state = state.copy(pendingCheck = Some("test-only")))) shouldBe false
      R.eligible(business.copy(state = state.copy(commit = Some(StandaloneFixExecution.Commit("c" * 40,
        state.candidate.get.head, state.candidate.get.tree))))) shouldBe false
      R.eligible(business.copy(supersededWork = Some("pending-work"))) shouldBe false
      val direction = R.Direction(stopped.asJson, "RepairBeforeRetry", "SPEC retained diagnostics", stopped.participant,
        ContextReference("SPEC-human", "1"))
      val later = stopped.copy(frontierRevision = 10L, business = business.copy(delegateRepairContinuation = Some(direction)))
      R.decodeTarget(later.asJson) shouldBe Right(later)
      R.decodeTarget(later.copy(business = later.business.copy(delegateRepairContinuation = Some(direction.copy(choice = "ContinueRepair")))).asJson).isLeft shouldBe true
    }
  }
}

/** Public operations over one specification-owned managed destination Session. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class DelegateTaskRepairContinuationOperationSpec extends DelegateTaskRepairContinuationCodecSpec
    with ThreeWorkflowManagedRepositoryFixture {
  import cats.data.NonEmptyVector
  import java.nio.file.{Files, Path}
  import org.goldenport.Consequence
  import org.goldenport.cncf.processexecution.GitOperationKind
  import org.goldenport.cncf.workflow.*
  import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
  import org.goldenport.protocol.{Property, Request}
  import org.goldenport.record.Record
  import org.simplemodeling.textus.smworkflow.preparation.NativeDelegateTaskStartInput
  import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
  import org.simplemodeling.textus.smworkflow.value as V
  import StandaloneFixExecution as S
  import S.given
  private def _take[A](value: Consequence[A]): A = value.fold(e => fail(e.toString), identity)
  private def _stopped_fixture(initial: S.State, candidate: S.Candidate, exhausted: Boolean): S.State = {
    val required = initial.input.submissionConditions.getOrElse(initial.input.conditions).toSet
    val completed = S.Result("completed", "Specification repair source ready", Vector.empty,
      initial.input.conditions.map(identity => S.Condition(identity, required(identity), "Specification source readiness")), Vector.empty)
    val used = if (exhausted) initial.effectiveRepairLimit - 3 else 2
    val implemented = _take(S.completedC(S.Work("fixture", "1", "Implement", initial), completed,
      ContextReference("fixture-implementation", "1")))
      .copy(automaticCount = used, ordinaryCount = used, generation = used.toLong + 1L)
    (1 to 4).foldLeft(implemented) { (state, ordinal) =>
      val captured = _take(S.candidateC(state, candidate.copy(diff = "fixture-generation-" + state.generation)))
      val beforeFailure = if (exhausted) {
        val compile = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(0),
          "[success] compiled", "", Some(WorkflowSbtValidation.Facts(WorkflowSbtValidation.Kind.Compile,
            WorkflowSbtValidation.Outcome.Succeeded, None, None)))
        _take(S.observedC(_take(S.intentC(captured)), compile))
      } else captured
      val check = beforeFailure.selected(beforeFailure.receipts.size)
      val receipt = GoalTaskRepairContinuationFixture.failedReceipt(check)
      val observed = _take(S.observedC(_take(S.intentC(beforeFailure)), receipt))
      if (ordinal == 4) observed else _take(S.completedC(S.Work("fixture", ordinal.toString, "Repair", observed),
        completed, ContextReference("fixture-repair-" + ordinal, "1")))
    }
  }
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString), kinds = TypedGitHostPlanFixture.observations ++ Vector(
        GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff), goalPaths = Vector("docs/phase.md"))
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    val file = root.resolve("repository/docs/phase.md")
    Files.createDirectories(file.getParent)
    Files.writeString(file, "Specification-owned original source\n")
  }
  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] =
    super._setup_commands_(root, scenario).patch(2, Vector(Vector("-C", root.resolve("repository").toString,
      "--literal-pathspecs", "add", "--", "docs/phase.md")), 0)

  private[admission] def qualify(installed: Option[(Path, Path)], recordedIncomplete: Boolean = false,
    exhausted: Boolean = false, aiRuntime: Option[Path] = None, renewFromReview: Boolean = false): Unit = {
    import scala.jdk.CollectionConverters.*
    import java.util.concurrent.TimeUnit
    installed.foreach { case (executable, archive) =>
      require(executable.isAbsolute && Files.isExecutable(executable), "Installed command must exist")
      require(archive.isAbsolute && Files.isRegularFile(archive), "Candidate CAR must exist")
    }
    aiRuntime.foreach(path => require(path.isAbsolute && Files.isRegularFile(path), "Selected AiRuntime CAR must exist"))
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/delegate-repair-managed").toAbsolutePath), "SPEC-").toRealPath()
    val contract = V.DelegateTaskContract("SPEC-requester", "SPEC-destination", "SPEC-requester", "SPEC-component", "destination",
      if (exhausted) "localized" else "documentation",
      NonEmptyVector.of("dispatch", "implement", "validate", "review", "commit", "return", "adopt"), Vector.empty,
      NonEmptyVector.one(V.WorkflowArtifactReference("SPEC-authority", "1")), None, Vector.empty, "SPEC-owned direction", None, None, None)
    val checks = if (exhausted) NonEmptyVector.of("compile", "test-only") else NonEmptyVector.one("test")
    val configuredLimit = if (renewFromReview || !exhausted) 10 else 5
    val input = V.DelegateTaskInput("sm-workflow", "SPEC-delegate-repair", "SPEC-managed continuation",
      NonEmptyVector.one("docs/phase.md"), checks, NonEmptyVector.one("objective"),
      NonEmptyVector.one(V.WorkflowArtifactReference("SPEC-original", "1")), false,
      if (exhausted) "code" else "documentation", "off", configuredLimit,
      "direct-instruction", Vector.empty, contract, Vector.empty, None)
    var session = ""
    var description = Option.empty[V.GoalTaskRepairContinuationDescriptionResult]
    var retained = Option.empty[BoundedWorkRuntime.Payload]
    var savedhistory = Vector.empty[HistoryEntry]
    val definition = ThreeWorkflowNormalHostFixture.definition(root)
    val runtime = if (exhausted) {
      val selected = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
        GoalPhaseNativeValidation.Check("test-only", 2, WorkflowSbtValidation.Kind.TestOnly))
      Map(ThreeWorkflowRuntimeParameters.definition.name -> ThreeWorkflowRuntimeParameters.encode(definition.copy(
        target = definition.target.copy(root = root.resolve("repository").toString),
        goal = definition.goal.copy(stepValidation = definition.goal.stepValidation.copy(checks = selected)))).noSpaces)
    } else Map.empty[String, String]
    val executionParameters = if (exhausted) BoundedWorkExecutionAdmissionFixture.logicalParameters
      else BoundedWorkExecutionAdmissionFixture.parameters
    val parameters = executionParameters ++ runtime ++ Map(
      "textus.resource.url.file.roots" -> root.toString, "textus.resource.read.max-bytes" -> "16777216")
    def _installed_record_(operation: String, argument: Vector[String],
      service: String = "DelegateTaskService"): Record = {
      val (_, archive) = installed.get
      val logs = Files.createTempDirectory(root, "SPEC-installed-")
      val stdout = logs.resolve("stdout.json")
      val stderr = logs.resolve("stderr")
      val dependencies = aiRuntime.toVector.map(path => "--component-file=" + path.toString)
      val argv = NativeWorkflowCliFixture.candidateCommand(archive) ++ dependencies ++ Vector(org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name +
        "." + service + "." + operation, "--textus.assembly.descriptor=" + root.resolve(".textus/assembly.yaml"),
        "--textus.test.descriptor=" + root.resolve(".textus/test.yaml")) ++ argument ++ Vector("--json")
      val process = new ProcessBuilder(argv.asJava).directory(root.toFile).redirectOutput(stdout.toFile).redirectError(stderr.toFile).start()
      try {
        process.getOutputStream.close()
        withClue("installed operation timeout: " + stderr) { process.waitFor(300L, TimeUnit.SECONDS) shouldBe true }
        withClue("installed operation error: " + Files.readString(stderr)) { process.exitValue() shouldBe 0 }
        _take(new org.goldenport.record.io.RecordDecoder().json(Files.readString(stdout)))
      } finally {
        if (process.isAlive) { process.destroy(); if (!process.waitFor(5L, TimeUnit.SECONDS)) process.destroyForcibly() }
        process.getInputStream.close(); process.getErrorStream.close()
      }
    }
    def _installed_call_[A: org.goldenport.convert.ValueReader](operation: String, argument: Vector[String]): A =
      _take(summon[org.goldenport.convert.ValueReader[A]].readC(_installed_record_(operation, argument)))
    def _encoded_(value: org.goldenport.record.RecordPresentable): String = _take(value.toRecord().toJsonStringC)
    Given("one exact specification-owned active destination Session with retained native validation facts")
    _with_runtime_(root, "TaskTrend", hostParameters = parameters, componentInstance = "default") { (owner, component, actor, prepare) =>
      def _call_(name: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "DelegateTaskService", operation = name, properties = properties), actor)
      val selected = _take(NativeDelegateTaskStartInput.prepareC(Map("input" -> "input", "selection-id" -> "SPEC-selection",
        "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "SPEC-start",
        "selection-collection" -> "entity:smworkflow.cli.goal_selection"), _ => input.toRecord().toJsonStringC))
      prepare { setup => for {
        _ <- setup.setupC(_setup_commands_(root, "TaskTrend").size)
        row = selected.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
        _ <- setup.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
      } yield () }
      val started = read_value[V.DelegateTaskView](_take(_call_("startDelegateTask", List(Property("input", input, None),
        Property("selectionId", "SPEC-selection", None), Property("participant", "participant", None), Property("idempotencyKey", "SPEC-start", None)))))
      session = started.sessionId
      _call_("describeDelegateTaskRepairContinuation", List(Property("input",
        V.GoalTaskRepairContinuationDescriptionInput(session), None))).isSuccess shouldBe false
      prepare { setup => for {
        definition <- DelegateTaskRuntimeCatalog.loadC()
        host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
        context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
        selected = setup.core.copy(executionContext = context)
        store <- DelegateTaskNativeRun.storageC(host, definition, selected)
        instances <- store.bindInstancesC()(using context)
        current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
          _.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Start is absent")))
        original <- DelegateTaskNativeRun.loadPayloadC(store, session, current.revision.value, selected)
        observed <- RepositorySyncManagedGitObservation.observeC(setup.core)
        tree <- RepositorySyncManagedGitObservation.indexTreeC(setup.core)
        candidate = S.Candidate(observed.head, tree, Vector.empty, "")
        stopped = if (recordedIncomplete) original.state.copy(stage = "Wait", candidate = Some(candidate),
          receipts = Vector(TerminatedValidationFixture.receipt(original.state.selected.head)),
          automaticCount = 2, ordinaryCount = 2, generation = 3)
          else _stopped_fixture(original.state, candidate, exhausted)
        saved <- DelegateTaskNativeRun.saveC(host, store, current, original.copy(state = stopped,
          implementationWorker = Some("SPEC-worker"), implementationWorkers = Some(Vector("SPEC-worker"))), selected)
        _ = { retained = Some(original.copy(state = stopped, implementationWorker = Some("SPEC-worker"),
          implementationWorkers = Some(Vector("SPEC-worker")))); savedhistory = saved.history }
      } yield () }
      // These invalid frontiers are SPEC-owned checkpoint variants. Neither
      // description executes checks; restore the exact stopped business afterward.
      def _replace_stop_(state: S.State): Unit = prepare { setup => for {
        definition <- DelegateTaskRuntimeCatalog.loadC()
        host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
        context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
        selected = setup.core.copy(executionContext = context)
        store <- DelegateTaskNativeRun.storageC(host, definition, selected)
        instances <- store.bindInstancesC()(using context)
        current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
          _.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Session is absent")))
        payload <- DelegateTaskNativeRun.loadPayloadC(store, session, current.revision.value, selected)
        saved <- DelegateTaskNativeRun.saveC(host, store, current, payload.copy(state = state), selected)
        _ = { savedhistory = saved.history }
      } yield () }
      val originalstop = retained.get.state
      Vector(originalstop.copy(automaticCount = originalstop.repairControl.effectiveLimit + 1),
        originalstop.copy(receipts = originalstop.receipts.map(_.copy(termination = "unknown",
          processObservation = None, externalCapture = None))),
        originalstop.copy(pendingCheck = Some(originalstop.selected.head.identity))).foreach { invalid =>
        _replace_stop_(invalid)
        val response = _call_("describeDelegateTaskRepairContinuation", List(Property("input",
          V.GoalTaskRepairContinuationDescriptionInput(session), None)))
        retained.get.delegateRepairContinuation.filter(_ => invalid.stage != "Human") match {
          case Some(previous) =>
            val collected = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(response))
            val prior = _take(R.targetC(previous.target.noSpaces))
            collected.outcome shouldBe "already-resumed"
            collected.target shouldBe prior.asJson.noSpaces
            collected.choices shouldBe R.choicesFor(prior)
          case None => response.isSuccess shouldBe false
        }
        prepare { setup => for {
          definition <- DelegateTaskRuntimeCatalog.loadC()
          host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
            "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
          context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
          selected = setup.core.copy(executionContext = context)
          store <- DelegateTaskNativeRun.storageC(host, definition, selected)
          instances <- store.bindInstancesC()(using context)
          current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
            _.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Session is absent")))
          payload <- DelegateTaskNativeRun.loadPayloadC(store, session, current.revision.value, selected)
          _ = {
            current.history shouldBe savedhistory
            payload.state.automaticCount shouldBe invalid.automaticCount
            payload.state.ordinaryCount shouldBe invalid.ordinaryCount
            payload.state.generation shouldBe invalid.generation
            payload.delegateRepairContinuation shouldBe retained.get.delegateRepairContinuation
          }
        } yield () }
      }
      _replace_stop_(originalstop)
      if (installed.isEmpty) {
        val query = V.GoalTaskRepairContinuationDescriptionInput(session)
        description = Some(read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("describeDelegateTaskRepairContinuation", List(Property("input", query, None))))))
      }
    }
    if (installed.nonEmpty) description = Some(_installed_call_[V.GoalTaskRepairContinuationDescriptionResult]("describeDelegateTaskRepairContinuation",
      Vector("--input", _encoded_(V.GoalTaskRepairContinuationDescriptionInput(session)))))
    def _recorded_one_off_(described: V.GoalTaskRepairContinuationDescriptionResult,
      source: R.Source): V.GoalTaskRepairContinuationDescriptionResult = {
      val legacy = _take(R.targetC(described.target)).copy(source = Some(source))
      described.copy(target = legacy.asJson.noSpaces, choices = R.choicesFor(legacy))
    }
    val observedDescription = description.get
    if (exhausted) {
      observedDescription.choices shouldBe Vector("ContinueRepairs", "Defer")
      _take(R.targetC(observedDescription.target)).source shouldBe Some(R.Source.RepairWindow)
    }
    val described = if (exhausted) _recorded_one_off_(observedDescription, R.Source.ExhaustedBudget) else observedDescription
    described.outcome shouldBe "decision-required"
    val target = _take(R.targetC(described.target))
    target.business shouldBe retained.get
    if (exhausted) {
      described.choices shouldBe Vector("ContinueOneRepair", R.renewWindowChoice, "Defer")
      target.source shouldBe Some(R.Source.ExhaustedBudget)
      target.business.state.automaticCount shouldBe configuredLimit
      target.business.state.ordinaryCount shouldBe configuredLimit
      target.business.state.repairControl.effectiveLimit shouldBe configuredLimit
      target.business.state.receipts.map(_.exitCode) shouldBe Vector(Some(0), Some(1))
    }
    val reference = V.WorkflowArtifactReference("SPEC-human-direction", "1")
    val direction = V.GoalTaskRepairContinuationInput(session, described.target,
      described.choices.head, "SPEC-owned explicit direction", "participant", reference)
    _with_runtime_(root, "TaskTrend", hostParameters = parameters, componentInstance = "default") { (owner, component, actor, prepare) =>
      def _call_(name: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "DelegateTaskService", operation = name, properties = properties), actor)
      _call_("resumeDelegateTaskRepair", List(Property("input", direction, None))).isSuccess shouldBe false
      Vector(direction.copy(sessionId = "SPEC-foreign-session"), direction.copy(participant = "foreign"),
        direction.copy(target = "{}"), direction.copy(target = target.copy(frontierRevision = target.frontierRevision + 1).asJson.noSpaces),
        direction.copy(target = target.copy(componentInstance = "foreign").asJson.noSpaces)).foreach { invalid =>
        _call_("resumeDelegateTaskRepair", List(Property("input", invalid, None))).isSuccess shouldBe false
      }
      val deferreference = V.WorkflowArtifactReference("SPEC-human-defer", "1")
      val deferred = direction.copy(choice = "Defer", reference = deferreference)
      def _provision_(selecteddirection: V.GoalTaskRepairContinuationInput): Unit = {
        val selectedreference = selecteddirection.reference
        val execution = V.WorkflowExecutionEvidence(Vector(selectedreference), Some("participant"), None, None)
        def _save_(name: String, data: org.goldenport.record.RecordPresentable): String = {
          val path = root.resolve("SPEC-" + selectedreference.identity + "-" + name + ".json")
          Files.writeString(path, _encoded_(data))
          path.toUri.toASCIIString
        }
        val requestpath = _save_("request", described)
        val resultpath = _save_("result", selecteddirection)
        val referencepath = _save_("reference", selectedreference)
        val executionpath = _save_("execution", execution)
        val preparation = V.WorkflowEvidencePreparationInput("DelegateTask", "repair-continuation", requestpath, resultpath,
          referencepath, executionpath, "normal-development-host", actor.clock.instant().minusSeconds(1).toString,
          "entity:smworkflow.cli.host_evidence", Some("participant"))
        val row = if (installed.nonEmpty) {
          val record = _installed_record_("prepareEvidence", Vector("--input", _encoded_(preparation),
            "--preparationFormat", "legacy-full"), "NativeWorkflowPreparationService")
          record.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
        } else {
          val response = _take(owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = "NativeWorkflowPreparationService", operation = "prepareEvidence", properties = List(
              Property("input", preparation, None), Property("preparationFormat", "legacy-full", None))), actor))
          val record = response match {
            case org.goldenport.protocol.operation.OperationResponse.RecordResponse(value) => value
            case org.goldenport.protocol.operation.OperationResponse.Json(value) =>
              _take(new org.goldenport.record.io.RecordDecoder().json(value.noSpaces))
            case other => fail("Expected complete public preparation: " + other)
          }
          record.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
        }
        prepare(setup => setup.createC("host_evidence", row.getString("id").get, row.removeKeys(Set("id"))))
      }
      When("independent Human evidence is prepared for Defer and then the exact source-specific repair choice")
      _provision_(deferred)
      read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("resumeDelegateTaskRepair", List(Property("input", deferred, None))))).outcome shouldBe "deferred"
      val afterdefer = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("describeDelegateTaskRepairContinuation",
        List(Property("input", V.GoalTaskRepairContinuationDescriptionInput(session), None)))))
      afterdefer.target shouldBe observedDescription.target
      _provision_(direction)
      if (recordedIncomplete) Files.writeString(root.resolve("repository/docs/phase.md"), "Specification-owned compatible source movement\n")
      if (installed.isEmpty) {
        val result = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("resumeDelegateTaskRepair", List(Property("input", direction, None)))))
        result.outcome shouldBe "resumed-awaiting-advance"
      }
    }
    if (installed.nonEmpty) _installed_call_[V.GoalTaskRepairContinuationDescriptionResult]("resumeDelegateTaskRepair", Vector("--input", _encoded_(direction))).outcome shouldBe "resumed-awaiting-advance"
    if (installed.isEmpty) _with_runtime_(root, "TaskTrend", hostParameters = parameters, componentInstance = "default") { (owner, component, actor, prepare) =>
      def _call_(name: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "DelegateTaskService", operation = name, properties = properties), actor)
      Then("reopening and repeating admission appends no extra checkpoint or work and preserves all accounting")
      val repeat = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("resumeDelegateTaskRepair", List(Property("input", direction, None)))))
      repeat.outcome shouldBe "already-resumed"
      _call_("resumeDelegateTaskRepair", List(Property("input", direction.copy(rationale = "different"), None))).isSuccess shouldBe false
      var resumed = Option.empty[BoundedWorkRuntime.Payload]
      prepare { setup => for {
        definition <- DelegateTaskRuntimeCatalog.loadC()
        host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
        context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
        selected = setup.core.copy(executionContext = context)
        store <- DelegateTaskNativeRun.storageC(host, definition, selected)
        instances <- store.bindInstancesC()(using context)
        current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
          _.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Session is absent")))
        payload <- DelegateTaskNativeRun.loadPayloadC(store, session, current.revision.value, selected)
        _ = { current.history.dropRight(1) shouldBe savedhistory
          payload.copy(state = payload.state.copy(stage = retained.get.state.stage), delegateRepairContinuation = None) shouldBe retained.get
          resumed = Some(payload) }
      } yield () }
      if (installed.isEmpty && !recordedIncomplete && !exhausted) {
        def _replace_current_(business: BoundedWorkRuntime.Payload): Unit = prepare { setup => for {
          definition <- DelegateTaskRuntimeCatalog.loadC()
          host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
            "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
          context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
          selected = setup.core.copy(executionContext = context)
          store <- DelegateTaskNativeRun.storageC(host, definition, selected)
          instances <- store.bindInstancesC()(using context)
          current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
            _.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Session is absent")))
          _ <- DelegateTaskNativeRun.saveC(host, store, current, business, selected)
        } yield () }
        def _describe_(): V.GoalTaskRepairContinuationDescriptionResult =
          read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("describeDelegateTaskRepairContinuation",
            List(Property("input", V.GoalTaskRepairContinuationDescriptionInput(session), None)))))
        Given("an actual prior legacy ContinueRepair admission retained in a later specification-owned Wait")
        val state = resumed.get.state
        val ended = state.copy(stage = "Wait", receipts = Vector(TerminatedValidationFixture.receipt(state.selected.head)))
        _replace_current_(resumed.get.copy(state = ended.copy(automaticCount = state.repairControl.effectiveLimit)))
        When("description reads that later exhausted Incomplete Wait")
        val historical = _describe_()
        Then("the original admitted legacy target remains readable without a new direction")
        historical.outcome shouldBe "already-resumed"
        historical.target shouldBe described.target
        historical.choices shouldBe R.choices
        read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("resumeDelegateTaskRepair",
          List(Property("input", direction, None))))).outcome shouldBe "already-resumed"
        When("the later Wait instead retains normal allowance and an eligible ended Incomplete observation")
        _replace_current_(resumed.get.copy(state = ended))
        val current = _describe_()
        Then("the current Incomplete target takes priority over the historical ContinueRepair admission")
        current.outcome shouldBe "decision-required"
        current.choices shouldBe Vector("RepairBeforeRetry", "Defer")
        current.target should not be described.target
        _take(R.targetC(current.target)).source shouldBe Some(R.Source.RecordedIncomplete)
        _replace_current_(resumed.get)
      }
      if (installed.isEmpty) {
        if (exhausted) {
          val source = root.resolve("repository/docs/phase.md")
          val original = Files.readString(source)
          Files.writeString(source, original + "Later edit\n")
          try _call_("advanceDelegateTask", List(Property("sessionId", session, None))).isSuccess shouldBe false
          finally Files.writeString(source, original)
        }
        val issued = read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask", List(Property("sessionId", session, None)))))
        issued.kind shouldBe "Request"
        val reference = issued.retainedWork.get
        val response = _take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = WorkflowRetainedWork.serviceName, operation = WorkflowRetainedWork.readOperation,
          properties = List(Property("input", reference, None))), actor))
        val detail = read_value[V.WorkflowRetainedWorkReadResult](response)
        val complete = _take(V.DelegateTaskView.createC(detail.response))
        complete.issuedWorkContext.get.requiredOperation shouldBe "delegate-task-repair-capability"
        if (exhausted) {
          val repeated = read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask",
            List(Property("sessionId", session, None)))))
          repeated.retainedWork shouldBe issued.retainedWork
          val input = target.business.state.input
          val required = input.submissionConditions.getOrElse(input.conditions).toSet
          val report = input.conditions.map(id => V.DelegateTaskCondition(id, required(id),
            if (required(id)) "Fixture source ready" else "The later activity is pending"))
          val completed = V.DelegateTaskWorkResult("completed", "Specification repair ready", Vector.empty,
            NonEmptyVector.fromVectorUnsafe(report), Vector.empty, None, None)
          val resultReference = V.WorkflowArtifactReference("SPEC-scoped-repair-result", "1")
          val execution = V.WorkflowExecutionEvidence(Vector(resultReference), Some("SPEC-repair-worker"), None,
            Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", "SPEC-repair-worker", "ordinary")))
          val submitted = read_value[V.DelegateTaskView](_take(_call_("submitDelegateTaskWorkResult", List(
            Property("sessionId", session, None), Property("issuedWorkContext", complete.issuedWorkContext.get, None),
            Property("result", completed, None), Property("resultReference", resultReference, None),
            Property("executionEvidence", execution, None)))))
          submitted.kind shouldBe "Submitted"
          _take(_call_("advanceDelegateTask", List(Property("sessionId", session, None))))
          prepare { setup => for {
            definition <- DelegateTaskRuntimeCatalog.loadC()
            host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
              "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
            context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
            selected = setup.core.copy(executionContext = context)
            store <- DelegateTaskNativeRun.storageC(host, definition, selected)
            instances <- store.bindInstancesC()(using context)
            current <- instances.loadC(InstanceIdentity(session))(using context)
            now <- DelegateTaskNativeRun.loadPayloadC(store, session, current.get.revision.value, selected)
            old <- DelegateTaskNativeRun.loadPayloadC(store, session, target.frontierRevision, selected)
            _ = {
              old shouldBe retained.get
              now.state.repairControl shouldBe old.state.repairControl
              now.state.automaticCount shouldBe configuredLimit + 1
              now.state.ordinaryCount shouldBe configuredLimit + 1
              now.state.generation shouldBe old.state.generation + 1
              now.delegateRepairContinuation.get.target shouldBe target.asJson
              R.eligible(old.copy(state = old.state.copy(automaticCount = configuredLimit + 1))) shouldBe false
              current.get.history.take(savedhistory.size) shouldBe savedhistory
            }
          } yield () }
          read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("resumeDelegateTaskRepair",
            List(Property("input", direction, None))))).outcome shouldBe "already-resumed"
          When("the prior scoped repair completed and its revalidation recorded another formal TestOnly failure")
          def _retain_test_failure_(): Unit = prepare { setup => for {
            definition <- DelegateTaskRuntimeCatalog.loadC()
            host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
              "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
            context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
            selected = setup.core.copy(executionContext = context)
            store <- DelegateTaskNativeRun.storageC(host, definition, selected)
            instances <- store.bindInstancesC()(using context)
            current <- instances.loadC(InstanceIdentity(session))(using context)
            now <- DelegateTaskNativeRun.loadPayloadC(store, session, current.get.revision.value, selected)
            candidate <- S.candidateC(now.state.copy(stage = "Inspect"), target.business.state.candidate.get)
            compiled <- S.observedC(_take(S.intentC(candidate)), target.business.state.receipts.head)
            failed <- S.observedC(_take(S.intentC(compiled)), target.business.state.receipts.last)
            saved <- DelegateTaskNativeRun.saveC(host, store, current.get, now.copy(state = failed), selected)
          } yield () }
          _retain_test_failure_()
          val successorDescription = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_(
            "describeDelegateTaskRepairContinuation", List(Property("input", V.GoalTaskRepairContinuationDescriptionInput(session), None)))))
          successorDescription.choices shouldBe Vector("ContinueRepairs", "Defer")
          val successor = _recorded_one_off_(successorDescription, R.Source.SuccessorTestOnly)
          val successorTarget = _take(R.targetC(successor.target))
          Then("the old-format checkpoint is described with both receipts and a distinct one-repair choice")
          successor.outcome shouldBe "decision-required"
          successor.choices shouldBe Vector("ContinueOneTestOnlyRepair", R.renewWindowChoice, "Defer")
          successorTarget.source shouldBe Some(R.Source.SuccessorTestOnly)
          successorTarget.business.state.automaticCount shouldBe configuredLimit + 1
          successorTarget.business.state.ordinaryCount shouldBe configuredLimit + 1
          successorTarget.business.state.generation shouldBe configuredLimit + 2L
          successorTarget.business.state.repairControl.effectiveLimit shouldBe configuredLimit
          successorTarget.business.state.receipts shouldBe target.business.state.receipts
          successorTarget.business.delegateRepairContinuation.get.target shouldBe target.asJson
          val reused = direction.copy(target = successor.target, choice = successor.choices.head)
          _call_("resumeDelegateTaskRepair", List(Property("input", reused, None))).isSuccess shouldBe false
          val successorReference = V.WorkflowArtifactReference("SPEC-human-successor", "1")
          val successorDirection = reused.copy(reference = successorReference)
          _call_("resumeDelegateTaskRepair", List(Property("input", successorDirection, None))).isSuccess shouldBe false
          val successorBinding = _take(R.bindingC(successorTarget.componentInstance, successorTarget,
            successorDirection.choice, successorDirection.rationale, successorDirection.participant,
            ContextReference(successorReference.identity, successorReference.revision)))
          R.selectBinding(successorBinding) shouldBe Right(successorBinding)
          def _provision_additional_(description: V.GoalTaskRepairContinuationDescriptionResult,
            answer: V.GoalTaskRepairContinuationInput): Unit = prepare { setup =>
            val ref = answer.reference
            val attestation = V.WorkflowExecutionEvidence(Vector(ref), Some("participant"), None, None)
            org.simplemodeling.textus.smworkflow.preparation.NativeReviewPreparation.delegateTaskRepairContinuationC(
              description, answer, ref, attestation, "participant", "normal-development-host",
              actor.clock.instant().minusSeconds(1)).flatMap(row => setup.createC("host_evidence", row.recordIdentity, row.record))
          }
          _provision_additional_(successor, successorDirection)
          def _resume_successor_() = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_(
            "resumeDelegateTaskRepair", List(Property("input", successorDirection, None)))))
          When("separate Human evidence admits the successor and ordinary Advance issues its Repair")
          _resume_successor_().outcome shouldBe "resumed-awaiting-advance"
          _resume_successor_().outcome shouldBe "already-resumed"
          val successorWork = read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask",
            List(Property("sessionId", session, None)))))
          successorWork.kind shouldBe "Request"
          successorWork.retainedWork should not be issued.retainedWork
          read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask",
            List(Property("sessionId", session, None))))).retainedWork shouldBe successorWork.retainedWork
          val successorReadback = read_value[V.WorkflowRetainedWorkReadResult](_take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = WorkflowRetainedWork.serviceName,
              operation = WorkflowRetainedWork.readOperation,
              properties = List(Property("input", successorWork.retainedWork.get, None))), actor)))
          val issuedSuccessor = _take(V.DelegateTaskView.createC(successorReadback.response))
          val successorResult = V.WorkflowArtifactReference("SPEC-successor-result", "1")
          val submittedSuccessor = read_value[V.DelegateTaskView](_take(_call_("submitDelegateTaskWorkResult", List(
            Property("sessionId", session, None), Property("issuedWorkContext", issuedSuccessor.issuedWorkContext.get, None),
            Property("result", completed, None), Property("resultReference", successorResult, None),
            Property("executionEvidence", execution.copy(references = Vector(successorResult)), None)))))
          submittedSuccessor.kind shouldBe "Submitted"
          _take(_call_("advanceDelegateTask", List(Property("sessionId", session, None))))
          _retain_test_failure_()
          Then("an accepted legacy successor adds exactly one batch, with no implicit further authority")
          val failedWindow = read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_(
            "describeDelegateTaskRepairContinuation", List(Property("input", V.GoalTaskRepairContinuationDescriptionInput(session), None)))))
          failedWindow.choices shouldBe Vector("ContinueRepairs", "Defer")
          prepare { setup => for {
            definition <- DelegateTaskRuntimeCatalog.loadC()
            host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
              "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty, None, None, None, None, None)
            context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
            selected = setup.core.copy(executionContext = context)
            store <- DelegateTaskNativeRun.storageC(host, definition, selected)
            instances <- store.bindInstancesC()(using context)
            current <- instances.loadC(InstanceIdentity(session))(using context)
            now <- DelegateTaskNativeRun.loadPayloadC(store, session, current.get.revision.value, selected)
            retainedStop <- DelegateTaskNativeRun.loadPayloadC(store, session, successorTarget.frontierRevision, selected)
          } yield {
            now.state.automaticCount shouldBe configuredLimit + 2
            now.state.ordinaryCount shouldBe configuredLimit + 2
            now.state.repairControl.effectiveLimit shouldBe configuredLimit
            retainedStop shouldBe successorTarget.business
          }}

          def _checkpoint_[A](task: (BoundedWorkRuntime.Host, WorkflowComponentStorage, InstanceRecord,
            BoundedWorkRuntime.Payload, org.goldenport.cncf.action.ActionCall.Core) => Consequence[A]): A = {
            var result = Option.empty[A]
            prepare { setup => for {
              definition <- DelegateTaskRuntimeCatalog.loadC()
              host = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
                "sm-workflow", root.resolve("repository").toString, "main", Vector("docs/phase.md"), Vector.empty,
                None, None, None, None, None)
              context <- NativeWorkflowSessionInput.contextC(setup.executionContext, Some(session))
              core = setup.core.copy(executionContext = context)
              store <- DelegateTaskNativeRun.storageC(host, definition, core)
              instances <- store.bindInstancesC()(using context)
              current <- instances.loadC(InstanceIdentity(session))(using context)
              frontier = current.get
              checkpoint = frontier.revision.value - (if (frontier.suspension.nonEmpty) 1L else 0L)
              now <- DelegateTaskNativeRun.loadPayloadC(store, session, checkpoint, core)
              value <- task(host, store, frontier, now, core)
            } yield { result = Some(value) } }
            result.get
          }
          def _read_work_(work: V.DelegateTaskView): V.DelegateTaskView = {
            val read = read_value[V.WorkflowRetainedWorkReadResult](_take(owner.executeOperationResponseInContext(
              Request.of(component = component.name, service = WorkflowRetainedWork.serviceName,
                operation = WorkflowRetainedWork.readOperation, properties = List(Property("input", work.retainedWork.get, None))), actor)))
            _take(V.DelegateTaskView.createC(read.response))
          }
          val window = if (renewFromReview) {
            Given("generation 13 with 12 historical repairs, a retained Compile and 117 successful TestOnly cases")
            _checkpoint_ { (host, store, from, now, core) =>
              val selected = WorkflowSbtValidation.Selection(Vector("spec.SpecA", "spec.SpecB", "spec.SpecC", "spec.SpecD", "spec.SpecE"), 5, 117L)
              val test = RepositorySyncNativeMergeValidation.Receipt("test-only", "exited", Some(0), "117 tests passed", "",
                Some(WorkflowSbtValidation.Facts(WorkflowSbtValidation.Kind.TestOnly, WorkflowSbtValidation.Outcome.Succeeded,
                  Some(selected), None)))
              val ready = now.state.copy(stage = "Review", candidate = now.state.candidate.map(_.copy(diff = "")),
                receipts = Vector(now.state.receipts.head, test),
                message = "Independent review after the retained successful checks")
              DelegateTaskNativeRun.saveC(host, store, from, now.copy(state = ready), core)
            }
            val work = _read_work_(read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask", List(Property("sessionId", session, None))))))
            val reviewRef = V.WorkflowArtifactReference("SPEC-window-blocking-review", "1")
            val observed = V.WorkflowExecutionEvidence(Vector(reviewRef), Some("SPEC-independent-reviewer"), None,
              Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", "SPEC-independent-reviewer", "ordinary")))
            val blocked = completed.copy(outcome = "repair", summary = "Independent reviewer found a release blocker",
              findings = Vector("Observe ordinary files below build-output names"))
            prepare { setup => for {
              admitted <- org.simplemodeling.textus.smworkflow.preparation.NativeReviewPreparation.delegateC(
                work.reviewContext.get, blocked, reviewRef, observed, "normal-development-host",
                actor.clock.instant().minusSeconds(1))
              _ <- setup.createC("host_evidence", admitted.recordIdentity, admitted.record)
            } yield () }
            _take(_call_("submitDelegateTaskWorkResult", List(Property("sessionId", session, None),
              Property("issuedWorkContext", work.issuedWorkContext.get, None), Property("result", blocked, None),
              Property("resultReference", reviewRef, None), Property("executionEvidence", observed, None))))
            read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask", List(Property("sessionId", session, None))))).kind shouldBe "Human"
            read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_call_("describeDelegateTaskRepairContinuation",
              List(Property("input", V.GoalTaskRepairContinuationDescriptionInput(session), None)))))
          } else failedWindow

          When("the exact stopped Task receives a fresh Human window direction")
          val atStop = _take(R.targetC(window.target))
          val used = configuredLimit + 2
          window.choices shouldBe Vector("ContinueRepairs", "Defer")
          atStop.business.state.automaticCount shouldBe used
          atStop.business.state.generation shouldBe used.toLong + 1L
          val renewal = direction.copy(target = window.target, choice = "ContinueRepairs",
            reference = V.WorkflowArtifactReference("SPEC-renew-allowance", "1"))
          def _resume_window_(answer: V.GoalTaskRepairContinuationInput) = _call_("resumeDelegateTaskRepair",
            List(Property("input", answer, None)))
          _resume_window_(renewal).isSuccess shouldBe false
          _resume_window_(renewal.copy(reference = successorReference)).isSuccess shouldBe false
          val safeDefer = renewal.copy(choice = "Defer", reference = V.WorkflowArtifactReference("SPEC-defer-window", "1"))
          _provision_additional_(window, safeDefer)
          read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_resume_window_(safeDefer))).outcome shouldBe "deferred"
          _provision_additional_(window, renewal)
          val history = _checkpoint_((_, _, from, _, _) => Consequence.success(from.history))
          val source = root.resolve("repository/docs/phase.md")
          val originalSource = Files.readString(source)
          Files.writeString(source, originalSource + "Candidate drift\n")
          try _resume_window_(renewal).isSuccess shouldBe false
          finally Files.writeString(source, originalSource)
          read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_resume_window_(renewal))).outcome shouldBe "resumed-awaiting-advance"
          read_value[V.GoalTaskRepairContinuationDescriptionResult](_take(_resume_window_(renewal))).outcome shouldBe "already-resumed"
          _resume_window_(renewal.copy(rationale = "changed")).isSuccess shouldBe false
          _checkpoint_ { (_, store, from, now, core) =>
            from.history.dropRight(1) shouldBe history
            now.state.automaticCount shouldBe used
            now.state.ordinaryCount shouldBe used
            now.state.effectiveRepairLimit shouldBe used + configuredLimit
            now.state.repairControl.observations shouldBe empty
            now.state.receipts shouldBe atStop.business.state.receipts
            now.state.priorReview shouldBe atStop.business.state.priorReview
            now.state.findings shouldBe atStop.business.state.findings
            DelegateTaskNativeRun.loadPayloadC(store, session, atStop.frontierRevision, core).map(_ shouldBe atStop.business)
          }
          val windowWork = read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask", List(Property("sessionId", session, None)))))
          _read_work_(windowWork).issuedWorkContext.get.requiredOperation shouldBe "delegate-task-repair-capability"
          read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask",
            List(Property("sessionId", session, None))))).retainedWork shouldBe windowWork.retainedWork
          if (renewFromReview) {
            val renewedRef = V.WorkflowArtifactReference("SPEC-renewed-repair-result", "1")
            _take(_call_("submitDelegateTaskWorkResult", List(Property("sessionId", session, None),
              Property("issuedWorkContext", _read_work_(windowWork).issuedWorkContext.get, None), Property("result", completed, None),
              Property("resultReference", renewedRef, None), Property("executionEvidence", execution.copy(references = Vector(renewedRef)), None))))
            val progressed = read_control_value[V.DelegateTaskView](_take(_call_("advanceDelegateTask", List(Property("sessionId", session, None)))))
            withClue(progressed.message) { progressed.kind shouldBe "Request" }
            val after = _read_work_(progressed)
            after.issuedWorkContext.get.requiredOperation shouldBe "delegate-task-review-capability"
            _checkpoint_ { (_, _, _, now, _) =>
              now.state.generation shouldBe 14L
              now.state.automaticCount shouldBe 13
              now.state.effectiveRepairLimit shouldBe 22
              now.state.receipts shouldBe atStop.business.state.receipts
              now.state.repairControl.observations shouldBe empty
              Consequence.unit
            }
          }
        }
      }
    }
    if (installed.nonEmpty) {
      val repeat = _installed_call_[V.GoalTaskRepairContinuationDescriptionResult]("resumeDelegateTaskRepair",
        Vector("--input", _encoded_(direction)))
      repeat.outcome shouldBe "already-resumed"
      repeat.target shouldBe described.target
      val issued = _installed_call_[V.DelegateTaskView]("advanceDelegateTask", Vector("--sessionId", session))
      issued.kind shouldBe "Request"
      val reference = issued.retainedWork.get
      val detail = _take(summon[org.goldenport.convert.ValueReader[V.WorkflowRetainedWorkReadResult]].readC(
        _installed_record_(WorkflowRetainedWork.readOperation, Vector("--input", _encoded_(reference)), WorkflowRetainedWork.serviceName)))
      val complete = _take(V.DelegateTaskView.createC(detail.response))
      complete.issuedWorkContext.get.requiredOperation shouldBe "delegate-task-repair-capability"
      val earlier = _installed_call_[V.DelegateTaskView]("advanceDelegateTask", Vector("--sessionId", session))
      earlier.retainedWork shouldBe issued.retainedWork
    }
    Files.exists(root.resolve("sbt-executions.txt")) shouldBe false
    Files.readString(root.resolve("repository/docs/phase.md")) shouldBe (if (recordedIncomplete)
      "Specification-owned compatible source movement\n" else "Specification-owned original source\n")
  }
  "Managed DelegateTask repair" should {
    "preserve the exact stopped Session across admission, separate Advance and reopen" in { qualify(None) }
    "issue ordinary Repair after a recorded Incomplete direction and compatible owned source movement" in {
      qualify(None, recordedIncomplete = true)
    }
    "replay both historical one-off approvals and offer a new five-batch window after terminal validation failure" in {
      qualify(None, exhausted = true)
    }
    "renew the window at generation 13 after an independent blocking review without replaying successful checks" in {
      qualify(None, exhausted = true, renewFromReview = true)
    }
  }
}
