package org.simplemodeling.textus.smworkflow.admission

import org.simplemodeling.textus.smworkflow.admission.StandaloneFixExecution.given
import org.simplemodeling.textus.smworkflow.admission.WorkflowValidation.given

import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import StandaloneFixExecution as S
import WorkflowSbtValidation as T
import RepositorySyncNativeMergeValidation as V

/** Bounded admission specifications using explicitly fixture-owned receipts.
  * These do not assert installed delivery or execution of a real SBT process.
  * @since   Oct. 26, 2026
  *  version Nov.  6, 2026
  * @version Dec. 30, 2026
  * @author ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class StandaloneFixWorkflowSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def take[A](c: Consequence[A]): A = c match {
    case Consequence.Success(value) => value
    case other => fail("Fixture admission failed: " + other)
  }
  private val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, T.Kind.Compile),
    GoalPhaseNativeValidation.Check("lint", 2, T.Kind.FixCheck),
    GoalPhaseNativeValidation.Check("focused", 3, T.Kind.TestOnly))
  private val input = S.Input("repo", "fix-selected-behavior", "Correct selected boundary behavior", Vector("src"),
    checks.map(_.identity), Vector("behavior"), Vector(ContextReference("adopted-issue", "1")), false)
  private val candidate = S.Candidate("a" * 40, "b" * 40, Vector("src/main/scala/Example.scala"),
    "diff --git a/src/main/scala/Example.scala b/src/main/scala/Example.scala\n-old boundary\n+correct boundary")
  private def start = take(S.startC(input, "human", checks))
  private def selected = take(S.candidateC(start, candidate))
  private def receipt(check: GoalPhaseNativeValidation.Check, passed: Boolean = true, output: String = "") =
    V.Receipt(check.identity, "exited", Some(if (passed) 0 else 1), output, "", Some(T.Facts(check.kind,
      if (passed) T.Outcome.Succeeded else T.Outcome.Failed,
      if (passed && check.kind == T.Kind.TestOnly) Some(T.Selection(Vector("example.BehaviorSpec"), 1, 3L)) else None, None)))
  private def observe(s: S.State, r: V.Receipt) = {
    val observed = take(S.observedC(take(S.intentC(s)), r))
    if (observed.stage == "Assess") take(S.assessC(observed)) else observed
  }
  private def repaired = {
    val failed = observe(selected, receipt(checks.head, false, "[error] retained failure"))
    val work = S.Work("fixture-session", "12", "Repair", failed)
    val result = S.Result("completed", "Corrected only the selected behavior", Vector.empty,
      Vector(S.Condition("behavior", true, "Selected boundary condition addressed")), Vector.empty)
    take(S.completedC(work, result, ContextReference("actual-semantic-result", "1")))
  }
  private def passed(s: S.State) = checks.foldLeft(s)((state, check) => observe(state, receipt(check)))

  "Standalone source references" should {
    "admit only an explicit current workspace file whose bytes belong to the candidate tree" in {
      val root = java.nio.file.Path.of("/fixture/repository")
      val head = "a" * 40
      def ref(path: java.nio.file.Path, revision: String = head) = ContextReference(path.toUri.toString, revision)
      def selected(reference: ContextReference) = BoundedWorkIncludedAi.standaloneSourcePath(root.toString,
        root.toString, Some(head), reference)
      val source = root.resolve("src/main/scala/Example.scala")
      val path = "src/main/scala/Example.scala"
      selected(ref(source)) shouldBe Some(path)
      selected(ref(source, "b" * 40)) shouldBe None
      selected(ref(root.resolve("../foreign.scala").normalize)) shouldBe None
      selected(ref(root.resolve(".git/config"))) shouldBe None
      val bytes = "candidate contents"
      BoundedWorkIncludedAi.standaloneCandidateFile(path, bytes, Vector(path -> bytes)) shouldBe true
      BoundedWorkIncludedAi.standaloneCandidateFile(path, bytes, Vector.empty) shouldBe false
      BoundedWorkIncludedAi.standaloneCandidateFile(path, bytes, Vector(path -> "other contents")) shouldBe false
    }
  }

  "Included standalone repair context and response" should {
    "include the admitted clean candidate source and refuse missing or oversized material" in {
      val path = "src/main/scala/Example.scala"
      val source = "object Example { val value = 1 }\n"
      val complete = BoundedWorkIncludedAi.cleanRepairMaterial(Vector(path), Vector(path -> source), 10000)
      complete.files shouldBe Some(Vector(path -> source))
      BoundedWorkIncludedAi.cleanRepairMaterial(Vector(path), Vector.empty, 10000).files shouldBe None
      BoundedWorkIncludedAi.cleanRepairMaterial(Vector(path), Vector("other.scala" -> source), 10000).files shouldBe None
      val oversized = BoundedWorkIncludedAi.cleanRepairMaterial(Vector(path), Vector(path -> source), 2)
      oversized.files shouldBe None
      oversized.minimumBytes.get should be > 2L
    }

    "retain changed candidate assembly and require the full advertised completed response" in {
      import org.goldenport.cncf.processexecution.GitBlobContent
      val path = "Example.scala"
      val source = "object Example { val value = 1 }\n"
      val diff = s"diff --git a/$path b/$path\nindex 1234..aaaa 100644\n--- a/$path\n+++ b/$path\n" +
        "@@ -1 +1 @@\n-object Example { val value = 0 }\n+" + source
      val blob = GitBlobContent(source.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector, Some(source))
      val material = take(GoalPhaseNativeReviewPackage.assembleMeasuredC(Vector(path), diff, 10000,
        _ => Consequence.success(Vector(Some(("100644", "a" * 40, blob)))), Vector(path)))
      material.files.get.toMap.apply(path) shouldBe source
      val schema = io.circe.parser.parse(take(BoundedWorkIncludedAi.repairSchema.toJsonStringC)).toOption.get
      schema.hcursor.get[Vector[String]]("required").toOption.get.toSet shouldBe
        Set("outcome", "summary", "findings", "conditions", "unresolvedQuestions", "path", "replacement")
      val reply = io.circe.Json.obj("outcome" -> "completed".asJson, "summary" -> "proposed".asJson,
        "findings" -> Vector.empty[String].asJson,
        "conditions" -> Vector(S.Condition("behavior", true, "addressed from source")).asJson,
        "unresolvedQuestions" -> Vector.empty[String].asJson, "path" -> path.asJson,
        "replacement" -> "object Example { val value = 2 }\n".asJson)
      val files = Map(path -> source)
      BoundedWorkIncludedAi.decodeRepair(reply, files) shouldBe true
      BoundedWorkIncludedAi.decodeRepair(reply.mapObject(_.remove("conditions")), files) shouldBe false
      BoundedWorkIncludedAi.decodeRepair(reply.mapObject(_.add("extra", true.asJson)), files) shouldBe false
      BoundedWorkIncludedAi.decodeRepair(reply.mapObject(_.add("path", "foreign.scala".asJson)), files) shouldBe false
      BoundedWorkIncludedAi.decodeRepair(reply.mapObject(_.add("replacement", source.asJson)), files) shouldBe false
    }
  }

  "The adopted check selection" should {
    "stay focused or full through repair and revalidation" in {
      val full = GoalPhaseNativeValidation.Check("full", 3, T.Kind.Test)
      Vector(checks, checks.dropRight(1) :+ full).foreach { selection =>
        Given("a request that adopted " + selection.map(_.identity).mkString(", "))
        val request = input.copy(checks = selection.map(_.identity))
        val state = take(S.candidateC(take(S.startC(request, "human", selection)), candidate))
        When("the first check fails and the repaired candidate is captured")
        val failed = observe(state, receipt(selection.head, false, "[error] retained failure"))
        val repairedstate = take(S.completedC(S.Work("selection-session", "3", "Repair", failed),
          S.Result("completed", "Corrected only the selected behavior", Vector.empty,
            Vector(S.Condition("behavior", true, "Selected boundary condition addressed")), Vector.empty),
          ContextReference("selection-repair", "1")))
        val revalidated = take(S.candidateC(repairedstate, candidate.copy(tree = "c" * 40)))
        Then("the same checks are required again and no other check replaces them")
        revalidated.selected shouldBe selection
        revalidated.input.checks shouldBe selection.map(_.identity)
        revalidated.receipts shouldBe empty
        S.startC(request, "human", selection.dropRight(1)).isSuccess shouldBe false
      }
    }
  }

  "Repair trend from failed ScalaTest executions" should {
    "compare attributed assertion sites and keep an unclassified check failure unknown" in {
      import org.goldenport.cncf.processexecution.*
      val check = checks.last
      val initial = checks.dropRight(1).foldLeft(selected)((state, check) => observe(state, receipt(check)))
      def _capture_(value: String): ProcessExecutionCapture = {
        val bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      }
      def _replay_(batches: Vector[Vector[Int]]) = batches.zipWithIndex.foldLeft(initial) { case (prior, (sites, i)) =>
        val output = sites.map(site => s"[info] BehaviorSpec:\n[info] - discovers then validates *** FAILED ***\n" +
          s"""[info]   "/private/tmp/attempt-$i" did not exist (BehaviorSpec.scala:$site)""").mkString("\n") +
          (if (sites.isEmpty) "[error] test failed without a site" else "")
        val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1), _capture_(output), _capture_(""),
          Vector.empty, 1L, "fixture-failed-test")
        val state = initial.copy(generation = i.toLong + 1, repairControl = prior.repairControl)
        observe(state, receipt(check, false, output).copy(processObservation = Some(process)))
      }

      Given("the same test exercises successive milestones in a single selected check")
      When("each execution fails at a different assertion or lacks a comparable diagnostic")
      val progress = _replay_(Vector(Vector(10), Vector(20), Vector(30), Vector(40)))
      val unknown = _replay_(Vector.fill(4)(Vector.empty[Int]))
      Then("the named test and generic check failure alone do not stop the repair")
      progress.stage shouldBe "Repair"
      progress.findings.head should include("discovers then validates")
      unknown.stage shouldBe "Repair"
      unknown.repairControl.observations.map(_.findings).forall(_.isEmpty) shouldBe true

      When("four retained results establish recurrence, oscillation, or unresolved set growth")
      val repeated = _replay_(Vector.fill(4)(Vector(10)))
      val alternating = _replay_(Vector(Vector(10), Vector(20), Vector(10), Vector(20)))
      val growing = _replay_((1 to 4).map(n => (1 to n).map(_ * 10).toVector).toVector)
      Then("only the stable divergence patterns stop despite changing temporary paths")
      Vector(repeated -> "stall", alternating -> "oscillation", growing -> "regression").foreach { (state, reason) =>
        state.stage shouldBe "Human"
        state.message should include(reason)
      }
    }
  }

  "Standalone compatibility review" should {
    "require a clean committed candidate and independent review after the exact positive TestOnly" in {
      Given("a retained Compile proof and an exact successor TestOnly requirement")
      val suite = T.TestOnlySuites(Vector("example.BehaviorSpec"))
      val test = checks.last.copy(identity = "test-only", testOnlySuites = Some(suite))
      val selection = Vector(test)
      val committed = candidate.copy(paths = Vector.empty, diff = "")
      val binding = S.CompatibilityReview(committed.head, committed.tree,
        Vector(S.CompatibilityCheck(test.identity, test.workspaceIdentity, None, suite.classes)))
      val request = input.copy(kind = S.compatibilityReviewKind, checks = Vector(test.identity),
        reviewRequired = true, scalaLint = "off", compatibilityReview = Some(binding))
      def _started_ = take(S.startC(request, "human", selection))

      When("Start or candidate admission observes a changed check or committed source")
      val otherworkspace = test.copy(managedWorkspace = Some("another-workspace"))
      val othersuite = test.copy(testOnlySuites = Some(T.TestOnlySuites(Vector("example.OtherSpec"))))
      val otherhead = committed.copy(head = "c" * 40)
      val othertree = committed.copy(tree = "d" * 40)

      Then("only the exact declared check and clean successor can proceed")
      S.startC(request.copy(reviewRequired = false), "human", selection).isSuccess shouldBe false
      S.startC(request.copy(compatibilityReview = None), "human", selection).isSuccess shouldBe false
      S.startC(request.copy(checks = Vector(checks.head.identity)), "human", Vector(checks.head)).isSuccess shouldBe false
      S.startC(request, "human", Vector(otherworkspace)).isSuccess shouldBe false
      S.startC(request, "human", Vector(othersuite)).isSuccess shouldBe false
      S.candidateC(_started_, candidate).isSuccess shouldBe false
      S.candidateC(_started_, otherhead).isSuccess shouldBe false
      S.candidateC(_started_, othertree).isSuccess shouldBe false

      When("the selected TestOnly succeeds and the independent reviewer evaluates the required condition")
      val initial = take(S.candidateC(_started_, committed))
      val reviewed = observe(initial, receipt(test))
      val work = S.Work("compatibility-review-fixture", "2", "Review", reviewed)
      val result = S.Result("accept", "The original protected result applies to the successor", Vector.empty,
        Vector(S.Condition("behavior", true, "Observed on the selected committed successor")), Vector.empty)
      val reference = ContextReference("compatibility-review-fixture-result", "1")
      val accepted = take(S.completedC(work, result, reference))

      Then("validation only opens review, and the accepted review records the exact candidate and result")
      reviewed.stage shouldBe "Review"
      reviewed.selected shouldBe selection
      accepted.stage shouldBe "Accepted"
      accepted.priorReviewCandidate shouldBe Some(committed)
      accepted.reviewReference shouldBe Some(reference)
      accepted.commit shouldBe None

      When("the independent review instead returns a concrete change request")
      val repair = take(S.completedC(work, result.copy(outcome = "repair", findings = Vector("The fixture contract still differs")),
        reference))
      Then("the finding remains available to the Human with no source repair allocation")
      repair.stage shouldBe "Human"
      repair.findings shouldBe Vector("The fixture contract still differs")
      repair.automaticCount shouldBe initial.automaticCount
      repair.ordinaryCount shouldBe initial.ordinaryCount

      When("the selected run fails, has zero tests, or lacks a complete result")
      val failed = receipt(test, false, "[error] Fixture check failed")
      val zero = receipt(test, false).copy(exitCode = Some(0), sbt = Some(T.Facts(test.kind,
        T.Outcome.Unverified, None, Some("ZeroTests"))))
      val incomplete = receipt(test, false).copy(sbt = Some(T.Facts(test.kind, T.Outcome.Incomplete, None, None)))

      Then("each receipt is retained without issuing source repair or independent review")
      Vector(failed -> "Human", zero -> "Human", incomplete -> "Wait").foreach { case (observed, stage) =>
        val stopped = observe(initial, observed)
        stopped.stage shouldBe stage
        stopped.receipts shouldBe Vector(observed)
        stopped.candidate shouldBe Some(committed)
        stopped.automaticCount shouldBe initial.automaticCount
        stopped.ordinaryCount shouldBe initial.ordinaryCount
      }
    }

    "retain the selected Compile before TestOnly and stop a failed Compile for Human direction" in {
      Given("a clean committed compatibility candidate requiring Compile and an exact test suite")
      val compile = checks.head
      val test = checks.last.copy(identity = "test-only",
        testOnlySuites = Some(T.TestOnlySuites(Vector("example.BehaviorSpec"))))
      val selection = Vector(compile, test)
      val committed = candidate.copy(paths = Vector.empty, diff = "")
      val binding = S.CompatibilityReview(committed.head, committed.tree, selection.map(check =>
        S.CompatibilityCheck(check.identity, check.workspaceIdentity, None, check.testOnlySuites.toVector.flatMap(_.classes))))
      val request = input.copy(kind = S.compatibilityReviewKind, checks = selection.map(_.identity),
        reviewRequired = true, scalaLint = "off", compatibilityReview = Some(binding))
      val initial = take(S.candidateC(take(S.startC(request, "human", selection)), committed))
      S.startC(request.copy(checks = request.checks.reverse), "human", selection.reverse).isSuccess shouldBe false

      When("Compile passes and the retained intent advances to the exact TestOnly")
      val compilation = receipt(compile)
      val compiled = observe(initial, compilation)
      val intent = take(S.intentC(compiled))
      val selectedtest = receipt(test)
      val review = observe(compiled, selectedtest)

      Then("it keeps Compile, admits only the selected following TestOnly, and opens independent review")
      compiled.stage shouldBe "Validate"
      compiled.receipts shouldBe Vector(compilation)
      intent.pendingCheck shouldBe Some(test.identity)
      S.observedC(intent, compilation).isSuccess shouldBe false
      val othertest = selectedtest.copy(sbt = selectedtest.sbt.map(_.copy(
        selection = Some(T.Selection(Vector("example.OtherSpec"), 1, 3L)))))
      S.observedC(intent, othertest).isSuccess shouldBe false
      review.stage shouldBe "Review"
      review.receipts shouldBe Vector(compilation, selectedtest)
      review.candidate shouldBe Some(committed)

      When("the selected Compile returns a terminal failure instead")
      val failure = receipt(compile, false, "[error] Incompatible source")
      val stopped = observe(initial, failure)

      Then("it retains the failed Compile without issuing TestOnly, repair, or review")
      stopped.stage shouldBe "Human"
      stopped.message should include ("compile")
      stopped.receipts shouldBe Vector(failure)
      stopped.pendingCheck shouldBe None
      stopped.candidate shouldBe Some(committed)
      stopped.automaticCount shouldBe initial.automaticCount
      stopped.ordinaryCount shouldBe initial.ordinaryCount
    }
  }

  "Retained confirmed terminal validation" should {
    "admit only an attributable passing native observation and retain an unresolved intent" in {
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.workspace.WorkspaceId
      def capture(text: String): ProcessExecutionCapture = {
        val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      }
      val request = WorkflowValidation.Request("python-tests", WorkflowValidation.Purpose.Test,
        WorkflowValidation.Selection(WorkflowValidation.SelectionKind.All, Vector.empty), "python-unittest",
        "project", None, None, None, "unittest-complete")
      val check = GoalPhaseNativeValidation.Check("python-tests", 1, managedWorkspace = Some("project"), native = Some(request))
      val task = input.copy(checks = Vector("python-tests"), scalaLint = "off")
      val initial = take(S.candidateC(take(S.startC(task, "human", Vector(check))), candidate))
      val intent = take(S.intentC(initial))
      val target = ValidationCheckTarget(take(WorkspaceId.parseC("project")), take(ValidationCheckId.parseC("python-tests")))
      val raw = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), capture(""),
        capture("Ran 2 tests in 0.001s\nOK\n"), Vector.empty, 1L, "python-unittest")
      val result = ValidationCheckExecutionResult(target, ValidationCheckOperation.Run, raw, ValidationCheckPurpose.Behavior)
      val actual = V.nativeReceipt("python-tests", take(WorkflowValidation.nativeObservationC(request, result)))
      val analyzeRequest = request.copy(purpose = WorkflowValidation.Purpose.Analyze,
        selection = WorkflowValidation.Selection(WorkflowValidation.SelectionKind.NotApplicable, Vector.empty),
        successPolicy = "exit-zero")
      val analyzeCheck = check.copy(native = Some(analyzeRequest))
      val analyzeReceipt = V.nativeReceipt("python-tests", take(WorkflowValidation.nativeObservationC(
        analyzeRequest, result.copy(purpose = ValidationCheckPurpose.Lint))))
      val compileCheck = checks.head
      val compileReceipt = receipt(compileCheck)
      WorkflowRepairAssessment.standaloneSelectionC(task, Vector(compileCheck, analyzeCheck)).isSuccess shouldBe false
      WorkflowRepairAssessment.checksC("code", "off", Vector(compileCheck, analyzeCheck),
        Vector(compileReceipt, analyzeReceipt)).isSuccess shouldBe false
      WorkflowRepairAssessment.purposeMixedChecksC("off", Vector(analyzeCheck), Vector(analyzeReceipt),
        requireBehavior = false, requireCompilation = true).isSuccess shouldBe false
      WorkflowRepairAssessment.purposeMixedChecksC("off", Vector(compileCheck, analyzeCheck),
        Vector(compileReceipt, analyzeReceipt), requireBehavior = false, requireCompilation = true).isSuccess shouldBe true
      WorkflowRepairAssessment.checksC("validation", "off", Vector(analyzeCheck), Vector(analyzeReceipt)).isSuccess shouldBe true
      WorkflowRepairAssessment.standaloneSelectionC(task, Vector(compileCheck, check)).isSuccess shouldBe true
      WorkflowRepairAssessment.checksC("code", "off", Vector(compileCheck, check),
        Vector(compileReceipt, actual)).isSuccess shouldBe true
      WorkflowRepairAssessment.checksC("code", "off", Vector(check), Vector(actual)).isSuccess shouldBe true
      val observed = take(S.observedC(intent, actual))
      observed.stage shouldBe "Assess"
      observed.receipts shouldBe Vector(actual)
      S.intentC(intent).isSuccess shouldBe false
      val returned = intent.copy(validationExecutionError = Some(RepositorySyncNativeProgressStore.ValidationExecutionError(
        "python-tests", "session:standalone-state:9", "uncertain", io.circe.Json.obj("diagnosticKey" -> io.circe.Json.fromString("timeout")))))
      val retry = take(S.returnedValidationRetryC(returned, "session:standalone-state:9"))
      retry.selected shouldBe intent.selected
      retry.receipts shouldBe intent.receipts
      retry.candidate shouldBe intent.candidate
      retry.automaticCount shouldBe intent.automaticCount
      retry.ordinaryCount shouldBe intent.ordinaryCount
      take(S.intentC(retry)).pendingCheck shouldBe intent.pendingCheck
      S.returnedValidationRetryC(intent, "session:standalone-state:9").isSuccess shouldBe false
      S.returnedValidationRetryC(returned, "session:standalone-state:10").isSuccess shouldBe false
      val rejected = returned.copy(validationExecutionError = returned.validationExecutionError.map(_.copy(kind = "admission-rejected")))
      val afterRejection = take(S.returnedValidationRetryC(rejected, "session:standalone-state:9"))
      afterRejection.receipts shouldBe intent.receipts
      afterRejection.candidate shouldBe intent.candidate
      S.observedC(intent, actual.copy(identity = "other")).isSuccess shouldBe false
      take(S.assessC(observed)).stage shouldBe "NoChange"
      val binding = io.circe.Json.obj("target" -> io.circe.Json.fromString("project"),
        "checkIdentity" -> io.circe.Json.fromString("python-tests"), "identity" -> io.circe.Json.fromString("python-pytest"),
        "purpose" -> io.circe.Json.fromString("behavior"), "executable" -> io.circe.Json.fromString("/project/.venv/bin/python3"),
        "fixedArguments" -> io.circe.Json.arr(io.circe.Json.fromString("-m"), io.circe.Json.fromString("pytest")))
      val pytest = request.copy(binding = "python-pytest", successPolicy = "pytest-complete-v2", fixedBinding = Some(binding))
      val pytestCheck = check.copy(native = Some(pytest))
      val pytestIntent = take(S.intentC(take(S.candidateC(take(S.startC(task, "human", Vector(pytestCheck))), candidate))))
      val missingRaw = raw.copy(termination = ProcessExecutionTermination.Exited(1), safeProgramIdentity = "python-pytest",
        stderr = capture("/project/.venv/bin/python3: No module named pytest\n"))
      val missingObservation = take(WorkflowValidation.nativeObservationC(pytest, result.copy(processResult = missingRaw)))
      val missing = V.nativeReceipt("python-tests", missingObservation)
      val unavailable = take(S.observedC(pytestIntent, missing))
      unavailable.stage shouldBe "Wait"
      unavailable.receipts shouldBe Vector(missing)
      unavailable.message should include ("prerequisite")
      unavailable.findings shouldBe empty
      val retainedPrerequisite = RepositorySyncNativeProgressStore.ValidationExecutionError("python-tests", "session:standalone-state:9",
        "prerequisite-unavailable", io.circe.Json.obj("reason" -> io.circe.Json.fromString("pytest missing")),
        Some(missingObservation.asJson))
      val afterPrerequisite = take(S.returnedValidationRetryC(pytestIntent.copy(validationExecutionError = Some(retainedPrerequisite)),
        "session:standalone-state:9"))
      afterPrerequisite.receipts shouldBe pytestIntent.receipts
      afterPrerequisite.candidate shouldBe pytestIntent.candidate
      take(S.intentC(afterPrerequisite)).pendingCheck shouldBe pytestIntent.pendingCheck
    }
    "resume only its affected check without consuming repair counts or replacing the candidate" in {
      Given("an existing selected candidate and a fixture-owned terminal incomplete capture")
      val captured = selected
      val waiting = take(S.observedC(take(S.intentC(captured)), TerminatedValidationFixture.receipt(checks.head)))
      When("a later ordinary continuation prepares the affected check")
      val resumed = take(S.continueTerminatedValidationC(waiting))
      val intent = take(S.intentC(resumed))
      Then("the original source/candidate and counts survive and an unresolved intent cannot be resumed again")
      waiting.stage shouldBe "Wait"
      waiting.receipts.last.processObservation should not be empty
      resumed.input shouldBe waiting.input
      resumed.candidate shouldBe waiting.candidate
      resumed.automaticCount shouldBe waiting.automaticCount
      resumed.ordinaryCount shouldBe waiting.ordinaryCount
      resumed.repairControl shouldBe waiting.repairControl
      intent.pendingCheck shouldBe Some(checks.head.identity)
      S.continueTerminatedValidationC(intent).isSuccess shouldBe false
    }
  }

  "Standalone repair admission" should {
    "retain the final successful observation before a missing-Compile code assessment can refuse" in {
      Given("a readable historical standalone code intent selecting only an actually nonempty focused test")
      val check = checks.last
      val legacyinput = input.copy(checks = Vector(check.identity), scalaLint = "off")
      val legacy = take(S.startC(legacyinput, "human", Vector(check)))
      val intent = take(S.intentC(take(S.candidateC(legacy, candidate))))
      val successful = receipt(check)
      When("the final actual receipt is observed without running the separate assessment")
      val observed = take(S.observedC(intent, successful))
      val restored = observed.asJson.as[S.State].fold(error => fail(error.message), identity)
      Then("the Assess checkpoint retains the receipt even though ordinary code acceptance still refuses")
      observed.stage shouldBe "Assess"
      restored.receipts shouldBe Vector(successful)
      restored.pendingCheck shouldBe None
      S.assessC(restored).isSuccess shouldBe false
      restored.input shouldBe legacyinput
      restored.automaticCount shouldBe 0
    }

    "reject a new incomplete standalone code selection while keeping its historical input readable" in {
      Given("the standalone code selection gate and an existing legacy TestOnly request")
      val incomplete = input.copy(checks = Vector(checks.last.identity), scalaLint = "off")
      When("the pre-effect gate checks incomplete code, complete code and validation-only selections")
      val results = Vector(WorkflowRepairAssessment.standaloneSelectionC(incomplete, Vector(checks.last)).isSuccess,
        WorkflowRepairAssessment.standaloneSelectionC(input, checks).isSuccess,
        WorkflowRepairAssessment.standaloneSelectionC(incomplete.copy(kind = "validation"), Vector(checks.last)).isSuccess)
      Then("only new incomplete code is rejected; historical decoding and ordinary code requirements remain")
      results shouldBe Vector(false, true, true)
      S.inputC(incomplete).isSuccess shouldBe true
      incomplete.asJson.as[S.Input] shouldBe Right(incomplete)
      WorkflowRepairAssessment.checksC("code", "off", Vector(checks.last), Vector(receipt(checks.last))).isSuccess shouldBe false
      WorkflowRepairAssessment.checksC("code", "off", Vector(checks.head), Vector(receipt(checks.head))).isSuccess shouldBe false
    }

    "finish a successful validation-only batch as NoChange and pause its failure without issuing repairs" in {
      Given("an explicitly selected standalone validation-only qualification")
      val check = checks.last
      val validation = input.copy(kind = "validation", checks = Vector(check.identity))
      val captured = take(S.candidateC(take(S.startC(validation, "human", Vector(check))), candidate))
      val intent = take(S.intentC(captured))
      When("the normal final observations record either the actual passing result or actual failed result")
      val observed = take(S.observedC(intent, receipt(check)))
      val passed = take(S.assessC(observed))
      val failed = take(S.observedC(intent, receipt(check, false, "[error] actual qualification failed")))
      Then("successful qualification accepts no repair or commit and failure requests Human direction")
      observed.stage shouldBe "Assess"
      passed.stage shouldBe "NoChange"
      passed.message should include("no code repair, commit or publication")
      passed.conditionReport shouldBe empty
      passed.semanticReference shouldBe None
      failed.stage shouldBe "Human"
      failed.receipts should have size 1
      failed.automaticCount shouldBe 0
      failed.ordinaryCount shouldBe 0
      S.inputC(validation.copy(reviewRequired = true)).isSuccess shouldBe false
      S.inputC(validation.copy(task = Some(S.Task("direct-instruction", Vector.empty)))).isSuccess shouldBe false
      StandaloneFixNativeRun.executionRequirementC(validation, "Repair").isSuccess shouldBe false
      val work = S.Work("fixture", "12", "Repair", failed.copy(stage = "Repair"))
      S.admitResultC(work, S.Result("completed", "Must not become repair work", Vector.empty,
        Vector(S.Condition("behavior", true, "Unsupported repair")), Vector.empty)).isSuccess shouldBe false
    }

    "connect retained failure, semantic repair and a fresh nonempty typed check batch without Phase completion or commit" in {
      Given("fixture-owned failed compilation and one admitted standalone semantic repair")
      val next = repaired
      next.automaticCount shouldBe 1
      next.ordinaryCount shouldBe 1
      next.stage shouldBe "Inspect"
      When("the new candidate receives compile, lint and an actually selected nonempty focused-test fixture batch")
      val accepted = passed(take(S.candidateC(next, candidate.copy(tree = "c" * 40))))
      Then("only standalone acceptance is eligible and its source candidate remains uncommitted")
      accepted.stage shouldBe "Accepted"
      accepted.message should include("uncommitted")
      accepted.receipts.map(_.identity) shouldBe input.checks
      accepted.semanticReference shouldBe Some(ContextReference("actual-semantic-result", "1"))
    }

    Vector("Compile", "Test").foreach { configuration =>
      s"preserve $configuration compiler diagnostics and truthfully withhold remaining test results" in {
        val output = "[error] -- [E007] Type Mismatch Error: /repo/src/Example.scala:8:3\n" +
          "[error] Found: String\n[error] Required: Int\n" +
          s"[error] (app / $configuration / compileIncremental) Compilation failed\n"
        val failed = observe(selected, receipt(checks.head, false, output))
        failed.stage shouldBe "Repair"
        failed.receipts.size shouldBe 1
        val diagnostic = S.diagnostics(failed, "actual-source-12").head
        diagnostic.testExecution.status shouldBe "not-executed-because-compilation-failed"
        diagnostic.testExecution.testsRun shouldBe None
        diagnostic.testExecution.failedTests shouldBe None
        diagnostic.groups.flatMap(_.occurrences).flatMap(_.compilerConfiguration) should contain(configuration)
      }
    }

    "keep raw Compile unselected while retaining actual mixed test execution in a selected standalone batch" in {
      val compiler = "[error] (other / Test / compileIncremental) Compilation failed\n"
      val raw = receipt(checks.head, false, compiler)
      IncrementalSbtFailureDiagnosis.extract(raw, T.Kind.Compile, "actual-source-12", S.snapshot(candidate))
        .testExecution.status shouldBe "tests-not-selected"
      val executed = "[info] Total number of tests run: 3\n" +
        "[info] Tests: succeeded 2, failed 1, canceled 0, ignored 0, pending 0\n"
      val failed = observe(selected, raw.copy(stdout = executed + compiler))
      val diagnostic = S.diagnostics(failed, "actual-source-12").head
      diagnostic.testExecution.status shouldBe "executed-tests-observed"
      diagnostic.testExecution.testsRun shouldBe Some(3)
      diagnostic.testExecution.failedTests shouldBe Some(1)
      diagnostic.testExecution.compilationBlocked.map(_.project) should contain(Some("other"))
      failed.receipts.size shouldBe 1
    }

    "retain uncertain output without using exit zero as successful behavioral execution or replay authority" in {
      val intent = take(S.intentC(selected))
      val unexecuted = receipt(checks.head).copy(sbt = Some(T.Facts(T.Kind.Compile, T.Outcome.NotExecuted, None, None)))
      val waiting = take(S.observedC(intent, unexecuted))
      waiting.stage shouldBe "Wait"
      waiting.receipts shouldBe Vector(unexecuted)
      S.intentC(waiting) shouldBe a[Consequence.Failure[?]]
      S.intentC(intent) shouldBe a[Consequence.Failure[?]]
    }

    "refuse an empty focused selection and a mismatched or repeated receipt" in {
      val malformed = receipt(checks.last).copy(sbt = Some(T.Facts(T.Kind.TestOnly, T.Outcome.Succeeded,
        Some(T.Selection(Vector("example.BehaviorSpec"), 0, 0)), None)))
      val beforeFocused = observe(observe(selected, receipt(checks.head)), receipt(checks(1)))
      S.observedC(take(S.intentC(beforeFocused)), malformed) shouldBe a[Consequence.Failure[?]]
      S.observedC(take(S.intentC(selected)), receipt(checks(1))) shouldBe a[Consequence.Failure[?]]
      S.observedC(selected, receipt(checks.head)) shouldBe a[Consequence.Failure[?]]
    }

    "require independent review for unresolved test meaning and refuse unresolved accepting results" in {
      val next = repaired.copy(unresolvedQuestions = Vector("Expected value is unsettled"))
      val candidateWithTests = candidate.copy(paths = Vector("src/test/scala/ExampleSpec.scala"), tree = "c" * 40)
      val review = passed(take(S.candidateC(next, candidateWithTests)))
      review.stage shouldBe "Review"
      review.reviewReference shouldBe None
      val work = S.Work("fixture-session", "20", "Review", review)
      val open = S.Result("accept", "Tests passed", Vector.empty,
        Vector(S.Condition("behavior", true, "Checks cover selected behavior")), Vector("Expected value is still unclear"))
      S.admitResultC(work, open) shouldBe a[Consequence.Failure[?]]
      val accepted = take(S.completedC(work, open.copy(unresolvedQuestions = Vector.empty), ContextReference("review-result", "1")))
      accepted.stage shouldBe "Accepted"
      accepted.reviewReference shouldBe Some(ContextReference("review-result", "1"))
    }

    "preserve the ten-batch ceiling even when the ordinary-count classification is exempt" in {
      val exhausted = selected.copy(stage = "Repair", automaticCount = 10, ordinaryCount = 0)
      val work = S.Work("fixture-session", "12", "Repair", exhausted)
      val result = S.Result("completed", "Local hygiene fix", Vector.empty,
        Vector(S.Condition("behavior", true, "Selected condition addressed")), Vector.empty,
        fixAssessment = Some(GoalPhaseFixAssessment.Report(
          GoalPhaseFixAssessment.Change("HYGIENE", Vector("one.unit"), false, false, "Local hygiene", false, false),
          GoalPhaseFixAssessment.Convergence("PROGRESSING", "HIGH", "Actual failure addressed"))))
      S.completedC(work, result, ContextReference("result", "1")) shouldBe a[Consequence.Failure[?]]
      S.startC(input.copy(repairLimit = 11), "human", checks) shouldBe a[Consequence.Failure[?]]
    }

    "refuse crossed ownership and keep initially passing checks separate from semantic repair acceptance" in {
      S.candidateC(start, candidate.copy(paths = Vector("unrelated/file.scala"))) shouldBe a[Consequence.Failure[?]]
      val unchanged = passed(selected)
      unchanged.stage shouldBe "NoChange"
      unchanged.semanticReference shouldBe None
      unchanged.automaticCount shouldBe 0
    }

    "reuse applicable successful validation for an unchanged reviewed candidate without a second check intent" in {
      Given("the unchanged candidate with its previously retained complete successful batch")
      val reviewed = passed(take(S.candidateC(repaired.copy(unresolvedQuestions = Vector("Unsettled meaning")), candidate)))
      val inspection = reviewed.copy(stage = "Inspect", unresolvedQuestions = Vector.empty)
      When("candidate reuse returns an assessment checkpoint before ordinary assessment")
      val retained = take(S.candidateC(inspection, candidate))
      val accepted = take(S.assessC(retained))
      Then("the existing receipt batch is retained and assessment issues no second check intent")
      retained.stage shouldBe "Assess"
      accepted.stage shouldBe "Accepted"
      retained.receipts shouldBe reviewed.receipts
      S.intentC(retained) shouldBe a[Consequence.Failure[?]]
    }

    "deliver the shared reasoned diagnostic selection and cache same-call owned source reads" in {
      val failed = observe(selected, receipt(checks.head, false, "[error] retained exact diagnostic"))
      val context = IncrementalSbtDiagnosisInformation.WorkContext(input.ownedPaths,
        Some(IncrementalSbtDiagnosisInformation.FailureContext("actual-source-12", S.snapshot(candidate), checks, failed.receipts)),
        Some(S.snapshot(candidate)))
      var reads = 0
      val reader = new IncrementalSbtDiagnosisInformation.SourceReader {
        def readC(path: String) = { reads += 1; Consequence.success(Some("actual selected source fixture")) }
      }
      val selections = Vector(
        IncrementalSbtDiagnosisInformation.Selection("retained", "full-output", "Read actual retained error", Some("compile"), Some("stdout"), None, None),
        IncrementalSbtDiagnosisInformation.Selection("source-one", "source-file", "Check retained source context", None, None, None, Some("src/main/scala/Example.scala")),
        IncrementalSbtDiagnosisInformation.Selection("source-two", "source-file", "Resolve another local question", None, None, None, Some("src/main/scala/Example.scala")),
        IncrementalSbtDiagnosisInformation.Selection("excluded", "source-file", "An excluded source request", None, None, None, Some("unrelated/Secret.scala")))
      val delivered = take(IncrementalSbtDiagnosisInformation.itemsC(context, selections, reader))
      delivered.head.text shouldBe Some("[error] retained exact diagnostic")
      delivered.last.status shouldBe "unavailable"
      reads shouldBe 1
      failed.automaticCount shouldBe 0
    }

    "round-trip retained state without a second executor observation or a new repair allowance" in {
      val state = repaired
      val restored = state.asJson.as[S.State].fold(e => fail(e.message), identity)
      restored shouldBe state
      restored.automaticCount shouldBe 1
      restored.repairControl.policy shouldBe GoalPhaseRuntimeRepairControl.version
    }

    "expose a separately derived standalone business definition and preserve the original public routes" in {
      val definition = take(StandaloneFixRuntimeCatalog.loadC())
      definition.workflowIdentity.value shouldBe "StandaloneFixWorkflow"
      definition.workflowRevision.value shouldBe "standalone-fix-business-operation-v1"
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("StandaloneFixService.startStandaloneFix")
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("GoalPhaseService.startGoalPhase")
      val compiled = domain.statemachine.workflow.StandaloneFixWorkflowStateMachineWorkflow4.workflow
      compiled.actions.find(_.identity == "ReviewStandaloneFix").map(_.kind) shouldBe Some("JUDGMENT")
      compiled.actions.find(_.identity == "AdmitStandaloneFixReview").map(_.kind) shouldBe Some("ADMISSION")
      compiled.requiredOperations.map(_.identity.capability).toSet shouldBe Set("standalone-fix-repair-capability", "standalone-fix-review-capability")
      compiled.requiredOperations.exists(_.operation.operation.toLowerCase.contains("commit")) shouldBe false
    }
  }
}
