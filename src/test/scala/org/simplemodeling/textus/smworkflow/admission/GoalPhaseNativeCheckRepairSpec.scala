package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeValidation as N
import GoalPhaseNativeWork as W
import WorkflowSbtValidation as T
import RepositorySyncNativeMergeValidation as V
import GoalPhaseAcceptanceBoundary as A
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as Public

/** Pure actual-shaped typed receipt and codec examples only. These are not
  * external command, installed task or real AI/provider execution evidence.
  * @since   Oct. 17, 2026
  *  version Oct. 25, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseNativeCheckRepairSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case failure => fail("Unexpected fixture admission: " + failure)
  }
  private def _oid(value: Char): String = value.toString * 40
  private val _base = O.Snapshot(_oid('a'), _oid('b'))
  private val _candidate = O.Snapshot(_base.head, _oid('c'))
  private val _checks = Vector("prepare", "selected", "after")
  private val _plan = O.Plan("selected-plan", "1", "PHASE-6.1", "owned-repository",
    Vector(O.Step("S1", "Correct the selected boundary", Vector("src/one.scala"), Vector.empty, _checks)),
    _checks, repairLimit = 1)
  private def _key(state: O.State): O.WorkKey = state.next.asInstanceOf[O.Semantic].key
  private def _state(plan: O.Plan = _plan): O.State = {
    val initial = _take(O.startC(plan, _base))
    val ready = _take(initial.acceptC(O.SemanticCompleted(_key(initial), "Implementation ready")))
    _take(ready.acceptC(O.CandidateObserved(_candidate)))
  }
  private def _receipt(identity: String, kind: T.Kind, outcome: T.Outcome, exit: Int): V.Receipt = {
    val selection = if (kind == T.Kind.TestOnly && outcome == T.Outcome.Succeeded)
      Some(T.Selection(Vector("example.SelectedSpec"), 1, 2L)) else None
    V.Receipt(identity, "exited", Some(exit), "actual-shaped raw stdout", "actual-shaped raw diagnostic",
      Some(T.Facts(kind, outcome, selection, None)))
  }
  private def _payload(kind: T.Kind = T.Kind.Compile): N.Payload = N.Payload("12", "S1", _candidate,
    Vector(N.Check("prepare", 1, T.Kind.Compile), N.Check("selected", 2, kind), N.Check("after", 3, T.Kind.Test)),
    Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Succeeded, 0),
      _receipt("selected", kind, T.Outcome.Failed, 1)), Some("repair-required"))
  private def _context(payload: N.Payload = _payload()): W.CheckFailureContext =
    _take(W.checkFailureContextC(Vector("src/one.scala"), "diff --git a/src/one.scala b/src/one.scala\n+correct source", payload))
  private def _request(context: Option[W.CheckFailureContext] = Some(_context())): W.Request =
    W.Request("actual-instance", "14", "RepairStep", Some("S1"), 2, "Correct the selected boundary", _plan,
      _base, Vector.empty, None, None, Some(O.RepairDirective("Correct selected failure", Vector("Fix actual diagnostics"))),
      checkFailure = context)
  private val _result = W.Result("completed", "Selected source correction completed", Vector.empty)
  private val _review = GoalPhaseNativeReview.Context(Vector("src/one.scala"), "Actual reviewed diff", Vector.empty)
  private def _replace_payload(wire: Json, payload: Json): Json = wire.mapObject(_.add("payload", payload))

  "Scala tool routing on a host with serial SBT" should {
    "select the same formatter and BSP discovery capabilities in process plans v10 and v11" in {
      import org.goldenport.cncf.action.{ActionCall, CommandAction}
      import org.goldenport.cncf.config.ResolvedParameters
      import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
      import org.goldenport.configuration.{Configuration, ConfigurationOrigin, ConfigurationResolution,
        ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}

      Given("the same Scala tool declarations with either supported process plan version")
      val workspace = "sm-workflow-repository"
      val declarations = Vector("scalafmt-effective-preview", "scalafmt-apply", "bsp-target-discovery").map { operation =>
        Json.obj("target" -> Json.fromString(workspace), "profile" -> Json.fromString("local"),
          "operation" -> Json.fromString(operation))
      }
      val key = "textus.subsystem.process-execution.plan"
      val action = new CommandAction {
        val request = Request.of(component = "SmWorkflow", service = "GoalPhaseService", operation = "advanceGoalPhase")
        def createCall(core: ActionCall.Core): ActionCall = fail("The routing probe does not execute an operation")
      }
      val context = ExecutionContext.create()
      val core = ActionCall.Core(action, context, None, None)
      def _select_(version: String): (Boolean, Boolean, Boolean) = {
        val plan = Json.obj("schema" -> Json.fromString("cncf.runtime-process-execution." + version),
          "scalaToolPrograms" -> Json.fromValues(declarations))
        val value = ConfigurationValue.StringValue(plan.noSpaces)
        val trace = ConfigurationTrace(Map(key -> ConfigurationResolution(key, value, ConfigurationOrigin.Project, Nil)))
        val parameters = ResolvedParameters.fromResolvedConfiguration(
          ResolvedConfiguration(Configuration(Map(key -> value)), trace))
        RuntimeBindingAdmissionFixture.withResolvedParameters(context, parameters)
        (GoalPhaseNativeScalaCleanup.configured(core),
          _take(ScalaMetalsProcess.discoveryOptInC(core, workspace)),
          _take(ScalaMetalsProcess.discoveryOptInC(core, "other-workspace")))
      }
      When("the GoalPhase formatter and diagnostic recovery read the selected host plan")
      val routes = Vector("v10", "v11").map(_select_)
      Then("both versions preserve the scoped formatter and BSP selection")
      routes shouldBe Vector((true, true, false), (true, true, false))
    }
  }

  "Scalafix retained diagnostic routing" should {
    "retain only strict diagnostic progress for either applied project tool" in {
      import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
      val check = N.Check("compile", 1, T.Kind.Compile)
      val first = "[error] /work/src/main/scala/A.scala:1:1: value first is not a member of String\n"
      val second = "[error] /work/src/main/scala/B.scala:2:1: value second is not a member of String\n"
      def _payload_(output: String): N.Payload = {
        val bytes = output.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
          ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
          Vector.empty, 1L, "fixture-compiler-diagnostics")
        val receipt = V.Receipt(check.identity, "exited", Some(1), output, "",
          Some(T.Facts(check.kind, T.Outcome.Failed, None, None)), Some(process))
        N.Payload("1", "S1", _candidate, Vector(check), Vector(receipt), Some("repair-required"))
      }
      Given("two complete compiler diagnostics and one unchanged residual or a new regression")
      val before = _payload_(first + second + "[error] two errors found\n[error] (Compile / compileIncremental) Compilation failed\n")
      val remaining = _payload_(second + "[error] one error found\n[error] (Compile / compileIncremental) Compilation failed\n")
      val regression = _payload_(second.replace("String", "Int") + "[error] one error found\n[error] (Compile / compileIncremental) Compilation failed\n")
      When("the continuation considers an applied diagnostic tool for another bounded repair")
      Then("only a strict residual from either verified project tool is eligible")
      for (tool <- Vector("metals", "scalafix")) {
        GoalPhaseNativeWorkContinuation.diagnosticToolProgress(Some(tool), before, remaining) shouldBe true
        GoalPhaseNativeWorkContinuation.diagnosticToolProgress(Some(tool), before, regression) shouldBe false
        GoalPhaseNativeWorkContinuation.diagnosticToolProgress(Some(tool), before, before) shouldBe false
        GoalPhaseNativeWorkContinuation.diagnosticToolProgress(Some(tool), before,
          remaining.copy(selected = Vector(N.Check("other-compile", 1, T.Kind.Compile)))) shouldBe false
      }
      GoalPhaseNativeWorkContinuation.diagnosticToolProgress(None, before, remaining) shouldBe false
      GoalPhaseNativeWorkContinuation.diagnosticToolProgress(Some("built-in"), before, remaining) shouldBe false
    }

    "continue after conclusive unchanged results but stop after uncertain or partial effects" in {
      import ScalaMetalsProcess.*
      val initial = Attempt("session", "12", "S1", _oid('c'), "11:compile", None, None, None, None,
        Some(DiagnosticTool("scalafix-project-aware", "", "", None)), diagnosticOrdinal = Some(1))
      val next = initial.copy(diagnosticOrdinal = Some(2))
      val missing = initial.copy(outcome = Some("unavailable"), diagnostic = Some("semanticdb-unavailable"))
      permitsAttemptAfter(Some(missing), next) shouldBe true
      permitsAttemptAfter(Some(missing), initial) shouldBe false
      permitsAttemptAfter(Some(initial.copy(outcome = Some("unknown"))), next) shouldBe false
      val refused = procedureDiscoveryRejected(initial.copy(tool = Some(DiagnosticTool("scalafix-procedure-syntax", "", "", None))), "admission rejected")
      codec.decode(codec.encode(refused)) shouldBe Right(refused)
      permitsAttemptAfter(Some(refused), next) shouldBe true
      val point = DeterministicRepair.Position(0, 0)
      val diagnostic = DeterministicRepair.Diagnostic("scala-compiler", "file:///work/A.scala", _oid('c'), 0,
        "compiler-error", DeterministicRepair.Range(point, point), "unused import")
      val partial = ScalafixApplication(diagnostic, "RemoveUnused", Vector.empty,
        Vector(UnobservedFile("A.scala", "", "0" * 64)), false, "Unverified", "partial", None, None,
        Vector.empty, Vector.empty, None, false)
      permitsAttemptAfter(Some(initial.copy(outcome = Some("unavailable"), scalafix = Some(partial))), next) shouldBe false
    }

    "require a verified compiler binding for ProcedureSyntax and retain legacy wire shape" in {
      import ScalaMetalsProcess.*
      val legacy = Attempt("session", "12", "S1", _oid('c'), "11:compile", Some("no-action"), None, None, None,
        Some(DiagnosticTool("scalafix-procedure-syntax", "a" * 64, "0.12.1", Some("scalafix"))))
      val legacyWire = codec.encode(legacy)
      legacyWire.hcursor.get[String]("schemaVersion").toOption shouldBe Some("sm-workflow.scala-diagnostic-tool-attempt.v2")
      codec.decode(legacyWire) shouldBe Right(legacy)
      val intent = legacy.copy(outcome = None, tool = Some(DiagnosticTool("scalafix-procedure-syntax", "", "", None)),
        diagnosticOrdinal = Some(1))
      val target = DiscoveryTarget("target", "main", "Main", "2.13.14", Vector.empty, Vector.empty)
      val evidence = DiscoveryEvidence("11:compile", "validation", "Compile", _oid('c'), "workspace", "a" * 64,
        "Unique", "found", "A.scala", "file:///work/A.scala", "b" * 64, Vector(target), Vector("Exited(0)"),
        bound = false, sourceCandidateMembership = Some(true), receiptBinding = Some("unavailable"))
      val missing = intent.copy(outcome = Some("unavailable"), discovery = Some(evidence))
      procedurePreviewEligible(missing, "2.13.14") shouldBe false
      missing.proposal shouldBe None
      codec.decode(codec.encode(missing)) shouldBe Right(missing)
      val crossed = missing.copy(discovery = Some(evidence.copy(sourceCandidateMembership = Some(false))))
      procedurePreviewEligible(crossed, "2.13.14") shouldBe false
      crossed.proposal shouldBe None
      val verified = missing.copy(discovery = Some(evidence.copy(bound = true, receiptBinding = Some("verified"))))
      procedurePreviewEligible(verified, "2.13.14") shouldBe true
      procedurePreviewEligible(verified, "3.3.8") shouldBe false
    }
  }

  "Compiler and BSP classpath comparison" should {
    "compare ordered local invocation and BSP identities without changing their wire values" in {
      val paths = Vector("/work/classes", "/work/lib/a b.jar", "/work/lib/a b.jar")
      val uris = Vector("file:///work/classes", "file:///work/lib/a%20b.jar", "file:///work/lib/a%20b.jar")
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris) shouldBe true
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris.reverse) shouldBe false
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris.dropRight(1)) shouldBe false
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris.updated(0, "file://remote/work/classes")) shouldBe false
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris.updated(0, "relative/classes")) shouldBe false
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris.updated(0, "file:///work/other")) shouldBe false
      ScalaMetalsProcess.sameOrderedLocalClasspath(paths, uris.updated(0, "file:///work/classes#fragment")) shouldBe false
    }
    "skip ProcedureSyntax for the retained P117-C2 E172 diagnostic" in {
      import DeterministicRepair.*
      val line = "      target.profile.matches(\"[a-z][a-z0-9-]{0,63}\") && target.workspaceId != null"
      val document = Document("file:///work/src/main/scala/FlutterExecution.scala", "b" * 40, 0, line + "\n")
      val point = Position(0, 55)
      val message = "[error] -- [E172] Type Error: /work/src/main/scala/FlutterExecution.scala:65:56\n" +
        "[error] Values of types org.goldenport.cncf.workspace.WorkspaceId and Null cannot be compared with == or !="
      val diagnostic = Diagnostic("scala-compiler", document.uri, document.revision, 0, "compiler-error",
        Range(point, point), message)
      val material = CompilerMaterial("session", "12", document.revision, "11:compile",
        "src/main/scala/FlutterExecution.scala", "sm-workflow-repository", document, diagnostic)
      val selections = ScalaLintRepair.procedureSelections(Vector(1 -> material, 2 -> material))
      selections.map { case (ordinal, _, applicable) => ordinal -> applicable } shouldBe Vector(1 -> false, 2 -> false)
    }

    "allow only the compiler target's own output to differ in the BSP classpath" in {
      import org.goldenport.cncf.processexecution.{SbtCompilerConfiguration, SbtCompilerEvidence, SbtCompilerFileIdentity}
      val own = "/work/target/test-classes"
      val dependencies = Vector("/work/target/classes", "/work/lib/library.jar")
      val compiler = SbtCompilerConfiguration("test", "file:///work/", "project", "/work", "Test",
        "3.3.8", Vector.empty, (own +: dependencies).map(SbtCompilerFileIdentity(_, "a" * 64)),
        Vector.empty, own)
      def matches(paths: Vector[String]): Boolean = _take(SbtCompilerEvidence.matchesBspClasspathC(compiler, paths))
      matches(own +: dependencies) shouldBe true
      matches(dependencies :+ "file:///work/target/test-classes") shouldBe true
      matches(dependencies) shouldBe true
      matches(dependencies.reverse) shouldBe false
      matches((own +: dependencies) :+ own) shouldBe false
      matches(dependencies :+ "/work/target/other-classes") shouldBe false
    }

    "retain the exact prepared build inputs independently of Metals application" in {
      import ScalaMetalsProcess.{Attempt, DiscoveryEvidence, Preparation, codec, preparedBuild}
      val inputs = Vector("project/metals.sbt" -> ("a" * 64), "project/project/metals.sbt" -> ("b" * 64))
      val discovery = DiscoveryEvidence("7:test-only", "request", "TestOnly", "a" * 40, "workspace",
        "b" * 64, "Unique", "target identified", "src/test/scala/MainSpec.scala",
        "file:///work/src/test/scala/MainSpec.scala", "c" * 64, Vector.empty, Vector("Exited(0)"),
        bound = true, sourceCandidateMembership = Some(true), receiptBinding = Some("verified"))
      val receipt = Preparation("Prepared", "created", inputs, Some("Exited(0)"), inputs,
        Vector("project/project"), Vector.empty, None)
      val prepared = Attempt("session", "8", "step", "a" * 40, "7:test-only", Some("unavailable"),
        Some("created"), None, None, diagnosticOrdinal = Some(1), discovery = Some(discovery), preparation = Some(receipt))
      codec.decode(codec.encode(prepared)) shouldBe Right(prepared)
      preparedBuild(prepared) shouldBe true
      preparedBuild(prepared.copy(outcome = Some("unknown"))) shouldBe false
      val crossed = prepared.copy(preparation = Some(receipt.copy(inputs = inputs.updated(0, inputs.head._1 -> ("c" * 64)))))
      codec.decode(codec.encode(crossed)).isLeft shouldBe true
      val partial = prepared.copy(outcome = Some("unknown"), preparation = Some(receipt.copy(disposition = "Failed",
        created = inputs.take(1), inputs = Vector.empty,
        unconfirmedPaths = Vector("project/project/.cncf-metals-setup-1234.tmp"),
        conclusion = Some("write could not be fully observed"))))
      codec.decode(codec.encode(partial)) shouldBe Right(partial)
      preparedBuild(partial) shouldBe false
    }

    "retry through ordinary repair only after an attributable pre-edit discovery stop" in {
      import ScalaMetalsProcess.{Attempt, DiagnosticTool, DiscoveryEvidence, knownDiscoveryStopBeforeEdit}
      val missingScope = Attempt("session", "8", "step", "a" * 40, "7:test-only", Some("unavailable"),
        Some("bsp-workspace-bind-not-started: missing failing configuration"), None, None,
        diagnosticOrdinal = Some(1))
      knownDiscoveryStopBeforeEdit(missingScope) shouldBe true
      val discovery = DiscoveryEvidence("7:test-only", "request", "TestOnly", "a" * 40, "workspace",
        "b" * 64, "Failed", "bsp-tool-failed", "src/test/scala/MainSpec.scala",
        "file:///work/src/test/scala/MainSpec.scala", "c" * 64, Vector.empty, Vector("Exited(1)"),
        bound = false, sourceCandidateMembership = Some(true), receiptBinding = Some("unavailable"))
      val stopped = missingScope.copy(outcome = Some("failed"), discovery = Some(discovery))
      knownDiscoveryStopBeforeEdit(stopped) shouldBe true
      knownDiscoveryStopBeforeEdit(stopped.copy(outcome = Some("unknown"))) shouldBe false
      val nonstart = missingScope.copy(discovery = Some(discovery.copy(terminations = Vector.empty,
        confirmedNonStart = Some(true))))
      val retainedNonstart = ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(nonstart)).toOption.get
      knownDiscoveryStopBeforeEdit(retainedNonstart) shouldBe true
      knownDiscoveryStopBeforeEdit(stopped.copy(discovery = Some(discovery.copy(terminations = Vector.empty)))) shouldBe false
      knownDiscoveryStopBeforeEdit(stopped.copy(discovery = Some(discovery.copy(terminations = Vector("TerminationUnconfirmed"))))) shouldBe false
      knownDiscoveryStopBeforeEdit(stopped.copy(discovery = Some(discovery.copy(sourceCandidateMembership = Some(false))))) shouldBe false
      knownDiscoveryStopBeforeEdit(stopped.copy(tool = Some(DiagnosticTool("metals", "b" * 64, "metals", None)))) shouldBe false
    }
  }

  "Structured issues on the selected native work path" should {
    "account for TEST and independent REVIEW issues together while FIXED waits for their actual evidence" in {
      Given("an actual-shaped selected typed failure followed by an independently admitted required finding")
      val test = _take(GoalPhaseFixIssues.validationC("actual-instance", _plan.repository, None, _payload(), "selected-failed"))
      val reviewrequest = _request(None).copy(kind = "ReviewStep", issues = test, review = Some(_review))
      val both = _take(GoalPhaseFixIssues.completedC(reviewrequest,
        W.Result("repair", "Required independent finding", Vector("Repair required review behavior")), "independent-review"))
      val request = _request().copy(issues = both)
      val report = GoalPhaseFixIssues.Report(GoalPhaseFixIssues.assigned(request).map(issue =>
        GoalPhaseFixIssues.Disposition(issue.identity, "FIXED", "Specification-owned correction of this issued issue", None)))
      val result = _result.copy(issueReport = Some(report))
      When("the actual-shaped repair Request and explicit Result cross codecs and native semantic admission")
      val saved = W.inputCodec.decode(W.inputCodec.encode(request))
      val admitted = W.admitSemanticResultC(request, result)
      val fixed = _take(GoalPhaseFixIssues.completedC(request, result, "repair-result"))
      Then("both sources use one exact accounting path and claims alone resolve neither issue")
      saved shouldBe Right(request)
      admitted shouldBe Consequence.unit
      report.dispositions.map(_.issueIdentity) shouldBe Vector("issue-1", "issue-2")
      fixed.get.issues.map(_.source) shouldBe Vector("TEST", "REVIEW")
      fixed.get.issues.map(_.status) shouldBe Vector("OPEN", "OPEN")
      fixed.get.movement.get.resolvedIssues shouldBe 0

      Given("fresh complete selected positive checks after that repair")
      val positive = _payload().copy(receipts = _payload().selected.map(c =>
        _receipt(c.identity, c.kind, T.Outcome.Succeeded, 0)), outcome = Some("passed"))
      When("the validation boundary is traversed and independent re-review explicitly covers its REVIEW issue")
      val checked = _take(GoalPhaseFixIssues.validationC("actual-instance", _plan.repository, fixed, positive, "fresh-validation"))
      val rereview = reviewrequest.copy(issues = checked)
      val coverage = W.Result("accept", "Independently observed required behavior", Vector.empty,
        issueReport = Some(GoalPhaseFixIssues.Report(Vector(GoalPhaseFixIssues.Disposition(
          "issue-2", "RESOLVED", "Observed actual corrected required behavior", None)))))
      val completed = _take(GoalPhaseFixIssues.completedC(rereview, coverage, "fresh-independent-review"))
      Then("fresh TEST resolves only its matching issue and independent coverage resolves the remaining REVIEW issue")
      checked.get.issues.map(_.status) shouldBe Vector("RESOLVED", "OPEN")
      checked.get.issues.map(_.identity) shouldBe both.get.issues.map(_.identity)
      completed.get.issues.map(_.status) shouldBe Vector("RESOLVED", "RESOLVED")
      completed.get.history.take(both.get.history.size) shouldBe both.get.history
      GoalPhaseFixIssues.completedC(rereview, coverage.copy(issueReport = None), "missing-coverage") shouldBe
        a[Consequence.Failure[?]]
    }
  }

  "Known typed Step check failure classification" should {
    Vector(T.Kind.Compile, T.Kind.Test).foreach { kind =>
      s"retain a terminated leading $kind failure before the remaining declared checks are selected" in {
        Given("an ordinary leading check with a real-shaped typed failure and a larger declared Step list")
        val payload = _payload().copy(selected = Vector(N.Check("prepare", 1, kind)),
          receipts = Vector(_receipt("prepare", kind, T.Outcome.Failed, 1)))
        When("the native owner admits that terminated prefix and retains its repair source")
        val repaired = _take(N.observedStateC(_state(), payload, "leading-failure"))
        val context = _context(payload)
        Then("ordinary Repair consumes one batch while the exact failed candidate and diagnostics remain in context")
        repaired.stage shouldBe O.Stage.Repair
        repaired.repairs shouldBe 1
        repaired.ordinaryRepairs shouldBe 1
        repaired.completed shouldBe empty
        repaired.reviewEvidence shouldBe empty
        context.validation shouldBe payload
        context.validation.candidate shouldBe _candidate
        context.validation.selected.map(_.identity) shouldBe Vector("prepare")
        context.validation.receipts shouldBe payload.receipts

        Given("the same Step after its ordinary repair and fresh candidate inspection")
        val corrected = _take(repaired.acceptC(O.SemanticCompleted(_key(repaired), "Corrected leading check source")))
        val exhausted = _take(corrected.acceptC(O.CandidateObserved(_candidate)))
        When("the next terminated leading failure exhausts the positive repair window")
        val limited = _take(N.observedStateC(exhausted,
          payload.copy(outcome = Some("repair-limit-reached")), "leading-limit"))
        Then("Decision retains that candidate and prior repair count without selecting later checks")
        limited.stage shouldBe O.Stage.Decision
        limited.candidate shouldBe Some(_candidate)
        limited.repairs shouldBe repaired.repairs
        limited.ordinaryRepairs shouldBe repaired.ordinaryRepairs
        limited.completed shouldBe repaired.completed
        limited.pendingRepair should not be empty
        limited.checksReceipt shouldBe Some("leading-limit")
      }
    }

    "retain actual incomplete and unverified prefix results at Decision without granting Repair" in {
      Given("returned ordinary-prefix receipts with complete captures and valid matching Incomplete or Unverified facts")
      val incomplete = N.Payload("12", "S1", _candidate, Vector(N.Check("prepare", 1, T.Kind.Test)),
        Vector(V.Receipt("prepare", "indeterminate", None, "actual-shaped partial output", "actual-shaped interruption",
          Some(T.Facts(T.Kind.Test, T.Outcome.Incomplete, None, None)))), Some("failed"))
      val unverified = N.Payload("12", "S1", _candidate, Vector(N.Check("prepare", 1, T.Kind.TestOnly)),
        Vector(V.Receipt("prepare", "exited", Some(0), "actual-shaped output", "",
          Some(T.Facts(T.Kind.TestOnly, T.Outcome.Unverified, None, Some("MissingSelection"))))), Some("failed"))
      When("the owning controller consumes each recorded non-success prefix")
      val decisions = Vector(incomplete, unverified).map(payload =>
        _take(N.observedStateC(_state(), payload, "recorded-prefix-non-success")))
      Then("both results reach Decision with their candidate and zero allocated repairs, without later metadata or Review")
      decisions.foreach { state =>
        state.stage shouldBe O.Stage.Decision
        state.candidate shouldBe Some(_candidate)
        state.repairs shouldBe 0
        state.pendingRepair shouldBe empty
        state.reviewEvidence shouldBe empty
      }
      Vector(incomplete, unverified).foreach { payload =>
        N.repairable(payload) shouldBe false
        N.observedStateC(_state(), payload.copy(outcome = Some("repair-required")), "invalid-prefix-repair").isSuccess shouldBe false
        N.codec.decode(N.codec.encode(payload)) shouldBe Right(payload)
      }

      Given("contradictory termination, exit, outcome, missing typed facts or an earlier unsuccessful receipt")
      val nonzero = unverified.copy(receipts = Vector(unverified.receipts.head.copy(exitCode = Some(1))))
      val wrongexit = incomplete.copy(receipts = Vector(incomplete.receipts.head.copy(exitCode = Some(1))))
      val wrongtermination = incomplete.copy(receipts = Vector(incomplete.receipts.head.copy(termination = "exited", exitCode = Some(0))))
      val missingfacts = incomplete.copy(receipts = Vector(incomplete.receipts.head.copy(sbt = None)))
      val falsesuccess = incomplete.copy(receipts = Vector(_receipt("prepare", T.Kind.Test, T.Outcome.Succeeded, 1)))
      val falsefailed = incomplete.copy(receipts = Vector(_receipt("prepare", T.Kind.Test, T.Outcome.Failed, 0)))
      val priorfailed = _payload().copy(selected = _payload().selected.take(2),
        receipts = Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Failed, 1),
          V.Receipt("selected", "indeterminate", None, "", "", Some(T.Facts(T.Kind.Compile, T.Outcome.Incomplete, None, None)))),
        outcome = Some("failed"))
      When("those malformed prefix results claim a completed failure")
      val rejected = Vector(nonzero, wrongexit, wrongtermination, missingfacts, falsesuccess, falsefailed, priorfailed)
        .map(payload => N.observedStateC(_state(), payload, "contradictory-prefix"))
      Then("a returned receipt cannot bypass the exact typed non-success shapes or the successful prior-prefix requirement")
      rejected.foreach(_.isSuccess shouldBe false)
    }

    "retain the complete ordinary selection when its first check fails before later ordinary checks" in {
      Given("two selected ordinary checks before later metadata and an actual first-check failure")
      val payload = _payload().copy(selected = _payload().selected.take(2),
        receipts = Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Failed, 1)))
      When("the prefix outcome is admitted and projected for public validation")
      val repair = _take(N.observedStateC(_state(), payload, "first-ordinary-failed"))
      val view = NativeWorkflowOperationOutput.goalValidation(payload)
      Then("the ordinary selected list stays intact while only the performed check has a receipt")
      repair.stage shouldBe O.Stage.Repair
      view.selectedChecks.map(_.identity) shouldBe Vector("prepare", "selected")
      view.checks.map(_.identity) shouldBe Vector("prepare")
      payload.metadata shouldBe empty
    }

    "refuse positive partial coverage and nonleading or pending prefix outcomes" in {
      Given("one successful ordinary leading check against three declared checks")
      val original = _payload()
      val prefix = original.copy(selected = original.selected.take(1),
        receipts = Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Succeeded, 0)), outcome = Some("passed"))
      When("partial success and completed outcomes from an intent without a result are offered")
      val positive = N.observedStateC(_state(), prefix, "partial-success")
      val pending = prefix.copy(receipts = Vector.empty, outcome = None)
      val pendingoutcomes = Vector(None, Some("passed"), Some("failed"), Some("repair-required"), Some("repair-limit-reached"))
        .map(outcome => N.observedStateC(_state(), pending.copy(outcome = outcome), "pending-prefix"))
      Then("neither omitted metadata nor an unrecorded result can become Review, Repair or Decision")
      positive.isSuccess shouldBe false
      pendingoutcomes.foreach(_.isSuccess shouldBe false)

      Given("terminated typed failure payloads with wrong, reordered, nonleading, extra, empty or crossed candidate selection")
      val failed = prefix.copy(receipts = Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Failed, 1)),
        outcome = Some("repair-required"))
      val nonleading = failed.copy(selected = Vector(N.Check("selected", 2, T.Kind.Compile)),
        receipts = Vector(_receipt("selected", T.Kind.Compile, T.Outcome.Failed, 1)))
      val reordered = original.copy(selected = original.selected.take(2).reverse,
        receipts = Vector(_receipt("selected", T.Kind.Compile, T.Outcome.Failed, 1)))
      val wrong = failed.copy(selected = Vector(N.Check("wrong", 1, T.Kind.Compile)),
        receipts = Vector(_receipt("wrong", T.Kind.Compile, T.Outcome.Failed, 1)))
      val extra = original.copy(selected = original.selected :+ N.Check("extra", 4))
      val invalid = Vector(nonleading, reordered, wrong, extra, failed.copy(selected = Vector.empty, receipts = Vector.empty),
        failed.copy(candidate = O.Snapshot(_base.head, _oid('e'))))
      When("the owner reconstructs those purported prefix failures")
      val rejected = invalid.map(N.observedStateC(_state(), _, "invalid-prefix"))
      Then("only an exact nonempty leading selection for the actual candidate can terminate before metadata selection")
      rejected.foreach(_.isSuccess shouldBe false)
    }

    "send a terminated whole-Phase prefix failure to Decision with its closed Step history" in {
      Given("an accepted Step followed by the actual whole-Phase candidate frontier")
      val passed = _take(_state().acceptC(O.ChecksObserved(_candidate, _checks, "checks", true)))
      val reviewed = _take(passed.acceptC(O.ReviewAdmitted(_key(passed), _candidate, "checks", "review", O.ReviewOutcome.Accept)))
      val intent = _take(reviewed.acceptC(O.ClosureIntentSaved(_candidate, "close")))
      val closed = _take(intent.acceptC(O.StepCommitObserved("close", O.Commit(_oid('d'), _base.head, _candidate.tree))))
      val snapshot = O.Snapshot(_oid('d'), _candidate.tree)
      val phase = _take(closed.acceptC(O.CandidateObserved(snapshot)))
      val payload = N.Payload("12", "phase:" + _plan.phase, snapshot,
        Vector(N.Check("prepare", 1, T.Kind.Test)), Vector(_receipt("prepare", T.Kind.Test, T.Outcome.Failed, 1)), Some("failed"))
      When("only that actual terminated leading check is retained as a failure")
      val decision = _take(N.observedStateC(phase, payload, "phase-leading-failure"))
      Then("Decision retains the Phase candidate and closed Step history while later checks remain unfinished")
      decision.stage shouldBe O.Stage.Decision
      decision.candidate shouldBe Some(snapshot)
      decision.completed shouldBe closed.completed
      decision.repairs shouldBe 0
      decision.reviewEvidence shouldBe empty
      N.observedStateC(phase, payload.copy(outcome = Some("repair-required")), "phase-leading-repair").isSuccess shouldBe false
    }

    T.Kind.values.foreach { kind =>
      s"admit a terminated $kind failure after its positive typed prefix" in {
        Given("pure actual-shaped " + kind + " facts after a positive Compile receipt, with a later check unexecuted")
        val payload = _payload(kind)
        When("the owning pure classifier and outcome transition consume those facts")
        val repairable = N.repairable(payload)
        val state = _take(N.observedStateC(_state(), payload, "actual-validation-reference"))
        Then("exactly one semantic repair is assigned with actual identity, kind and exit, without review acceptance")
        repairable shouldBe true
        state.stage shouldBe O.Stage.Repair
        state.repairs shouldBe 1
        state.generation shouldBe 2
        state.candidate shouldBe empty
        state.checksReceipt shouldBe empty
        state.reviewEvidence shouldBe empty
        state.repairDirective.get.reason should include("selected")
        state.repairDirective.get.reason should include(kind.wire)
        state.repairDirective.get.reason should include("exit 1")
        state.repairDirective.get.findings.head should include("runtime must inspect the fresh candidate")
        payload.receipts.size shouldBe 2
        payload.selected.size shouldBe 3
      }
    }

    "admit a first-check failure with no fabricated positive result" in {
      Given("a typed failure on the first selected check")
      val original = _payload()
      val payload = original.copy(receipts = Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Failed, 2)))
      When("known failure facts are classified")
      val result = N.repairable(payload)
      Then("the nonempty negative prefix qualifies without inventing any later result")
      result shouldBe true
      payload.receipts.size shouldBe 1
    }

    val invalid: Vector[(String, N.Payload => N.Payload)] = Vector(
      "legacy final facts" -> (p => p.copy(receipts = p.receipts.updated(1, p.receipts(1).copy(sbt = None)))),
      "legacy positive prefix" -> (p => p.copy(selected = p.selected.updated(0, p.selected.head.copy(kind = T.Kind.Test)),
        receipts = p.receipts.updated(0, p.receipts.head.copy(sbt = None)))),
      "zero exit failed" -> (p => p.copy(receipts = p.receipts.updated(1, p.receipts(1).copy(exitCode = Some(0))))),
      "missing exit" -> (p => p.copy(receipts = p.receipts.updated(1, p.receipts(1).copy(exitCode = None)))),
      "timeout" -> (p => p.copy(receipts = p.receipts.updated(1, p.receipts(1).copy(termination = "timed-out")))),
      "incomplete" -> (p => p.copy(receipts = p.receipts.updated(1, _receipt("selected", T.Kind.Compile, T.Outcome.Incomplete, 1)))),
      "unverified tests" -> (p => p.copy(selected = p.selected.updated(1, p.selected(1).copy(kind = T.Kind.TestOnly)),
        receipts = p.receipts.updated(1, V.Receipt("selected", "exited", Some(0), "raw", "raw",
          Some(T.Facts(T.Kind.TestOnly, T.Outcome.Unverified, None, Some("MissingSelection"))))))),
      "crossed identity" -> (p => p.copy(receipts = p.receipts.updated(1, p.receipts(1).copy(identity = "after")))),
      "crossed kind" -> (p => p.copy(receipts = p.receipts.updated(1, _receipt("selected", T.Kind.Test, T.Outcome.Failed, 1)))),
      "reordered receipts" -> (p => p.copy(receipts = p.receipts.reverse)),
      "empty results" -> (p => p.copy(receipts = Vector.empty)),
      "partial positive only" -> (p => p.copy(receipts = p.receipts.take(1))),
      "negative prefix" -> (p => p.copy(receipts = p.receipts.updated(0, _receipt("prepare", T.Kind.Compile, T.Outcome.Failed, 1)))),
      "result after failure" -> (p => p.copy(receipts = p.receipts :+ _receipt("after", T.Kind.Test, T.Outcome.Succeeded, 0))),
      "malformed typed facts" -> (p => p.copy(receipts = p.receipts.updated(1,
        p.receipts(1).copy(sbt = Some(T.Facts(T.Kind.Compile, T.Outcome.Failed, None, Some("unexpected"))))))),
      "malformed raw capture" -> (p => p.copy(receipts = p.receipts.updated(1, p.receipts(1).copy(stderr = null)))),
      "null receipt" -> (p => p.copy(receipts = Vector(null))),
      "null selected" -> (p => p.copy(selected = null)),
      "duplicate selected" -> (p => p.copy(selected = p.selected.updated(1, p.selected.head))),
      "null typed kind" -> (p => p.copy(selected = p.selected.updated(1, p.selected(1).copy(kind = null)))),
      "missing receipts" -> (p => p.copy(receipts = null)))
    invalid.foreach { (label, change) =>
      s"refuse repair classification for $label" in {
        Given("pure actual-shaped selected facts altered to contain " + label)
        val payload = change(_payload())
        When("classification and a repair-required transition are requested")
        val repairable = N.repairable(payload)
        val observed = N.observedStateC(_state(), payload, "receipt")
        Then("unknown, missing, crossed or contradictory facts cannot authorize semantic repair")
        repairable shouldBe false
        observed.isSuccess shouldBe false
      }
    }

    "ignore diagnostic prose when typed facts do not establish failure" in {
      Given("raw stdout claiming a compiler failure but only positive typed receipts")
      val original = _payload()
      val payload = original.copy(receipts = Vector(_receipt("prepare", T.Kind.Compile, T.Outcome.Succeeded, 0)
        .copy(stdout = "[error] fabricated-looking failure prose")))
      When("the typed classifier consumes those receipts")
      val result = N.repairable(payload)
      Then("stdout text creates neither diagnosis nor repair authority")
      result shouldBe false
    }

    "keep saved failed outcomes at Decision and reject missing result outcomes" in {
      Given("known typed failure facts retained with the historical failed outcome")
      val payload = _payload().copy(outcome = Some("failed"))
      When("the shared owner reconstructs that saved outcome")
      val state = _take(N.observedStateC(_state(), payload, "saved-reference"))
      Then("historical failure stays Decision and consumes no repair")
      N.repairable(payload) shouldBe true
      state.stage shouldBe O.Stage.Decision
      state.repairs shouldBe 0
      state.pendingRepair shouldBe empty
      state.acceptC(O.RepairContinuationAdmitted("cannot-retrofit-consent")).isSuccess shouldBe false
      Given("the same facts without a completed result outcome")
      When("reconstruction is attempted")
      val unknown = N.observedStateC(_state(), payload.copy(outcome = None), "intent-only")
      Then("an unknown result cannot become repair or review")
      unknown.isSuccess shouldBe false
    }

    "require complete positive selected checks before independent review" in {
      Given("the full selected typed positive receipt set")
      val original = _payload(T.Kind.TestOnly)
      val passed = original.copy(receipts = original.selected.map(c => _receipt(c.identity, c.kind, T.Outcome.Succeeded, 0)),
        outcome = Some("passed"))
      When("the shared owner consumes the complete and partial positive sets")
      val complete = _take(N.observedStateC(_state(), passed, "positive-reference"))
      val partial = N.observedStateC(_state(), passed.copy(receipts = passed.receipts.take(1)), "partial")
      val falserepair = N.observedStateC(_state(), passed.copy(outcome = Some("repair-required")), "false-repair")
      Then("only the complete positive set enters Review")
      complete.stage shouldBe O.Stage.Review
      complete.checksReceipt shouldBe Some("positive-reference")
      complete.reviewEvidence shouldBe empty
      partial.isSuccess shouldBe false
      falserepair.isSuccess shouldBe false
    }

    "retain only genuine exhausted positive Step failures for bounded continuation" in {
      Given("a known failure with no configured repair allowance")
      val payload = _payload()
      val zero = _state(_plan.copy(repairLimit = 0))
      When("repair-required and ordinary failed outcomes are reconstructed")
      val norepair = N.observedStateC(zero, payload, "zero-budget")
      val decision = _take(N.observedStateC(zero, payload.copy(outcome = Some("failed")), "zero-failed"))
      Then("only Decision is available without an allowance")
      norepair.isSuccess shouldBe false
      decision.stage shouldBe O.Stage.Decision
      decision.pendingRepair shouldBe empty
      N.observedStateC(zero, payload.copy(outcome = Some("repair-limit-reached")), "zero-continuation").isSuccess shouldBe false
      Given("the same selected Step after its sole repair and fresh inspection")
      val repair = _take(N.observedStateC(_state(), payload, "first"))
      val corrected = _take(repair.acceptC(O.SemanticCompleted(_key(repair), "Corrected source")))
      val exhausted = _take(corrected.acceptC(O.CandidateObserved(_candidate)))
      When("another known failure requests repair")
      val again = N.observedStateC(exhausted, payload, "second")
      val limitedpayload = payload.copy(outcome = Some("repair-limit-reached"))
      val limited = _take(N.observedStateC(exhausted, limitedpayload, "exhausted-checks"))
      Then("the distinct exhausted outcome retains original facts without allocating another batch")
      again.isSuccess shouldBe false
      exhausted.repairs shouldBe 1
      limited.stage shouldBe O.Stage.Decision
      limited.repairs shouldBe 1
      limited.ordinaryRepairs shouldBe 1
      limited.pendingRepair shouldBe limited.repairDirective
      limited.pendingRepair should not be empty
      limited.candidate shouldBe Some(payload.candidate)
      limited.checksReceipt shouldBe Some("exhausted-checks")
      limited.acceptC(O.DecisionResumptionAdmitted("wrong-choice")).isSuccess shouldBe false
      NativeWorkflowOperationOutput.goalValidation(limitedpayload).outcome shouldBe Some("repair-limit-reached")
      When("the existing codec retains the new outcome and independently admitted consent renews the window")
      val restored = N.codec.decode(N.codec.encode(limitedpayload))
      val resumed = _take(limited.acceptC(O.RepairContinuationAdmitted("verified-continue")))
      Then("the same raw diagnostics survive and the first renewed repair is already counted")
      restored shouldBe Right(limitedpayload)
      resumed.repairs shouldBe 1
      resumed.ordinaryRepairs shouldBe 1
      resumed.stage shouldBe O.Stage.Repair
      resumed.generation shouldBe limited.generation + 1
      resumed.candidate shouldBe empty
      resumed.reviewEvidence shouldBe empty
      resumed.acceptC(O.RepairContinuationAdmitted("same-answer")).isSuccess shouldBe false
      Given("the Step closes through passing checks and independent review before whole-Phase validation")
      val passed = _take(_state().acceptC(O.ChecksObserved(_candidate, _checks, "checks", true)))
      val accepted = _take(passed.acceptC(O.ReviewAdmitted(_key(passed), _candidate, "checks", "review", O.ReviewOutcome.Accept)))
      val intent = _take(accepted.acceptC(O.ClosureIntentSaved(_candidate, "close")))
      val closedstep = _take(intent.acceptC(O.StepCommitObserved("close", O.Commit(_oid('d'), _base.head, _candidate.tree))))
      val phasesnapshot = O.Snapshot(_oid('d'), _candidate.tree)
      val phase = _take(closedstep.acceptC(O.CandidateObserved(phasesnapshot)))
      val phasepayload = payload.copy(step = "phase:" + _plan.phase, candidate = phasesnapshot)
      When("whole-Phase known failure is reconstructed")
      val phaserepair = N.observedStateC(phase, phasepayload, "phase-repair")
      val phasedecision = _take(N.observedStateC(phase, phasepayload.copy(outcome = Some("failed")), "phase-failed"))
      Then("initial whole-Phase repair is refused while the failed outcome retains closed Steps in Decision")
      phaserepair.isSuccess shouldBe false
      N.observedStateC(phase, phasepayload.copy(outcome = Some("repair-limit-reached")), "phase-limit").isSuccess shouldBe false
      phasedecision.stage shouldBe O.Stage.Decision
      phasedecision.completed shouldBe closedstep.completed
      phasedecision.repairs shouldBe 0
    }

    "reject fabricated exhausted outcomes without the actual exhausted matching typed frontier" in {
      Given("typed Step failure facts and a new repair-limit-reached outcome below the selected limit")
      val payload = _payload().copy(outcome = Some("repair-limit-reached"))
      When("the new outcome is offered before any repair is reserved")
      val early = N.observedStateC(_state(), payload, "premature-limit")
      Then("an outcome string alone cannot mint continuation authority")
      early.isSuccess shouldBe false
      val repair = _take(N.observedStateC(_state(), _payload(), "first"))
      val exhausted = _take(_take(repair.acceptC(O.SemanticCompleted(_key(repair), "Corrected")))
        .acceptC(O.CandidateObserved(_candidate)))
      invalid.foreach { (label, change) =>
        Given("the actual exhausted frontier but " + label)
        When("that malformed or unknown receipt claims repair-limit-reached")
        val result = N.observedStateC(exhausted, change(payload), "false-limit")
        Then("only genuine matching typed failure facts can create the question")
        result.isSuccess shouldBe false
      }
      Given("an unknown saved outcome string with otherwise genuine typed failure facts")
      When("the strict retained codec and observation consume it")
      val unknown = payload.copy(outcome = Some("unknown"))
      Then("unknown outcomes are rejected without a decision authority upgrade")
      N.codec.decode(N.codec.encode(unknown)).isLeft shouldBe true
      N.observedStateC(exhausted, unknown, "unknown").isSuccess shouldBe false
    }

    "reject mismatched selected frontier identities and missing receipt identity" in {
      val alterations = Vector(
        _payload().copy(candidate = O.Snapshot(_base.head, _oid('e'))),
        _payload().copy(step = "S2"),
        _payload().copy(selected = _payload().selected.updated(1, N.Check("another", 2, T.Kind.Compile))))
      alterations.foreach { payload =>
        Given("a payload that crosses the selected candidate, Step or checks")
        When("the shared owner reconstructs it")
        val result = N.observedStateC(_state(), payload, "reference")
        Then("the assigned Validation frontier cannot be replaced")
        result.isSuccess shouldBe false
      }
      Given("otherwise qualified failure facts with no receipt reference")
      When("reconstruction is attempted")
      val missing = N.observedStateC(_state(), _payload(), "")
      Then("no repair is assigned from an unnamed result")
      missing.isSuccess shouldBe false
    }
  }

  "Selected check repair progress" should {
    "retain actual first-batch counts alongside the existing typed failure context and semantic result" in {
      Given("an actual-shaped selected check failure consumed by its owning ordered controller")
      val controller = _take(N.observedStateC(_state(), _payload(), "actual-selected-failure"))
      val request = _request().copy(repairProgress = Some(GoalPhaseRepairProgress.snapshot(controller)))
      When("that assignment crosses the unchanged Work codec and semantic result admission")
      val saved = W.inputCodec.decode(W.inputCodec.encode(request))
      val admitted = W.admitSemanticResultC(request, _result)
      Then("selected progress is read-only context and does not replace issues, checks or semantic completion")
      saved shouldBe Right(request)
      saved.toOption.get.repairProgress shouldBe Some(GoalPhaseRepairProgress.Snapshot(1, 1, 1))
      saved.toOption.get.checkFailure shouldBe request.checkFailure
      admitted shouldBe Consequence.unit
      W.resultCodec.encode(_result).hcursor.downField("payload").downField("repairProgress").focus shouldBe None
      Given("a present invalid assignment snapshot rather than an absent optional context")
      When("normal semantic completion consumes the assignment")
      val invalid = Vector(request.copy(repairProgress = null), request.copy(repairProgress = Some(null)),
        request.copy(repairProgress = Some(GoalPhaseRepairProgress.Snapshot(2, 1, 1))))
        .map(W.admitSemanticResultC(_, _result))
      Then("every invalid progress admission fails before semantic work is accepted")
      invalid.foreach(_.isSuccess shouldBe false)
    }
  }

  "Separate retained check failure work context" should {
    "accept exhausted context only with its matching typed failure facts" in {
      Given("the retained exhausted Step failure and original diff")
      val payload = _payload().copy(outcome = Some("repair-limit-reached"))
      val request = _request(Some(_context(payload)))
      When("that repair request crosses the saved codec and semantic completion boundary")
      val decoded = W.inputCodec.decode(W.inputCodec.encode(request))
      val completed = W.admitSemanticResultC(request, _result)
      Then("the exact exhausted diagnostics remain the repair source without changing schemas")
      decoded shouldBe Right(request)
      completed.isSuccess shouldBe true
      decoded.toOption.get.checkFailure.get.validation shouldBe payload
      Given("the same context with missing typed failure, an old failed outcome or a crossed Step")
      val malformed = payload.copy(receipts = payload.receipts.updated(1, payload.receipts.last.copy(sbt = None)))
      When("context or semantic result admission is attempted")
      Then("the new outcome does not excuse any actual context requirement")
      W.checkFailureContextC(Vector("src/one.scala"), "actual diff", malformed).isSuccess shouldBe false
      W.checkFailureContextC(Vector("src/one.scala"), "actual diff", payload.copy(outcome = Some("failed"))).isSuccess shouldBe false
      W.admitSemanticResultC(request.copy(stepIdentity = Some("another-step")), _result).isSuccess shouldBe false
    }
    "roundtrip old absent and new context requests without changing the saved schema" in {
      Given("an old Request with no new context field and a new failed-check Request")
      val old = _request(None).copy(kind = "ImplementStep", repairDirective = None)
      val fresh = _request()
      When("the existing v2 codec encodes and decodes both")
      val oldwire = W.inputCodec.encode(old)
      val newwire = W.inputCodec.encode(fresh)
      val olddecoded = W.inputCodec.decode(oldwire)
      val newdecoded = W.inputCodec.decode(newwire)
      Then("absent remains absent and actual retained nested facts survive exactly")
      oldwire.hcursor.downField("payload").downField("checkFailure").focus shouldBe None
      oldwire.hcursor.get[String]("schemaVersion").toOption shouldBe Some("sm-workflow.goal-phase-native-work-request.v2")
      olddecoded shouldBe Right(old)
      newdecoded shouldBe Right(fresh)
      W.inputCodec.encode(olddecoded.toOption.get) shouldBe oldwire
      W.inputCodec.encode(newdecoded.toOption.get) shouldBe newwire
    }

    "reject explicit null malformed and invalid new contexts" in {
      Given("a valid new-context Request wire")
      val wire = W.inputCodec.encode(_request())
      val payload = wire.hcursor.downField("payload").focus.get
      val context = payload.hcursor.downField("checkFailure").focus.get
      val invalid = Vector(Json.Null, Json.fromString("not-context"), Json.obj(),
        context.mapObject(_.add("diff", Json.fromString(""))),
        context.mapObject(_.add("changedPaths", Json.arr())),
        context.mapObject(_.add("validation", Json.Null)))
      invalid.foreach { value =>
        Given("the new field explicitly contains null, malformed data or an invalid retained context")
        When("the unchanged saved Request codec decodes that field")
        val result = W.inputCodec.decode(_replace_payload(wire, payload.mapObject(_.add("checkFailure", value))))
        Then("the new field cannot silently become absent or valid")
        result.isLeft shouldBe true
      }
    }

    "project raw diagnostics selected check types and failed candidate without review context" in {
      Given("an assigned failed-check repair with retained changed paths, diff and typed raw receipts")
      val request = _request(Some(_context(_payload(T.Kind.TestOnly))))
      When("the business work view is projected")
      val view = NativeWorkflowOperationOutput.goalWork(request)
      val context = view.checkFailure.get
      Then("the public failed-check context retains actual validation separately from independent review")
      view.review shouldBe None
      view.candidate shouldBe None
      context.changedPaths shouldBe request.checkFailure.get.changedPaths
      context.diff shouldBe request.checkFailure.get.diff
      context.validation.candidate.head shouldBe _candidate.head
      context.validation.candidate.tree shouldBe _candidate.tree
      context.validation.selectedChecks.map(_.kind) shouldBe Vector("compile", "test-only", "test")
      context.validation.checks.map(_.stdout) shouldBe request.checkFailure.get.validation.receipts.map(_.stdout)
      context.validation.checks.last.stderr shouldBe "actual-shaped raw diagnostic"
      context.validation.checks.last.sbt.get.outcome shouldBe "failed"
      context.validation.outcome shouldBe Some("repair-required")
    }

    "require exactly one valid repair source and keep completion semantic only" in {
      val sources = Vector(_request(), _request(None).copy(review = Some(_review)))
      sources.foreach { request =>
        Given("assigned RepairStep with exactly one valid retained review or check failure source")
        When("only semantic completed or decision-needed results are admitted")
        val complete = W.admitSemanticResultC(request, _result)
        val decision = W.admitSemanticResultC(request, _result.copy(outcome = "decision-needed", findings = Vector("Needs direction")))
        Then("both semantic dispositions preserve the existing source obligations")
        complete.isSuccess shouldBe true
        decision.isSuccess shouldBe true
      }
      val invalid = Vector(_request().copy(review = Some(_review)), _request(None),
        _request().copy(checkFailure = Some(_context().copy(diff = ""))),
        _request().copy(stepIdentity = Some("S2")),
        _request().copy(candidate = Some(_candidate)), _request().copy(checksReceipt = Some("old-checks")),
        _request().copy(repairDirective = None),
        _request().copy(kind = "ImplementStep"))
      invalid.foreach { request =>
        Given("both, neither, malformed or mismatched repair sources, stale acceptance facts, or ImplementStep with failure context")
        When("semantic completion is submitted")
        val result = W.admitSemanticResultC(request, _result)
        Then("the assignment cannot bypass its one valid repair source and cleared facts")
        result.isSuccess shouldBe false
      }
      Given("a valid repair assignment with complete freeform summary or decision-needed finding content")
      val longsummary = _result.copy(summary = "x" * 16385)
      val longfinding = _result.copy(outcome = "decision-needed", findings = Vector("x" * 16385))
      When("semantic admission consumes that content without an application text-size ceiling")
      val summaryadmitted = W.admitSemanticResultC(_request(), longsummary)
      val findingadmitted = W.admitSemanticResultC(_request(), longfinding)
      Then("both complete 16385-character values are admitted under their existing semantic dispositions")
      summaryadmitted.isSuccess shouldBe true
      findingadmitted.isSuccess shouldBe true

      val invalidresults = Vector(_result.copy(outcome = "passed"), _result.copy(outcome = "accept"),
        _result.copy(summary = "x\u0000y"),
        _result.copy(findings = Vector("unresolved")),
        _result.copy(outcome = "decision-needed", findings = Vector.fill(129)("finding")))
      invalidresults.foreach { result =>
        Given("a valid repair assignment with a command/review outcome, malformed content or excessive finding count")
        When("result admission consumes that reply")
        val admitted = W.admitSemanticResultC(_request(), result)
        Then("check failure context never grants check, review or malformed-result admission")
        admitted.isSuccess shouldBe false
      }
      Vector(_result.copy(summary = "x" * 16385),
        _result.copy(outcome = "decision-needed", findings = Vector("x" * 16385))).foreach { result =>
        Given("ordinary complete semantic text beyond the removed application byte ceiling")
        When("the same repair-source admission and saved result codec consume the reply")
        val admitted = W.admitSemanticResultC(_request(), result)
        val restored = W.resultCodec.decode(W.resultCodec.encode(result))
        Then("text length alone neither rejects nor truncates an otherwise valid semantic result")
        admitted.isSuccess shouldBe true
        restored shouldBe Right(result)
      }
    }

    "retain acceptance report obligations for either repair source" in {
      Given("a selected Plan with one required Step quality condition")
      val condition = A.EffectiveCondition("behavior", "step", true, "Correct selected behavior", "project")
      val plan = _plan.copy(effectiveAcceptance = Some(A.Effective(None, Vector(condition))))
      val satisfied = A.Report(Vector(A.Observation("behavior", "satisfied", "Selected behavior corrected")), Vector.empty)
      Vector(_request(), _request(None).copy(review = Some(_review))).foreach { source =>
        Given("exactly one valid source and the saved required acceptance boundary")
        val request = source.copy(selectedPlan = plan)
        When("completion omits, fails or satisfies its required report")
        val missing = W.admitSemanticResultC(request, _result)
        val failed = W.admitSemanticResultC(request, _result.copy(acceptance = Some(satisfied.copy(
          conditions = Vector(A.Observation("behavior", "unsatisfied", "Still missing"))))))
        val accepted = W.admitSemanticResultC(request, _result.copy(acceptance = Some(satisfied)))
        Then("only satisfied required observations permit semantic completion")
        missing.isSuccess shouldBe false
        failed.isSuccess shouldBe false
        accepted.isSuccess shouldBe true
      }
    }
  }
}

private[admission] object P34ControlledMetalsFixture extends Matchers {
  def withProgram(plan: Json, root: Path): Json = {
    val fixture = root.resolve("metals-fixture")
    if (!Files.isRegularFile(fixture)) plan else plan.mapObject { fields =>
      val capability = Json.fromString(ScalaMetalsProcess.capability)
      val limits = Json.obj(Vector("launchTimeoutMillis" -> 5000L, "executionTimeoutMillis" -> 70000L,
        "terminationGraceMillis" -> 1000L, "stdinBytes" -> 1048576L, "stdoutBytes" -> 1048576L,
        "stderrBytes" -> 65536L, "argumentCount" -> 16L, "argumentBytes" -> 4096L, "artifactCount" -> 1L,
        "artifactBytes" -> 1L, "workAreaBytes" -> 4194304L).map((key, value) => key -> Json.fromLong(value))*)
      val program = Json.obj("capability" -> capability, "identity" -> Json.fromString("controlled-metals-evidence"),
        "executable" -> Json.fromString(fixture.toString), "fixedArguments" -> Json.arr(),
        "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits, "environment" -> Json.obj(),
        "allowedArtifacts" -> Json.arr(), "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)
      val programs = fields("programs").getOrElse(Json.arr()).asArray.get
      val grants = fields("grants").getOrElse(fail("Process grants absent")).asArray.get.map(_.mapObject { grant =>
        grant.add("capabilities", Json.fromValues(grant("capabilities").flatMap(_.asArray).get :+ capability))
      })
      fields.add("programs", Json.fromValues(programs :+ program)).add("grants", Json.fromValues(grants))
    }
  }

  def configure(root: Path, mode: String): Unit = {
    val executable = root.resolve("metals-fixture")
    Files.writeString(executable, """#!/usr/bin/python3
      |import json, sys
      |request = json.load(sys.stdin)
      |mode = """.stripMargin + Json.fromString(mode).noSpaces + """
      |document = request["document"]
      |uri = document["uri"]
      |point = {"line": 0, "character": 0}
      |replacement = "import nonexistent.fixture.URI\n" if mode == "metals-regression" else "unadmitted replacement"
      |empty = mode == "complete"
      |if mode.startswith("repair-route-matrix-"):
      |    diagnostic = request["diagnostic"]
      |    if "Not found: URI" in diagnostic["message"]:
      |        replacement = "import java.net.URI\n\n"
      |    else:
      |        empty = mode.endswith("-empty")
      |edit = {"range": {"start": point, "end": point}, "newText": replacement}
      |actions = [] if empty else [{"title": "Observed fixture suggestion", "kind": "quickfix",
      |    "edit": {"changes": {uri: [edit]}}}]
      |print(json.dumps({"schemaVersion": "sm-workflow.metals-output.v1",
      |    "serverIdentity": request["serverIdentity"], "status": "completed", "actions": actions}))
      |""".stripMargin)
    executable.toFile.setExecutable(true) shouldBe true
  }
}

/** Real native admission, managed File effects and compiler revalidation on
  * disposable repositories. The bounded provider is specification-owned;
  * these examples make no claim about an external AI or Metals service.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class P34BoundedRepairNativeSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  import scala.language.strictEquality
  import NativeCallerExecutionFixture.take

  private val _source = "src/main/scala/RepairExample.scala"
  private val _original = "object RepairExample { val value: Int = \"bad\" }\n"
  private val _missing_import = "object RepairExample { val uri = URI.create(\"urn:fixture\") }\n"

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    if (Vector("metals-regression-", "shared-definition-").exists(root.getFileName.toString.startsWith)) {
      val build = root.resolve("repository/build.sbt")
      Files.writeString(build, Files.readString(build).replace("2.12.18", "3.3.8"))
    }
  }

  override protected def process_plan(root: Path, scenario: String,
    goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val plan = super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("SBT program entries absent")).mapArray(_.map(_.mapObject(
        _.add("operation", Json.fromString("compile")))))))
    P34ControlledMetalsFixture.withProgram(plan, root)
  }

  "P34 bounded repair through ordinary Advance" should {
    for (mode <- Vector("complete", "regression", "out-of-scope", "concurrent", "interrupted", "metals-regression")) {
      s"preserve exact bytes and single application for $mode" in {
        Given(s"an isolated native Phase with a real Compile and a bounded $mode proposal")
        _scenario(mode)
      }
    }

    "send one shared cause as a definition, a representative use and reported lines, then compile again" in {
      _shared_definition()
    }
  }

  /** The adopted implementation renames a definition that two other files use. */
  private def _shared_definition(): Unit = {
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/p34-bounded-repair").toAbsolutePath)
    val root = Files.createTempDirectory(parent, "shared-definition-").toRealPath()
    val checkout = root.resolve("repository")
    val paths = Vector("Library", "FirstUse", "SecondUse").map(name => s"src/main/scala/$name.scala")
    val marker = "UNRELATED_SOURCE_OUTSIDE_THE_REPAIR_CONTEXT"
    val padding = "// " + marker + "\n" + "// unrelated line\n" * 40
    val sources = Vector(padding + "object Library {\n  def renamed(value: Int): Int = value\n}\n",
      padding + "object FirstUse {\n  val result: Int = Library.original(1)\n}\n",
      padding + "object SecondUse {\n  val result: Int = Library.original(1)\n}\n")
    val input = Public.GoalPhaseStartInput("shared-definition-repair", "sm-workflow")
    val check = N.Check("compile", 1, T.Kind.Compile)
    val normal = ThreeWorkflowNormalHostFixture.definition(root)
    val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
      stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
      phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
    val plan = O.Plan(input.phaseIdentity, "1", input.phaseIdentity, input.repositoryIdentity,
      Vector(O.Step("step-1", "Rename the library operation and its uses", paths, Vector.empty, Vector(check.identity))),
      Vector(check.identity), repairLimit = 4)
    var packets = Vector.empty[(String, Json)]
    val runner = new AiRunner {
      def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
        Consequence.operationInvalid("Unexpected fixture generate")
      def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
        Consequence.operationInvalid("Unexpected fixture chat")
      def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
        val wire = io.circe.parser.parse(req.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor
        val prompt = take(req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
          .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
        def _last_json_(text: String): Json =
          text.linesIterator.toVector.lastOption.flatMap(line => io.circe.parser.parse(line).toOption).getOrElse(Json.Null)
        // The captured dispatch policy wraps the packet in its scope envelope.
        val outer = _last_json_(prompt)
        val packet = outer.hcursor.get[Vector[String]]("content").toOption.flatMap(_.lastOption).fold(outer)(_last_json_)
        packets :+= prompt -> packet
        val ranges = packet.hcursor.get[Vector[Json]]("sourceRanges").getOrElse(Vector.empty)
        val files = ranges.flatMap { row =>
          val range = row.hcursor
          val text = range.get[String]("text").toOption.get
          Option.when(text.contains("Library.original"))(Record.dataAuto("path" -> range.get[String]("path").toOption.get,
            "blob" -> range.get[String]("blob").toOption.get, "firstLine" -> range.get[Int]("firstLine").toOption.get,
            "lastLine" -> range.get[Int]("lastLine").toOption.get, "expected" -> text,
            "replacement" -> text.replace("Library.original", "Library.renamed")))
        }
        val issues = packet.hcursor.get[Vector[Json]]("assignedIssues").getOrElse(Vector.empty)
          .flatMap(_.hcursor.get[String]("identity").toOption).map(identity => Record.dataAuto("issueIdentity" -> identity,
            "disposition" -> "FIXED", "rationale" -> "Both uses follow the renamed definition"))
        val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1",
          "ai.task.id" -> wire.get[String]("id").toOption.get) ++
          wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _) ++
          wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
        // Independent review stays with its caller.
        if (!packet.hcursor.downField("failedCheck").succeeded)
          Consequence.success(AiRecordResponse(Record.empty, None, metadata ++ Map(
            "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted")))
        else Consequence.success(AiRecordResponse(Record.dataAuto("outcome" -> "completed",
          "summary" -> "Updated both uses of the renamed definition", "files" -> files, "issues" -> issues),
          Some("gpt-6-astra"), metadata ++ Map("ai.task.disposition" -> "api-completed",
            "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
            "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8",
            "ai.usage.output_tokens" -> "13", "openai.response_id" -> ("chatcmpl-SharedDefinition" + packets.size))))
      }
    }
    Given("a native Phase whose Step leaves two uses of a renamed definition")
    _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root) +
        (GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision)) { (owner, component, actor, prepare) =>
      val provider = ComponentId("org.example.SharedDefinitionFixture")
      val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
        val created = new AiRunnerSocketSet {}
        component.withPort(Component.Port.input(created).orElse(component.port))
        created
      }
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", provider.name, ComponentInstanceId.default(provider),
          capabilities = Set("textus-ai.generic-dispatch.v1"), isDefault = true))))
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(input, "shared-definition-selection", "shared-definition-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
          take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, plan)))))
      } yield ())
      def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
      val session = read_value[Public.GoalPhaseStartResult](take(_call_("startGoalPhase",
        NativeWorkflowOperationInputFixture.goal(input)))).sessionId
      def _advance_(): Public.GoalPhaseAdvanceResult = read_value[Public.GoalPhaseAdvanceResult](take(
        _call_("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))))
      GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
      GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
      packets = Vector.empty
      val issued = _advance_()
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      // The captured dispatch policy admits only its own implementation role.
      val role = DevelopmentOperationalView.json(issued.work.get.operatingProfile.get).hcursor
        .downField("dispatch").get[String]("role").fold(error => fail(error.message), identity)
      val disposition = issued.issuedWorkContext.get.executionRequirement.getRecord("disposition").get
      val origin = disposition.getString("originContextIdentity").get
      val placement = disposition.getString("placement").get
      val executor = if (placement == "DELEGATED") "shared-definition-implementer" else origin
      val reference = Public.WorkflowArtifactReference("shared-definition-implementation", "1")
      paths.zip(sources).foreach { (path, text) =>
        Files.createDirectories(checkout.resolve(path).getParent)
        Files.writeString(checkout.resolve(path), text, UTF_8)
      }
      val result = Public.GoalPhaseWorkResult("completed", "Specification-owned incomplete rename", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      read_value[Public.GoalPhaseWorkSubmissionResult](take(_call_("submitGoalPhaseWorkResult", List(
        Property("sessionId", session, None), Property("result", result.toRecord(), None),
        Property("resultReference", reference.toRecord(), None),
        Property("executionEvidence", Public.WorkflowExecutionEvidence(Vector(reference), Some(executor), None,
          Some(Public.WorkflowExecutionObservation(placement, origin, executor, role))), None))))).accepted shouldBe true

      When("ordinary Advance compiles, repairs and compiles the Step again")
      var last = _advance_()
      var count = 1
      while (!last.work.map(_.kind).contains("ReviewStep") && count < 8) { last = _advance_(); count += 1 }

      Then("one shared request corrects both uses before the independent review")
      withClue(s"Last result: ${last.kind} ${last.message}; prompts=${packets.map(_._1)}: ") {
        last.work.map(_.kind) shouldBe Some("ReviewStep")
      }
      val shared = packets.filter(_._2.hcursor.downField("failedCheck").downField("compilerCause").succeeded)
      shared.size shouldBe 1
      val cause = shared.head._2.hcursor.downField("failedCheck").downField("compilerCause")
      cause.downField("definition").get[String]("path").toOption shouldBe Some(paths.head)
      cause.downField("sameCause").as[Vector[Json]].map(_.size) shouldBe Right(1)
      shared.head._1 should not include marker
      shared.head._2.hcursor.get[Vector[Json]]("sourceRanges").toOption.get.map(_.hcursor.get[String]("path").toOption.get).toSet shouldBe paths.toSet
      Files.readString(checkout.resolve(paths.head), UTF_8) shouldBe sources.head
      paths.tail.zip(sources.tail).foreach { (path, text) =>
        Files.readString(checkout.resolve(path), UTF_8) shouldBe text.replace("original", "renamed")
      }
    }
  }

  private def _scenario(mode: String): Unit = {
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/p34-bounded-repair").toAbsolutePath)
    val root = Files.createTempDirectory(parent, mode + "-").toRealPath()
    if (Set("complete", "out-of-scope", "metals-regression")(mode)) P34ControlledMetalsFixture.configure(root, mode)
    val checkout = root.resolve("repository")
    val source = checkout.resolve(_source)
    val input = Public.GoalPhaseStartInput("p34-bounded-repair", "sm-workflow")
    val check = N.Check("compile", 1, T.Kind.Compile)
    val normal = ThreeWorkflowNormalHostFixture.definition(root)
    val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = Vector(_source),
      stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
      phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
    val plan = O.Plan("p34-bounded-repair", "1", input.phaseIdentity, input.repositoryIdentity,
      Vector(O.Step("step-1", "Correct only the selected Scala expression", Vector(_source), Vector.empty,
        Vector(check.identity))), Vector(check.identity), repairLimit = 4)
    val replacement = if (Set("regression", "concurrent")(mode)) "\"still-bad\"" else "42"
    val initial = if (mode == "metals-regression") _missing_import else _original
    val patched = initial.replace("\"bad\"", replacement)
    val concurrent = patched + "// concurrent user edit\n"
    var calls = 0
    var admittedchecks = 0
    var interrupted = false
    var conflict = false
    var oldtree = ""
    var toolEvidence = Option.empty[Either[io.circe.DecodingFailure, GoalPhaseNativeWork.RepairToolEvidence]]
    var callerEvidence = Option.empty[GoalPhaseNativeWork.RepairToolEvidence]
    val acknowledgement: String => Consequence[Unit] = point => {
      if (point == "goal-checks-admitted") {
        admittedchecks += 1
        if (mode == "concurrent" && admittedchecks == 2) {
          Files.writeString(source, concurrent, UTF_8)
          conflict = true
        }
      }
      if (mode == "interrupted" && calls == 1 && !interrupted && point == "goal-candidate-prepared:" + _source) {
        interrupted = true
        Consequence.stateConflict("Specification interruption after durable repaired-candidate staging intent")
      } else Consequence.unit
    }
    val providerid = ComponentId("org.example.P34BoundedRepairFixture")
    val runner = new AiRunner {
      def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
        Consequence.operationInvalid("Unexpected fixture generate")
      def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
        Consequence.operationInvalid("Unexpected fixture chat")
      def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
        calls += 1
        val wire = io.circe.parser.parse(req.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor
        val id = wire.get[String]("id").fold(error => fail(error.message), identity)
        val supplier = req.properties.find(_.name == "textus-ai.generic-dispatch.encoder")
          .getOrElse(fail("Missing typed bounded compiler supplier")).value
          .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
        val prompt = take(supplier.get())
        val packet = io.circe.parser.parse(prompt.linesIterator.toVector.last).fold(error => fail(error.message), identity).hcursor
        oldtree = packet.get[String]("candidate").fold(error => fail(error.message), identity)
        toolEvidence = Some(packet.downField("repairToolEvidence").as[GoalPhaseNativeWork.RepairToolEvidence])
        val selected = packet.get[String]("selectedSource").toOption
        val response = if (mode == "metals-regression") Record.dataAuto("path" -> "notes/user.txt") else selected match {
          case Some(_) =>
            val fields = Vector("replacement" -> Json.fromString(replacement)) ++
              Option.when(mode == "out-of-scope")("path" -> Json.fromString("notes/user.txt")).toVector
            NativeCallerExecutionFixture.record(Json.obj(fields*))
          case None =>
            val text = packet.get[String]("source").fold(error => fail(error.message), identity)
            val (line, row) = text.linesIterator.zipWithIndex.find((value, _) => value.contains("\"bad\""))
              .getOrElse(fail("Compiler packet lost the original failing expression"))
            val start = line.indexOf("\"bad\"")
            def _position_(column: Int): Record = Record.dataAuto("line" -> row, "character" -> column)
            Record.dataAuto("candidate" -> oldtree,
              "validationReference" -> packet.get[String]("validationReference").fold(error => fail(error.message), identity),
              "path" -> (if (mode == "out-of-scope") "notes/user.txt" else _source),
              "range" -> Record.dataAuto("start" -> _position_(start), "end" -> _position_(start + 5)),
              "expectedSource" -> "\"bad\"", "replacement" -> replacement)
        }
        val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
          "ai.task.disposition" -> "api-completed", "ai.execution.provider" -> "openai",
          "ai.execution.model" -> "fixture-bounded-model",
          "ai.usage.input_tokens" -> "8", "ai.usage.output_tokens" -> "13", "ai.usage.total_tokens" -> "21",
          "ai.usage.input_tokens_source" -> "observed", "ai.usage.output_tokens_source" -> "observed",
          "ai.usage.total_tokens_source" -> "observed", "ai.provider.http.request-id" -> "req_p34_fixture",
          "ai.usage.reservation_basis" -> "verified-daily-reservation") ++
          wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
        Consequence.success(AiRecordResponse(response, Some("fixture-bounded-model"), metadata))
      }
    }
    _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root),
      goalAcknowledgement = Some(acknowledgement)) {
      (owner, component, actor, prepare) =>
      val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
        val created = new AiRunnerSocketSet {}
        component.withPort(Component.Port.input(created).orElse(component.port))
        created
      }
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", providerid.name, ComponentInstanceId.default(providerid),
          capabilities = Set("textus-ai.generic-dispatch.v1"), isDefault = true))))
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(input, "p34-bounded-selection", "p34-bounded-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
          take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, plan)))))
      } yield ())
      def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A = {
        read_value[A](take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "GoalPhaseService", operation = operation, properties = properties), actor)))
      }
      val started = _invoke_[Public.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
      def _advance_(): Public.GoalPhaseAdvanceResult = _invoke_[Public.GoalPhaseAdvanceResult]("advanceGoalPhase",
        NativeWorkflowOperationInputFixture.advance(started.sessionId))
      def _history_(): Vector[String] = {
        var causes = Vector.empty[String]
        prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map { current =>
          causes = current.history.map(_.causation.value)
          ()
        })
        causes
      }
      def _index_tree_(): String = {
        var observed = ""
        prepare(call => WorkflowManagedProcessExecution.executeGitC(call.core,
          org.goldenport.cncf.processexecution.GitOperation.IndexTree).flatMap(_.valueC).map { tree =>
          observed = tree.value
          ()
        })
        observed
      }
      def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
      GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
      GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
      calls = 0
      _advance_().work.map(_.kind) shouldBe Some("ImplementStep")
      Files.createDirectories(source.getParent)
      Files.writeString(source, initial, UTF_8)
      val result = Public.GoalPhaseWorkResult("completed", "Specification-owned failing source", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      _invoke_[Public.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
        Property("sessionId", started.sessionId, None), Property("result", result.toRecord(), None),
        Property("resultReference", Public.WorkflowArtifactReference("p34-fixture-implementation", "1").toRecord(), None))).accepted shouldBe true
      val unrelated = checkout.resolve("notes/user.txt")
      Files.createDirectories(unrelated.getParent)
      val preserved = Vector[Byte](0, 13, 10, 65, -1)
      Files.write(unrelated, preserved.toArray)
      val sentinel = root.resolve("outside-worktree-sentinel.txt")
      Files.writeString(sentinel, "outside selected worktree remains untouched\n", UTF_8)

      When("ordinary Advance applies the inspected proposal and rechecks its resulting candidate")
      if (mode == "interrupted") {
        val stopped = owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "GoalPhaseService", operation = "advanceGoalPhase",
          properties = NativeWorkflowOperationInputFixture.advance(started.sessionId)), actor)
        stopped.isSuccess shouldBe false
        interrupted shouldBe true
        val durable = _history_()
        durable.last shouldBe "ordered-candidate:stage-intent-0"
        durable.count(_ == DeterministicRepair.applyIntentCause) shouldBe 1
        durable.count(_ == "ordered-deterministic-repair:apply:result") shouldBe 1
        val staged = _index_tree_()
        Then("the retained unknown staging intent and mixed index block replay of the recorded File application")
        for (_ <- 1 to 2) {
          _call_("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(started.sessionId)) match {
            case Consequence.Failure(reason) =>
              reason.toString should include ("Current staging requires the selected paths, indexed prefix, and an unmixed worktree and index")
            case other => fail(s"Expected mixed-index refusal before any replay: $other")
          }
        }
        _history_() shouldBe durable
        _index_tree_() shouldBe staged
        Files.readString(source, UTF_8) shouldBe patched
      } else {
        _advance_()
        val resumed = _advance_()
        callerEvidence = resumed.work.flatMap(_.repairToolEvidence).map(record =>
          NativeCallerExecutionFixture.json(record).as[GoalPhaseNativeWork.RepairToolEvidence]
            .fold(error => fail(error.message), identity))
        val durable = _history_()
        val repeated = _advance_()
        Then("the actual outcome is retained and another Advance neither repeats the proposal nor overwrites unrelated bytes")
        repeated.sessionId shouldBe started.sessionId
        if (mode == "complete") {
          resumed.work.map(_.kind) shouldBe Some("ReviewStep")
          repeated.work.map(_.kind) shouldBe Some("ReviewStep")
          Files.readString(source, UTF_8) shouldBe patched
          admittedchecks shouldBe 2
        } else if (mode == "regression") {
          resumed.work.map(_.kind) shouldBe Some("RepairStep")
          repeated.work shouldBe resumed.work
          Files.readString(source, UTF_8) shouldBe _original
          _index_tree_() shouldBe oldtree
          durable.count(_ == DeterministicRepair.rollbackIntentCause) shouldBe 1
          admittedchecks shouldBe 2
        } else if (mode == "concurrent") {
          conflict shouldBe true
          resumed.kind shouldBe "Wait"
          repeated.kind shouldBe "Wait"
          Files.readString(source, UTF_8) shouldBe concurrent
          durable.count(_ == DeterministicRepair.rollbackIntentCause) shouldBe 1
        } else if (mode == "metals-regression") {
          resumed.work.map(_.kind) shouldBe Some("RepairStep")
          repeated.work shouldBe resumed.work
          Files.readString(source, UTF_8) shouldBe initial
          _index_tree_() shouldBe oldtree
          durable.count(_ == DeterministicRepair.rollbackIntentCause) shouldBe 1
          admittedchecks shouldBe 2
        } else {
          resumed.work.map(_.kind) shouldBe Some("RepairStep")
          repeated.work shouldBe resumed.work
          resumed.work.flatMap(_.repairToolEvidence) should not be empty
          Files.readString(source, UTF_8) shouldBe _original
          _index_tree_() shouldBe oldtree
          durable should not contain DeterministicRepair.applyIntentCause
          durable should not contain DeterministicRepair.rollbackIntentCause
        }
        _history_().count(_ == DeterministicRepair.applyIntentCause) shouldBe
          (if (mode == "out-of-scope") 0 else 1)
        _history_().count(_ == DeterministicRepair.rollbackIntentCause) shouldBe
          (if (Set("regression", "concurrent", "metals-regression")(mode)) 1 else 0)
      }
      calls shouldBe 1
      val evidence = toolEvidence.getOrElse(fail("Bounded repair did not materialize its tool evidence"))
        .fold(error => fail(s"Bounded repair lost the retained tool observations: ${error.message}"), identity)
      evidence.observations.map(_.reference).distinct shouldBe evidence.observations.map(_.reference)
      all(evidence.observations.map(_.check)) shouldBe check.identity
      val metals = evidence.observations.find(o => o.tool == "metals" && o.diagnostic.exists(_.nonEmpty))
        .getOrElse(fail("The original Metals diagnostic is missing"))
      if (mode == "metals-regression") {
        callerEvidence.exists(java.util.Objects.equals(_, evidence)) shouldBe true
        evidence.candidate should not be oldtree
        val failed = metals.revalidation.getOrElse(fail("Failed Metals revalidation was lost"))
        failed.candidate shouldBe evidence.candidate
        failed.validationReference should endWith (":" + check.identity)
        failed.exitCode shouldBe Some(1)
        failed.diagnostic.exists(_.contains("nonexistent")) shouldBe true
        failed.restored shouldBe true
        metals.diagnostic.exists(_.contains("URI")) shouldBe true
        metals.suggestions shouldBe Vector("Observed fixture suggestion")
      } else {
        evidence.candidate shouldBe oldtree
        evidence.observations.exists(o => o.tool == "scalafix" && o.outcome == "skipped" &&
          o.reason.exists(_.contains("diagnostic-not-applicable"))) shouldBe true
        if (Set("complete", "out-of-scope")(mode)) {
          metals.outcome shouldBe "no-action"
          metals.suggestions shouldBe (if (mode == "complete") Vector.empty else Vector("Observed fixture suggestion"))
        }
        if (mode == "out-of-scope") callerEvidence.exists(java.util.Objects.equals(_, evidence)) shouldBe true
        if (mode == "regression") {
          val superseded = evidence.observations.map(_.reference).toSet
          callerEvidence.toVector.flatMap(_.observations).exists(o => superseded(o.reference)) shouldBe false
        }
      }
      Files.readAllBytes(unrelated).toVector shouldBe preserved
      Files.readString(sentinel, UTF_8) shouldBe "outside selected worktree remains untouched\n"
    }
  }
}

/** Explicit disposable-worktree qualification. Run only with the fixture manifest. */
@org.scalatest.DoNotDiscover
@org.scalatest.tags.Slow
final class P34CompilerEvidenceLiveSpec extends AnyWordSpec with Matchers {
  "P34 compiler evidence consumer" should {
    "retain the original failed process and compare it with real BSP for both Scala versions and source sets" in {
      import java.nio.charset.StandardCharsets.UTF_8
      import java.nio.file.{Files, Paths, LinkOption}
      import scala.jdk.CollectionConverters.*
      import scala.util.Using
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.unitofwork.{UnitOfWork, UnitOfWorkInterpreter, UnitOfWorkOp}
      import org.goldenport.cncf.workspace.*

      val manifestPath = Paths.get(sys.env.getOrElse("SM_P34_COMPILER_EVIDENCE_FIXTURE", fail("SM_P34_COMPILER_EVIDENCE_FIXTURE is required")))
      manifestPath.isAbsolute shouldBe true
      val manifest = io.circe.parser.parse(Files.readString(manifestPath)).toOption.get.hcursor
      val artifact = manifest.downField("cncfArtifact")
      val artifactPath = Paths.get(classOf[SbtCompilerEvidence].getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath()
      Files.isRegularFile(artifactPath) shouldBe true
      val artifactHash = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(artifactPath)).map(b => f"${b & 0xff}%02x").mkString
      artifactHash shouldBe artifact.get[String]("sha256").toOption.get
      val planText = Files.readString(Paths.get(manifest.get[String]("plan").toOption.get))
      val plan = io.circe.parser.parse(planText).toOption.get.hcursor
      val workspaceRows = plan.get[Vector[Json]]("workspaces").toOption.get
      def rootFor(id: WorkspaceId) = Paths.get(workspaceRows.find(_.hcursor.get[String]("identity").contains(id.value)).get.hcursor.get[String]("root").toOption.get).toRealPath()
      val ids = manifest.get[Vector[String]]("workspaceIds").toOption.get.map(WorkspaceId.parseC(_).toOption.get)
      ids.size shouldBe 2
      val aliases = manifest.get[Map[String, String]]("validationWorkspaceAliases").toOption.get
      val roots = ids.map(rootFor)
      aliases.foreach { case (source, alias) =>
        val original = WorkspaceId.parseC(source).toOption.get
        val other = WorkspaceId.parseC(alias).toOption.get
        rootFor(original) shouldBe rootFor(other)
      }
      val target = Paths.get("target").toAbsolutePath.toRealPath()
      roots.foreach { root =>
        root.startsWith(target) shouldBe true
        Files.readString(root.resolve(".cncf-scala-tool-fixture")).trim shouldBe "CNCF-P34-HARMLESS"
        Files.isRegularFile(root.resolve(".git")) shouldBe true
      }
      roots.distinct.size shouldBe 2
      val base = Files.createTempDirectory(Files.createDirectories(target.resolve("p34-compiler-consumer")), "run-")
      P34CompilerEvidenceFixture.withFixtureCore(base, planText) { core =>
      val context = core.executionContext
      def run[A](operation: UnitOfWorkOp[A]): A = {
        val uow = new UnitOfWork(context)
        try {
            val interpreted = new UnitOfWorkInterpreter(uow).interpret(operation)
            interpreted.toOption.getOrElse(fail("Typed operation failed: " + operation + "; result: " + interpreted))
          }
        finally uow.dispose()
      }
      val rows = scala.collection.mutable.ArrayBuffer.empty[Json]
      try {
        val cases = manifest.get[Vector[Json]]("cases").toOption.get.filterNot(_.hcursor.get[Boolean]("buildFailure").toOption.contains(true))
        cases.size should be >= 4
        cases.zipWithIndex.foreach { case (entry, index) =>
          val row = entry.hcursor
          val wi = row.get[Int]("workspaceIndex").toOption.getOrElse(0)
          val root = roots(wi)
          val id = ids(wi)
          val path = root.resolve(row.get[String]("source").toOption.get).normalize
          path.startsWith(root) shouldBe true
          val operation = SbtOperation.valueOf(row.get[String]("operation").toOption.get)
          val kind = if (operation == SbtOperation.Compile) T.Kind.Compile else T.Kind.TestCompile
          val output = row.get[String]("coldClassesDirectory").toOption.map { relative =>
            val path = root.resolve(relative).normalize
            path.startsWith(root) shouldBe true
            path.getFileName.toString shouldBe "test-classes"
            root.relativize(path).iterator.asScala.exists(_.toString == "target") shouldBe true
            var current = root
            root.relativize(path).iterator.asScala.foreach { name => current = current.resolve(name); Files.isSymbolicLink(current) shouldBe false }
            path
          }
          val original = Files.readAllBytes(path)
          val backup = base.resolve("output-" + index)
          var parked = false
          var cold = false
          try {
            output.foreach { p =>
              if (Files.exists(p, LinkOption.NOFOLLOW_LINKS)) { Files.move(p, backup); parked = true }
              Files.notExists(p, LinkOption.NOFOLLOW_LINKS) shouldBe true
              cold = true
            }
            Files.write(path, original ++ "\nobject P34CompilerEvidenceFailure { val value: Int = \"not-an-int\" }\n".getBytes(UTF_8))
            val validationId = WorkspaceId.parseC(aliases.getOrElse(id.value, id.value)).toOption.get
            val target = SbtTarget(validationId, compilerEvidenceRequested = true)
            val attempt = run(UnitOfWorkOp.SbtExecAttempt(target, operation))
            val check = N.Check("compile", 1, kind, managedWorkspace = Some(validationId.value))
            val candidate = O.Snapshot("a" * 40, "b" * 40)
            val initial = N.Payload("12", "S1", candidate, Vector(check), Vector.empty, None)
            val retained = N.attemptPayloadC(initial, check, 0, attempt).toOption.get
            val decoded = N.codec.decode(N.codec.encode(retained)).toOption.get
            decoded.compilerEvidence.size shouldBe 1
            val evidence = SbtCompilerEvidence.decodeRetainedC(decoded.compilerEvidence.head.sidecar,
              decoded.receipts.head.processObservation.get).toOption.get
            evidence.disposition shouldBe SbtCompilerEvidenceDisposition.Authoritative
            val ref = run(UnitOfWorkOp.ScalaToolBind(ScalaToolWorkspaceTarget(id, candidate.tree)))
            val relative = WorkspaceRelativePath.parseC(root.relativize(path).toString).toOption.get
            val discovery = run(UnitOfWorkOp.ScalaToolExecAttempt(ScalaToolBspDiscoveryTarget(ref,
              manifest.get[String]("profile").toOption.get, relative), ScalaToolOperation.BspTargetDiscovery)) match {
              case ScalaToolExecutionAttempt.Observed(value) => value.targetDiscovery.get
              case other => fail("BSP discovery did not return: " + other)
            }
            val uri = path.toUri.toString
            val doc = DeterministicRepair.Document(uri, "1", 1, Files.readString(path))
            val diagnostic = evidence.diagnostics.find(_.source.path == path.toRealPath().toString).get
            val point = DeterministicRepair.Position(diagnostic.line.get - 1, 0)
            val selected = DeterministicRepair.Diagnostic("scala-compiler", uri, "1", 1, "compiler-error",
              DeterministicRepair.Range(point, point), diagnostic.message)
            val material = DeterministicRepair.CompilerMaterial("fixture", "1", candidate.tree, "12:compile",
              relative.value, id.value, doc, selected)
            val comparison = ScalaMetalsProcess.compilerBspBinding(core, decoded, "compile", material, id, discovery)
            comparison.nonEmpty shouldBe true
            ScalaMetalsProcess.compilerBspBinding(core, decoded, "compile", material, ids(1 - wi), discovery) shouldBe None
            val build = root.resolve("build.sbt")
            val priorBuild = Files.readAllBytes(build)
            try {
              Files.write(build, priorBuild ++ "\n// changed input control\n".getBytes(UTF_8))
              ScalaMetalsProcess.compilerBspBinding(core, decoded, "compile", material, id, discovery) shouldBe None
            } finally Files.write(build, priorBuild)
            Files.write(path, original)
            ScalaMetalsProcess.compilerBspBinding(core, decoded, "compile", material, id, discovery) shouldBe None
            N.codec.decode(N.codec.encode(decoded)) shouldBe Right(decoded)
            rows += Json.obj("case" -> entry, "comparison" -> Json.fromString(comparison.get),
              "compilerEvidence" -> io.circe.parser.parse(decoded.compilerEvidence.head.sidecar).toOption.get,
              "nativeProcess" -> WorkflowSbtCapture.encode(decoded.receipts.head.processObservation.get),
              "bspTarget" -> Json.fromString(discovery.candidates.head.buildTargetUri),
              "bspOptions" -> Json.arr(discovery.candidates.head.compilerOptions.map(Json.fromString)*),
              "bspClasspath" -> Json.arr(discovery.candidates.head.classpath.map(Json.fromString)*))
          } finally {
            try Files.write(path, original)
            finally if (cold || parked) output.foreach { p =>
              if (Files.exists(p, LinkOption.NOFOLLOW_LINKS)) Using.resource(Files.walk(p)) { stream =>
                stream.iterator.asScala.toVector.sortBy(_.getNameCount).reverse.foreach(Files.delete(_))
              }
              if (parked) Files.move(backup, p)
            }
          }
        }
        Vector("unbound/Detached.scala" -> ScalaToolBspDiscoveryDisposition.Absent,
          "shared/Shared.scala" -> ScalaToolBspDiscoveryDisposition.Ambiguous).foreach { case (path, expected) =>
          val ref = run(UnitOfWorkOp.ScalaToolBind(ScalaToolWorkspaceTarget(ids.head, "c" * 40)))
          val source = WorkspaceRelativePath.parseC(path).toOption.get
          val result = run(UnitOfWorkOp.ScalaToolExecAttempt(ScalaToolBspDiscoveryTarget(ref,
            manifest.get[String]("profile").toOption.get, source), ScalaToolOperation.BspTargetDiscovery)) match {
            case ScalaToolExecutionAttempt.Observed(value) => value.targetDiscovery.get
            case other => fail("Unselected BSP case did not return: " + other)
          }
          result.disposition shouldBe expected
          result.selection shouldBe None
          rows += Json.obj("source" -> Json.fromString(path), "disposition" -> Json.fromString(result.disposition.toString),
            "targets" -> Json.arr(result.candidates.map(c => Json.fromString(c.buildTargetUri))*) )
        }
      } finally {
        Files.writeString(base.resolve("evidence.json"), Json.obj("cases" -> Json.arr(rows.toVector*),
          "cncfCodeSource" -> Json.fromString(artifactPath.toString), "cncfSha256" -> Json.fromString(artifactHash)).spaces2)
      }
      }
    }
  }

}

private[admission] object P34CompilerEvidenceFixture {
  def withFixtureCore[A](root: java.nio.file.Path, planText: String)(task: org.goldenport.cncf.action.ActionCall.Core => A): A = {
    import cats.data.NonEmptyVector
    import java.nio.file.Files
    import org.goldenport.Consequence
    import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
    import org.goldenport.cncf.bootstrap.BootstrapConfig
    import org.goldenport.cncf.cli.CncfRuntime
    import org.goldenport.cncf.component.{ComponentCreate, ComponentDescriptor, ComponentInstanceMetadata, ComponentOrigin}
    import org.goldenport.cncf.context.ExecutionContext
    import org.goldenport.cncf.security.IngressSecurityResolver
    import org.goldenport.cncf.subsystem.SubsystemExecutionProfile
    import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
    import org.goldenport.protocol.Request
    import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
    import org.goldenport.protocol.spec as spec
    import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
    val directory = Files.createDirectories(root.resolve(".textus"))
    Files.writeString(directory.resolve("config.json"), Json.obj(
      "textus.subsystem.process-execution.plan" -> Json.fromString(planText),
      "textus.subsystem.user-mode" -> Json.fromString("standalone")).noSpaces)
    Files.writeString(directory.resolve("assembly.yaml"), """subsystem: p34-compiler-fixture
      |components: []
      |security:
      |  authentication:
      |    convention: enabled
      |    fallback_privilege: disabled
      |    local_subject:
      |      id: participant
      |      roles: [user]
      |      capabilities: [user]
      |      security_level: user
      |config:
      |  textus.subsystem.user-mode: standalone
      |""".stripMargin)
    Files.writeString(directory.resolve("test.yaml"), """kind: test-descriptor
      |execution:
      |  profile: controlled
      |  key: p34-compiler-fixture
      |  time:
      |    mode: manual
      |    start-at: '2026-10-15T00:00:00Z'
      |  random:
      |    mode: seeded
      |    seed: p34-compiler-fixture
      |  ids:
      |    mode: deterministic
      |  scheduler:
      |    mode: manual
      |  ordering:
      |    mode: deterministic
      |""".stripMargin)
    val home = Files.createTempDirectory(root, "home-")
    val runtime = new CncfRuntime()
    val handle = try runtime.initializeHandle(BootstrapConfig(cwd = root, args = Array(
      s"--textus.assembly.descriptor=${directory.resolve("assembly.yaml")}",
      s"--textus.test.descriptor=${directory.resolve("test.yaml")}",
      s"--textus.test.home.path=$home", "--textus.test.home.inherit.runtime=false"))).toOption.get
      catch { case error: Throwable => runtime.closeEmbedding(); throw error }
    try {
      val owner = RuntimeBindingAdmissionFixture.admit(handle.subsystem)
      var result = Option.empty[scala.util.Try[A]]
      val probe = new spec.OperationDefinition {
        val specification = spec.OperationDefinition.Specification(name = "p34Probe",
          request = spec.RequestDefinition.empty, response = spec.ResponseDefinition.void)
        def createOperationRequest(requestInput: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
          val request = requestInput
          override def commandExecutionMode = CommandExecutionMode.Sync
          def createCall(callCore: ActionCall.Core): ActionCall = new ProcedureActionCall {
            val core = callCore
            def execute(): Consequence[OperationResponse] = {
              result = Some(scala.util.Try(task(core)))
              Consequence.success(OperationResponse.Scalar("p34-compiler-fixture"))
            }
          }
        })
      }
      val factory = new SmWorkflowConfiguredComponentFactory(Vector(WorkflowArtifactBudget.maxBytes), Vector.empty,
        (_, _, _) => Consequence.success(Vector(spec.ServiceDefinition("P34Fixture",
          spec.OperationDefinitionGroup(NonEmptyVector.of(probe)))))).primaryFactory
      val id = SmWorkflowComponent.componentId
      val component = factory.createPrimaryC(ComponentCreate(owner, ComponentOrigin.Builtin,
        Vector(ComponentDescriptor(name = Some(id.name), componentName = Some(id.name),
          version = Some("0.1.0-SNAPSHOT"), schemaVersion = Some(3), componentId = Some(id))))
        .withInstanceMetadata(ComponentInstanceMetadata(id.name, "p34-compiler-fixture", componentId = Some(id)))).toOption.get
      owner.add(component)
      val authenticated = IngressSecurityResolver.resolve(SubsystemExecutionProfile.Fixed,
        component.logic.executionContext(), Map.empty).toOption.get.executionContext
      val actor = ExecutionContext.withFrameworkCallTreeEnabled(authenticated, true)
      val response = owner.executeOperationResponseInContext(Request.of(component = component.name,
        service = "P34Fixture", operation = "p34Probe"), actor)
      result.foreach(_.get)
      response.toOption.getOrElse(throw new IllegalStateException("P34 fixture operation failed: " + response))
      result.getOrElse(throw new IllegalStateException("P34 fixture operation did not execute")).get
    } finally handle.close()
  }
}

/** Explicit real-project consumer qualification; does not close a native Phase. */
@org.scalatest.DoNotDiscover
@org.scalatest.tags.Slow
final class P34MetalsRepairLiveSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "P34 project-aware Metals consumer" should {
    "apply a verified cross-module missing import, observe it once and recompile the exact resulting bytes" in {
      import java.nio.charset.StandardCharsets.UTF_8
      import java.nio.file.{Files, Path, Paths, LinkOption}
      import scala.jdk.CollectionConverters.*
      import scala.util.Using
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.unitofwork.{UnitOfWork, UnitOfWorkInterpreter, UnitOfWorkOp}
      import org.goldenport.cncf.workspace.*
      import DeterministicRepair.*

      Given("an explicit disposable two-worktree fixture and the selected published CNCF artifact")
      val manifestpath = Paths.get(sys.env.getOrElse("SM_P34_METALS_REPAIR_FIXTURE", fail("SM_P34_METALS_REPAIR_FIXTURE is required")))
      manifestpath.isAbsolute shouldBe true
      val manifest = io.circe.parser.parse(Files.readString(manifestpath)).toOption.get.hcursor
      val artifactpath = Paths.get(classOf[SbtCompilerEvidence].getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath()
      Files.isRegularFile(artifactpath) shouldBe true
      val artifacthash = _hash(Files.readAllBytes(artifactpath))
      artifacthash shouldBe manifest.downField("cncfArtifact").get[String]("sha256").toOption.get
      val plantext = Files.readString(Paths.get(manifest.get[String]("plan").toOption.get))
      val plan = io.circe.parser.parse(plantext).toOption.get.hcursor
      val ids = manifest.get[Vector[String]]("workspaceIds").toOption.get.map(WorkspaceId.parseC(_).toOption.get)
      ids.size shouldBe 2
      val aliases = manifest.get[Map[String, String]]("validationWorkspaceAliases").toOption.get
      val workspaces = plan.get[Vector[Json]]("workspaces").toOption.get
      val roots = ids.map(id => Paths.get(workspaces.find(_.hcursor.get[String]("identity").contains(id.value))
        .get.hcursor.get[String]("root").toOption.get).toRealPath())
      val target = Paths.get("target").toAbsolutePath.toRealPath()
      roots.distinct.size shouldBe 2
      roots.foreach { root =>
        root.startsWith(target) shouldBe true
        Files.isRegularFile(root.resolve(".git"), LinkOption.NOFOLLOW_LINKS) shouldBe true
        Files.readString(root.resolve(".cncf-scala-tool-fixture")).trim shouldBe "CNCF-P34-HARMLESS"
      }
      val root = roots.head
      val source = manifest.get[String]("source").toOption.get
      val path = root.resolve(source).normalize
      path.startsWith(root) shouldBe true
      val original = Files.readAllBytes(path)
      val controls = roots.map(_inventory)
      val candidate = O.Snapshot(manifest.get[String]("candidateHead").toOption.get,
        manifest.get[String]("candidateTree").toOption.get)
      GitObjectId.parseC(candidate.head).isSuccess shouldBe true
      GitObjectId.parseC(candidate.tree).isSuccess shouldBe true
      val base = Files.createTempDirectory(Files.createDirectories(target.resolve("p34-metals-consumer")), "run-")
      P34CompilerEvidenceFixture.withFixtureCore(base, plantext) { core =>
        def _run_[A](operation: UnitOfWorkOp[A]): A = {
          val uow = new UnitOfWork(core.executionContext)
          try {
            val interpreted = new UnitOfWorkInterpreter(uow).interpret(operation)
            interpreted.toOption.getOrElse(fail("Typed operation failed: " + operation + "; result: " + interpreted))
          }
          finally uow.dispose()
        }
        var retained = Option.empty[ScalaMetalsProcess.Attempt]
        var failedwire = Json.Null
        var passedwire = Json.Null
        try {
          When("the real failed Compile receipt supplies the exact source diagnostic to the production discovery and apply path")
          val validationid = WorkspaceId.parseC(aliases(ids.head.value)).toOption.get
          val compiler = SbtTarget(validationid, compilerEvidenceRequested = true)
          val check = N.Check("compile", 1, T.Kind.Compile, managedWorkspace = Some(validationid.value))
          val initial = N.Payload("11", "S1", candidate, Vector(check), Vector.empty, None)
          val failed = N.attemptPayloadC(initial, check, 0, _run_(UnitOfWorkOp.SbtExecAttempt(compiler, SbtOperation.Compile))).toOption.get
          failed.outcome shouldBe None
          failed.receipts.head.sbt.map(_.outcome) shouldBe Some(T.Outcome.Failed)
          failed.receipts.head.processObservation.map(_.termination) shouldBe Some(ProcessExecutionTermination.Exited(1))
          N.repairable(failed) shouldBe true
          failedwire = N.codec.encode(failed)
          N.codec.decode(failedwire) shouldBe Right(failed)
          failed.compilerEvidence.size shouldBe 1
          val locators = compilerEligibility(failed.copy(outcome = Some("repair-required")))
            .fold(reason => fail("Compiler diagnostic extraction failed: " + reason), identity)
          val locator = locators.find(_.path == path.toRealPath().toString)
            .getOrElse(fail("Expected source-bound compiler error"))
          val message = locator.message
          val point = Position(locator.line - 1, locator.column - 1)
          val document = Document(path.toUri.toString, candidate.tree, 0, new String(original, UTF_8))
          val material = CompilerMaterial("p34-explicit-metals-fixture", "12", candidate.tree, "11:compile", source,
            ids.head.value, document, Diagnostic("scala-compiler", document.uri, candidate.tree, 0, "compiler-error",
              Range(point, point), message))
          ScalaMetalsRepair.productionDiagnostic(material).nonEmpty shouldBe true
          val intent = ScalaMetalsProcess.Attempt(material.session, material.sourceRevision, "S1", material.candidate,
            material.validationReference, None, None, None, None, diagnosticOrdinal = Some(1))
          Files.writeString(base.resolve("explicit-intent.json"), ScalaMetalsProcess.codec.encode(intent).spaces2)
          val result = ScalaMetalsProcess.discoverAndApplyC(core, intent, material, ScalaMetalsRepair.Policy(),
            "explicit-validation:11", "Compile", failed, "compile").toOption.getOrElse(fail("Verified production application failed"))
          retained = Some(result)
          Files.writeString(base.resolve("application.json"), ScalaMetalsProcess.codec.encode(result).spaces2)
          Then("the typed result retains the applied import, diagnostic, original bytes and actual direct process evidence")
          result.outcome shouldBe Some("completed")
          ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(result)) shouldBe Right(result)
          val proposal = ScalaMetalsProcess.verifiedApplied(result).getOrElse(fail("Expected verified already-applied receipt"))
          Files.readString(path) shouldBe proposal.patched
          proposal.patched should include ("import " + manifest.get[String]("expectedImport").toOption.get)
          result.application.get.changes.head.originalBase64 shouldBe Some(java.util.Base64.getEncoder.encodeToString(original))
          result.application.get.changes.head.postSha256 shouldBe Some(_hash(Files.readAllBytes(path)))
          result.application.get.processes should not be empty
          result.discovery.get.receiptBinding shouldBe Some("verified")
          ScalaMetalsProcess.renderRetainedProposal(material, result) shouldBe Some(proposal.patched)
          val beforeobservation = Files.readAllBytes(path).toVector
          DeterministicRepair.observeAppliedC(core, proposal).toOption shouldBe Some("updated")
          DeterministicRepair.observeAppliedC(core, proposal).toOption shouldBe Some("updated")
          Files.readAllBytes(path).toVector shouldBe beforeobservation
          val passed = N.attemptPayloadC(initial, check, 0, _run_(UnitOfWorkOp.SbtExecAttempt(compiler, SbtOperation.Compile))).toOption.get
          passedwire = N.codec.encode(passed)
          passed.outcome shouldBe None
          passed.receipts.head.sbt.map(_.outcome) shouldBe Some(T.Outcome.Succeeded)
          passed.receipts.head.processObservation.map(_.termination) shouldBe Some(ProcessExecutionTermination.Exited(0))
          Files.readString(path) shouldBe proposal.patched
          _inventory(roots(1)) shouldBe controls(1)
          _inventory(root).filterNot(_._1 == source) shouldBe controls.head.filterNot(_._1 == source)
          Files.writeString(path, proposal.patched + "// concurrent fixture edit\n")
          DeterministicRepair.observeAppliedC(core, proposal).toOption shouldBe Some("conflict")
          Files.readString(path) should endWith ("// concurrent fixture edit\n")
        } finally {
          Files.writeString(base.resolve("evidence.json"), Json.obj("failedValidation" -> failedwire,
            "application" -> retained.fold(Json.Null)(ScalaMetalsProcess.codec.encode), "recompile" -> passedwire,
            "cncfCodeSource" -> Json.fromString(artifactpath.toString), "cncfSha256" -> Json.fromString(artifacthash)).spaces2)
          Files.write(path, original)
          _inventory(root) shouldBe controls.head
          _inventory(roots(1)) shouldBe controls(1)
        }
      }
    }
  }

  private def _hash(bytes: Array[Byte]): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(bytes).map(byte => f"${byte & 0xff}%02x").mkString

  private def _inventory(root: java.nio.file.Path): Vector[(String, String)] = {
    import java.nio.file.Files
    import scala.jdk.CollectionConverters.*
    import scala.util.Using
    Using.resource(Files.walk(root)) { paths => paths.iterator.asScala.filter { path =>
      val relative = root.relativize(path)
      Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
        !relative.iterator.asScala.exists(name => Set("target", ".git", ".metals", ".bloop")(name.toString)) &&
        (path.toString.endsWith(".scala") || path.toString.endsWith(".sbt") || path.toString.endsWith("build.properties"))
    }.map(path => root.relativize(path).toString -> _hash(Files.readAllBytes(path))).toVector.sortBy(_._1) }
  }
}

/** Explicit real-project consumer qualification; does not close a native Phase. */
@org.scalatest.DoNotDiscover
@org.scalatest.tags.Slow
final class P34ScalafixRepairLiveSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "P34 project-aware Scalafix consumer" should {
    "replay the archived P117-C2 E172 capture and select only the matching rule in mixed diagnostics" in {
      import DeterministicRepair.*
      Given("the retained actual CNCF compiler failure and an unrelated current unused import")
      val reference = java.nio.file.Path.of(sys.env.getOrElse("SM_P34_E172_RECEIPT", fail("SM_P34_E172_RECEIPT is required")))
      val json = io.circe.parser.parse(java.nio.file.Files.readString(reference)).toOption.get
      val capture = json.hcursor.downField("response").downField("work").downField("check_failure")
        .downField("validation").downField("checks").downArray.get[String]("stdout").toOption.get
      capture should include ("[E172]")
      val row = capture.linesIterator.find(_.startsWith("[error] 65 |")).get.stripPrefix("[error] 65 |")
      val source = "\n" * 64 + row + "\n"
      val document = Document("file:///archived/src/main/scala/FlutterExecution.scala", "b" * 40, 0, source)
      val point = Position(64, 55)
      val material = CompilerMaterial("archive", "12", document.revision, "11:compile", "src/main/scala/FlutterExecution.scala",
        "fixture", document, Diagnostic("scala-compiler", document.uri, document.revision, 0, "compiler-error", Range(point, point), capture))
      val imports = Document("file:///fixture/src/main/scala/Unused.scala", document.revision, 0,
        "import scala.collection.mutable.ArrayBuffer\nobject Unused {}\n")
      val unusedpoint = Position(0, 7)
      val unused = material.copy(path = "src/main/scala/Unused.scala", document = imports,
        diagnostic = Diagnostic("scala-compiler", imports.uri, imports.revision, 0, "compiler-error", Range(unusedpoint, unusedpoint),
          "[error] -- [E198] Unused Symbol Error\n[error] unused import"))
      When("each supported rule evaluates each diagnostic independently")
      val selected = ScalaLintRepair.diagnosticSelections(Vector(1 -> material, 2 -> unused))
      Then("the archived type error skips ProcedureSyntax and cannot become a first-diagnostic fallback")
      selected.filter(_.ordinal == 1).forall(_.replacement.isEmpty) shouldBe true
      selected.find(s => s.ordinal == 1 && s.rule == "ProcedureSyntax").get.reason shouldBe "diagnostic-not-applicable"
      selected.filter(_.replacement.nonEmpty).map(s => s.ordinal -> s.rule) shouldBe Vector(2 -> "RemoveUnused")
      ScalaLintRepair.unusedImportRendered(unused.copy(diagnostic = unused.diagnostic.copy(uri = document.uri))) shouldBe None
      ScalaLintRepair.unusedImportRendered(unused.copy(diagnostic = unused.diagnostic.copy(message = "type mismatch"))) shouldBe None
    }

    "apply configured RemoveUnused with current SemanticDB and recompile while rejecting missing and stale metadata" in {
      import java.nio.charset.StandardCharsets.UTF_8
      import java.nio.file.{Files, Path, Paths, LinkOption}
      import scala.jdk.CollectionConverters.*
      import scala.util.Using
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.unitofwork.{UnitOfWork, UnitOfWorkInterpreter, UnitOfWorkOp}
      import org.goldenport.cncf.workspace.*
      import DeterministicRepair.*

      Given("an explicit disposable two-worktree fixture and the selected published CNCF artifact")
      val manifestpath = Paths.get(sys.env.getOrElse("SM_P34_SCALAFIX_REPAIR_FIXTURE", fail("SM_P34_SCALAFIX_REPAIR_FIXTURE is required")))
      manifestpath.isAbsolute shouldBe true
      val manifest = io.circe.parser.parse(Files.readString(manifestpath)).toOption.get.hcursor
      val artifactpath = Paths.get(classOf[SbtCompilerEvidence].getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath()
      Files.isRegularFile(artifactpath) shouldBe true
      val artifacthash = _hash(Files.readAllBytes(artifactpath))
      artifacthash shouldBe manifest.downField("cncfArtifact").get[String]("sha256").toOption.get
      val plantext = Files.readString(Paths.get(manifest.get[String]("plan").toOption.get))
      val plan = io.circe.parser.parse(plantext).toOption.get.hcursor
      val ids = manifest.get[Vector[String]]("workspaceIds").toOption.get.map(WorkspaceId.parseC(_).toOption.get)
      ids.size shouldBe 2
      val aliases = manifest.get[Map[String, String]]("validationWorkspaceAliases").toOption.get
      val workspaces = plan.get[Vector[Json]]("workspaces").toOption.get
      val roots = ids.map(id => Paths.get(workspaces.find(_.hcursor.get[String]("identity").contains(id.value))
        .get.hcursor.get[String]("root").toOption.get).toRealPath())
      val target = Paths.get("target").toAbsolutePath.toRealPath()
      roots.distinct.size shouldBe 2
      roots.foreach { root =>
        root.startsWith(target) shouldBe true
        Files.isRegularFile(root.resolve(".git"), LinkOption.NOFOLLOW_LINKS) shouldBe true
        Files.readString(root.resolve(".cncf-scala-tool-fixture")).trim shouldBe "CNCF-P34-HARMLESS"
      }
      val root = roots.head
      val source = manifest.get[String]("source").toOption.get
      val path = root.resolve(source).normalize
      path.startsWith(root) shouldBe true
      val original = Files.readAllBytes(path)
      val controls = roots.map(_inventory)
      val candidate = O.Snapshot(manifest.get[String]("candidateHead").toOption.get,
        manifest.get[String]("candidateTree").toOption.get)
      GitObjectId.parseC(candidate.head).isSuccess shouldBe true
      GitObjectId.parseC(candidate.tree).isSuccess shouldBe true
      val base = Files.createTempDirectory(Files.createDirectories(target.resolve("p34-scalafix-consumer")), "run-")
      P34CompilerEvidenceFixture.withFixtureCore(base, plantext) { core =>
        def _run_[A](operation: UnitOfWorkOp[A]): A = {
          val uow = new UnitOfWork(core.executionContext)
          try {
            val interpreted = new UnitOfWorkInterpreter(uow).interpret(operation)
            interpreted.toOption.getOrElse(fail("Typed operation failed: " + operation + "; result: " + interpreted))
          }
          finally uow.dispose()
        }
        var retained = Option.empty[ScalaMetalsProcess.Attempt]
        var failedwire = Json.Null
        var passedwire = Json.Null
        var warmwire = Json.Null
        var missingwire = Json.Null
        var stalewire = Json.Null
        try {
          When("the real failed Compile receipt supplies the exact source diagnostic to the production discovery and apply path")
          val validationid = WorkspaceId.parseC(aliases(ids.head.value)).toOption.get
          val compiler = SbtTarget(validationid, compilerEvidenceRequested = true)
          val check = N.Check("compile", 1, T.Kind.Compile, managedWorkspace = Some(validationid.value))
          val initial = N.Payload("11", "S1", candidate, Vector(check), Vector.empty, None)
          manifest.get[String]("warmValidationWorkspaceAlias").toOption.foreach { alias =>
            val warmtarget = SbtTarget(WorkspaceId.parseC(alias).toOption.get, compilerEvidenceRequested = true)
            val warmcheck = check.copy(managedWorkspace = Some(alias))
            val warm = N.attemptPayloadC(initial.copy(selected = Vector(warmcheck)), warmcheck, 0,
              _run_(UnitOfWorkOp.SbtExecAttempt(warmtarget, SbtOperation.Compile))).toOption.get
            warmwire = N.codec.encode(warm)
            warm.receipts.head.sbt.map(_.outcome) shouldBe Some(T.Outcome.Succeeded)
            Files.readAllBytes(path).toVector shouldBe original.toVector
          }
          val failed = N.attemptPayloadC(initial, check, 0, _run_(UnitOfWorkOp.SbtExecAttempt(compiler, SbtOperation.Compile))).toOption.get
          failed.outcome shouldBe None
          failed.receipts.head.sbt.map(_.outcome) shouldBe Some(T.Outcome.Failed)
          failed.receipts.head.processObservation.map(_.termination) shouldBe Some(ProcessExecutionTermination.Exited(1))
          N.repairable(failed) shouldBe true
          failedwire = N.codec.encode(failed)
          N.codec.decode(failedwire) shouldBe Right(failed)
          failed.compilerEvidence.size shouldBe 1
          val locators = compilerEligibility(failed.copy(outcome = Some("repair-required")))
            .fold(reason => fail("Compiler diagnostic extraction failed: " + reason), identity)
          val locator = locators.find(_.path == path.toRealPath().toString)
            .getOrElse(fail("Expected source-bound compiler error"))
          val message = locator.message
          val point = Position(locator.line - 1, locator.column - 1)
          val document = Document(path.toUri.toString, candidate.tree, 0, new String(original, UTF_8))
          val material = CompilerMaterial("p34-explicit-scalafix-fixture", "12", candidate.tree, "11:compile", source,
            ids.head.value, document, Diagnostic("scala-compiler", document.uri, candidate.tree, 0, "compiler-error",
              Range(point, point), message))
          message should include ("[E198]")
          message.toLowerCase(java.util.Locale.ROOT) should include ("unused import")
          ScalaLintRepair.unusedImportRendered(material).nonEmpty shouldBe true
          val intent = ScalaMetalsProcess.Attempt(material.session, material.sourceRevision, "S1", material.candidate,
            material.validationReference, None, None, None, None, Some(ScalaMetalsProcess.DiagnosticTool("scalafix-project-aware", "", "", None)), diagnosticOrdinal = Some(1))
          Files.writeString(base.resolve("explicit-intent.json"), ScalaMetalsProcess.codec.encode(intent).spaces2)
          val config = WorkflowScalaLintAction.rewriteEligibilityC(core, root, ids.head.value, "RemoveUnused")
            .fold(reason => fail("Configured RemoveUnused unavailable: " + reason), identity)
          val metadatapath = root.resolve(manifest.get[String]("semanticdbPath").toOption.get)
          config.semanticdbRoots("compile") + "/META-INF/semanticdb/" + source + ".semanticdb" shouldBe
            manifest.get[String]("semanticdbPath").toOption.get
          val metadata = Files.readAllBytes(metadatapath)
          metadata should not be empty
          def _apply_(): ScalaMetalsProcess.Attempt = ScalaMetalsProcess.discoverAndApplyScalafixC(core, intent, material,
            "explicit-validation:11", "Compile", failed, "compile", config).toOption.getOrElse(fail("Production Scalafix attempt failed"))
          Given("missing and stale actual SemanticDB for the same compiler-bound source")
          try {
            Files.delete(metadatapath)
            val missing = _apply_()
            missingwire = ScalaMetalsProcess.codec.encode(missing)
            missing.outcome shouldBe Some("unavailable")
            missing.diagnostic shouldBe Some("semanticdb-unavailable")
            ScalaMetalsProcess.codec.decode(missingwire) shouldBe Right(missing)
            Files.readAllBytes(path).toVector shouldBe original.toVector
            val md5 = java.security.MessageDigest.getInstance("MD5").digest(original).map(b => f"${b & 255}%02x").mkString
            val encoded = new String(metadata, java.nio.charset.StandardCharsets.ISO_8859_1)
            val token = if (encoded.contains(md5)) md5 else md5.toUpperCase(java.util.Locale.ROOT)
            encoded should include (token)
            Files.write(metadatapath, encoded.replace(token, "0" * 32).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1))
            val stale = _apply_()
            stalewire = ScalaMetalsProcess.codec.encode(stale)
            stale.outcome shouldBe Some("failed")
            stale.diagnostic.get should include ("stale-semanticdb-source")
            stale.scalafix.get.changes shouldBe empty
            ScalaMetalsProcess.codec.decode(stalewire) shouldBe Right(stale)
            Files.readAllBytes(path).toVector shouldBe original.toVector
          } finally Files.write(metadatapath, metadata)
          When("the same production route receives the current metadata")
          val result = _apply_()
          retained = Some(result)
          Files.writeString(base.resolve("application.json"), ScalaMetalsProcess.codec.encode(result).spaces2)
          Then("the typed Scalafix result retains the rule, dialect, semantic input, byte effects and actual termination")
          result.outcome shouldBe Some("completed")
          ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(result)) shouldBe Right(result)
          val proposal = ScalaMetalsProcess.verifiedApplied(result).getOrElse(fail("Expected verified already-applied receipt"))
          Files.readString(path) shouldBe proposal.patched
          proposal.patched shouldBe ScalaLintRepair.unusedImportRendered(material).get
          result.application shouldBe None
          result.scalafix.get.invocation.get.rule shouldBe "RemoveUnused"
          result.scalafix.get.invocation.get.termination shouldBe "Exited(0)"
          result.scalafix.get.invocation.get.scalaVersion shouldBe "3.3.8"
          result.scalafix.get.invocation.get.semanticdb.get.path shouldBe manifest.get[String]("semanticdbPath").toOption.get
          result.scalafix.get.changes.head.originalBase64 shouldBe Some(java.util.Base64.getEncoder.encodeToString(original))
          result.scalafix.get.changes.head.postSha256 shouldBe Some(_hash(Files.readAllBytes(path)))
          result.scalafix.get.processes should not be empty
          result.discovery.get.receiptBinding shouldBe Some("verified")
          ScalaMetalsProcess.renderRetainedProposal(material, result) shouldBe Some(proposal.patched)
          val beforeobservation = Files.readAllBytes(path).toVector
          DeterministicRepair.observeAppliedC(core, proposal).toOption shouldBe Some("updated")
          DeterministicRepair.observeAppliedC(core, proposal).toOption shouldBe Some("updated")
          Files.readAllBytes(path).toVector shouldBe beforeobservation
          val passed = N.attemptPayloadC(initial, check, 0, _run_(UnitOfWorkOp.SbtExecAttempt(compiler, SbtOperation.Compile))).toOption.get
          passedwire = N.codec.encode(passed)
          passed.outcome shouldBe None
          passed.receipts.head.sbt.map(_.outcome) shouldBe Some(T.Outcome.Succeeded)
          passed.receipts.head.processObservation.map(_.termination) shouldBe Some(ProcessExecutionTermination.Exited(0))
          Files.readString(path) shouldBe proposal.patched
          _inventory(roots(1)) shouldBe controls(1)
          _inventory(root).filterNot(_._1 == source) shouldBe controls.head.filterNot(_._1 == source)
          Files.writeString(path, proposal.patched + "// concurrent fixture edit\n")
          DeterministicRepair.observeAppliedC(core, proposal).toOption shouldBe Some("conflict")
          Files.readString(path) should endWith ("// concurrent fixture edit\n")
        } finally {
          Files.writeString(base.resolve("evidence.json"), Json.obj("warmValidation" -> warmwire, "missingMetadata" -> missingwire, "staleMetadata" -> stalewire, "failedValidation" -> failedwire,
            "application" -> retained.fold(Json.Null)(ScalaMetalsProcess.codec.encode), "recompile" -> passedwire,
            "cncfCodeSource" -> Json.fromString(artifactpath.toString), "cncfSha256" -> Json.fromString(artifacthash)).spaces2)
          Files.write(path, original)
          _inventory(root) shouldBe controls.head
          _inventory(roots(1)) shouldBe controls(1)
        }
      }
    }
  }

  private def _hash(bytes: Array[Byte]): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(bytes).map(byte => f"${byte & 0xff}%02x").mkString

  private def _inventory(root: java.nio.file.Path): Vector[(String, String)] = {
    import java.nio.file.Files
    import scala.jdk.CollectionConverters.*
    import scala.util.Using
    Using.resource(Files.walk(root)) { paths => paths.iterator.asScala.filter { path =>
      val relative = root.relativize(path)
      Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
        !relative.iterator.asScala.exists(name => Set("target", ".git", ".metals", ".bloop")(name.toString)) &&
        (path.toString.endsWith(".scala") || path.toString.endsWith(".sbt") || path.toString.endsWith("build.properties"))
    }.map(path => root.relativize(path).toString -> _hash(Files.readAllBytes(path))).toVector.sortBy(_._1) }
  }
}
