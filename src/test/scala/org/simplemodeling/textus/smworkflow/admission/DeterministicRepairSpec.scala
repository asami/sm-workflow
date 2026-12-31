package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.WorkflowComponentStorage
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import NativeWorkflowCliFixture as F
import org.goldenport.cncf.processexecution.*
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.admission.DeterministicRepair.*
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class P17MetalsSnapshotRecoverySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "Metals snapshot preflight" should {
    "continue past the exact historical snapshot refusal without redispatching Metals" in {
      Given("the v3 Metals result retained by the old snapshot preflight")
      val raw = parse(
        """{
          |  "schemaVersion": "sm-workflow.scala-metals-attempt.v3",
          |  "payload": {
          |    "session": "legacy-session",
          |    "sourceRevision": "295",
          |    "step": "P17-15",
          |    "candidate": "c591147107f56532a07c71bc7a8912622ca389bd",
          |    "validationReference": "292:test-admission",
          |    "outcome": "unknown",
          |    "diagnostic": "Conclusion(argument.invalid[argument:workspace;policy:scala-tool.execution.snapshot;expected:bounded regular project input without symlinks;actual:unavailable;source:ScalaToolExecution.scala[370,35]])",
          |    "proposal": null,
          |    "process": null,
          |    "diagnosticOrdinal": 1
          |  }
          |}""".stripMargin).fold(error => fail(error.message), identity)
      val retained = ScalaMetalsProcess.codec.decode(raw).fold(fail(_), identity)
      val intent = retained.copy(outcome = None, diagnostic = None)
      val metals = intent.copy(diagnosticOrdinal = Some(2))
      val scalafix = intent.copy(tool = Some(ScalaMetalsProcess.DiagnosticTool("scalafix-procedure-syntax", "", "", None)))

      When("progression evaluates the retained result and the next diagnostic routes")
      val outcome = ScalaMetalsProcess.progressOutcome(retained)

      Then("only progression sees the confirmed pre-start refusal and the original evidence still reads UNKNOWN")
      ScalaMetalsProcess.legacySnapshotNonStart(retained) shouldBe true
      outcome shouldBe Some("unavailable")
      ScalaMetalsProcess.progressOutcome(retained.copy(diagnosticOrdinal = Some(2))) shouldBe Some("unavailable")
      retained.outcome shouldBe Some("unknown")
      ScalaMetalsProcess.codec.encode(retained) shouldBe raw
      ScalaMetalsProcess.permitsAttemptAfter(Some(retained), metals) shouldBe false
      ScalaMetalsProcess.permitsAttemptAfter(Some(retained), scalafix) shouldBe true

      When("a similar diagnostic lacks exact attribution or includes possible execution or application")
      val launched = ScalaMetalsProcess.Observation("TerminationUnconfirmed", "metals", 30L, "", "", false)
      val point = Position(0, 0)
      val diagnostic = Diagnostic("scala-compiler", "file:///work/A.scala", retained.candidate, 0, "compiler-error",
        Range(point, point), "unresolved import")
      val application = ScalaMetalsProcess.ApplicationEvidence(diagnostic, ScalaMetalsRepair.Policy(), Vector.empty,
        Vector.empty, Vector.empty, false, "Unverified", "uncertain", None, Vector.empty, None, false)
      val other = Vector(
        retained.copy(diagnostic = retained.diagnostic.map(_.replace("[370,35]", "[371,35]"))),
        retained.copy(diagnostic = retained.diagnostic.map(_.replace("actual:unavailable", "actual:unknown"))),
        retained.copy(process = Some(launched)),
        retained.copy(application = Some(application)),
        retained.copy(diagnosticOrdinal = None),
        retained.copy(tool = scalafix.tool))

      Then("those results still block progression and an intent without a result stays distinguishable")
      ScalaMetalsProcess.legacySnapshotNonStart(intent) shouldBe false
      ScalaMetalsProcess.progressOutcome(intent) shouldBe None
      ScalaMetalsProcess.permitsAttemptAfter(Some(intent), scalafix) shouldBe false
      other.foreach { value =>
        ScalaMetalsProcess.legacySnapshotNonStart(value) shouldBe false
        ScalaMetalsProcess.progressOutcome(value) shouldBe Some("unknown")
        ScalaMetalsProcess.permitsAttemptAfter(Some(value), scalafix) shouldBe false
      }
    }

    "retain a typed non-start when compiler discovery cannot bind to a validation receipt" in {
      Given("a requested workspace and a compiler diagnostic without its matching failed-check receipt")
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/metals-snapshot-recovery").toAbsolutePath)
      val root = Files.createTempDirectory(parent, "bind-refusal-").toRealPath()
      val workspace = Files.createDirectory(root.resolve("workspace"))
      val path = "src/main/scala/A.scala"
      val file = workspace.resolve(path)
      val source = "object A { val path = Paths.get(\".\") }\n"
      Files.createDirectories(file.getParent)
      Files.writeString(file, source)
      val workspaceid = "metals-snapshot-fixture"
      val plan = Json.obj("schema" -> Json.fromString("cncf.runtime-process-execution.v2"),
        "programs" -> Json.arr(), "grants" -> Json.arr(), "sbtPrograms" -> Json.arr(),
        "workspaces" -> Json.arr(Json.obj("identity" -> Json.fromString(workspaceid),
          "root" -> Json.fromString(workspace.toString))),
        "workspaceGrants" -> Json.arr())
      val candidate = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
      val document = Document(file.toUri.toString, candidate.tree, 0, source)
      val point = Position(0, 22)
      val diagnostic = Diagnostic("scala-compiler", document.uri, document.revision, document.version, "compiler-error",
        Range(point, point), "Not found: Paths")
      val material = CompilerMaterial("snapshot-fixture", "12", candidate.tree, "11:compile", path, workspaceid,
        document, diagnostic)
      val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val validation = GoalPhaseNativeValidation.Payload("11", "S1", candidate, Vector(check), Vector.empty,
        Some("repair-required"))
      val intent = ScalaMetalsProcess.Attempt(material.session, material.sourceRevision, "S1", material.candidate,
        material.validationReference, None, None, None, None, diagnosticOrdinal = Some(1))

      When("the production discovery and application path checks the retained compiler inputs")
      val result = P34CompilerEvidenceFixture.withFixtureCore(root, plan.noSpaces) { core =>
        take(ScalaMetalsProcess.discoverAndApplyC(core, intent, material, ScalaMetalsRepair.Policy(),
          "snapshot-fixture:validation", "Compile", validation, check.identity))
      }

      Then("the missing receipt prevents workspace binding and no process or edit evidence is claimed")
      val reason = result.diagnostic.getOrElse(fail("Missing workspace bind refusal"))
      result.outcome shouldBe Some("unavailable")
      reason should startWith ("bsp-workspace-bind-not-started:")
      reason should include ("Compiler discovery evidence has no matching validation receipt")
      result.process shouldBe None
      result.discovery shouldBe None
      result.application shouldBe None
      result.proposal shouldBe None
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(result)) shouldBe Right(result)
      Files.readString(file) shouldBe source
    }
  }
}

/** Executable specification for bounded diagnostic proposals.
  * @since   Nov. 22, 2026
  *  version Nov. 28, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class DeterministicRepairSpec extends AnyWordSpec with Matchers with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  "Compiler source ownership" should {
    "admit owned module sources without admitting generated or crossed paths" in {
      val root = Path.of("/work/project")
      def locator(path: String) = CompilerLocator("compile", path, 1, 1, "error")
      val main = "module/src/main/scala/Main.scala"
      val test = "module/src/test/scala/Test.scala"
      val generated = "module/target/src/main/scala/Generated.scala"
      compilerOwnedPath(root, locator(root.resolve(main).toString), Set(main)) shouldBe Right(main)
      compilerOwnedPath(root, locator(root.resolve(test).toString), Set(test)) shouldBe Right(test)
      compilerOwnedPath(root, locator(root.resolve(main).toString), Set(test)).isLeft shouldBe true
      compilerOwnedPath(root, locator(root.resolve(generated).toString), Set(generated)).isLeft shouldBe true
      compilerOwnedPath(root, locator("/work/other/" + main), Set(main)).isLeft shouldBe true
    }
  }
  "BSP discovery retention" should {

    "retain an attributed target and preserve historical attempt encoding" in {
      val candidate = "1" * 40
      val hash = "2" * 64
      val initial = ScalaMetalsProcess.Attempt("session", "1", "step", candidate, "17:compile",
        Some("no-action"), None, None, None, diagnosticOrdinal = Some(1))
      val target = ScalaMetalsProcess.DiscoveryTarget("bsp://target", "module", "Main", "3.3.8",
        Vector("-deprecation"), Vector("file:///classpath.jar"))
      val evidence = ScalaMetalsProcess.DiscoveryEvidence("17:compile", "validation:17", "Compile", candidate, "repository",
        hash, "Unique", "bsp-source-membership", "module/src/main/scala/A.scala", "file:///work/A.scala",
        hash, Vector(target), Vector("Exited(0)"), true)
      val withDiscovery = initial.copy(discovery = Some(evidence))
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(withDiscovery)) shouldBe Right(withDiscovery)
      val unbound = withDiscovery.copy(outcome = Some("unavailable"), discovery = Some(evidence.copy(
        bound = false, sourceCandidateMembership = Some(true), receiptBinding = Some("unavailable"))))
      val encodedUnbound = ScalaMetalsProcess.codec.encode(unbound)
      encodedUnbound.hcursor.get[String]("schemaVersion") shouldBe Right("sm-workflow.scala-metals-attempt.v5")
      ScalaMetalsProcess.codec.decode(encodedUnbound) shouldBe Right(unbound)
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(unbound.copy(
        discovery = unbound.discovery.map(_.copy(bound = true))))).isLeft shouldBe true
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(unbound.copy(outcome = Some("no-action")))).isLeft shouldBe true
      ScalaMetalsProcess.codec.encode(initial).hcursor.downField("payload").downField("discovery").focus shouldBe None
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(initial)) shouldBe Right(initial)
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(withDiscovery.copy(
        discovery = Some(evidence.copy(validationReference = "other"))))).isLeft shouldBe true
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(withDiscovery.copy(
        discovery = Some(evidence.copy(checkKind = "unknown"))))).isLeft shouldBe true
    }
    "associate discovery with the executed compiler check when a later check was not executed" in {
      val compile = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val later = GoalPhaseNativeValidation.Check("later", 2, WorkflowSbtValidation.Kind.TestCompile)
      val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), "", "", None, None)
      val payload = GoalPhaseNativeValidation.Payload("1", "step", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40),
        Vector(compile, later), Vector(receipt), Some("repair-required"))
      ScalaMetalsProcess.originatingCheckKind(payload, "compile") shouldBe Some("Compile")
      ScalaMetalsProcess.originatingCheckKind(payload, "later") shouldBe None
    }
  }

  private def _direct_metals_fixture(): (ScalaMetalsProcess.Attempt, CompilerMaterial, ScalaMetalsProcess.ApplicationEvidence) = {
    import ScalaMetalsProcess.*
    val material = _metals_material()
    val hash = GoalPhaseNativeScalaCleanup.hashText(material.document.text)
    val target = DiscoveryTarget("file:///work/#root/Compile", "root", "Main", "2.13.14", Vector.empty, Vector.empty)
    val discovery = DiscoveryEvidence(material.validationReference, "validation:11", "Compile", material.candidate,
      material.workspace, "1" * 64, "Unique", "bsp-source-membership", material.path, material.document.uri,
      hash, Vector(target), Vector("Exited(0)"), true, Some(true), Some("verified"))
    val initial = Attempt(material.session, material.sourceRevision, "S1", material.candidate, material.validationReference,
      None, None, None, None, diagnosticOrdinal = Some(1), discovery = Some(discovery))
    val action = DirectAction("Remove invalid import of 'DoesNotExist'", Some("quickfix"), Vector(DirectEdit(
      material.path, hash, Range(Position(0, 0), Position(1, 0)), "")))
    val effect = FileEffect(material.path, Some(java.util.Base64.getEncoder.encodeToString(material.document.text.getBytes(UTF_8))),
      Some(hash), Some(GoalPhaseNativeScalaCleanup.hashText("object A\n")),
      "--- a/" + material.path + "\n+++ b/" + material.path + "\n@@ -1,2 +1,1 @@\n-import scala.DoesNotExist\n-object A\n+object A\n")
    val input = DirectInput(material.workspace, material.candidate, "/work", "1" * 64, material.path,
      material.document.uri, hash, target)
    val evidence = ApplicationEvidence(material.diagnostic, ScalaMetalsRepair.Policy(), Vector(action), Vector(effect),
      Vector.empty, true, "Proposed", "applied-code-action", Some(input),
      Vector(Observation("Exited(0)", "fixed-metals", 10L, "actual-shaped protocol capture", "", false)), None, false)
    (initial, material, evidence)
  }

  "Direct Metals application" should {
    "bind an already-applied effect to its original diagnostic, action and exact byte images" in {
      Given("an actual-shaped complete direct receipt and the original staged compiler material")
      val (initial, material, evidence) = _direct_metals_fixture()
      When("the production classifier retains and replays that receipt")
      val result = ScalaMetalsProcess.completeDirect(initial, material, evidence)
      val encoded = ScalaMetalsProcess.codec.encode(result)
      Then("the observed patch is reusable as an observation and historical wire formats stay separate")
      result.outcome shouldBe Some("completed")
      result.application.map(_.alreadyApplied) shouldBe Some(true)
      ScalaMetalsProcess.verifiedApplied(result) shouldBe result.proposal
      ScalaMetalsProcess.renderRetainedProposal(material, result) shouldBe Some("object A\n")
      encoded.hcursor.get[String]("schemaVersion") shouldBe Right("sm-workflow.scala-metals-attempt.v6")
      ScalaMetalsProcess.codec.decode(encoded) shouldBe Right(result)
      ScalaMetalsProcess.renderRetainedProposal(material.copy(diagnostic = material.diagnostic.copy(message = "other error")), result) shouldBe None
      ScalaMetalsProcess.renderRetainedProposal(material.copy(workspace = "other-worktree"), result) shouldBe None
    }

    "preserve partial and interrupted changes without authorizing a second application" in {
      Given("a direct effect whose completion, postimage, diagnostic or input binding cannot be verified")
      val (initial, material, evidence) = _direct_metals_fixture()
      val variants = Vector(evidence.copy(complete = false),
        evidence.copy(protocolFailure = Some("shutdown unconfirmed")),
        evidence.copy(changes = evidence.changes.map(_.copy(postSha256 = Some("f" * 64)))),
        evidence.copy(input = evidence.input.map(_.copy(workspace = "other-worktree"))),
        evidence.copy(actions = evidence.actions.map(a => a.copy(edits = a.edits.map(_.copy(sourceSha256 = "f" * 64))))),
        evidence.copy(processes = evidence.processes.map(_.copy(termination = "TimedOut"))),
        evidence.copy(changes = evidence.changes :+ evidence.changes.head.copy(path = "src/main/scala/Other.scala")))
      When("each incomplete effect is classified")
      variants.foreach { observed =>
        val result = ScalaMetalsProcess.completeDirect(initial, material, observed)
        Then("original bytes and observed differences survive while no proposal or redispatch becomes available")
        result.outcome shouldBe Some("unknown")
        result.proposal shouldBe None
        result.application.map(_.changes) shouldBe Some(observed.changes)
        ScalaMetalsProcess.verifiedApplied(result) shouldBe None
        ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(result)) shouldBe Right(result)
      }
    }

    "distinguish empty, ambiguous, advisory, unavailable, timeout and failed observations" in {
      Given("complete zero-effect observations with different tool and process outcomes")
      val (initial, material, evidence) = _direct_metals_fixture()
      val empty = evidence.copy(changes = Vector.empty, disposition = "Empty", actions = Vector.empty)
      val cases = Vector(empty -> "no-action",
        empty.copy(disposition = "Unavailable", actions = evidence.actions ++ evidence.actions) -> "ambiguous",
        empty.copy(disposition = "Unavailable", actions = evidence.actions) -> "advisory",
        empty.copy(disposition = "Unavailable") -> "unavailable",
        empty.copy(disposition = "TimedOut", processes = evidence.processes.map(_.copy(termination = "TimedOut"))) -> "timed-out",
        empty.copy(disposition = "Failed", protocolFailure = Some("protocol rejected")) -> "failed")
      When("the same production classifier evaluates each observation")
      cases.foreach { case (observation, expected) =>
        val result = ScalaMetalsProcess.completeDirect(initial, material, observation)
        Then("its distinct outcome and alternatives remain evidence without an applicable patch")
        result.outcome shouldBe Some(expected)
        result.proposal shouldBe None
        result.application.map(_.alreadyApplied) shouldBe Some(false)
        ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(result)) shouldBe Right(result)
      }
    }

    "reject altered completed receipts and retain the missing type message required by Metals" in {
      Given("a completed direct result and a project-dependent missing-type compiler diagnostic")
      val (initial, material, evidence) = _direct_metals_fixture()
      val result = ScalaMetalsProcess.completeDirect(initial, material, evidence)
      When("a retained completed effect is altered")
      val altered = result.copy(application = result.application.map(a => a.copy(
        changes = a.changes.map(_.copy(originalBase64 = Some("invalid base64"))))))
      Then("the codec rejects its false preimage")
      ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(altered)).isLeft shouldBe true
      val source = "object A { val value: ReceiptLabel = ??? }\n"
      val start = source.indexOf("ReceiptLabel")
      val message = s"[error] -- [E006] Not Found Error: /work/src/main/scala/A.scala:1:$start\n" +
        "[error] 1 |" + source.trim + "\n[error]   |" + (" " * start) + ("^" * "ReceiptLabel".length) +
        "\n[error]   |Not found: type ReceiptLabel"
      val selected = material.copy(document = material.document.copy(text = source),
        diagnostic = material.diagnostic.copy(range = Range(Position(0, start - 1), Position(0, start - 1)), message = message))
      ScalaMetalsRepair.productionDiagnostic(selected).map(_.message) shouldBe Some("Not found: type ReceiptLabel")
    }

    "offer no import when the compiler points at punctuation" in {
      Given("Scala 3 procedure syntax errors whose caret selects one punctuation character")
      val (_, material, _) = _direct_metals_fixture()
      Vector("{", "(", "[", "*", "+", "?", "\\", "|", ")").foreach { token =>
        val source = "  def run " + token + " value\n"
        val column = source.indexOf(token)
        val message = s"[error] -- Error: /work/src/main/scala/A.scala:1:$column \n" +
          "[error] 1 |" + source.stripLineEnd + "\n[error]   |" + (" " * column) + "^" +
          "\n[error]   |Procedure syntax no longer supported; `: Unit =` should be inserted here"
        val selected = material.copy(document = material.document.copy(text = source),
          diagnostic = material.diagnostic.copy(range = Range(Position(0, column - 1), Position(0, column - 1)), message = message))
        When("the missing-import rule reads the character " + token)
        withClue(token) {
          compilerDiagnosticSelection(selected).map(_._2) shouldBe Some(token)
          ScalaMetalsRepair.productionDiagnostic(selected) shouldBe None
        }
      }
      Then("the diagnostic stays available to the other repair rules")
    }

    "decline a compiler diagnostic whose selected text is punctuation" in {
      Given("a procedure-syntax error which the compiler reports at the opening brace")
      val (_, material, _) = _direct_metals_fixture()
      val source = "object A {\n  def run { println(1) }\n}\n"
      val column = "  def run ".length
      val message = s"[error] -- Error: /work/src/main/scala/A.scala:2:$column\n[error] 2 |  def run { println(1) }\n" +
        "[error]   |" + (" " * column) + "^\n[error]   |" + (" " * column) + "Procedure syntax no longer supported"
      val selected = material.copy(document = material.document.copy(text = source),
        diagnostic = material.diagnostic.copy(range = Range(Position(1, column), Position(1, column)), message = message))
      When("the missing-import rule inspects the diagnostic")
      val result = ScalaMetalsRepair.productionDiagnostic(selected)
      Then("it returns no Metals diagnostic instead of failing")
      result shouldBe None
    }
  }
  private val _compiler_path = "src/main/scala/RepairExample.scala"
  private val _bounded_compiler_readback_case =
    "log a bound attempt live, apply an eligible proposal once, and preserve refusals or uncertainty"
  private val _compiler_eligibility_case =
    "separate multiple retained compiler errors from unavailable diagnostic evidence"
  private val _legacy_metals_resume_case =
    "continue the same RepairStep after a historical Metals snapshot non-start"
  private val _readonly_bsp_resume_case =
    "resume an unchanged failed candidate after terminal read-only BSP discovery and retain UNKNOWN"
  private val _legacy_metals_planning_case =
    "preserve a staged repair through later planning commits and validate the repaired candidate"
  private val _local_metals_case =
    "apply the exact subprocess proposal through ordinary Step admission and real Scala 2 and 3 revalidation without AI"
  private val _metals_capture_case =
    "use the admitted finite-input companion with a controlled LSP process and confirmed cleanup"
  private val _installed_scalafix_default_case =
    "run default Scalafix after Metals returns no edit and revalidate a real Scala 3 migration repair"
  private val _early_repair_formatting_case =
    "format the early Metals repair before compiling, testing and reviewing the staged source"
  private val _native_circe_repair_case =
    "revalidate a real compiler correction and restore it after an independent Test failure"
  private val _packaged_metals_case =
    "log the Scala 3 dispatch while Metals runs, repair real Scala 2 and 3 imports, and reject an ineligible action"
  private val _managed_formatter_case =
    "apply packaged defaults with real BSP and CNCF before compiling the same staged candidate"
  private val _managed_formatter_override_case =
    "apply a per-file project override with the default engine and BSP dialect before compiling"
  private val _structural_paired_case =
    "preserve legal Scala 3 leaves while detecting and repairing an indented structural body"
  /** Real build-target discovery depends on programs that the person running the specification registers. */
  private def _target_discovery_programs: Option[Path] =
    sys.env.get("SM_WORKFLOW_SPEC_FORMATTER_PROGRAMS").filter(_.nonEmpty).map(Path.of(_).toRealPath())
  private val _legacy_formatter_unavailable_case =
    "retain an unavailable preview when the legacy formatter has no explicit dialect"

  override def run(testName: Option[String], args: org.scalatest.Args): org.scalatest.Status =
    sys.props.get("smworkflow.spec.deterministicRepairOnly")
      .orElse(sys.env.get("SM_WORKFLOW_SPEC_DETERMINISTIC_REPAIR_ONLY")).filter(_.nonEmpty) match {
      case None => super.run(testName, args)
      case Some("direct-metals") =>
        val selected = testNames.filter(_.startsWith("Direct Metals application should "))
        require(selected.size == 4 && testName.forall(selected.contains), "Select the four direct Metals evidence cases")
        new org.scalatest.CompositeStatus(selected.toVector.sorted.map(name => super.run(Some(name), args)).toSet)
      case Some("bounded-compiler-readback") =>
        val selected = testNames.filter(_.endsWith(_bounded_compiler_readback_case))
        require(selected.size == 1, "bounded-compiler-readback selection requires exactly one registered test")
        require(testName.forall(selected.contains), "supplied test name must match the bounded-compiler-readback selection")
        super.run(selected.headOption, args)
      case Some("metals-two-imports") =>
        val selected = testNames.filter(_.endsWith(_local_metals_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the two-import Metals case")
        super.run(selected.headOption, args)
      case Some("legacy-metals-resume") =>
        val selected = testNames.filter(_.endsWith(_legacy_metals_resume_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the retained Metals continuation case")
        super.run(selected.headOption, args)
      case Some("prepared-metals-resume") =>
        val selected = testNames.filter(_.endsWith("resume a retained terminal setup through one fresh validation of the original primary build"))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the prepared Metals continuation case")
        super.run(selected.headOption, args)
      case Some("readonly-bsp-resume") =>
        val selected = testNames.filter(_.endsWith(_readonly_bsp_resume_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the read-only BSP continuation case")
        super.run(selected.headOption, args)
      case Some("legacy-metals-planning") =>
        val selected = testNames.filter(_.endsWith(_legacy_metals_planning_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the planning continuation case")
        super.run(selected.headOption, args)
      case Some("durable-sbt-compiler") =>
        val endings = Vector(_compiler_eligibility_case, _local_metals_case, _legacy_metals_resume_case,
          _readonly_bsp_resume_case, "project only one exact complete typed compiler failure")
        val selected = testNames.filter(name => endings.exists(name.endsWith))
        require(selected.size == endings.size, "Select the retained compiler diagnostics and continuation cases")
        new org.scalatest.CompositeStatus(selected.toVector.sorted.map(name => super.run(Some(name), args)).toSet)
      case Some(mode @ ("compiler-tool-routing" | "local-tool-expansion" | "metals-observation")) =>
        val routing = Vector(_compiler_eligibility_case, _local_metals_case)
        val expansion = Vector("format a compile-clean candidate (scala3=false, excluded=false)",
          "format a compile-clean candidate (scala3=true, excluded=false)",
          "repair an invalid import, refresh SemanticDB, organize imports, normalize history, and format one candidate")
        val endings = if (mode == "local-tool-expansion") routing ++ expansion
          else if (mode == "metals-observation") routing :+ _metals_capture_case else routing
        val selected = testNames.filter(name => endings.exists(name.endsWith))
        require(selected.size == endings.size, "selected tool routing and cleanup tests must be registered")
        val status = selected.toVector.sorted.map(name => super.run(Some(name), args))
        new org.scalatest.CompositeStatus(status.toSet)
      case Some("installed-scalafix-default") =>
        val selected = testNames.filter(_.endsWith(_installed_scalafix_default_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the installed default Scalafix case")
        super.run(selected.headOption, args)
      case Some("native-circe-repair") =>
        val selected = testNames.filter(_.endsWith(_native_circe_repair_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the native Circe repair case")
        super.run(selected.headOption, args)
      case Some("packaged-fixture-followup") =>
        val expected = Set("The native Circe repair should " + _native_circe_repair_case,
          "Packaged Metals repair should " + _packaged_metals_case)
        val selected = testNames.filter(expected)
        require(selected == expected && testName.forall(selected.contains), "Select the two packaged fixture follow-up cases")
        val status = selected.toVector.sorted.map(name => super.run(Some(name), args))
        new org.scalatest.CompositeStatus(status.toSet)
      case Some("structural-lint-formatter") =>
        val selected = testNames.filter(_.endsWith("format a compile-clean candidate (scala3=true, excluded=false)"))
        require(selected.size == 1, "structural-lint-formatter selection requires exactly one registered test")
        require(testName.forall(selected.contains), "supplied test name must match the structural-lint-formatter selection")
        super.run(selected.headOption, args)
      case Some("p34-05-structural-paired") =>
        val selected = testNames.filter(_.endsWith(_structural_paired_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the paired structural formatter case")
        super.run(selected.headOption, args)
      case Some("p34-05-common-formatting") =>
        val endings = Vector("retry formatting after a syntax repair before reviewing the repaired candidate",
          "format a compile-clean candidate (scala3=false, excluded=false)",
          "format a compile-clean candidate (scala3=true, excluded=false)",
          "format a compile-clean candidate (scala3=false, excluded=true)")
        val selected = testNames.filter(name => endings.exists(name.endsWith))
        require(selected.size == endings.size && testName.forall(selected.contains), "Select the four P34-05 formatter cases")
        new org.scalatest.CompositeStatus(selected.toVector.sorted.map(name => super.run(Some(name), args)).toSet)
      case Some("p34-05-repair-ordering") =>
        val endings = Vector(_early_repair_formatting_case,
          "retry formatting after a syntax repair before reviewing the repaired candidate")
        val selected = testNames.filter(name => endings.exists(name.endsWith))
        require(selected.size == endings.size && testName.forall(selected.contains), "Select the two repair ordering cases")
        new org.scalatest.CompositeStatus(selected.toVector.sorted.map(name => super.run(Some(name), args)).toSet)
      case Some("p34-05-real-managed-formatting") =>
        val selected = testNames.filter(_.endsWith(_managed_formatter_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the managed formatter case")
        super.run(selected.headOption, args)
      case Some("p34-05-managed-override-regression") =>
        val selected = testNames.filter(name => name.endsWith(_managed_formatter_override_case) ||
          name.endsWith("format a compile-clean candidate (scala3=true, excluded=false)"))
        require(selected.size == 2 && testName.forall(selected.contains), "Select the managed override and legacy compatibility cases")
        val results = selected.toVector.sorted.map(name => super.run(Some(name), args))
        new org.scalatest.CompositeStatus(results.toSet)
      case Some("p34-05-legacy-unavailable") =>
        val selected = testNames.filter(_.endsWith(_legacy_formatter_unavailable_case))
        require(selected.size == 1 && testName.forall(selected.contains), "Select the legacy unavailable formatter case")
        super.run(selected.headOption, args)
      case Some(value) =>
        throw new IllegalArgumentException("unsupported smworkflow.spec.deterministicRepairOnly value: " + value)
    }

  private def _install_empty_http_plan(scenario: F.Scenario): Unit = {
    scenario.selectOfflineAiRuntime()
    // The same companion capabilities and profile as the packaged assembly descriptor.
    val assembly = scenario.root.resolve(".textus/assembly.yaml")
    val companion = "    id: AiRuntime\n    version: 0.2.4-SNAPSHOT\n"
    val original = Files.readString(assembly)
    original should include(companion)
    Files.writeString(assembly, original.replace(companion, companion + "    capabilities: [textus-ai.bounded-task.v1, " +
      "textus-ai.bounded-included-task.v1, textus-ai.generic-dispatch.v1, textus-ai.provider-routing.v1, " +
      "textus-ai.codex-caller-selection.v1, textus-ai.claude-structured.v1]\n"))
    val path = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(path)).fold(error => fail(error.message), identity)
    val plan = Json.obj(
      "schema" -> Json.fromString("cncf.runtime-http-execution.v1"),
      "baseUrl" -> Json.fromString("http://127.0.0.1:1/"),
      "limits" -> Json.obj("connectTimeoutMillis" -> Json.fromInt(1000),
        "readTimeoutMillis" -> Json.fromInt(10000), "responseBytes" -> Json.fromLong(1048576L)),
      "grants" -> Json.arr())
    Files.writeString(path, config.mapObject(_.add("textus.subsystem.http-execution.plan", Json.fromString(plan.noSpaces))
      .add("textus.ai.profile", Json.fromString("codex-cli"))
      .add("textus.ai.bounded-task.openai", Json.fromString("false"))
      .add("textus.ai.bounded-task.gemma", Json.fromString("false"))
      .add("textus.ai.bounded-task.local-ollama", Json.fromString("false"))
      .add("textus.ai.bounded-task.ollama", Json.fromString("false"))).spaces2)
  }

  private def _isolated_test_descriptor(scenario: F.Scenario): Path = {
    val descriptor = scenario.root.resolve(".textus/test.yaml")
    Files.writeString(descriptor, """kind: test-descriptor
      |home:
      |  mode: isolated
      |  path: test-home
      |  inherit:
      |    runtime: false
      |    repositories: true
      |    credentials: false
      |    local-data: false
      |""".stripMargin)
    descriptor
  }

  /** Permit the source proof to read the commit, its changes and the staged file. */
  private def _install_source_proof_git(scenario: F.Scenario): Unit = {
    import org.goldenport.cncf.processexecution.GitOperationKind
    val path = scenario.root.resolve(".textus/config.json")
    val key = "textus.subsystem.process-execution.plan"
    val config = parse(Files.readString(path)).fold(error => fail(error.message), identity)
    val plan = parse(config.hcursor.get[String](key).fold(error => fail(error.message), identity))
      .fold(error => fail(error.message), identity)
    def _array_(value: Json, name: String): Vector[Json] =
      value.hcursor.get[Vector[Json]](name).fold(error => fail(error.message), identity)
    val target = org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target(
      Path.of(scenario.host.target.root), "main", "origin", "main", scenario.root.resolve("upstream.git").toString)
    val added = _array_(TypedGitHostPlanFixture.plan(target, kinds = Vector(GitOperationKind.CommitMetadata,
      GitOperationKind.TreeChanges, GitOperationKind.BlobContent)), "gitPrograms")
    val capabilities = added.map(_.hcursor.get[Json]("capability").fold(error => fail(error.message), identity))
    val grants = _array_(plan, "grants").map(grant => grant.mapObject(_.add("capabilities",
      Json.fromValues((_array_(grant, "capabilities") ++ capabilities).distinct))))
    val updated = plan.mapObject(_.add("gitPrograms", Json.fromValues(_array_(plan, "gitPrograms") ++ added))
      .add("grants", Json.fromValues(grants)))
    Files.writeString(path, config.mapObject(_.add(key, Json.fromString(updated.noSpaces))).spaces2)
  }

  private def _formatter_strategy_config(scenario: F.Scenario): Unit = {
    val path = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(path)).fold(error => fail(error.message), identity)
    val parameters = GoalPhaseStrategyCallerFixture.parameters(scenario.root)
    val rootKey = "textus.resource.url.file.roots"
    val roots = (config.hcursor.get[String](rootKey).toOption.toVector.flatMap(_.split(',').toVector) :+
      scenario.root.toAbsolutePath.normalize.toString).distinct.mkString(",")
    val updated = config.mapObject { fields =>
      parameters.foldLeft(fields)((value, entry) => value.add(entry._1, Json.fromString(
        if (entry._1 == rootKey) roots else entry._2)))
    }
    Files.writeString(path, updated.spaces2)
  }

  /** The caller reports the issued placement, its origin and the selected role. */
  private def _fixture_evidence(issued: V.GoalPhaseAdvanceResult, reference: V.WorkflowArtifactReference,
    executor: String): V.WorkflowExecutionEvidence = {
    val requirement = DevelopmentOperationalView.json(issued.issuedWorkContext.getOrElse(fail("Missing issued context"))
      .executionRequirement).hcursor.downField("disposition")
    val profile = issued.work.flatMap(_.operatingProfile).map(DevelopmentOperationalView.json(_)).getOrElse(Json.obj()).hcursor
    val observation = V.WorkflowExecutionObservation(
      requirement.get[String]("placement").toOption.getOrElse(fail("Missing placement")),
      requirement.get[String]("origin_context_identity").orElse(requirement.get[String]("originContextIdentity"))
        .toOption.getOrElse(fail("Missing origin context")),
      executor, profile.downField("dispatch").get[String]("role").toOption.getOrElse("ordinary"))
    V.WorkflowExecutionEvidence(Vector(reference), Some(executor), None, Some(observation))
  }

  private def _fixture_execution(issued: V.GoalPhaseAdvanceResult, reference: V.WorkflowArtifactReference): String =
    NativeCallerExecutionFixture.json(_fixture_evidence(issued, reference, "specification-implementer").toRecord()).noSpaces

  /** Retained stdout of one check, read through the public review excerpt view. */
  private def _review_check_output(scenario: F.Scenario, control: F.Result, check: String): String = {
    val reference = control.business[V.GoalPhaseAdvanceResult].retainedWork.getOrElse(fail("Missing retained review work"))
    Iterator.from(1).map { line =>
      val range = Json.obj("check" -> Json.fromString(check), "stream" -> Json.fromString("stdout"),
        "firstLine" -> Json.fromInt(line), "lastLine" -> Json.fromInt(line)).noSpaces
      scenario.callService("WorkflowRetainedWorkService", "readWorkflowRetainedWork", Vector("--input",
        NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces, "--view", ReviewCheckEvidence.view, "--range", range))
        .business[V.WorkflowRetainedWorkReadResult].response
    }.takeWhile(_.getString("status").contains("available")).flatMap(_.getString("text")).mkString
  }

  /** Diagnostic messages which the failed check gives to its repair worker. */
  private def _failure_messages(failure: V.GoalPhaseNativeValidationView, check: String): Vector[String] =
    failure.diagnostics.map(value => NativeCallerExecutionFixture.json(value).hcursor)
      .filter(_.get[String]("check").toOption.contains(check))
      .flatMap(_.downField("groups").values.toVector.flatten)
      .flatMap(_.hcursor.get[String]("message").toOption)

  private def _formatter_adopt_strategies(scenario: F.Scenario, task: Path): Unit = {
    def normalizeSummary(value: Json): Json =
      GoalPhaseNativeMetadata.normalizePublicJson(value).fold(error => fail(error), identity)
    def normalizeResult(value: V.GoalPhaseAdvanceResult): V.GoalPhaseAdvanceResult =
      value.copy(controlSummary = value.controlSummary.map(summary =>
        GoalPhaseNativeMetadata.record(normalizeSummary(NativeCallerExecutionFixture.json(summary)))))
    def run(operation: String, properties: List[Property]): Consequence[org.goldenport.protocol.operation.OperationResponse] = {
      val input = properties match {
        case List(property) => property.value match {
          case value: V.GoalPhaseStrategicClaimInput => value.toRecord()
          case value: V.GoalPhaseStrategicObservationInput => value.toRecord()
          case _ => return Consequence.stateConflict("Unexpected strategy fixture input")
        }
        case _ => return Consequence.stateConflict("Unexpected strategy fixture properties")
      }
      val result = scenario.call("command", operation,
        Vector("--input", NativeCallerExecutionFixture.json(input).noSpaces))
      if (result.exitCode != 0) Consequence.stateConflict("Strategy fixture operation failed: " + result.invocation.logs.take(4096))
      else {
        val output = parse(Files.readString(result.invocation.stdout)).fold(error => fail(error.message), identity)
        val normalized = if (operation == "reportGoalPhaseStrategicObservation") output.mapObject { fields =>
          Vector("controlSummary", "control_summary").foldLeft(fields) { (current, key) =>
            current(key).fold(current)(summary => current.add(key, normalizeSummary(summary)))
          }
        } else output
        new org.goldenport.record.io.RecordDecoder().json(normalized.noSpaces)
        .map(record => org.goldenport.protocol.operation.OperationResponse.RecordResponse(record))
      }
    }
    GoalPhaseStrategyCallerFixture.adopt(scenario.root, "phase", normalizeResult(scenario.readGoalPhaseResult(scenario.advance(task))))(run)
    GoalPhaseStrategyCallerFixture.adopt(scenario.root, "step", normalizeResult(scenario.readGoalPhaseResult(scenario.advance(task))))(run)
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    if (Files.exists(root.resolve("format-fixture"))) {
      val build = root.resolve("repository/build.sbt")
      if (Files.readString(root.resolve("format-fixture")) == "lint") Files.writeString(build, """scalaVersion := "2.12.18"
        |scalafixScalaBinaryVersion := "2.13"
        |scalafixConfig := sys.props.get("cncf.sbt.lint.input").map { encoded =>
        |  val text = new String(java.util.Base64.getUrlDecoder.decode(encoded), "UTF-8")
        |  val selected = com.typesafe.config.ConfigFactory.parseString(text).getConfig("config")
        |  val destination = target.value / "selected-lint.conf"
        |  IO.write(destination, selected.root.render())
        |  destination
        |}.orElse(Some(baseDirectory.value / ".scalafix.conf"))
        |addCommandAlias("fixCheck", "Compile / scalafix --check")
        |""".stripMargin)
      else if (Files.exists(root.resolve("format-rollback"))) Files.writeString(build, Files.readString(build) + """
        |Compile / compile := {
        |  val result = (Compile / compile).value
        |  if (!IO.read(baseDirectory.value / "src/main/scala/RepairExample.scala").endsWith("\n\n"))
        |    sys.error("Independent fixture revalidation failure after LF correction")
        |  result
        |}
        |""".stripMargin)
    }
    if (Files.exists(root.resolve("scala3-fixture"))) {
      val build = root.resolve("repository/build.sbt")
      Files.writeString(build, Files.readString(build).replace("2.12.18", "3.3.8"))
    }
  }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val plan = super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("sbtPrograms absent")).mapArray(_.map { program =>
        val target = program.hcursor.get[String]("target").toOption.getOrElse(fail("SBT target absent"))
        val operation = if (Files.exists(root.resolve("format-fixture")))
          (goal.stepValidation.checks ++ goal.phaseValidation.checks).find(check => target.endsWith("-" + check.ordinal))
            .map(_.kind.wire).getOrElse("compile") else "compile"
        program.mapObject(_.add("operation", Json.fromString(operation)))
      })))
    val server = root.resolve("metals-fixture-server")
    if (!Files.isRegularFile(server)) plan else {
      val companion = Path.of("scripts/sm-workflow-metals-bridge.py").toRealPath()
      Files.isExecutable(companion) shouldBe true
      val limits = Json.obj(Vector("launchTimeoutMillis" -> 5000L, "executionTimeoutMillis" -> 70000L,
        "terminationGraceMillis" -> 1000L, "stdinBytes" -> 1048576L, "stdoutBytes" -> 1048576L,
        "stderrBytes" -> 65536L, "argumentCount" -> 16L, "argumentBytes" -> 4096L,
        "artifactCount" -> 1L, "artifactBytes" -> 1L, "workAreaBytes" -> 4194304L).map((key, value) => key -> Json.fromLong(value))*)
      val program = Json.obj("capability" -> Json.fromString(ScalaMetalsProcess.capability),
        "identity" -> Json.fromString("controlled-metals-companion"), "executable" -> Json.fromString(companion.toString),
        "fixedArguments" -> Json.arr(),
        "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
        "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin"),
          "SM_WORKFLOW_METALS_SERVER" -> Json.fromString(server.toString),
          "METALS_FIXTURE_TRACE" -> Json.fromString(root.resolve("metals.trace").toString),
          "METALS_FIXTURE_MODE" -> Json.fromString(Files.readString(root.resolve("metals.mode")))),
        "allowedArtifacts" -> Json.arr(), "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)
      val programs = plan.hcursor.get[Vector[Json]]("programs").toOption.getOrElse(Vector.empty)
      val grants = plan.hcursor.get[Vector[Json]]("grants").toOption.getOrElse(fail("grants absent")).map { grant =>
        val capabilities = grant.hcursor.get[Vector[Json]]("capabilities").toOption.getOrElse(fail("capabilities absent"))
        grant.mapObject(_.add("capabilities", Json.fromValues(capabilities :+ Json.fromString(ScalaMetalsProcess.capability))))
      }
      plan.mapObject(_.add("programs", Json.fromValues(programs :+ program)).add("grants", Json.fromValues(grants)))
    }
  }

  private def _format_fixture(lint: Boolean, rollback: Boolean)(body: (Path, () => V.GoalPhaseAdvanceResult,
    (V.GoalPhaseWorkResult, V.GoalPhaseAdvanceResult) => Unit, () => Vector[String]) => Unit): Unit = {
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/format-native").toAbsolutePath),
      (if (lint) "scalafix-" else "terminal-lf-") + (if (rollback) "rollback-" else "pass-")).toRealPath()
    Files.writeString(root.resolve("format-fixture"), if (lint) "lint" else "terminal")
    if (rollback) Files.writeString(root.resolve("format-rollback"), "true")
    val input = V.GoalPhaseStartInput("native-format-fixture", "sm-workflow")
    val checks = if (lint) Vector(GoalPhaseNativeValidation.Check("fix-check", 1, WorkflowSbtValidation.Kind.FixCheck),
      GoalPhaseNativeValidation.Check("compile", 2, WorkflowSbtValidation.Kind.Compile))
      else Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile))
    val paths = Vector(_compiler_path, "project.yaml", ".scalafix.conf", "project/plugins.sbt")
    val normal = ThreeWorkflowNormalHostFixture.definition(root)
    val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
      stepValidation = normal.goal.stepValidation.copy(checks = checks), phaseValidation = normal.goal.phaseValidation.copy(checks = checks)))
    val plan = GoalPhaseOrderedProgression.Plan("fixture-format", "1", input.phaseIdentity, input.repositoryIdentity,
      Vector(GoalPhaseOrderedProgression.Step("step-1", "Apply one bounded Scala source correction", paths, Vector.empty,
        checks.map(_.identity))), checks.map(_.identity), repairLimit = 4)
    // FixCheck is an explicit opt-in; the lint fixture selects it.
    val parameters = GoalPhaseStrategyCallerFixture.parameters(root) ++
      Option.when(lint)(WorkflowFixCheckPolicy.global.name -> "true")
    _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) =>
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(input, "format-selection", "format-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input), selection.participantIdentity),
          Record.data(ProfileSelectionJsonV1.storageField -> take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId, selection.participantIdentity, plan)))))
      } yield ())
      def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A = read_value[A](take(
        owner.executeOperationResponseInContext(Request.of(component = component.name, service = "GoalPhaseService", operation = operation,
          properties = properties), actor)))
      val started = _invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
      def _advance_(): V.GoalPhaseAdvanceResult = _invoke_[V.GoalPhaseAdvanceResult]("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(started.sessionId))
      def _submit_(value: V.GoalPhaseWorkResult, display: V.GoalPhaseAdvanceResult): Unit = {
        var pending = Option.empty[org.goldenport.cncf.workflow.WorkflowProtocolV1.WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        prepare(call => call.goalWorkC(InstanceIdentity(started.sessionId)).map(work => { pending = Some(work); () }))
        val work = pending.getOrElse(fail("format fixture has no actual issued work"))
        val order = work.current.asInstanceOf[org.goldenport.cncf.workflow.WorkflowProtocolV1.WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val reference = org.goldenport.cncf.workflow.ContextReference("format-" + order.continuationId.value, "1")
        val internal = GoalPhaseNativeWork.Result(value.outcome, value.summary, value.findings,
          completionConditions = take(GoalPhaseNativeReviewCompletion.fromPublicConditionsC(value.completionConditions)))
        val evidence = org.goldenport.cncf.workflow.WorkflowProtocolV1.ExecutionEvidence(Vector(reference),
          Some(if (display.work.exists(work => java.util.Objects.equals(work.kind, "ReviewStep"))) "specification-reviewer" else "participant"))
        val result = org.goldenport.cncf.workflow.WorkflowProtocolV1.ContinuationResult(work.handle, order.runId, order.continuationId,
          order.expectedRevision, order.context.snapshot, org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue(
            GoalPhaseNativeWork.resultCodec.typeIdentity, internal), reference, Vector.empty, evidence)
        if (display.work.exists(work => java.util.Objects.equals(work.kind, "ReviewStep"))) prepare(call => for {
          prepared <- org.simplemodeling.textus.smworkflow.preparation.NativeReviewPreparation.goalC(
            display.work.flatMap(_.review).flatMap(_.reviewContext).getOrElse(fail("review context missing")), value, V.WorkflowArtifactReference(reference.identity, reference.revision),
            V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, reference.revision)), evidence.workerIdentity, None, None),
            "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
          _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
        } yield ())
        _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", take(NativeWorkflowOperationInputFixture.submissionC(result))).accepted shouldBe true
      }
      def _history_(): Vector[String] = {
        var causes = Vector.empty[String]
        prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map(current => { causes = current.history.map(_.causation.value); () }))
        causes
      }
      def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
      GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
      GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
      val implementation = _advance_()
      implementation.work.map(_.kind) shouldBe Some("ImplementStep")
      val source = root.resolve("repository").resolve(_compiler_path)
      Files.createDirectories(source.getParent)
      Files.writeString(source, if (lint) (if (rollback) "final object RepairExample {\n  val value: Int = \"broken\"\n}\n" else "final object RepairExample {}\n")
        else "object RepairExample {}\n\n\n")
      Files.writeString(root.resolve("repository/project.yaml"), "validation:\n  metals:\n    enabled: false\n  scalafix:\n    enabled: false\n  sharedScalaLint: true\n")
      Files.writeString(root.resolve("repository/.scalafix.conf"), "rules = []\n\n\n")
      if (lint) {
        val baseline = take(WorkflowScalaLintParameters.resolveSelectionC(org.simplemodeling.scalalint.ScalaLintProfiles.Selection("none", "none"), None)).rules
        Files.writeString(root.resolve("repository/.scalafix.conf"), "rules = [RedundantSyntax]\nRedundantSyntax.finalObject = true\nRedundantSyntax.stringInterpolator = false\n" +
          "sm-workflow.scala-lint.remove-rules = " + Json.fromValues(baseline.map(Json.fromString)).noSpaces + "\n")
        Files.writeString(root.resolve("repository/project/plugins.sbt"), "addSbtPlugin(\"ch.epfl.scala\" % \"sbt-scalafix\" % \"0.12.1\")\n")
      }
      _submit_(V.GoalPhaseWorkResult("completed", "Specification-owned formatting fixture", Vector.empty, None, None, None, None, None,
        None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None), implementation)
      body(source, _advance_, _submit_, _history_)
      if (lint) {
        var issued = Option.empty[GoalPhaseNativeWork.Request]
        prepare(call => call.goalWorkC(InstanceIdentity(started.sessionId)).map { work =>
          val order = work.current.asInstanceOf[org.goldenport.cncf.workflow.WorkflowProtocolV1.WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
          issued = order.input.map(_.value)
          ()
        })
        val request = issued.getOrElse(fail("actual post-repair work was not retained"))
        if (rollback) {
          val failure = request.checkFailure.getOrElse(fail("actual failed revalidation was not retained"))
          val receipts = failure.validation.receipts
          receipts.map(_.identity) shouldBe Vector("fix-check", "compile")
          receipts.head.exitCode shouldBe Some(0)
          receipts.last.exitCode.exists(_ != 0) shouldBe true
          (receipts.last.stdout + receipts.last.stderr) should include("type mismatch")
        } else {
          val checks = request.review.getOrElse(fail("actual revalidation review was not retained")).checks
          checks.map(check => check.identity -> check.exitCode) shouldBe
            Vector("fix-check" -> Some(0), "compile" -> Some(0))
        }
      }
    }
  }

  private def _metals_material(column: Int = 7): CompilerMaterial = {
    val source = "import scala.DoesNotExist\nobject A\n"
    val uri = "file:///work/src/main/scala/A.scala"
    val point = Position(0, column)
    val message = s"[error] /work/src/main/scala/A.scala:1:${column + 1}: object DoesNotExist is not a member of package scala\n" +
      "[error] import scala.DoesNotExist\n[error] " + (" " * column) + "^"
    val document = Document(uri, "a" * 40, 0, source)
    CompilerMaterial("fixture-session", "12", document.revision, "11:compile", "src/main/scala/A.scala",
      "sm-workflow-repository", document, Diagnostic("scala-compiler", uri, document.revision, 0,
        "compiler-error", Range(point, point), message))
  }

  private[admission] val metalsServerSource = """#!/usr/bin/python3
import json, os, sys, time
from pathlib import Path
trace = Path(os.environ["METALS_FIXTURE_TRACE"])
mode = os.environ["METALS_FIXTURE_MODE"]
def log(value):
    with trace.open("a") as stream:
        stream.write(value + "\n")
log("pid:" + str(os.getpid()))
log("cwd:" + str(Path.cwd()))
uri = None
version = None
missing = "DoesNotExist"
while True:
    length = None
    while True:
        line = sys.stdin.buffer.readline()
        if not line:
            sys.exit(0)
        if line == b"\r\n":
            break
        if line.lower().startswith(b"content-length:"):
            length = int(line.split(b":", 1)[1])
    message = json.loads(sys.stdin.buffer.read(length))
    method = message["method"]
    log(method)
    if method == "exit":
        sys.exit(0)
    if method == "textDocument/didOpen":
        document = message["params"]["textDocument"]
        uri, version = document["uri"], document["version"]
        missing = "MissingPackage" if "import MissingPackage.Member" in document["text"] else "DoesNotExist"
        if document["text"] != Path(uri.removeprefix("file://")).read_text():
            sys.exit(2)
    if "id" not in message:
        continue
    if method == "initialize":
        encoding = "utf-8" if mode == "encoding" else "utf-16"
        provider = {"resolveProvider": True} if mode in ("resolve-import", "resolve-import-regress") else True
        result = {"capabilities": {"codeActionProvider": provider, "positionEncoding": encoding}}
    elif method == "shutdown":
        result = None
    elif method == "textDocument/codeAction":
        log("only:" + json.dumps(message["params"]["context"].get("only")))
        if mode in ("long-error", "partial-error"):
            body = json.dumps({"jsonrpc": "2.0", "id": message["id"], "error": {
                "code": -32603, "message": "first line\n" + "x" * 8192 + "\nend",
                "data": {"empty": None, "unrecognized": ["retained", "déjà"]}}}, indent=2).encode()
            frame = b"Content-Length: " + str(len(body)).encode() + b"\r\n\r\n" + body
            if mode == "partial-error":
                frame = frame[:len(frame) // 2]
            log("raw-frame:" + frame.hex())
            sys.stdout.buffer.write(frame)
            sys.stdout.buffer.flush()
            if mode == "partial-error":
                os.close(sys.stdout.fileno())
                time.sleep(5)
            continue
        if mode == "timeout":
            time.sleep(10)
        if mode == "framing":
            sys.stdout.buffer.write(b"Content-Length: 99999999\r\n\r\n")
            sys.stdout.buffer.flush()
            continue
        target = uri if mode != "unowned" else "file:///other.scala"
        if mode in ("original-uri", "original-legacy-uri"):
            target = "file:///work/src/main/scala/A.scala"
        row = message["params"]["range"]["start"]["line"]
        edit = {"range": {"start": {"line": row, "character": 0}, "end": {"line": row + 1, "character": 0}}, "newText": ""}
        action = {"title": "Remove invalid import of '" + missing + "'", "kind": "quickfix",
                  "edit": {"documentChanges": [{"textDocument": {"uri": target, "version": version}, "edits": [edit]}]}}
        if mode in ("refactor", "source"):
            action["kind"] = mode + ".rewrite"
        if mode == "original-legacy-uri":
            action["edit"] = {"changes": {target: [edit]}}
        if mode == "command":
            action["command"] = {"command": "execute-arbitrary"}
        result = [action, action] if mode == "ambiguous" else [action]
        if mode in ("resolve-import", "resolve-import-regress"):
            diagnostic = message["params"]["context"]["diagnostics"][0]["message"]
            log("diagnostic:" + diagnostic)
            imports = {"Not found: Paths": "java.nio.file.Paths", "Not found: URI": "java.net.URI"}
            key = diagnostic.split(" - did you mean ", 1)[0]
            if key in imports and mode == "resolve-import-regress" and trace.read_text().count("codeAction/resolve\n") == 1:
                imports[key] = "nonexistent.fixture." + imports[key].rsplit(".", 1)[-1]
            result = ([{"kind": "quickfix", "title": "Add import", "data": imports[key]}]
                      if key in imports else [])
    elif method == "codeAction/resolve" and mode in ("resolve-import", "resolve-import-regress"):
        result = message["params"]
        position = {"line": 0, "character": 0}
        result["edit"] = {"changes": {uri: [{"range": {"start": position, "end": position},
            "newText": "import " + result["data"] + "\n"}]}}
    else:
        sys.exit(3)
    body = json.dumps({"jsonrpc": "2.0", "id": message["id"], "result": result}).encode()
    sys.stdout.buffer.write(b"Content-Length: " + str(len(body)).encode() + b"\r\n\r\n" + body)
    sys.stdout.buffer.flush()
"""

  "Ordinary formatting repair" should {
    "derive an exact token deletion from real pinned Scalafix and revalidate or roll back through native admission" in {
      Vector(false, true).foreach { rollback =>
        Given("an isolated ordinary Phase using typed FixCheck and sbt-scalafix 0.12.1 RedundantSyntax.finalObject")
        _format_fixture(lint = true, rollback = rollback) { (source, advance, _, history) =>
          val repository = source.getParent.getParent.getParent.getParent
          val separateInput = repository.resolve(".scalafix.conf")
          val originalSeparateInput = Files.readAllBytes(separateInput).toVector
          val sentinel = repository.getParent.resolve("outside-repair-sentinel.txt")
          val sentinelContent = "fixture-owned separate path must remain untouched\n"
          Files.writeString(sentinel, sentinelContent)
          When("ordinary Advance consumes the real check's proposed diff")
          advance()
          val result = advance()
          Then("exactly one checked edit is observed without a compiler provider or semantic repair")
          history().count(value => java.util.Objects.equals(value, DeterministicRepair.applyIntentCause)) shouldBe 1
          history() should not contain ScalaMetalsProcess.intentCause
          history() should not contain "ordered-bounded-compiler:intent"
          if (rollback) {
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.rollbackIntentCause)) shouldBe 1
            Files.readString(source) should include("final object RepairExample")
            result.work.map(_.kind) shouldBe Some("RepairStep")
            val repeated = advance()
            repeated.work shouldBe result.work
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.applyIntentCause)) shouldBe 1
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.rollbackIntentCause)) shouldBe 1
          } else {
            result.work.map(_.kind) shouldBe Some("ReviewStep")
            Files.readString(source) should not include "final object RepairExample"
            Files.readString(source) should endWith("object RepairExample {}\n")
            val repeated = advance()
            repeated.work.map(_.kind) shouldBe Some("ReviewStep")
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.applyIntentCause)) shouldBe 1
          }
          Files.readAllBytes(separateInput).toVector shouldBe originalSeparateInput
          Files.readString(sentinel) shouldBe sentinelContent
        }
      }
    }

    "use one original independent terminal-LF verdict then require fresh checks and an independent review" in {
      Vector(false, true).foreach { rollback =>
        Given("one owned handwritten source and an independently admitted single terminal-LF review finding")
        _format_fixture(lint = false, rollback = rollback) { (source, advance, submit, history) =>
          val review = advance()
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          val conditions = Record.data("kind" -> "terminal-lf", "paths" -> Vector(_compiler_path))
          val verdict = V.GoalPhaseWorkResult("repair", "Remove only the extra terminal LF", Vector("Remove extra terminal LF in " + _compiler_path),
            None, None, None, None, None, None, Some(conditions), None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
          submit(verdict, review)
          When("normal Advance reconstructs the retained verdict and its original passed candidate")
          advance()
          val next = advance()
          Then("the single exact edit uses the normal transaction and cannot bypass revalidation or independent review")
          history().count(value => java.util.Objects.equals(value, DeterministicRepair.applyIntentCause)) shouldBe 1
          if (rollback) {
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.rollbackIntentCause)) shouldBe 1
            Files.readString(source) should endWith("object RepairExample {}\n\n\n")
            next.work.map(_.kind) shouldBe Some("RepairStep")
            val repeated = advance()
            repeated.work shouldBe next.work
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.applyIntentCause)) shouldBe 1
            history().count(value => java.util.Objects.equals(value, DeterministicRepair.rollbackIntentCause)) shouldBe 1
          } else {
            Files.readString(source) should endWith("object RepairExample {}\n")
            Files.readString(source) should not endWith "\n\n"
            next.work.map(_.kind) shouldBe Some("ReviewStep")
          }
        }
      }
    }

    "leave a multi-file terminal-LF review on its ordinary semantic repair path" in {
      Given("an original independent verdict with two owned terminal-LF conditions")
      _format_fixture(lint = false, rollback = false) { (source, advance, submit, history) =>
        val review = advance()
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        val conditions = Record.data("kind" -> "terminal-lf", "paths" -> Vector(_compiler_path, ".scalafix.conf"))
        val verdict = V.GoalPhaseWorkResult("repair", "Remove only the two extra terminal LF sequences",
          Vector("Remove extra terminal LF in " + _compiler_path, "Remove extra terminal LF in .scalafix.conf"),
          None, None, None, None, None, None, Some(conditions), None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        submit(verdict, review)
        When("ordinary Advance encounters the retained multi-file contract")
        val next = advance()
        Then("no single-file shortcut consumes that verdict")
        next.work.map(_.kind) shouldBe Some("RepairStep")
        Files.readString(source) should endWith("object RepairExample {}\n\n\n")
        history() should not contain DeterministicRepair.applyIntentCause
      }
    }

    "refuse clipped, additional, stale or unconfigured lint proposals" in {
      Given("one complete actual-shaped FixCheck capture with the configured allowlisted rule")
      val source = "final object A {}\n"
      val document = Document("file:///work/src/main/scala/A.scala", "b" * 40, 0, source)
      val check = GoalPhaseNativeValidation.Check("fix-check", 1, WorkflowSbtValidation.Kind.FixCheck)
      val input = org.goldenport.cncf.processexecution.SbtLintInput("sm-workflow-shared-scala-lint", "1",
        "{\"rules\":[\"RedundantSyntax\"],\"RedundantSyntax\":{\"finalObject\":true,\"stringInterpolator\":false}," +
          "\"sm-workflow\":{\"scala-lint\":{\"context\":{\"diffBase\":\"" + ("a" * 40) + "\"}}}}")
      val proof = ScalaLintRepair.attest(check.identity, input).getOrElse(fail("configured fixture attestation absent"))
      val diff = "--- /work/src/main/scala/A.scala\n+++ <expected fix>\n@@ -1,1 +1,1 @@\n-final object A {}\n+object A {}\n"
      def _payload_(output: String, clipped: Boolean = false): GoalPhaseNativeValidation.Payload = {
        val bytes = output.getBytes(UTF_8).toVector
        val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1), ProcessExecutionCapture(bytes, bytes.size.toLong, clipped),
          ProcessExecutionCapture(Vector.empty, 0L, false), Vector.empty, 1L, "fixture-fix-check")
        val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), output, "",
          Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
        GoalPhaseNativeValidation.Payload("1", "step-1", GoalPhaseOrderedProgression.Snapshot("a" * 40, document.revision),
          Vector(check), Vector(receipt), Some("repair-required"), lintRepairs = Vector(proof))
      }
      When("the candidate-bound parser admits only the complete single tool correction")
      val finding = ScalaLintRepair.finding(_payload_(diff + "[error] (Compile / scalafix) TestError\n")).getOrElse(fail("fixture diff absent"))
      Then("only the supported final token is removed and uncertain observations stay on ordinary repair")
      ScalaLintRepair.rendered(finding, document) shouldBe Some("object A {}\n")
      ScalaLintRepair.finding(_payload_(diff, clipped = true)) shouldBe None
      ScalaLintRepair.finding(_payload_(diff + diff)) shouldBe None
      ScalaLintRepair.finding(_payload_(diff + "[error] unrelated failure\n")) shouldBe None
      ScalaLintRepair.finding(_payload_(diff).copy(lintRepairs = Vector.empty)) shouldBe None
      ScalaLintRepair.finding(_payload_(diff).copy(lintRepairs = Vector(proof.copy(diffBase = "c" * 40)))) shouldBe None
      ScalaLintRepair.rendered(finding, document.copy(text = "final object B {}\n")) shouldBe None
      ScalaLintRepair.rendered(finding.copy(diff = finding.diff.updated(2, "+object B {}")), document) shouldBe None
      ScalaLintRepair.attest(check.identity, input.copy(configJson = input.configJson.replace("true", "false"))) shouldBe None
      ScalaLintRepair.appendValid(Vector(proof), Vector(proof.copy(recipe = "unregistered")), check.identity) shouldBe false
      val mergeCheck = RepositorySyncNativeMergeValidation.Check(check.identity, 1, check.kind,
        lintPaths = Some(Vector("src/main/scala/A.scala")))
      val mergeReceipt = _payload_(diff).receipts.head.copy(lintAttestation = Some(proof))
      ScalaLintRepair.mergeFinding(mergeReceipt, mergeCheck, "a" * 40) shouldBe Some(finding)
      ScalaLintRepair.mergeFinding(mergeReceipt, mergeCheck, "c" * 40) shouldBe None
      ScalaLintRepair.mergeFinding(mergeReceipt, mergeCheck.copy(lintPaths = None), "a" * 40) shouldBe None
      ScalaLintRepair.mergeFinding(mergeReceipt.copy(lintAttestation = None), mergeCheck, "a" * 40) shouldBe None
      And("a receipt that keeps only the durable output reference still offers the same correction")
      val captured = _payload_(diff)
      val observed = captured.receipts.head.copy(lintAttestation = Some(proof))
      val target = take(WorkflowSbtCompletion.Target.fromC(org.goldenport.cncf.processexecution.SbtTarget(
        take(org.goldenport.cncf.workspace.WorkspaceId.parseC("lint-fixture")), lintInput = Some(input))))
      val intent = WorkflowSbtCompletion.Intent(
        take(org.goldenport.cncf.processexecution.StoredProcessExecutionId.parseC("619786cb-62bd-478f-af40-b25fe87b3e11")),
        take(WorkflowSbtCompletion.Context.createC(InstanceIdentity("session"), Some("step-1"),
          captured.sourceRevision, captured.candidate, check.identity, 0)),
        target, org.goldenport.cncf.processexecution.SbtOperation.FixCheck)
      val reference = WorkflowSbtCompletion.Reference(intent, "fixture-fix-check", diff.getBytes(UTF_8).length.toLong, 0L,
        true, true, 1L, "exited", Some(1),
        diagnosis = Some(IncrementalSbtFailureDiagnosis.extract(observed, check.kind, captured.sourceRevision, captured.candidate)),
        lintFinding = ScalaLintRepair.retainedFinding(observed, check.kind))
      val facts = observed.sbt.getOrElse(fail("Missing fixture facts"))
      def _managed_(value: WorkflowSbtCompletion.Reference): GoalPhaseNativeValidation.Payload =
        captured.copy(receipts = Vector(RepositorySyncNativeMergeValidation.managedSbtReceipt(check.identity, facts, value)))
      val managed = _managed_(reference)
      managed.receipts.head.stdout shouldBe empty
      managed.receipts.head.processObservation shouldBe None
      ScalaLintRepair.finding(managed) shouldBe Some(finding)
      ScalaLintRepair.mergeFinding(managed.receipts.head, mergeCheck, "a" * 40) shouldBe Some(finding)
      ScalaLintRepair.mergeFinding(managed.receipts.head, mergeCheck, "c" * 40) shouldBe None
      ScalaLintRepair.finding(managed.copy(lintRepairs = Vector(proof.copy(diffBase = "c" * 40)))) shouldBe None
      Vector(reference.copy(lintFinding = None), reference.copy(stdoutComplete = false),
        reference.copy(lintFinding = Some(finding.copy(checkIdentity = "another-check"))),
        reference.copy(lintFinding = Some(finding.copy(diff = Vector.empty)))).foreach { value =>
        ScalaLintRepair.finding(_managed_(value)) shouldBe None
      }
      val encoded = summon[io.circe.Encoder[WorkflowSbtCompletion.Reference]].apply(reference)
      summon[io.circe.Decoder[WorkflowSbtCompletion.Reference]].decodeJson(encoded) shouldBe Right(reference)
      summon[io.circe.Encoder[WorkflowSbtCompletion.Reference]].apply(reference.copy(lintFinding = None))
        .hcursor.downField("lintFinding").focus shouldBe None
      And("an issued repair can show the proposed change and each blocking lint line")
      val proposed = reference.diagnosis.toVector.flatMap(_.groups)
      proposed.map(_.kind) shouldBe Vector("lint-rewrite")
      proposed.head.message shouldBe "--- /work/src/main/scala/A.scala"
      proposed.head.occurrences.head.context should include ("+object A {}")
      val violation = "[error] [sm-lint] path=src/main/scala/A.scala line=3 rule=NoStructuralIndentation disposition=AFFECTED_BLOCKER"
      val blocked = IncrementalSbtFailureDiagnosis.extract(_payload_(violation + "\n").receipts.head, check.kind,
        captured.sourceRevision, captured.candidate)
      blocked.groups.map(_.kind) shouldBe Vector("lint-violation")
      blocked.groups.head.message should include ("line=3 rule=NoStructuralIndentation")
      And("a failing test that quotes the same lines keeps its whole context and its repeated-failure identity")
      val quoted = Vector("[info] ExampleSpec:", "[info] - keeps a value *** FAILED ***",
        "[info]   1 did not equal 2 (ExampleSpec.scala:12)", "[info] --- /work/src/main/scala/A.scala",
        "[info] " + violation.stripPrefix("[error] "), "[info]   Cause: java.lang.IllegalStateException: last line")
      val failedtest = IncrementalSbtFailureDiagnosis.extract(_payload_(quoted.mkString("\n")).receipts.head,
        WorkflowSbtValidation.Kind.Test, captured.sourceRevision, captured.candidate)
      failedtest.groups.map(_.kind) shouldBe Vector("test-failure")
      failedtest.groups.head.occurrences.head.context should include ("last line")
      IncrementalSbtFailureDiagnosis.trendFindings(failedtest).size shouldBe 1
      ScalaLintRepair.handwrittenPath(Path.of("/work"), finding.reportedPath) shouldBe Some("src/main/scala/A.scala")
      ScalaLintRepair.handwrittenPath(Path.of("/other"), finding.reportedPath) shouldBe None
      ScalaLintRepair.handwrittenPath(Path.of("/work"), "/work/src/main/scala/generated/A.scala") shouldBe None
      GoalPhaseNativeValidation.codec.decode(GoalPhaseNativeValidation.codec.encode(_payload_(diff))) shouldBe Right(_payload_(diff))
      val legacy = _payload_(diff).copy(lintRepairs = Vector.empty)
      GoalPhaseNativeValidation.codec.decode(GoalPhaseNativeValidation.codec.encode(legacy)) shouldBe Right(legacy)
    }
  }

  "The fixed Metals production route" should {
    def _retained_metals_resume_(planning: Boolean, readOnlyDiscovery: Boolean = false,
      confirmedNonStart: Boolean = false, preparedSetup: Boolean = false): Unit = {
      import org.goldenport.ConsequenceT
      import org.goldenport.cncf.workflow.WorkflowMechanicalTransition
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
      import org.goldenport.cncf.unitofwork.UnitOfWorkOp
      import GoalPhaseNativeRun as G
      import GoalPhaseNativeValidation as N
      import GoalPhaseOrderedProgression as O

      val root = Files.createTempDirectory(Files.createDirectories(
        Path.of("target/sm-workflow/work/metals-native").toAbsolutePath), "legacy-snapshot-").toRealPath()
      Files.writeString(root.resolve("scala3-fixture"), "3.3.8")
      val input = V.GoalPhaseStartInput("legacy-metals-resume", "sm-workflow")
      val check = N.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val paths = Vector(_compiler_path)
      val normal = ThreeWorkflowNormalHostFixture.definition(root)
      val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
        stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
        phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
      val step = O.Step("step-1", "Correct the unresolved Scala import", paths, Vector.empty, Vector(check.identity))
      val plan = O.Plan("legacy-metals-resume", "1", input.phaseIdentity, input.repositoryIdentity,
        Vector(step), Vector(check.identity), repairLimit = 4)
      var validationStops = 0
      val pause: String => Consequence[Unit] = stage =>
        if (stage == "goal-checks-admitted" && validationStops < (if (preparedSetup) 2 else 1)) {
          validationStops += 1
          Consequence.stateConflict("fixture pause after the real terminal validation receipt")
        } else Consequence.unit
      _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root),
        goalAcknowledgement = Some(pause)) { (owner, component, actor, prepare) =>
        prepare(call => for {
          _ <- call.setupC(_setup_commands_(root, "Goal").size)
          selection = _goal_selection_(input, "legacy-metals-selection", "legacy-metals-start")
          _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
            selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
            take(ProfileSelectionJsonV1.encodeStorageC(selection))))
          _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
            take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(G.SelectedPlan(selection.selectionId, selection.participantIdentity, plan)))))
        } yield ())
        def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
          Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
        def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A =
          read_value[A](take(_call_(operation, properties)))
        val started = _invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
        val advance = NativeWorkflowOperationInputFixture.advance(started.sessionId)
        def _advance_(): V.GoalPhaseAdvanceResult = _invoke_[V.GoalPhaseAdvanceResult]("advanceGoalPhase", advance)
        GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
        GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
        _advance_().work.map(_.kind) shouldBe Some("ImplementStep")
        val file = root.resolve("repository").resolve(_compiler_path)
        Files.createDirectories(file.getParent)
        val original = "import scala.DoesNotExist\nobject RepairExample {}\n"
        Files.writeString(file, original)
        val completed = V.GoalPhaseWorkResult("completed", "Fixture unresolved import", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None,
          contextAssessment = None)
        val reference = V.WorkflowArtifactReference("legacy-metals-implementation", "1")
        _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(Property("sessionId", started.sessionId, None),
          Property("result", completed.toRecord(), None), Property("resultReference", reference.toRecord(), None))).accepted shouldBe true
        val firstAdvance = _call_("advanceGoalPhase", advance)
        if (validationStops == 0) {
          withClue(firstAdvance.toString) { firstAdvance.isSuccess shouldBe true }
          _call_("advanceGoalPhase", advance).isSuccess shouldBe false
        } else firstAdvance.isSuccess shouldBe false
        validationStops shouldBe 1
        val setupFiles = if (!preparedSetup) Vector.empty else {
          val checkout = root.resolve("repository")
          val excludes = checkout.resolve(".git/info/exclude")
          Files.writeString(excludes, "\n/project/**/metals.sbt\n",
            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
          Vector("project/metals.sbt", "project/project/metals.sbt").map { relative =>
            val path = checkout.resolve(relative)
            Files.createDirectories(path.getParent)
            val bytes = "// fixture for observed first-use setup\n".getBytes(UTF_8)
            Files.write(path, bytes)
            relative -> java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
              .map(byte => f"${byte & 0xff}%02x").mkString
          }
        }

        val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
          ComponentCreate(owner, ComponentOrigin.Builtin), component.initializationParameters, actor))
        var readBack: () => Unit = () => fail("historical result was not captured")
        var originalChecks = Vector.empty[Long]
        var retainedCandidate = Option.empty[O.Snapshot]
        val identity = InstanceIdentity(started.sessionId)
        prepare(call => for {
          current <- call.goalCurrentC(identity)
          catalog <- GoalPhaseRuntimeCatalog.loadC()
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
            composition.goal.instances, composition.goal.continuations)
          validations <- storage.bindMechanicalC(G.advanceOperation, N.codec)
          validation <- current.history.iterator.map(_.revision.value).map { revision =>
            val key = WorkflowMechanicalTransition.Reference(started.sessionId + ":ordered-validation:" + revision + ":validation", "1")
            take(validations.loadRetainedC(key)(using call.core.executionContext))
          }.collectFirst { case Some(value) if value.receipt.next.revision.value == current.revision.value => value }
            .map(Consequence.success).getOrElse(Consequence.stateConflict("fixture terminal validation receipt absent"))
          adapter <- storage.bindMechanicalC(G.advanceOperation, ScalaMetalsProcess.codec)
          initial = ScalaMetalsProcess.Attempt(started.sessionId, current.revision.value.toString, step.identity,
            validation.receipt.payload.value.candidate.tree, current.revision.value.toString + ":" + check.identity,
            None, None, None, None, diagnosticOrdinal = Some(1))
          diagnostic = "Conclusion(argument.invalid[argument:workspace;policy:scala-tool.execution.snapshot;expected:" +
            "bounded regular project input without symlinks;actual:unavailable;source:ScalaToolExecution.scala[370,35]])"
          discovery = Option.when(readOnlyDiscovery || confirmedNonStart || preparedSetup)(ScalaMetalsProcess.DiscoveryEvidence(initial.validationReference,
            GoalPhaseCompilePackage.validationSource(started.sessionId, validation.receipt.payload.value).identity,
            "Compile", initial.candidate, "sm-workflow-repository", "a" * 64, if (preparedSetup) "Unique" else "Stale",
            if (preparedSetup) "BSP target verified" else "stale-workspace-after-bsp-discovery", _compiler_path, file.toUri.toString,
            java.security.MessageDigest.getInstance("SHA-256").digest(original.getBytes(UTF_8))
              .map(byte => f"${byte & 0xff}%02x").mkString,
            Vector.empty, if (confirmedNonStart) Vector.empty else Vector("Exited(0)"), bound = preparedSetup,
            Some(true), Some(if (preparedSetup) "verified" else "unavailable"),
            confirmedNonStart = Option.when(confirmedNonStart)(true)))
          reason = discovery.fold(diagnostic)(d => "BSP discovery: " + d.reason + ": Conclusion(rpc-operation-unavailable)")
          historical = initial.copy(outcome = Some(if (confirmedNonStart || preparedSetup) "unavailable" else "unknown"),
            diagnostic = Some(reason), discovery = discovery, preparation = Option.when(preparedSetup)(
              ScalaMetalsProcess.Preparation("Prepared", "created", setupFiles, Some("Exited(0)"), setupFiles,
                Vector("project/project"), Vector.empty, None)))
          intentKey = WorkflowMechanicalTransition.Reference(started.sessionId + ":scala-metals:" + current.revision.value + ":intent", "1")
          resultKey = WorkflowMechanicalTransition.Reference(started.sessionId + ":scala-metals:" + current.revision.value + ":result", "1")
          pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
          intended <- adapter.executeC(WorkflowMechanicalTransition.Intent(composition.goal.configuration, intentKey,
            current, current.revision, G.history(current, "phase.Repair", ScalaMetalsProcess.intentCause),
            TypedValue(ScalaMetalsProcess.codec.typeIdentity, initial)), pure)(using call.core.executionContext)
          next = intended.receipt.next
          _ <- adapter.executeC(WorkflowMechanicalTransition.Intent(composition.goal.configuration, resultKey,
            next, next.revision, G.history(next, "phase.Repair", "ordered-scala-metals:result"),
            TypedValue(ScalaMetalsProcess.codec.typeIdentity, historical)), pure)(using call.core.executionContext)
        } yield {
          if (confirmedNonStart) ScalaMetalsProcess.knownDiscoveryStopBeforeEdit(historical) shouldBe true
          if (preparedSetup) ScalaMetalsProcess.preparedBuild(historical) shouldBe true
          if (readOnlyDiscovery) discovery.foreach { exact =>
            val checked = N.Saved(current, validation.receipt.payload.value)
            ScalaMetalsProcess.readOnlyDiscoveryReference(historical, checked) shouldBe Some(resultKey.identity)
            Vector(exact.copy(terminations = Vector("TerminationUnconfirmed")),
              exact.copy(candidate = "b" * 40), exact.copy(validationRequest = "other-validation"),
              exact.copy(bound = true), exact.copy(sourceCandidateMembership = Some(false))).foreach { crossed =>
              ScalaMetalsProcess.readOnlyDiscoveryReference(historical.copy(discovery = Some(crossed)), checked) shouldBe None
            }
            ScalaMetalsProcess.readOnlyDiscoveryReference(historical.copy(
              process = Some(ScalaMetalsProcess.Observation("TerminationUnconfirmed", "fixture", 1L, "", "", false))),
              checked) shouldBe None
          }
          validation.receipt.payload.value.outcome shouldBe Some("repair-required")
          retainedCandidate = Some(validation.receipt.payload.value.candidate)
          originalChecks = current.history.filter(_.causation.value.startsWith("ordered-validation:")).map(_.revision.value)
          readBack = () => prepare(reopened => storage.bindMechanicalC(G.advanceOperation, ScalaMetalsProcess.codec).flatMap { reader =>
            reader.loadRetainedC(resultKey)(using reopened.core.executionContext).map { saved =>
              saved.map(_.receipt.payload.value) shouldBe Some(historical)
              ()
            }
          })
        })

        val checkout = root.resolve("repository")
        def _git_(args: String*): String =
          scala.sys.process.Process(Vector("git", "-C", checkout.toString) ++ args).!!.trim
        val selected = retainedCandidate.getOrElse(fail("Missing retained candidate"))
        if (readOnlyDiscovery) {
          Files.writeString(file, original + "// Unstaged change\n")
          _call_("advanceGoalPhase", advance).isSuccess shouldBe false
          _git_("add", "--", _compiler_path)
          _call_("advanceGoalPhase", advance).isSuccess shouldBe false
          Files.writeString(file, original)
          _git_("add", "--", _compiler_path)
          _git_("write-tree") shouldBe selected.tree
          readBack()
        }
        val expectedLive = if (!planning) selected else {
          _git_("write-tree") shouldBe selected.tree
          val roadmap = checkout.resolve("docs/phase/README.md")
          val next = checkout.resolve("docs/phase/phase-next.md")
          Files.createDirectories(roadmap.getParent)
          def _plan_commit_(path: Path, text: String): Unit = {
            val relative = checkout.relativize(path).toString
            Files.writeString(path, text)
            _git_("add", "--", relative)
            _git_("-c", "user.name=Phase fixture", "-c", "user.email=phase-fixture@example.invalid",
              "commit", "--only", "-m", "Record later planning", "--", relative)
          }
          _plan_commit_(roadmap, "# Roadmap\n")
          _plan_commit_(next, "# A future Phase\n")
          val live = O.Snapshot(_git_("rev-parse", "HEAD"), _git_("write-tree"))
          val other = checkout.resolve("docs/spec/unrelated.md")
          Files.createDirectories(other.getParent)
          _plan_commit_(other, "# Outside Phase planning\n")
          _call_("advanceGoalPhase", advance).isSuccess shouldBe false
          _git_("reset", "--soft", live.head)
          _git_("restore", "--staged", "--source=" + live.tree, "--", "docs/spec/unrelated.md")
          Files.delete(other)
          Files.writeString(file, original + "// Unverified change\n")
          _git_("add", "--", _compiler_path)
          _call_("advanceGoalPhase", advance).isSuccess shouldBe false
          Files.writeString(file, original)
          _git_("add", "--", _compiler_path)
          _git_("write-tree") shouldBe live.tree
          live
        }
        if (preparedSetup) {
          val refreshed = _call_("advanceGoalPhase", advance)
          withClue(refreshed.toString) {
            refreshed.isSuccess shouldBe false
            validationStops shouldBe 2
          }
          readBack()
          prepare(call => call.goalCurrentC(identity).map { current =>
            val history = current.history
            history.filter(_.causation.value.startsWith("ordered-validation:")).map(_.revision.value)
              .startsWith(originalChecks) shouldBe true
            history.count(_.causation.value == "ordered-validation:validation") shouldBe 2
            history.count(_.causation.value.startsWith(GoalPhaseToolchainValidationRecovery.metalsCause)) shouldBe 1
            history.count(_.causation.value == ScalaMetalsProcess.intentCause) shouldBe 1
            _git_("write-tree") shouldBe selected.tree
            ()
          })
        } else {
          val repair = _advance_()
          repair.work.map(_.kind) shouldBe Some("RepairStep")
          val repairCandidate = repair.work.flatMap { work =>
            val failedCandidate = work.checkFailure.map(_.validation.candidate)
            if (readOnlyDiscovery) failedCandidate else work.candidate.orElse(failedCandidate)
          }
          repairCandidate.map(s => O.Snapshot(s.head, s.tree)) shouldBe Some(expectedLive)
          val repeated = _advance_()
          repeated.work shouldBe repair.work
          readBack()
          prepare(call => call.goalCurrentC(identity).map { current =>
            val history = current.history
            history.filter(_.causation.value.startsWith("ordered-validation:")).map(_.revision.value) shouldBe originalChecks
            history.count(_.causation.value == ScalaMetalsProcess.intentCause) shouldBe 1
            history.count(_.causation.value == "ordered-scala-metals:result") shouldBe 1
            if (readOnlyDiscovery || confirmedNonStart)
              history.count(_.causation.value == ScalaMetalsProcess.fallbackCause) shouldBe 1
            ()
          })
          Files.readString(file) shouldBe original
          if (planning) {
            _git_("rev-parse", "HEAD") shouldBe expectedLive.head
            _git_("write-tree") shouldBe expectedLive.tree
            val open = repair.work.toVector.flatMap(_.issues.toVector).flatMap(_.issues).filter(_.status != "RESOLVED")
            open should not be empty
            val dispositions = open.map(issue => V.GoalPhaseIssueDisposition(issue.identity, "FIXED",
              "Removed the unresolved import in the issued file", None))
            val result = completed.copy(summary = "Removed the unresolved import",
              issueReport = Some(V.GoalPhaseIssueReport(dispositions, Vector.empty)))
            val resultref = V.WorkflowArtifactReference("legacy-metals-planning-repair", "1")
            val submission = List(Property("sessionId", started.sessionId, None), Property("result", result.toRecord(), None),
              Property("resultReference", resultref.toRecord(), None))
            Files.writeString(file, "object RepairExample {}\n")
            _git_("add", "--", _compiler_path)
            _call_("submitGoalPhaseWorkResult", submission).isSuccess shouldBe false
            _git_("restore", "--staged", "--source=" + expectedLive.tree, "--", _compiler_path)
            _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", submission).accepted shouldBe true
            val first = _advance_()
            val review = if (first.work.exists(_.kind == "ReviewStep")) first else _advance_()
            review.work.map(_.kind) shouldBe Some("ReviewStep")
            review.work.flatMap(_.candidate).map(_.head) shouldBe Some(expectedLive.head)
            _git_("rev-parse", "HEAD") shouldBe expectedLive.head
            Files.readString(checkout.resolve("docs/phase/phase-next.md")) shouldBe "# A future Phase\n"
            readBack()
          }
        }
      }
    }

    _legacy_metals_resume_case in { _retained_metals_resume_(planning = false) }
    _legacy_metals_planning_case in { _retained_metals_resume_(planning = true) }
    _readonly_bsp_resume_case in { _retained_metals_resume_(planning = false, readOnlyDiscovery = true) }

    "resume a retained terminal setup through one fresh validation of the original primary build" in {
      _retained_metals_resume_(planning = false, preparedSetup = true)
    }

    "resume a retained typed BSP non-start with one ordinary repair and no second check or discovery" in {
      _retained_metals_resume_(planning = false, confirmedNonStart = true)
    }

    _local_metals_case in {
      val fixtureCases = Vector((false, false, false), (true, false, false), (false, true, false),
        (true, true, false), (true, false, true))
        .map { case (scala3, noAction, imports) => (scala3, noAction, imports, Option.empty[Path]) }
      val realCase = sys.env.get("SM_WORKFLOW_SPEC_METALS_E007_SERVER").map(path => (true, true, false, Some(Path.of(path))))
      val twoImportsOnly = sys.props.get("smworkflow.spec.deterministicRepairOnly")
        .orElse(sys.env.get("SM_WORKFLOW_SPEC_DETERMINISTIC_REPAIR_ONLY")).contains("metals-two-imports")
      val selectedCases = if (twoImportsOnly) fixtureCases.filter(_._3) else realCase.toVector ++ fixtureCases
      val scenarios = selectedCases.map(c => (c, false)) ++
        (if (twoImportsOnly) selectedCases.map(c => (c, true)) else Vector.empty)
      scenarios.foreach { case ((scala3, noAction, imports, realServer), regress) =>
      Given("an isolated native Phase with a configured Metals recipe and concrete compiler diagnostics")
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/metals-native").toAbsolutePath)
      val root = Files.createTempDirectory(parent, if (scala3) "scala3-" else "scala2-").toRealPath()
      if (scala3) Files.writeString(root.resolve("scala3-fixture"), "3.3.8")
      val server = root.resolve("metals-fixture-server")
      realServer.fold(Files.writeString(server, metalsServerSource))(
        path => Files.copy(path.toRealPath(), server))
      server.toFile.setExecutable(true) shouldBe true
      Files.writeString(root.resolve("metals.mode"), if (regress) "resolve-import-regress" else if (imports) "resolve-import" else if (noAction) "refactor" else "completed")
      val input = V.GoalPhaseStartInput("native-metals-fixture", "sm-workflow")
      val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val paths = Vector(_compiler_path, "project.yaml")
      val normal = ThreeWorkflowNormalHostFixture.definition(root)
      val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
        stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
        phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
      val plan = GoalPhaseOrderedProgression.Plan("fixture-native-metals", "1", input.phaseIdentity, input.repositoryIdentity,
        Vector(GoalPhaseOrderedProgression.Step("step-1", "Remove one invalid literal Scala import", paths, Vector.empty,
          Vector(check.identity))), Vector(check.identity), repairLimit = 4)
      _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root)) { (owner, component, actor, prepare) =>
        prepare(call => for {
          _ <- call.setupC(_setup_commands_(root, "Goal").size)
          selection = _goal_selection_(input, "fixture-native-metals-selection", "fixture-native-metals-start")
          _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
            selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField -> take(ProfileSelectionJsonV1.encodeStorageC(selection))))
          _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
            take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId, selection.participantIdentity, plan)))))
        } yield ())
        def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A =
          read_value[A](take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)))
        val started = _invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
        def _advance_(): V.GoalPhaseAdvanceResult = _invoke_[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
          NativeWorkflowOperationInputFixture.advance(started.sessionId))
        def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
          Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
        GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
        GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
        _advance_().work.map(_.kind) shouldBe Some("ImplementStep")
        val source = root.resolve("repository").resolve(_compiler_path)
        Files.createDirectories(source.getParent)
        val invalidImport = if (scala3) "import MissingPackage.Member" else "import scala.DoesNotExist"
        val original = if (imports) "object RepairExample {\n  val path = Paths.get(\".\")\n  val uri = URI.create(\"urn:test\")\n}\n"
          else if (realServer.nonEmpty) "object RepairExample { val value: Int = \"broken\" }\n"
          else if (scala3 && noAction) "import scala.language.strictEquality\nobject RepairExample {\n" +
            "  final case class WorkspaceId(value: String) extends AnyVal\n" +
            "  def defined(workspace: WorkspaceId): Boolean = workspace != null\n}\n"
          else invalidImport + "\nobject RepairExample {}\n"
        Files.writeString(source, original)
        val unrelated = root.resolve("repository/unrelated.txt")
        Files.writeString(unrelated, "unrelated user bytes\n")
        Files.writeString(root.resolve("repository/project.yaml"),
          "validation:\n  metals:\n    enabled: true\n    serverIdentity: scala-metals-1-5-3\n    timeoutMillis: " +
            (if (realServer.nonEmpty) ScalaMetalsRepair.Policy().timeoutMillis.toString + "\n" else "1000\n"))
        val result = V.GoalPhaseWorkResult("completed", "Fixture invalid import", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val reference = V.WorkflowArtifactReference("native-metals-implementation", "1")
        _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(Property("sessionId", started.sessionId, None),
          Property("result", result.toRecord(), None), Property("resultReference", reference.toRecord(), None))).accepted shouldBe true
        When("ordinary Advance authenticates the compiler error and uses the production process transport")
        _advance_()
        val resumed = _advance_()
        if (regress) {
          Then("the second failed correction rolls back to the verified partial progress")
          resumed.work.map(_.kind) shouldBe Some("RepairStep")
          val trace = Files.readString(root.resolve("metals.trace")).linesIterator.toVector
          val diagnostics = trace.filter(_.startsWith("diagnostic:"))
          diagnostics.map(_.split(" - did you mean ", 2)(0)).toSet shouldBe
            Set("diagnostic:Not found: Paths", "diagnostic:Not found: URI")
          diagnostics.size shouldBe 2
          trace.count(_ == "codeAction/resolve") shouldBe 2
          val firstImport = if (diagnostics.head.contains("Not found: Paths")) "java.nio.file.Paths" else "java.net.URI"
          Files.readString(source) shouldBe ("import " + firstImport + "\n" + original)
          Files.readString(unrelated) shouldBe "unrelated user bytes\n"
          var causes = Vector.empty[String]
          prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map(current =>
            { causes = current.history.map(_.causation.value); () }))
          causes.count(_ == DeterministicRepair.applyIntentCause) shouldBe 2
          causes.count(_ == "ordered-deterministic-repair:apply:result") shouldBe 2
          causes.count(_ == CompileRepairRestore.intentCause) shouldBe 1
          causes.count(_ == CompileRepairRestore.resultCause) shouldBe 1
          causes should not contain DeterministicRepair.rollbackIntentCause
        } else if (noAction) {
          Then("the observed Metals result precedes the delegated repair, with no Scalafix stage between them")
          resumed.work.map(_.kind) shouldBe Some("RepairStep")
          Files.readString(source) shouldBe original
          val route = _repair_log_events(root.resolve("repository"))
          def _event_(tool: String, state: String, reason: String): Int = route.indexWhere(event =>
            _repair_log_field(event, "tool") == tool && _repair_log_field(event, "event") == state &&
              _repair_log_field(event, "reason") == reason)
          val metals = if (realServer.isEmpty) _event_("metals", "result", "no-action") else {
            _event_("metals", "launched", "Exited(0)") should be >= 0
            Vector("no-action", "incompatible", "timed-out").map(_event_("metals", "result", _)).find(_ >= 0).getOrElse(-1)
          }
          val ai = _event_("included-ai", "not-dispatched", "dispatch-policy-absent")
          withClue(route.map(_repair_log_field(_, "reason"))) {
            metals should be >= 0
            ai should be > metals
            route.map(_repair_log_field(_, "tool")) should not contain "scalafix"
            _repair_log_field(route(ai), "opportunityId") shouldBe _repair_log_field(route(metals), "opportunityId")
          }
        } else {
        Then("the native file update is revalidated and the same Step reaches independent review")
        resumed.work.map(_.kind) shouldBe Some("ReviewStep")
        Files.readString(source) should not include invalidImport
        if (imports) {
          Files.readString(source) should include ("import java.nio.file.Paths")
          Files.readString(source) should include ("import java.net.URI")
          val lines = Files.readString(source).linesIterator.toVector
          lines.take(2).toSet shouldBe Set("import java.nio.file.Paths", "import java.net.URI")
          lines.drop(2).mkString("\n") + "\n" shouldBe original
          val diagnostics = Files.readString(root.resolve("metals.trace")).linesIterator
            .filter(_.startsWith("diagnostic:")).toVector
          diagnostics.map(_.split(" - did you mean ", 2)(0)).toSet shouldBe
            Set("diagnostic:Not found: Paths", "diagnostic:Not found: URI")
          diagnostics.size shouldBe 2
          Files.readString(root.resolve("metals.trace")).linesIterator.count(_ == "codeAction/resolve") shouldBe 2
          _repair_log_events(root.resolve("repository")).filter(event =>
            _repair_log_field(event, "tool") == "metals" && _repair_log_field(event, "event") == "revalidation")
            .map(_repair_log_field(_, "reason")) shouldBe Vector("repair-required", "passed")
          _repair_log_events(root.resolve("repository")).filter(event =>
            Set("included-ai", "codex").contains(_repair_log_field(event, "tool")) &&
              Set("selected", "dispatch", "launched").contains(_repair_log_field(event, "event")) &&
              _repair_log_field(event, "workKind") == "RepairStep") shouldBe empty
        } else Files.readString(source).linesIterator.toVector.lastOption shouldBe Some("object RepairExample {}")
        val count = if (imports) 2 else 1
        var causes = Vector.empty[String]
        prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map(current =>
          { causes = current.history.map(_.causation.value); () }))
        causes.count(value => java.util.Objects.equals(value, ScalaMetalsProcess.intentCause)) shouldBe count
        causes.count(value => java.util.Objects.equals(value, "ordered-scala-metals:result")) shouldBe count
        causes.count(value => java.util.Objects.equals(value, DeterministicRepair.applyIntentCause)) shouldBe count
        causes.count(value => java.util.Objects.equals(value, "ordered-deterministic-repair:apply:result")) shouldBe count
        val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
          ComponentCreate(owner, ComponentOrigin.Builtin), component.initializationParameters, actor))
        val port = take(GoalPhaseNativeWorkContinuation.bindC(composition.goal, take(GoalPhaseRuntimeCatalog.loadC()).definition))
        var observedMetrics = Option.empty[GoalPhasePhaseMetrics.Repairs]
        prepare(call => for {
          catalog <- GoalPhaseRuntimeCatalog.loadC()
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
            composition.goal.instances, composition.goal.continuations)
          reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
          retained <- reader.loadRetainedC(GoalPhaseNativeRun.reference(started.sessionId))(using call.core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Goal start is absent")))
          session = GoalPhaseNativeRun.Session(storage, retained, retained.receipt.payload.value.participantIdentity, retained.current)
          metrics <- port.deterministicRepairMetricsC(session, call.core)
        } yield { observedMetrics = Some(metrics); () })
        val metrics = observedMetrics.getOrElse(fail("native repair metrics unavailable"))
        val metals = metrics.observations.filter(_.tool.contains("metals"))
        metals.size shouldBe 1
        metals.head.changed shouldBe Some(true)
        metals.last.revalidated shouldBe Some(true)
        metals.head.validation should not be empty
        metals.head.retained shouldBe None
        metals.head.sources should not be empty
        metrics.tools.find(_.tool == "metals").flatMap(_.count) shouldBe None
        causes should not contain "ordered-bounded-compiler:intent"
        Files.readString(root.resolve("metals.trace")).linesIterator.count(value => java.util.Objects.equals(value, "textDocument/codeAction")) shouldBe count
        Files.readString(root.resolve("metals.trace")) should include ("only:[\"quickfix\"]")
      }
        }
      }
    }

    "select a failed test compiler location without treating executed test failures as compiler repair" in {
      import WorkflowSbtValidation.{Facts, Kind, Outcome}
      val diagnostic = "[error] -- [E006] Not Found Error: /work/src/test/scala/MainSpec.scala:8:3\n" +
        "[error] 8 | missingValue\n" +
        "[error] (app / Test / compileIncremental) Compilation failed\n"
      val executed = "[info] Total number of tests run: 3\n" +
        "[info] Tests: succeeded 2, failed 1, canceled 0, ignored 0, pending 0\n"
      val candidate = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
      val selections = Vector(Kind.TestOnly -> None, Kind.Test -> None, Kind.Test -> Some("admission"))
      for ((kind, scope) <- selections) {
        val check = GoalPhaseNativeValidation.Check("check", 1, kind, testScope = scope)
        def failure(output: String): GoalPhaseNativeValidation.Payload = {
          val bytes = output.getBytes(UTF_8).toVector
          val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
            ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
            Vector.empty, 1L, "fixture-test-compiler")
          val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), output, "",
            Some(Facts(kind, Outcome.Failed, None, None, testScope = scope)), Some(process))
          GoalPhaseNativeValidation.Payload("1", "step-1", candidate, Vector(check), Vector(receipt), Some("repair-required"))
        }
        compilerLocators(failure(diagnostic)).map(_.path) shouldBe Vector("/work/src/test/scala/MainSpec.scala")
        compilerEligibility(failure(executed + diagnostic)) shouldBe Left("executed-test-failure")
        compilerEligibility(failure(diagnostic.linesIterator.toVector.dropRight(1).mkString("\n"))) shouldBe
          Left("test-compilation-block-not-proven")
      }
    }

    _compiler_eligibility_case in {
      Given("one failed Compile with two complete, concrete Scala diagnostics")
      val material = _metals_material()
      val second = "[error] /work/src/main/scala/B.scala:2:7: value member is not a member of String\n"
      val output = material.diagnostic.message + "\n" + second +
        "[error] two errors found\n[error] (Compile / compileIncremental) Compilation failed\n"
      val bytes = output.getBytes(UTF_8).toVector
      val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
        ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
        Vector.empty, 1L, "fixture-compiler-diagnostics")
      val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), output, "",
        Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
      val payload = GoalPhaseNativeValidation.Payload("1", "step-1", GoalPhaseOrderedProgression.Snapshot("b" * 40, material.candidate),
        Vector(check), Vector(receipt), Some("repair-required"))

      When("the local tool and legacy single-diagnostic routes classify the same validation")
      val locators = compilerLocators(payload)
      Then("the local route can select from both exact locations without opening the single-location route")
      locators.map(_.path) shouldBe Vector("/work/src/main/scala/A.scala", "/work/src/main/scala/B.scala")
      compilerLocator(payload) shouldBe None
      compilerEligibility(payload.copy(receipts = Vector(receipt.copy(processObservation = None)))) shouldBe Left("process-capture-missing")
      compilerEligibility(payload.copy(receipts = Vector(receipt.copy(processObservation = Some(process.copy(
        stdout = process.stdout.copy(truncated = true))))))) shouldBe Left("process-capture-truncated")
      compilerEligibility(payload.copy(outcome = Some("passed"))) shouldBe Left("validation-outcome-not-repair-required")
      val prelude = Vector("[info] " + ("x" * 2400), "[info] " + ("y" * 2400)).mkString("\n") + "\n"
      val withPrelude = prelude + output
      val preludeBytes = withPrelude.getBytes(UTF_8).toVector
      val preludeReceipt = receipt.copy(stdout = withPrelude, processObservation = Some(process.copy(
        stdout = ProcessExecutionCapture(preludeBytes, preludeBytes.size.toLong, false))))
      val preludeLocators = compilerEligibility(payload.copy(receipts = Vector(preludeReceipt))).toOption.get
      preludeLocators shouldBe locators
      preludeLocators.head.message should not include "xxxxxxxx"

      def _remaining_(message: String): GoalPhaseNativeValidation.Payload = {
        val stdout = message.getBytes(UTF_8).toVector
        payload.copy(receipts = Vector(receipt.copy(stdout = message, processObservation = Some(process.copy(
          stdout = ProcessExecutionCapture(stdout, stdout.size.toLong, false))))))
      }
      val one = second + "[error] one error found\n[error] (Compile / compileIncremental) Compilation failed\n"
      ScalaMetalsProcess.fewerCompilerErrors(payload, _remaining_(one)) shouldBe true
      ScalaMetalsProcess.fewerCompilerErrors(payload, _remaining_(one.replace("String", "Int"))) shouldBe false
      ScalaMetalsProcess.fewerCompilerErrors(payload, payload) shouldBe false
    }

    "admit only the authenticated whole-line invalid-import deletion" in {
      Given("a persisted Scala 2 compiler diagnostic and the exact staged import")
      val material = _metals_material()
      val output = material.diagnostic.message + "\n[error] one error found\n[error] (Compile / compileIncremental) Compilation failed\n"
      val bytes = output.getBytes(UTF_8).toVector
      val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
        ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
        Vector.empty, 1L, "controlled-scala2-compile")
      val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), output, "",
        Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
      val payload = GoalPhaseNativeValidation.Payload("1", "step-1", GoalPhaseOrderedProgression.Snapshot("b" * 40, material.candidate),
        Vector(check), Vector(receipt), Some("repair-required"))
      compilerLocator(payload).map(finding => (finding.path, finding.line, finding.column)) shouldBe
        Some(("/work/src/main/scala/A.scala", 1, material.diagnostic.range.start.character + 1))
      val diagnostic = ScalaMetalsRepair.productionDiagnostic(material).getOrElse(fail("expected supported compiler evidence"))
      val range = Json.obj("start" -> Json.obj("line" -> Json.fromInt(0), "character" -> Json.fromInt(0)),
        "end" -> Json.obj("line" -> Json.fromInt(1), "character" -> Json.fromInt(0)))
      val action = Json.obj("title" -> Json.fromString("Remove invalid import of 'DoesNotExist'"), "kind" -> Json.fromString("quickfix"),
        "edit" -> Json.obj("changes" -> Json.obj(material.document.uri -> Json.arr(Json.obj("range" -> range, "newText" -> Json.fromString(""))))))
      When("the real allowlist receives the exact upstream action shape")
      val proposal = ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), Json.arr(action))
      Then("the pure replay transformation deletes exactly the import and preserves all remaining bytes")
      proposal.map(_.patched) shouldBe Some("object A\n")
      ScalaMetalsRepair.productionRendered(material) shouldBe proposal.map(_.patched)
      diagnostic.message shouldBe "object DoesNotExist is not a member of package scala"
      val selector = material.document.text.indexOf("DoesNotExist")
      diagnostic.range shouldBe Range(Position(0, selector), Position(0, selector + "DoesNotExist".length))
      ScalaMetalsRepair.productionRendered(_metals_material(selector)) shouldBe proposal.map(_.patched)
      When("the title, kind, source, diagnostic or number of eligible actions differs")
      Then("the production gate returns no transaction")
      for (column <- Vector(0, 6, 8, 12, 14, 23)) {
        ScalaMetalsRepair.productionRendered(_metals_material(column)) shouldBe None
      }
      ScalaMetalsRepair.productionRendered(material.copy(diagnostic = material.diagnostic.copy(
        range = Range(Position(0, selector), Position(0, selector))))) shouldBe None
      ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), Json.arr(action, action)) shouldBe None
      for ((field, value) <- Vector("title" -> Json.fromString("other"), "kind" -> Json.fromString("refactor.rewrite"),
          "kind" -> Json.fromString("source.organizeImports"), "command" -> Json.obj())) {
        ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), Json.arr(action.mapObject(_.add(field, value)))) shouldBe None
      }
      for (source <- Vector(" " + material.document.text, material.document.text.replace("DoesNotExist", "Other"),
          material.document.text.replace("DoesNotExist\n", "DoesNotExist // comment\n"), "/*\n" + material.document.text + "*/\n")) {
        ScalaMetalsRepair.productionRendered(material.copy(document = material.document.copy(text = source))) shouldBe None
      }
      ScalaMetalsRepair.productionRendered(material.copy(diagnostic = material.diagnostic.copy(message =
        material.diagnostic.message.replace("package scala", "package other")))) shouldBe None
      ScalaMetalsRepair.productionRendered(material.copy(document = material.document.copy(revision = "b" * 40))) shouldBe None
    }

    _metals_capture_case in {
      for (mode <- Vector("completed", "timeout", "encoding", "framing", "long-error", "partial-error",
          "original-uri", "original-legacy-uri", "unowned", "command", "ambiguous", "refactor", "source", "unavailable")) {
        Given("one fixture-owned fixed capability and an isolated subprocess with bounded stdio")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/metals-process").toAbsolutePath)
        val root = Files.createTempDirectory(parent, mode + "-").toRealPath()
        val server = root.resolve("metals-fixture-server")
        Files.writeString(server, metalsServerSource)
        server.toFile.setExecutable(true) shouldBe true
        Files.writeString(root.resolve("metals.mode"), mode)
        val material = _metals_material()
        val policy = ScalaMetalsRepair.Policy(timeoutMillis = 1000, serverIdentity = Some(ScalaMetalsProcess.serverIdentity))
        val request = take(ScalaMetalsProcess.requestC(material, policy))
        request.arguments shouldBe empty
        request.workingDirectory shouldBe None
        request.resourceTrees shouldBe empty
        request.inputFiles shouldBe empty
        request.validateC.isSuccess shouldBe true
        var observation = Option.empty[ProcessExecutionResult]
        _with_runtime_(root, "Goal") { (_, _, _, prepare) =>
          if (mode == "unavailable") Files.delete(server)
          When("the owning UoW invokes the production protected process route")
          prepare(call => ScalaMetalsProcess.metalsAttemptC(call.core, request).map {
            case ScalaMetalsProcess.MetalsAttempt.Observed(result) => observation = Some(result)
            case other => fail(other.toString)
          })
        }
        val actual = observation.getOrElse(fail("expected actual process observation"))
        actual.termination shouldBe ProcessExecutionTermination.Exited(0)
        val initial = ScalaMetalsProcess.Attempt(material.session, material.sourceRevision, "step-1", material.candidate,
          material.validationReference, None, None, None, None)
        val outcome = ScalaMetalsProcess.complete(initial, material, policy, actual)
        Then("the retained typed result reports the actual outcome and never admits unsupported edits")
        val expected = mode match {
          case "completed" => "completed"
          case "timeout" => "timed-out"
          case "encoding" | "framing" | "long-error" | "partial-error" | "original-uri" | "original-legacy-uri" => "incompatible"
          case "unavailable" => "unavailable"
          case _ => "no-action"
        }
        outcome.outcome shouldBe Some(expected)
        outcome.proposal.map(_.patched) shouldBe Option.when(mode == "completed")("object A\n")
        ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(outcome)) shouldBe Right(outcome)
        if (mode != "unavailable") {
          val trace = Files.readString(root.resolve("metals.trace")).linesIterator.toVector
          val persisted = ScalaMetalsProcess.codec.decode(ScalaMetalsProcess.codec.encode(outcome)).toOption.get
          val capture = parse(persisted.process.get.stdout).toOption.get.hcursor.downField("lsp")
          val bytes = java.util.Base64.getDecoder.decode(capture.get[String]("responseBase64").toOption.get)
          capture.get[Int]("responseBytesRetained").toOption shouldBe Some(bytes.length)
          if (Set("long-error", "partial-error")(mode)) {
            val expectedFrame = trace.find(_.startsWith("raw-frame:")).get.stripPrefix("raw-frame:")
            java.util.HexFormat.of().formatHex(bytes) should include (expectedFrame)
            capture.get[Boolean]("complete").toOption shouldBe Some(mode == "long-error")
            if (mode == "long-error") {
              outcome.diagnostic shouldBe Some("code-action rpc-error (JSON-RPC -32603)")
              bytes.length should be > 8192
            } else capture.get[String]("cutoff").toOption shouldBe Some("early-eof")
          }
          if (mode == "timeout") {
            capture.get[String]("cutoff").toOption shouldBe Some("timeout")
            capture.get[Boolean]("complete").toOption shouldBe Some(false)
            bytes.length should be > 0
          }
          val pid = trace.collectFirst { case value if value.startsWith("pid:") => value.stripPrefix("pid:").toLong }
            .getOrElse(fail("expected child pid observation"))
          java.lang.ProcessHandle.of(pid).isPresent && java.lang.ProcessHandle.of(pid).get.isAlive shouldBe false
          val cwd = trace.collectFirst { case value if value.startsWith("cwd:") => Path.of(value.stripPrefix("cwd:")) }
            .getOrElse(fail("expected isolated cwd"))
          cwd should not be root.resolve("repository")
          Files.exists(cwd) shouldBe false
          if (Set("completed", "unowned", "command", "ambiguous", "refactor", "source")(mode)) {
            trace should contain ("only:[\"quickfix\"]")
            trace.takeRight(3) shouldBe Vector("textDocument/didClose", "shutdown", "exit")
          }
        }
      }
    }
  }

  private def _compiler_fixture_reply(prompt: String, crossSource: Boolean = false): Record = {
    val packet = io.circe.parser.parse(prompt.substring(prompt.lastIndexOf('\n') + 1))
      .fold(error => fail(error.message), identity).hcursor
    def _text_(key: String): String = packet.get[String](key).fold(error => fail(error.message), identity)
    packet.get[String]("selectedSource").toOption match {
      case Some(selected) => Record.dataAuto("replacement" -> (if (crossSource) selected else "42"))
      case None =>
        val expected = "\"bad\""
        val (line, row) = _text_("source").linesIterator.zipWithIndex.find((value, _) => value.contains(expected))
          .getOrElse(fail("Expected the failing staged source in the bounded task"))
        val start = line.indexOf(expected)
        def _position_(column: Int): Record = Record.dataAuto("line" -> row, "character" -> column)
        Record.dataAuto("candidate" -> _text_("candidate"), "validationReference" -> _text_("validationReference"),
          "path" -> _text_("path"), "range" -> Record.dataAuto("start" -> _position_(start), "end" -> _position_(start + expected.length)),
          "expectedSource" -> (if (crossSource) "crossed" else expected), "replacement" -> "42")
    }
  }

  private def _repair_log_events(checkout: Path): Vector[Json] =
    Files.readString(checkout.resolve("target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME)).linesIterator.map { line =>
      parse(line).fold(error => fail(error.message), identity)
    }.toVector

  private def _repair_log_field(event: Json, key: String): String =
    event.hcursor.get[String](key).fold(error => fail(error.message), identity)

  "The ordinary bounded compiler repair" should {
    _bounded_compiler_readback_case in {
      for (mode <- Vector("completed", "blocked", "declined", "rejected", "failed", "unbound")) {
        Given("an isolated Phase, a real Compile check, and a fixture provider on the bounded runner socket")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/bounded-compiler").toAbsolutePath)
        val root = Files.createTempDirectory(parent, mode + "-").toRealPath()
        val input = V.GoalPhaseStartInput("bounded-compiler-fixture", "sm-workflow")
        val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
        val normal = ThreeWorkflowNormalHostFixture.definition(root)
        val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = Vector(_compiler_path),
          stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
          phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
        val plan = GoalPhaseOrderedProgression.Plan("fixture-bounded-compiler", "1", input.phaseIdentity,
          input.repositoryIdentity, Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the isolated Scala source",
            Vector(_compiler_path), Vector.empty, Vector(check.identity))), Vector(check.identity), repairLimit = 4)
        val original = "object RepairExample { val value: Int = \"bad\" }\n"
        val checkout = root.resolve("repository")
        val source = checkout.resolve(_compiler_path)
        val providerid = ComponentId("org.example.BoundedCompilerFixture")
        var calls = 0
        var otherrequests = Vector.empty[String]
        var requestbinding = Map.empty[String, String]
        def _compiler_events_(attempt: String): Vector[Json] =
          _repair_log_events(checkout).filter(event =>
            _repair_log_field(event, "tool") == "included-ai" && _repair_log_field(event, "attempt") == attempt)
        val runner = new AiRunner {
          def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected generate")
          def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected chat")
          def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            req.metadata.get("ai.task.contract") shouldBe Some("textus-ai.generic-dispatch.v1")
            val wire = parse(req.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor
            def field(name: String): String = wire.get[String](name).fold(error => fail(error.message), identity)
            val id = field("id")
            // Design and review work can also be offered to this provider. Only compiler repair is under test.
            if (id.contains(":bounded-compiler:")) _compiler_response(req, wire, id)
            else {
              otherrequests = otherrequests :+ id
              Consequence.operationIllegal("ai.cost-budget", "Fixture declined other work before dispatch")
            }
          }
          private def _compiler_response(req: AiRecordRequest, wire: io.circe.HCursor, id: String): Consequence[AiRecordResponse] = {
            calls += 1
            def field(name: String): String = wire.get[String](name).fold(error => fail(error.message), identity)
            val work = field("workIdentity")
            val result = field("resultIdentity")
            val thinking = wire.get[String]("thinkingModel").toOption
            work should not be empty
            result should not be empty
            req.requirement.tools shouldBe empty
            val events = _compiler_events_(id)
            events.map(_repair_log_field(_, "event")) shouldBe Vector("candidate", "selected", "dispatch")
            val reference = _repair_log_field(events.head, "request")
            events.map(_repair_log_field(_, "request")).distinct shouldBe Vector(reference)
            events.map(_repair_log_field(_, "candidate")).distinct.size shouldBe 1
            requestbinding = Map("ai.task.id" -> id, "ai.task.continuation" -> work,
              "ai.task.input-reference" -> reference)
            val base = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id) ++
              thinking.map("ai.task.thinking_model" -> _)
            if (mode == "blocked") Consequence.operationIllegal("ai.cost-budget", "Fixture declined before dispatch")
            else if (mode == "declined") Consequence.success(AiRecordResponse(Record.empty, None,
              base ++ Map("ai.task.disposition" -> "api-declined", "ai.task.reason" -> "pre-dispatch-refusal")))
            else if (mode == "failed") Consequence.success(AiRecordResponse(Record.empty, None,
              base ++ Map("ai.task.disposition" -> "api-failed", "ai.task.reason" -> "provider-failure",
                "ai.execution.provider" -> "openai", "ai.provider.http.status" -> "429",
                "ai.provider.http.request-id" -> "req_native_compiler_fixture")))
            else {
              val supplier = req.properties.find(_.name == "textus-ai.generic-dispatch.encoder")
                .getOrElse(fail("Typed content supplier is absent")).value
                .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
              val prompt = supplier.get().toOption.getOrElse(fail("Typed compiler material is unavailable"))
              val packet = parse(prompt.substring(prompt.lastIndexOf('\n') + 1))
                .fold(error => fail(error.message), identity).hcursor
              reference should startWith (id.split(":bounded-compiler:").head + ":ordered-validation:")
              reference should endWith (":validation")
              packet.get[String]("validationReference").fold(error => fail(error.message), identity) should endWith (":compile")
              packet.get[String]("candidate").toOption shouldBe Some(_repair_log_field(events.head, "candidate"))
              val metadata = base ++ Map("ai.task.disposition" -> "api-completed", "ai.execution.provider" -> "openai",
                "ai.execution.model" -> "gpt-6-astra", "ai.usage.reservation_basis" -> "verified-daily-reservation",
                "ai.usage.input_tokens" -> (if (mode == "rejected") "-8" else "8"),
                "ai.usage.output_tokens" -> (if (mode == "rejected") "unreported" else "13"),
                "ai.usage.total_tokens" -> "21", "ai.usage.input_tokens_source" -> "observed",
                "ai.usage.output_tokens_source" -> "observed", "ai.usage.total_tokens_source" -> "observed",
                "ai.provider.http.request-id" -> "req_native_compiler_fixture")
              val binding = if (mode == "unbound")
                metadata.updated("ai.task.id", "other-attempt").updated("openai.response_id", "fixture-unbound-response")
              else metadata
              val output = _compiler_fixture_reply(prompt, crossSource = mode == "rejected")
              Consequence.success(AiRecordResponse(output, Some("gpt-6-astra"), binding))
            }
          }
        }
        _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root)) { (owner, component, actor, prepare) => {
          val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
            val created = new AiRunnerSocketSet {}
            component.withPort(Component.Port.input(created).orElse(component.port))
            created
          }
          prepare(call => for {
            _ <- call.setupC(_setup_commands_(root, "Goal").size)
            selection = _goal_selection_(input, "fixture-bounded-compiler-selection", "fixture-bounded-compiler-start")
            _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
              selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
              take(ProfileSelectionJsonV1.encodeStorageC(selection))))
            _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
              take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
                selection.participantIdentity, plan)))))
          } yield ())
          def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A =
            read_value[A](take(owner.executeOperationResponseInContext(
              Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)))
          val started = _invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
          def _advance_(): V.GoalPhaseAdvanceResult = _invoke_[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
            NativeWorkflowOperationInputFixture.advance(started.sessionId))
          def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
          GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
          GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
          val implementation = _advance_()
          implementation.work.map(_.kind) shouldBe Some("ImplementStep")
          // The provider serves only the compiler repair; the caller owns the design requests above.
          socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
            SpiMemberMetadata("ai-runner", providerid.name, ComponentInstanceId.default(providerid),
              capabilities = Set("textus-ai.generic-dispatch.v1"), isDefault = true))))
          Files.createDirectories(source.getParent)
          Files.writeString(source, original)
          val result = V.GoalPhaseWorkResult("completed", "Fixture failing Scala source", Vector.empty,
            None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
          val reference = V.WorkflowArtifactReference("bounded-compiler-fixture-implementation", "1")
          _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(Property("sessionId", started.sessionId, None),
            Property("result", result.toRecord(), None), Property("resultReference", reference.toRecord(), None))).accepted shouldBe true
          When("ordinary Advance handles the retained compiler failure and is then called again")
          val first = _advance_()
          val second = _advance_()
          Then("the fixture producer is invoked once and the same Phase retains the actual outcome")
          withClue(otherrequests.mkString("Other requests: ", ", ", "")) { calls shouldBe 1 }
          second.sessionId shouldBe started.sessionId
          def _history_(): Vector[String] = {
            var causes = Vector.empty[String]
            prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map(current =>
              { causes = current.history.map(_.causation.value); () }))
            causes
          }
          _history_().count((cause: String) => (cause: String) == ("ordered-bounded-compiler:intent": String)) shouldBe 1
          _history_().count((cause: String) => (cause: String) == ("ordered-bounded-compiler:result": String)) shouldBe 1
          val attempt = requestbinding("ai.task.id")
          val log = _compiler_events_(attempt)
          val request = requestbinding("ai.task.input-reference")
          val order = log.map(_repair_log_field(_, "event"))
          order shouldBe (Vector("candidate", "selected", "dispatch", "result") ++
            Option.when(mode == "completed")(Vector("adoption", "revalidation")).toVector.flatten)
          log.map(_repair_log_field(_, "session")).distinct shouldBe Vector(started.sessionId)
          log.map(_repair_log_field(_, "request")).distinct shouldBe Vector(request)
          log.map(_repair_log_field(_, "opportunityId")).distinct shouldBe Vector(request)
          log.map(_repair_log_field(_, "workKind")).distinct shouldBe Vector("RepairStep")
          log.map(_repair_log_field(_, "checkout")).distinct shouldBe Vector(checkout.toString)
          val loggedresult = log(3)
          val expectedoutcome = if (mode == "unbound") "unknown" else mode
          _repair_log_field(loggedresult, "reason") shouldBe expectedoutcome
          _repair_log_field(loggedresult, "evidence") shouldBe (started.sessionId + ":bounded-compiler:" + attempt.split(":")(2) + ":result")
          log.map(_.noSpaces).mkString should not include ("req_native_compiler_fixture")
          log.map(_.noSpaces).mkString should not include (original.trim)
          if (mode == "completed") {
            second.work.map(_.kind) shouldBe Some("ReviewStep")
            Files.readString(source).linesIterator.toVector.lastOption shouldBe Some(original.trim.replace("\"bad\"", "42"))
            _history_().count((cause: String) => (cause: String) == (DeterministicRepair.applyIntentCause: String)) shouldBe 1
            _repair_log_field(log(4), "reason") shouldBe "updated"
            _repair_log_field(log(5), "reason") shouldBe "passed"
            _repair_log_field(log(5), "candidate") should not be (_repair_log_field(loggedresult, "candidate"))
          } else {
            Files.readString(source).linesIterator.toVector.lastOption shouldBe Some(original.trim)
            _history_() should not contain (DeterministicRepair.applyIntentCause)
            if (Set("blocked", "declined", "rejected", "failed")(mode)) {
              Then("the fallback RepairStep keeps its confirmed API disposition on the same issued continuation")
              val expectedreason = mode match {
                case "blocked" => "not-dispatched (ai.cost-budget)"
                case "declined" => "not-dispatched (pre-dispatch-refusal)"
                case "rejected" => "returned (proposal-not-admitted)"
                case "failed" => "returned (terminal-provider-failure)"
                case _ => fail("Expected a confirmed ordinary fallback")
              }
              val notice = s"Phase Repair step-1: API $expectedreason."
              Vector(first, second).foreach { response =>
                response.kind shouldBe "Request"
                response.work.map(_.kind) shouldBe Some("RepairStep")
                response.message.sliding(notice.length).count(_ == notice) shouldBe 1
              }
              first.issuedWorkContext should not be empty
              second.issuedWorkContext shouldBe first.issuedWorkContext
              second.message shouldBe first.message
              val assignment = _repair_log_events(checkout).filter(event =>
                _repair_log_field(event, "tool") == "semantic-repair" && _repair_log_field(event, "request") == request)
              assignment.map(_repair_log_field(_, "event")) shouldBe Vector("issued")
              _repair_log_field(assignment.head, "evidence") should startWith (started.sessionId + ":ordered-repair:")
              _repair_log_field(assignment.head, "opportunityId") shouldBe request
            }
            else {
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              second.work shouldBe None
            }
          }
          When("the completion evidence is read twice through authenticated native replay")
          val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
            ComponentCreate(owner, ComponentOrigin.Builtin), component.initializationParameters, actor))
          val port = take(GoalPhaseNativeWorkContinuation.bindC(composition.goal, take(GoalPhaseRuntimeCatalog.loadC()).definition))
          def _operations_(): GoalPhaseWorkComparison.NativeOperations = {
            var operations = GoalPhaseWorkComparison.NativeOperations()
            prepare(call => for {
              catalog <- GoalPhaseRuntimeCatalog.loadC()
              storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
                SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
                composition.goal.instances, composition.goal.continuations)
              reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
              retained <- reader.loadRetainedC(GoalPhaseNativeRun.reference(started.sessionId))(using call.core.executionContext)
                .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Goal start is absent")))
              session = GoalPhaseNativeRun.Session(storage, retained, retained.receipt.payload.value.participantIdentity, retained.current)
              metrics <- port.completionOperationalEvidenceC(session, call.core, includeApprovalSpans = false)
            } yield { operations = metrics._2; () })
            operations
          }
          val operations = _operations_()
          val reread = _operations_()
          Then("only a confirmed provider execution counts as an AI repair attempt and no deterministic application is inferred")
          val facts = operations.calls
          facts.size shouldBe 1
          reread.calls shouldBe facts
          reread.episodes shouldBe operations.episodes
          val fact = facts.head
          Some(fact.invocation) shouldBe requestbinding.get("ai.task.id")
          fact.continuation shouldBe requestbinding.get("ai.task.continuation")
          fact.phaseSession shouldBe Some(started.sessionId)
          val sourcerevision = fact.invocation.split(":")(2)
          fact.source shouldBe (started.sessionId + ":bounded-compiler:" + sourcerevision + ":result")
          fact.revision shouldBe (sourcerevision.toLong + 2)
          fact.route shouldBe None
          fact.mode shouldBe Some("compiler-repair")
          fact.retry shouldBe None
          fact.fallback shouldBe None
          val completed = Set("completed", "rejected")(mode)
          val confirmed = completed || mode == "failed"
          val nonstart = mode match {
            case "blocked" => Some("budget-refused")
            case "declined" => Some("declined")
            case _ => None
          }
          fact.execution shouldBe (if (confirmed) "confirmed" else if (nonstart.nonEmpty) "not-run" else "unknown")
          fact.nonstartReason shouldBe nonstart
          fact.outcome shouldBe (if (mode == "failed") Some("failed") else Option.when(completed)("completed"))
          fact.provider shouldBe Option.when(confirmed)("openai")
          fact.model shouldBe Option.when(completed)("gpt-6-astra")
          fact.input shouldBe Option.when(mode == "completed")(8L)
          fact.output shouldBe Option.when(mode == "completed")(13L)
          fact.total shouldBe Option.when(completed)(21L)
          fact.inputSource shouldBe Option.when(mode == "completed")("observed")
          fact.outputSource shouldBe Option.when(mode == "completed")("observed")
          fact.totalSource shouldBe Option.when(completed)("observed")
          val episode = operations.episodes.find(_.scope == "step-1").getOrElse(fail("Missing validation repair episode"))
          episode.attempts shouldBe Option.when(confirmed)(attempt).toVector
          episode.aiRepair shouldBe Option.when(confirmed)(true)
          episode.applications shouldBe empty
          calls shouldBe 1
          _compiler_events_(attempt) shouldBe log
        }}
      }
    }
  }

  "The native Circe repair" should {
    _native_circe_repair_case in {
      Given("the packaged runtime and a workspace with an independent product check")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      Vector(true, false).foreach { passes =>
        val scenario = F.fresh("circe-native-" + (if (passes) "pass" else "rollback"),
          sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable),
          selectedGoalPaths = Some(Vector("src/test/scala/RepairExample.scala", "build.sbt", "value.txt")))
        _install_empty_http_plan(scenario)
        val configpath = scenario.root.resolve(".textus/config.json")
        val config = parse(Files.readString(configpath)).fold(error => fail(error.message), identity)
        val rule = PrimaryGenerationHistorySpecificationFixture.rule.mapObject(
          _.add("sourceRoots", Json.arr(Json.fromString("src/test/scala"))))
        Files.writeString(configpath, config.mapObject(_.add("sm-workflow.source.history.style", Json.fromString("goldenport"))
          .add("sm-workflow.source.history.rule", rule)).spaces2)
        _install_source_proof_git(scenario)
        _formatter_strategy_config(scenario)
        val descriptor = _isolated_test_descriptor(scenario)
        scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2)), Some(descriptor)))
        val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
        withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
        scenario.selectPreparedImport(prepared)
        val repository = Path.of(scenario.host.target.root)
        val source = repository.resolve("src/test/scala/RepairExample.scala")
        val original = """object RepairExample {
          |  def fail(message: String): String = throw new IllegalArgumentException(message)
          |  def render(value: Either[io.circe.Error, String]): String = value
          |    .fold(error => fail(error.message), identity)
          |}
          |""".stripMargin
        val circe = Path.of(classOf[io.circe.Error].getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath()
        val quoted = io.circe.Json.fromString(circe.toString).noSpaces
        val task = scenario.ownTask("circe-repair-task")
        val started = scenario.start().business[V.GoalPhaseStartResult]
        scenario.retain(task, started)
        _formatter_adopt_strategies(scenario, task)
        val implementation = scenario.readGoalPhaseResult(scenario.advance(task))
        implementation.work.getOrElse(fail("expected implementation work")).kind shouldBe "ImplementStep"
        Files.writeString(source, original)
        Files.writeString(repository.resolve("build.sbt"), s"""scalaVersion := "3.3.8"
          |Test / unmanagedClasspath += Attributed.blank(file($quoted))
          |Test / test := (Test / runMain).toTask(" ProductCheck").value
          |""".stripMargin)
        Files.writeString(repository.resolve("value.txt"), if (passes) "expected\n" else "incorrect\n")
        val result = V.GoalPhaseWorkResult("completed", "Fixture inputs for actual native validation", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val reference = V.WorkflowArtifactReference("circe-fixture-implementation", "1")
        scenario.call("command", implementation.submitOperation.getOrElse(fail("expected submit operation")), Vector("--sessionId", implementation.submitSessionId.getOrElse(fail("expected submit session")),
          "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
          "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
          "--executionEvidence", _fixture_execution(implementation, reference)))
          .business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        When("native validation attempts the Circe correction and runs the independent check")
        val advance = scenario.advance(task)
        val control = advance.business[V.GoalPhaseAdvanceResult]
        val next = scenario.readGoalPhaseResult(advance)
        def authoredSource: String = {
          val managedHeader = raw"(?s)\A/\*\*\n \* @since   ([A-Z][a-z]{2}\.\s+\d{1,2}, \d{4})\n \* @version \1\n \*/\n(.*)\z".r
          Files.readString(source) match {
            case managedHeader(_, body) => body
            case _ => fail("expected the canonical initial managed source history header")
          }
        }
        Then("the correction is retained after a passing check and restored after a failing check")
        if (passes) {
          next.work.getOrElse(fail("expected review work")).kind shouldBe "ReviewStep"
          val validation = control.controlSummary.flatMap(_.getRecord("validation"))
          validation.flatMap(_.getString("outcome")) shouldBe Some("passed")
          val sourceRevision = validation.flatMap(_.getString("source_revision"))
          sourceRevision should not be empty
          next.work.getOrElse(fail("expected review work")).checksReceipt shouldBe sourceRevision.map { revision =>
            s"${started.sessionId}:ordered-validation:$revision:validation"
          }
          authoredSource shouldBe original.replace("error.message", "error.getMessage")
          Files.readString(scenario.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 1
        } else {
          (next.work.exists(work => "RepairStep".equals(work.kind)) || "Human".equals(next.kind)) shouldBe true
          authoredSource shouldBe original
          Files.readString(scenario.root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 1
        }
      }
    }
  }
  "Metals proposal admission" should {
    "project only one exact complete typed compiler failure" in {
      val source = "            .fold(error => fail(error.message), identity)"
      val column = source.indexOf(".message") + 1
      val output = Vector(
        s"[error] -- [E008] Not Found Error: /work/src/main/scala/A.scala:395:$column ",
        s"[error] 395 |$source", "[error]     |                                ^^^^^^^^^^^^^",
        "[error]     |                       value message is not a member of io.circe.Error",
        "[error] one error found", "[error] (Test / compileIncremental) Compilation failed").mkString("\n") + "\n"
      val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      def payload(text: String, truncated: Boolean = false): GoalPhaseNativeValidation.Payload = {
        val bytes = text.getBytes(UTF_8).toVector
        val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
          ProcessExecutionCapture(bytes, bytes.size.toLong, truncated), ProcessExecutionCapture(Vector.empty, 0L, false),
          Vector.empty, 1L, "fixture-compile")
        val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), text, "",
          Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
        GoalPhaseNativeValidation.Payload("1", "step", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40),
          Vector(check), Vector(receipt), Some("repair-required"))
      }
      val original = payload(output)
      val expected = DeterministicCompilerFinding("compile", "/work/src/main/scala/A.scala", 395, column, source)
      deterministicCompilerFinding(original) shouldBe Some(expected)
      compilerPatternDisposition(original) shouldBe Some(true)
      compilerPatternDisposition(payload(output, truncated = true)) shouldBe None
      compilerPatternDisposition(payload(output.replace(s":395:$column", s":395:${column + 1}"))) shouldBe Some(false)
      compilerLocator(original).map(x => (x.checkIdentity, x.path, x.line, x.column)) shouldBe
        Some(("compile", "/work/src/main/scala/A.scala", 395, column))
      compilerLocator(original).map(_.message.contains("value message is not a member")) shouldBe Some(true)
      compilerLocator(original.copy(outcome = Some("repair-limit-reached"))) shouldBe None
      compilerLocator(payload(output, truncated = true)) shouldBe None
      compilerLocator(payload(output + output)) shouldBe None
      compilerLocator(original.copy(receipts = original.receipts.map(_.copy(identity = "another-check")))) shouldBe None
      val footer = "[error] Total time: 1 s, completed 2026/11/22 20:11:04\n"
      deterministicCompilerFinding(payload(output + footer)) shouldBe Some(expected)
      deterministicCompilerFinding(payload(output + footer + "[error] another error\n")) shouldBe None
      deterministicCompilerFinding(payload(output + footer + footer)) shouldBe None
      deterministicCompilerFinding(payload(footer + output)) shouldBe None
      deterministicCompilerFinding(original.copy(outcome = Some("repair-limit-reached"))) shouldBe Some(expected)
      deterministicCompilerFinding(payload(output, truncated = true)) shouldBe None
      deterministicCompilerFinding(payload(output + "[error] another error\n")) shouldBe None
      deterministicCompilerFinding(payload(output + "[info] - other *** FAILED ***\n")) shouldBe None
      deterministicCompilerFinding(payload(output.replace("one error found", "two errors found"))) shouldBe None
      deterministicCompilerFinding(payload(output.replace(s":395:$column", s":395:${column + 1}"))) shouldBe None
      deterministicCompilerFinding(original.copy(outcome = Some("passed"))) shouldBe None
      val receipt = original.receipts match {
        case Vector(value) => value
        case _ => fail("expected exactly one fixture receipt")
      }
      val diagnosis = IncrementalSbtFailureDiagnosis.extract(receipt, check.kind, original.sourceRevision, original.candidate)
      val intent = WorkflowSbtCompletion.Intent(
        take(org.goldenport.cncf.processexecution.StoredProcessExecutionId.parseC("619786cb-62bd-478f-af40-b25fe87b3e11")),
        take(WorkflowSbtCompletion.Context.createC(
          org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity("session"), Some("step"),
          original.sourceRevision, original.candidate, check.identity, 0)),
        take(WorkflowSbtCompletion.Target.fromC(org.goldenport.cncf.processexecution.SbtTarget(
          take(org.goldenport.cncf.workspace.WorkspaceId.parseC("compiler-fixture"))))),
        org.goldenport.cncf.processexecution.SbtOperation.Compile)
      val reference = WorkflowSbtCompletion.Reference(intent, "fixture-compile", output.getBytes(UTF_8).length.toLong,
        0L, true, true, 1L, "exited", Some(1), diagnosis = Some(diagnosis),
        compilerFinding = retainedCompilerFinding(receipt, check.kind, diagnosis))
      val managed = RepositorySyncNativeMergeValidation.managedSbtReceipt(check.identity, receipt.sbt.get, reference)
      val compact = original.copy(receipts = Vector(managed))
      managed.processObservation shouldBe None
      managed.stdout shouldBe empty
      deterministicCompilerFinding(compact) shouldBe Some(expected)
      compilerPatternDisposition(compact) shouldBe Some(true)
      compilerLocator(compact) shouldBe compilerLocator(original)
      compilerLocator(compact.copy(receipts = Vector(managed.copy(
        managedSbt = Some(reference.copy(stdoutComplete = false)))))) shouldBe None
      val root = Path.of("/work")
      val text = "// unrelated\n" * 394 + source + "\n"
      def _edit_(value: RepositorySyncNativeMergeValidation.Receipt, content: String) =
        compilerEdit(value, check.kind, diagnosis, root, original.candidate.tree, Vector("src/main/scala/A.scala" -> content))
      Vector(receipt, managed).foreach(value => _edit_(value, text) shouldBe
        Some("src/main/scala/A.scala" -> text.replace("error.message", "error.getMessage")))
      _edit_(receipt, text.replace("error.message", "other.message")) shouldBe None
      compilerEdit(receipt, check.kind, diagnosis, root, original.candidate.tree, Vector("src/main/scala/B.scala" -> text)) shouldBe None
      val changed = receipt.copy(stdout = output + "changed")
      deterministicCompilerFinding(original.copy(receipts = Vector(changed))) shouldBe None
    }
    "bind a closed Record replacement to the trusted compiler material" in {
      Given("an owned source and the diagnostic from its failed check")
      val document = Document("file:///work/src/main/scala/A.scala", "b" * 40, 0, "object A { val x = missing }\n")
      val diagnostic = Diagnostic("scala-compiler", document.uri, document.revision, 0, "compiler-error",
        Range(Position(0, 19), Position(0, 19)), "Not found: missing")
      val material = CompilerMaterial("session", "12", document.revision, "11:compile", "src/main/scala/A.scala",
        "sm-workflow-repository", document, diagnostic)
      val task = GoalPhaseApiReview.compilerTask(material, "attempt", "continuation", "retained:validation", 8192)
        .getOrElse(fail("Expected a bounded compiler task"))
      task.kind shouldBe "compiler-repair"
      task.binding("ai.task.input-reference") shouldBe "retained:validation"
      task.prompt should include ("Not found: missing")
      task.prompt should not include document.uri
      GoalPhaseApiReview.compilerTask(material, "attempt", "continuation", "retained:validation", 64) shouldBe None
      val reply = Json.obj("candidate" -> Json.fromString(material.candidate),
        "validationReference" -> Json.fromString(material.validationReference), "path" -> Json.fromString(material.path),
        "range" -> Json.obj("start" -> Json.obj("line" -> Json.fromInt(0), "character" -> Json.fromInt(19)),
          "end" -> Json.obj("line" -> Json.fromInt(0), "character" -> Json.fromInt(26))),
        "expectedSource" -> Json.fromString("missing"), "replacement" -> Json.fromString("present"))
      When("the closed response is projected without applying it")
      val proposed = compilerReplyC(material, GoalPhaseNativeMetadata.record(reply)).toOption
      Then("the exact preimage and rendered replacement are retained")
      proposed.map(_.expected) shouldBe Some(document.text)
      proposed.map(_.patched) shouldBe Some("object A { val x = present }\n")
      compilerReply(material, reply.deepMerge(Json.obj("path" -> Json.fromString("src/main/scala/B.scala")))).isLeft shouldBe true
      compilerReply(material, reply.deepMerge(Json.obj("candidate" -> Json.fromString("c" * 40)))).isLeft shouldBe true
      compilerReply(material, reply.deepMerge(Json.obj("validationReference" -> Json.fromString("other")))).isLeft shouldBe true
      compilerReply(material, reply.deepMerge(Json.obj("expectedSource" -> Json.fromString("other")))).isLeft shouldBe true
      compilerReply(material, reply.deepMerge(Json.obj("extra" -> Json.fromBoolean(true)))).isLeft shouldBe true
    }
    "use a compiler-selected span only when the location, source echo and caret agree" in {
      val source = "object A { val x = missing }"
      val document = Document("file:///work/src/main/scala/A.scala", "b" * 40, 0, source + "\n")
      val start = Position(0, source.indexOf("missing"))
      val span = Range(start, Position(0, start.character + "missing".length))
      val header = s"[error] -- [E006] Not Found Error: /work/src/main/scala/A.scala:1:${start.character}"
      val caret = "[error]   |" + (" " * start.character) + "^^^^^^^"
      val point = start.copy(character = start.character - 1)
      val diagnostic = Diagnostic("scala-compiler", document.uri, document.revision, 0, "compiler-error",
        Range(point, point), Vector(header, "[error] 1 |" + source, caret).mkString("\n"))
      val material = CompilerMaterial("session", "12", document.revision, "11:compile", "src/main/scala/A.scala",
        "sm-workflow-repository", document, diagnostic)
      compilerDiagnosticSelection(material) shouldBe Some(span -> "missing")
      val reply = Json.obj("replacement" -> Json.fromString("present"))
      compilerReply(material, reply).toOption.map(_.patched) shouldBe Some("object A { val x = present }\n")
      compilerReply(material, reply.mapObject(_.add("path", Json.fromString("other.scala")))).isLeft shouldBe true
      compilerReply(material, Json.obj("replacement" -> Json.fromString("missing"))).isLeft shouldBe true
      val shifted = diagnostic.copy(message = diagnostic.message.replace(caret, caret.replace("|", "| ")))
      compilerDiagnosticSelection(material.copy(diagnostic = shifted)) shouldBe None
      val crossed = material.copy(document = document.copy(text = source.replace("missing", "changed") + "\n"))
      compilerDiagnosticSelection(crossed) shouldBe None
      compilerReply(crossed, reply).isLeft shouldBe true
    }
    "retain only bounded exact transaction records without inferring a result" in {
      val transaction = Transaction("session", "12", "a" * 40, "validation:1", "src/A.scala", "old", "new", "sm-workflow-repository")
      val intent = TransactionRecord(transaction, "apply", None)
      transactionCodec.decode(transactionCodec.encode(intent)) shouldBe Right(intent)
      val applied = intent.copy(outcome = Some("updated"))
      transactionCodec.decode(transactionCodec.encode(applied)) shouldBe Right(applied)
      val conflict = intent.copy(outcome = Some("conflict"))
      transactionCodec.decode(transactionCodec.encode(conflict)) shouldBe Right(conflict)
      transactionCodec.decode(transactionCodec.encode(intent.copy(outcome = Some("success")))).isLeft shouldBe true
      validTransaction(transaction.copy(candidate = "c" * 64)) shouldBe true
      Vector("", "a" * 39, "A" * 40, "g" * 40, "a" * 65).foreach { invalid =>
        validTransaction(transaction.copy(candidate = invalid)) shouldBe false
        transactionCodec.decode(transactionCodec.encode(intent.copy(transaction = transaction.copy(candidate = invalid)))).isLeft shouldBe true
      }
      validTransaction(transaction.copy(path = "../outside.scala")) shouldBe false
      validTransaction(transaction.copy(expected = "new")) shouldBe false
      validTransaction(transaction.copy(expected = "x" * (1024 * 1024 + 1))) shouldBe false
      validTransaction(transaction.copy(sourceRevision = "0")) shouldBe false
      validTransaction(transaction.copy(workspace = " sm-workflow-repository")) shouldBe false
      val rollback = Rollback("28", "b" * 64, "28:test-only")
      val reverse = TransactionRecord(transaction, "rollback", None, Some(rollback))
      transactionCodec.decode(transactionCodec.encode(reverse)) shouldBe Right(reverse)
      Vector("", "b" * 39, "B" * 40, "g" * 40, "b" * 65).foreach { invalid =>
        transactionCodec.decode(transactionCodec.encode(reverse.copy(rollback = Some(rollback.copy(
          failedCandidate = invalid))))).isLeft shouldBe true
      }
      transactionCodec.decode(transactionCodec.encode(reverse.copy(rollback = Some(rollback.copy(
        failedCandidate = "b" * 40))))).isRight shouldBe true
      transactionCodec.decode(transactionCodec.encode(reverse.copy(rollback = None))).isLeft shouldBe true
      transactionCodec.decode(transactionCodec.encode(reverse.copy(rollback = Some(rollback.copy(
        sourceRevision = transaction.sourceRevision))))).isLeft shouldBe true
      transactionCodec.decode(transactionCodec.encode(reverse.copy(rollback = Some(rollback.copy(
        failedCandidate = transaction.candidate))))).isLeft shouldBe true
    }
    "admit only an owned candidate-bound compiler replacement near its diagnostic" in {
      Given("a candidate document and one compiler diagnostic")
      val document = Document("file:///work/A.scala", "tree-1", 7, "val name = old\n" + ("x" * 5000))
      val range = Range(Position(0, 11), Position(0, 14))
      val diagnostic = Diagnostic("scala-compiler", document.uri, document.revision, document.version,
        "E1", range, "invalid name")
      val action = Action("scala-compiler", "replacement", diagnostic,
        Vector(Edit(document.uri, document.version, range, "new")))
      When("the exact observed source is replaced")
      val result = compilerReplacement(action, document, Set(document.uri), "old")
      Then("the pure rendering changes only that span")
      result.flatMap(render(_, document)) shouldBe Right(document.text.replace("old", "new"))
      When("the candidate, expected source, ownership, or edit is invalid")
      Then("no replacement is admitted")
      compilerReplacement(action, document.copy(revision = "tree-2"), Set(document.uri), "old").isLeft shouldBe true
      compilerReplacement(action, document.copy(version = 8), Set(document.uri), "old").isLeft shouldBe true
      compilerReplacement(action, document.copy(uri = "file:///work/B.scala"), Set(document.uri), "old").isLeft shouldBe true
      compilerReplacement(action, document, Set.empty, "old").isLeft shouldBe true
      compilerReplacement(action, document, Set(document.uri), "other").isLeft shouldBe true
      compilerReplacement(action, document, Set(document.uri), "").isLeft shouldBe true
      compilerReplacement(action.copy(edits = Vector(action.edits.headOption.getOrElse(fail("expected one edit")).copy(replacement = "old"))), document, Set(document.uri), "old").isLeft shouldBe true
      compilerReplacement(action.copy(edits = Vector(action.edits.headOption.getOrElse(fail("expected one edit")).copy(replacement = "\u0000"))), document, Set(document.uri), "old").isLeft shouldBe true
      compilerReplacement(action.copy(edits = Vector(action.edits.headOption.getOrElse(fail("expected one edit")).copy(replacement = 0xd800.toChar.toString))), document, Set(document.uri), "old").isLeft shouldBe true
      val outside = Range(Position(0, 11), Position(0, 100))
      compilerReplacement(action.copy(edits = Vector(action.edits.headOption.getOrElse(fail("expected one edit")).copy(range = outside))), document, Set(document.uri), "old").isLeft shouldBe true
      val unrelated = Range(Position(1, 4990), Position(1, 4991))
      compilerReplacement(action.copy(edits = Vector(action.edits.headOption.getOrElse(fail("expected one edit")).copy(range = unrelated))), document, Set(document.uri), "x").isLeft shouldBe true
      compilerReplacement(action.copy(edits = action.edits ++ action.edits), document, Set(document.uri), "old").isLeft shouldBe true
    }
    "propose the observed Circe compiler correction only for the exact bound shape" in {
      Given("the Scala 3 E008 receiver evidence and a handwritten snapshot")
      val line = "  .fold(error => fail(error.message), identity)"
      val column = line.indexOf("message")
      val document = Document("file:///work/A.scala", "r1", 7, line + "\n")
      val range = Range(Position(0, column), Position(0, column + 7))
      val diagnostic = Diagnostic("scala-compiler", document.uri, "r1", 7, "E008", range,
        "value message is not a member of io.circe.Error")
      val finding = CirceMessageFinding(diagnostic, "receipt:compiler", 3, "io.circe.Error", handwritten = true)
      When("the recipe admits the exact member replacement")
      val result = circeErrorMessage(finding, document, Set(document.uri))
      Then("the patch retains the compiler finding and distinguishes native patch provenance")
      result.map(_.action.edits) shouldBe Right(Vector(Edit(document.uri, 7, range, "getMessage")))
      result.flatMap(render(_, document)) shouldBe Right(line.replace("error.message", "error.getMessage") + "\n")
      result.flatMap(render(_, document.copy(text = document.text + " "))).isLeft shouldBe true
      result.flatMap(render(_, document.copy(revision = "r2"))).isLeft shouldBe true
      result.toOption.flatMap(_.action.nativeProvenance) shouldBe Some(NativeProvenance(
        "circe-error-get-message-v1", "receipt:compiler", Some(3), Some("io.circe.Error")))
      When("the compiler, source, range or authority is not the one observed")
      Then("the recipe fails closed")
      circeErrorMessage(finding, document, Set.empty).isLeft shouldBe true
      circeErrorMessage(finding.copy(handwritten = false), document, Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding.copy(scalaMajor = 2), document, Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding.copy(receiverType = "unknown"), document, Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding.copy(diagnostic = diagnostic.copy(code = "E007")), document, Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding.copy(diagnostic = diagnostic.copy(producer = "metals")), document, Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding, document.copy(revision = "r2"), Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding.copy(diagnostic = diagnostic.copy(range = Range(Position(0, 0), Position(0, 7)))), document, Set(document.uri)).isLeft shouldBe true
      circeErrorMessage(finding, document.copy(text = line.replace("error.message", "other.message") + "\n"), Set(document.uri)).isLeft shouldBe true
      val comment = document.copy(text = "/*\n" + line + "\n*/")
      val embedded = finding.copy(diagnostic = diagnostic.copy(range = Range(Position(1, column), Position(1, column + 7))))
      circeErrorMessage(embedded, comment, Set(document.uri)).isLeft shouldBe true
      val literal = document.copy(text = "\"\"\"\n" + line + "\n\"\"\"")
      circeErrorMessage(embedded, literal, Set(document.uri)).isLeft shouldBe true
      And("the current Circe API exposes getMessage but not message")
      assertDoesNotCompile("""val error: io.circe.Error = ???; error.message""")
      assertCompiles("""val error: io.circe.Error = ???; error.getMessage""")
    }
    "propose only the extra terminal LF identified by a trusted native finding" in {
      Given("an owned handwritten Scala snapshot and a revision-bound review finding")
      val document = Document("file:///work/A.scala", "r1", 7, "object A\n\n\n")
      val range = Range(Position(1, 0), Position(3, 0))
      val diagnostic = Diagnostic("phase-review", document.uri, document.revision, document.version,
        "terminal-lf", range, "extra terminal LF")
      val finding = TerminalLfFinding(diagnostic, "receipt:1", handwritten = true)
      When("the native recipe constructs and admits its bounded proposal")
      val result = terminalLf(finding, document, Set(document.uri))
      Then("the patch preserves the diagnostic and attributes the built-in recipe separately")
      result.map(_.action.edits) shouldBe Right(Vector(Edit(document.uri, 7, range, "")))
      result.flatMap(render(_, document)) shouldBe Right("object A\n")
      result.toOption.flatMap(_.action.nativeProvenance) shouldBe Some(NativeProvenance("terminal-lf-v1", "receipt:1"))
      When("ownership, provenance, source shape or diagnostic binding differs")
      Then("no patch is admitted")
      terminalLf(finding, document, Set.empty).isLeft shouldBe true
      terminalLf(finding.copy(handwritten = false), document, Set(document.uri)).isLeft shouldBe true
      terminalLf(finding.copy(evidenceReference = ""), document, Set(document.uri)).isLeft shouldBe true
      terminalLf(finding.copy(diagnostic = diagnostic.copy(producer = "metals")), document, Set(document.uri)).isLeft shouldBe true
      terminalLf(finding.copy(diagnostic = diagnostic.copy(range = Range(Position(0, 0), Position(0, 1)))), document, Set(document.uri)).isLeft shouldBe true
      terminalLf(finding, document.copy(revision = "r2"), Set(document.uri)).isLeft shouldBe true
      terminalLf(finding, document.copy(text = "\n\n"), Set(document.uri)).isLeft shouldBe true
      terminalLf(finding, document.copy(text = "object A\u0000\n\n\n"), Set(document.uri)).isLeft shouldBe true
      terminalLf(finding, document.copy(text = "object A\n"), Set(document.uri)).isLeft shouldBe true
    }
    "exchange and attest a versioned edit while ignoring command alternatives" in {
      Given("an owned snapshot and a fixture-only rule for an exact diagnostic and edit")
      val document = Document("file:///work/A.scala", "r1", 7, "abc")
      val range = Range(Position(0, 0), Position(0, 1))
      val diagnostic = Diagnostic("metals", document.uri, "r1", 7, "E1", range, "example")
      val rule = new Rule {
        def accepts(document: Document, diagnostic: Diagnostic, action: Action): Boolean =
          diagnostic.code.equals("E1") && diagnostic.message.equals("example") && document.text.equals("abc") &&
            action.producer.equals("metals") && action.edits.equals(Vector(Edit(document.uri, 7, range, "x")))
      }
      val jsonrange = Json.obj("start" -> Json.obj("line" -> Json.fromInt(0), "character" -> Json.fromInt(0)),
        "end" -> Json.obj("line" -> Json.fromInt(0), "character" -> Json.fromInt(1)))
      val edit = Json.obj("range" -> jsonrange, "newText" -> Json.fromString("x"))
      val action = Json.obj("title" -> Json.fromString("fix"), "edit" -> Json.obj("documentChanges" -> Json.arr(Json.obj(
        "textDocument" -> Json.obj("uri" -> Json.fromString(document.uri), "version" -> Json.fromInt(7)), "edits" -> Json.arr(edit)))))
      var calls = Vector.empty[String]
      var response = Json.arr(Json.obj("title" -> Json.fromString("command"), "command" -> Json.obj()), action)
      val channel = new ScalaMetalsRepair.Transport {
        def request(method: String, params: Json, timeoutMillis: Int): Either[String, Json] = {
          calls = calls :+ method
          method match {
            case "initialize" => Right(Json.obj("capabilities" -> Json.obj("codeActionProvider" -> Json.True)))
            case "textDocument/codeAction" => Right(response)
            case "shutdown" => Right(Json.Null)
            case _ => Left("unexpected")
          }
        }
        def notify(method: String, params: Json): Either[String, Unit] = { calls = calls :+ method; Right(()) }
      }
      When("the adapter negotiates and receives the proposals")
      val result = ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(), Some(channel), "file:///work", document, diagnostic, Set(document.uri), Vector(rule))
      Then("only the attested snapshot-bound patch is returned and the lifecycle is closed")
      result match {
        case ScalaMetalsRepair.Available(patch) => patch.document shouldBe document
        case other => fail(other.toString)
      }
      calls shouldBe Vector("initialize", "initialized", "textDocument/didOpen", "textDocument/codeAction", "textDocument/didClose", "shutdown", "exit")
      When("competing actions, a crossed version, or a projection limit is returned")
      response = Json.arr(action, action)
      ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(), Some(channel), "file:///work", document, diagnostic, Set(document.uri), Vector(rule)) shouldBe ScalaMetalsRepair.Unavailable("competing admissible actions")
      ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(maxActions = 1), Some(channel), "file:///work", document, diagnostic, Set(document.uri), Vector(rule)).isInstanceOf[ScalaMetalsRepair.Malformed] shouldBe true
      response = Json.arr(action.deepMerge(Json.obj("edit" -> Json.obj("documentChanges" -> Json.arr(Json.obj(
        "textDocument" -> Json.obj("uri" -> Json.fromString(document.uri), "version" -> Json.fromInt(8)), "edits" -> Json.arr(edit)))))))
      ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(), Some(channel), "file:///work", document, diagnostic, Set(document.uri), Vector(rule)) shouldBe ScalaMetalsRepair.NoAction
      Then("none produces a patch")
      When("the owned selection is stale")
      calls = Vector.empty
      ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(), Some(channel), "file:///work", document.copy(revision = "r2"), diagnostic, Set(document.uri), Vector(rule)).isInstanceOf[ScalaMetalsRepair.Malformed] shouldBe true
      Then("no transport call occurs")
      calls shouldBe empty
    }
    "reject stale, unowned, overlapping and invalid UTF-16 proposals" in {
      Given("a selected document and an attesting fixture rule")
      val document = Document("file:///work/A.scala", "r", 1, "😀")
      val range = Range(Position(0, 0), Position(0, 2))
      val diagnostic = Diagnostic("metals", document.uri, "r", 1, "E", range, "m")
      val action = Action("metals", "fixture", diagnostic, Vector(Edit(document.uri, 1, range, "x")))
      val rule = new Rule { def accepts(document: Document, diagnostic: Diagnostic, action: Action): Boolean = true }
      When("the ownership, revision or ranges are invalid")
      Then("admission fails")
      admit(action, document, Set.empty, Vector(rule), Limits(2, 10)).isLeft shouldBe true
      admit(action, document.copy(revision = "other"), Set(document.uri), Vector(rule), Limits(2, 10)).isLeft shouldBe true
      admit(action.copy(edits = action.edits ++ action.edits), document, Set(document.uri), Vector(rule), Limits(2, 10)).isLeft shouldBe true
      val split = Range(Position(0, 1), Position(0, 2))
      admit(action.copy(edits = Vector(Edit(document.uri, 1, split, "x"))), document, Set(document.uri), Vector(rule), Limits(2, 10)).isLeft shouldBe true
    }
    "report unavailable and reject malformed configuration" in {
      Given("a selected document without a transport")
      val document = Document("file:///work/A.scala", "r", 1, "a")
      val diagnostic = Diagnostic("metals", document.uri, "r", 1, "E", Range(Position(0, 0), Position(0, 1)), "m")
      When("the service is absent or disabled")
      Then("neither is an actionable result")
      ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(), None, "file:///work", document, diagnostic, Set(document.uri), Vector.empty) shouldBe ScalaMetalsRepair.Unavailable("transport unavailable")
      ScalaMetalsRepair.actions(ScalaMetalsRepair.Policy(enabled = false), None, "file:///work", document, diagnostic, Set(document.uri), Vector.empty) shouldBe ScalaMetalsRepair.Unavailable("disabled")
      WorkflowProjectDeclaration.metalsPolicyC(Json.obj()).toOption.nonEmpty shouldBe true
      WorkflowProjectDeclaration.metalsPolicyC(Json.obj("validation" -> Json.obj("metals" -> Json.Null))).toOption.nonEmpty shouldBe false
      WorkflowProjectDeclaration.metalsPolicyC(Json.obj("validation" -> Json.obj("metals" -> Json.obj("unexpected" -> Json.True)))).toOption.nonEmpty shouldBe false
    }
  }

  "Packaged Metals repair" should {
    _early_repair_formatting_case in {
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "completed", formatter = true,
        captureFormatterCompileInputs = true, testFormattedRepair = true)
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-metals-formatting")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val issued = scenario.readGoalPhaseResult(scenario.advance(task))
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      Files.createDirectories(source.getParent)
      Files.writeString(source, "import MissingPackage.Member\nobject RepairExample { val value=1 }\n")
      val result = V.GoalPhaseWorkResult("completed", "Fixture early repair candidate", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None,
        diagnosticRepair = None, contextAssessment = None)
      val submitted = scenario.call("command", issued.submitOperation.get, Vector("--sessionId", issued.submitSessionId.get,
        "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
        "--resultReference", NativeCallerExecutionFixture.json(V.WorkflowArtifactReference("metals-formatting-implementation", "1").toRecord()).noSpaces,
        "--executionEvidence", _fixture_execution(issued, V.WorkflowArtifactReference("metals-formatting-implementation", "1"))))
      submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val (control, next) = Iterator.continually(scenario.advance(task)).take(8)
        .map(result => result -> scenario.readGoalPhaseResult(result))
        .find((_, result) => result.work.exists(value => Set("ReviewStep", "RepairStep")(value.kind)))
        .getOrElse(fail("No successor was issued"))
      val work = next.work.getOrElse(fail("Missing successor work"))
      withClue(next.message) { work.kind shouldBe "ReviewStep" }
      val formatted = Files.readString(source)
      formatted should include ("val value = 1")
      formatted should not include ("MissingPackage")
      scenario.candidateSource(work.candidate.getOrElse(fail("Missing review candidate")).tree, _compiler_path) shouldBe formatted
      val checks = work.review.getOrElse(fail("Missing review checks")).checks
      checks.map(check => check.identity -> check.exitCode) shouldBe Vector(
        "compile" -> Some(0), "repaired-source-test" -> Some(0))
      checks.last.sbt.map(value => value.kind -> value.outcome) shouldBe Some("test" -> "succeeded")
      _review_check_output(scenario, control, checks.last.identity) should include ("PRODUCT_CHECK_PASSED")
      val formattedHash = GoalPhaseNativeScalaCleanup.hashText(formatted)
      val previews = _retained_formatter_previews(scenario)
      previews.size should be >= 2
      previews.exists { preview =>
        val fields = preview.hcursor
        fields.get[String]("program").toOption.nonEmpty &&
          (fields.get[String]("outputHash").toOption.contains(formattedHash) ||
            fields.get[String]("sourceHash").toOption.contains(formattedHash))
      } shouldBe true
      val inputs = Files.list(scenario.root.resolve("formatter-compile-inputs"))
      val captured = try inputs.toArray.map(_.asInstanceOf[Path]).toVector
        .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
      captured.exists(_.contains("MissingPackage")) shouldBe true
      captured.lastOption shouldBe Some(formatted)
      val events = _repair_log_events(repository)
      events.exists(row => _repair_log_field(row, "tool") == "metals" &&
        _repair_log_field(row, "event") == "revalidation" && _repair_log_field(row, "reason") == "passed") shouldBe true
      events.exists(row => _repair_log_field(row, "tool") == "scalafix" && _repair_log_field(row, "event") == "dispatch") shouldBe false
      events.exists(row => _repair_log_field(row, "tool") == "semantic-repair") shouldBe false
    }

    _packaged_metals_case in {
      Given("an isolated installed runtime and a Metals fixture that observes the Scala 3 log from inside codeAction")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      Vector((false, "completed"), (true, "completed"), (false, "refactor"),
        (false, "source"), (false, "unavailable")).foreach { (scala3, mode) =>
        val inspectlog = scala3 && mode == "completed"
        val server = if (inspectlog) metalsServerSource.replace("        if mode == \"timeout\":",
          s"""        path = trace.parent / "repository" / "target/sm-workflow/logs/${GoalPhaseRepairExecutionLog.FILENAME}"
            |        events = [json.loads(line) for line in path.read_text().splitlines()]
            |        metals = [event for event in events if event["tool"] == "metals"]
            |        dispatches = [event for event in metals if event["event"] == "dispatch"]
            |        if len(dispatches) != 1 or any(
            |            event["event"] == "result" and event["attempt"] == dispatches[0]["attempt"]
            |            for event in metals
            |        ):
            |            raise RuntimeError("Metals dispatch must be visible before the result")
            |        log("runtime-log:dispatch-visible-before-result")
            |        if mode == "timeout":""".stripMargin) else metalsServerSource
        val scenario = F.freshPackagedMetals(car, scala3, server, mode)
        _install_empty_http_plan(scenario)
        _formatter_strategy_config(scenario)
        val descriptor = _isolated_test_descriptor(scenario)
        scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.headOption.getOrElse(fail("Candidate command is empty"))),
          car, Some(command(2)), Some(descriptor)))
        val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
        withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
        scenario.selectPreparedImport(prepared)
        val task = scenario.ownTask("packaged-metals")
        val started = scenario.start().business[V.GoalPhaseStartResult]
        scenario.retain(task, started)
        _formatter_adopt_strategies(scenario, task)
        val issued = scenario.readGoalPhaseResult(scenario.advance(task))
        issued.work.map(_.kind) shouldBe Some("ImplementStep")
        val source = Path.of(scenario.host.target.root).resolve("src/main/scala/RepairExample.scala")
        Files.createDirectories(source.getParent)
        val invalid = if (scala3) "import MissingPackage.Member" else "import scala.DoesNotExist"
        Files.writeString(source, invalid + "\nobject RepairExample {}\n")
        if (mode != "completed") Files.writeString(Path.of(scenario.host.target.root).resolve("project.yaml"),
          "validation:\n  scalafix:\n    enabled: false\n")
        val result = V.GoalPhaseWorkResult("completed", "Fixture invalid import", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val reference = V.WorkflowArtifactReference("packaged-metals-implementation", "1")
        val operation = issued.submitOperation.getOrElse(fail("Issued work has no submission operation"))
        val session = issued.submitSessionId.getOrElse(fail("Issued work has no submission session"))
        val submitted = scenario.call("command", operation, Vector("--sessionId", session,
          "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
          "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
          "--executionEvidence", _fixture_execution(issued, reference)))
        submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        When("ordinary Advance performs the eligible repair and its normal validation")
        val first = scenario.readGoalPhaseResult(scenario.advance(task))
        val finalResult = if (first.work.exists(_.kind == "ReviewStep") || first.work.exists(_.kind == "RepairStep")) first
          else scenario.readGoalPhaseResult(scenario.advance(task))
        Then("the installed route retains the same live dispatch, actual outcome, file update, and validation")
        val trace = scenario.root.resolve("metals.trace")
        if (mode == "unavailable") Files.exists(trace) shouldBe false
        else Files.readString(trace) should include ("only:[\"quickfix\"]")
        if (mode == "completed") {
          finalResult.work.map(_.kind) shouldBe Some("ReviewStep")
          Files.readString(source) shouldBe "object RepairExample {}\n"
          if (inspectlog) {
            Files.readString(trace) should include ("runtime-log:dispatch-visible-before-result")
            val checkout = Path.of(scenario.host.target.root)
            val events = _repair_log_events(checkout).filter(event =>
              _repair_log_field(event, "tool") == "metals" &&
                Set("dispatch", "result", "adoption", "revalidation")(_repair_log_field(event, "event")))
            events.map(_repair_log_field(_, "event")) shouldBe Vector("dispatch", "result", "adoption", "revalidation")
            events.map(_repair_log_field(_, "session")).distinct shouldBe Vector(started.sessionId)
            events.map(_repair_log_field(_, "checkout")).distinct shouldBe Vector(checkout.toString)
            events.map(_repair_log_field(_, "attempt")).distinct.size shouldBe 1
            events.map(_repair_log_field(_, "request")).distinct.size shouldBe 1
            _repair_log_field(events(1), "reason") shouldBe "completed"
            _repair_log_field(events(2), "reason") shouldBe "updated"
            _repair_log_field(events(3), "reason") shouldBe "passed"
            _repair_log_field(events(3), "candidate") should not be (_repair_log_field(events(1), "candidate"))
          }
        } else {
          finalResult.work.map(_.kind) shouldBe Some("RepairStep")
          Files.readString(source) should include (invalid)
        }
      }
    }
  }

  /** The fixture supplies the same ordinary review and closure evidence that
    * an installed caller receives; no private workflow state is written. */
  private def _terminal_scalafix_fixture(scenario: F.Scenario, task: Path): V.GoalPhaseAdvanceResult = {
    def save_(label: String, record: Record): String = {
      val path = Files.createTempFile(scenario.root, label, ".json")
      Files.writeString(path, take(record.toJsonStringC))
      path.toUri.toASCIIString
    }
    def import_(operation: String, input: Record): Unit = {
      val prepared = scenario.prepareHostInput(operation, input)
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
    }
    var terminal = Option.empty[V.GoalPhaseAdvanceResult]
    var iteration = 0
    val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(15)
    while (terminal.isEmpty && iteration < 20 && System.nanoTime() < deadline) {
      val output = scenario.advance(task)
      val state = scenario.readGoalPhaseResult(output)
      state.work.map(_.kind) match {
        case Some(kind) if Set("ReviewStep", "ReviewPhase")(kind) =>
          val result = V.GoalPhaseWorkResult("accept", "Independent fixture accepts the actual candidate", Vector.empty,
            None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
          val reference = V.WorkflowArtifactReference("scalafix-terminal-" + kind + "-" + iteration, "1")
          val execution = _fixture_evidence(state, reference, "scalafix-independent-reviewer")
          val actual = output.business[V.GoalPhaseAdvanceResult]
          val request = actual.retainedWork.map(_.resource).getOrElse(output.invocation.stdout.toUri.toASCIIString)
          val preparation = V.WorkflowEvidencePreparationInput("GoalPhase", "review", request,
            save_("review", result.toRecord()), save_("review-reference", reference.toRecord()),
            save_("review-execution", execution.toRecord()), "normal-development-host", java.time.Instant.now().toString,
            "entity:smworkflow.cli.host_evidence", None)
          import_("prepareEvidence", preparation.toRecord())
          val submitted = scenario.call("command", state.submitOperation.getOrElse(fail("Missing review submit")), Vector(
            "--sessionId", state.submitSessionId.getOrElse(fail("Missing review session")),
            "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
            "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
            "--executionEvidence", NativeCallerExecutionFixture.json(execution.toRecord()).noSpaces))
          submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        case Some(other) => fail("Unexpected terminal fixture work: " + other)
        case None if state.kind == "Terminal" => terminal = Some(state)
        case None if state.authorityContext.nonEmpty =>
          val reference = V.WorkflowArtifactReference("scalafix-terminal-authority-" + iteration, "1")
          val authority = V.WorkflowAuthorityPreparationInput(output.invocation.stdout.toUri.toASCIIString,
            save_("authority-reference", reference.toRecord()), "participant", "normal-development-host",
            java.time.Instant.now().toString, "entity:smworkflow.cli.host_evidence")
          import_("prepareAuthority", authority.toRecord())
        case None if state.kind == "Wait" => ()
        case _ => fail("Unexpected terminal fixture state: " + state.kind)
      }
      iteration += 1
    }
    terminal.getOrElse(fail("Packaged Scalafix fixture did not reach terminal completion"))
  }

  "Packaged Scalafix completion metrics" should {
    "retain one accepted revalidated edit and an independently observed unchanged pass" in {
      Given("an isolated packaged runtime configured for the redundant syntax rule")
      Vector(true, false).foreach { changed =>
        val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
        val command = F.candidateCommand(car)
        val scenario = F.freshPackagedMetals(car, false, metalsServerSource, "completed",
          scalafixRule = Some("RedundantSyntax"), terminalMetrics = true)
        _install_empty_http_plan(scenario)
        _formatter_strategy_config(scenario)
        val descriptor = _isolated_test_descriptor(scenario)
        scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2)), Some(descriptor)))
        scenario.enablePreparedImportRetention()
        val preparation = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
        withClue(preparation.invocation.logs) { preparation.exitCode shouldBe 0 }
        scenario.selectPreparedImport(preparation)
        val task = scenario.ownTask("packaged-scalafix-metrics")
        val started = scenario.start().business[V.GoalPhaseStartResult]
        scenario.retain(task, started)
        _formatter_adopt_strategies(scenario, task)
        val issued = scenario.readGoalPhaseResult(scenario.advance(task))
        issued.work.map(_.kind) shouldBe Some("ImplementStep")
        val source = Path.of(scenario.host.target.root).resolve(_compiler_path)
        Files.createDirectories(source.getParent)
        Files.writeString(source, (if (changed) "final " else "") + "object RepairExample {}\n")
        val result = V.GoalPhaseWorkResult("completed", "Fixture selected source", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val reference = V.WorkflowArtifactReference("scalafix-metrics-implementation", "1")
        val submitted = scenario.call("command", issued.submitOperation.get, Vector("--sessionId", issued.submitSessionId.get,
          "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
          "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
          "--executionEvidence", _fixture_execution(issued, reference)))
        submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        When("the workflow completes the cleanup and records its metrics")
        val terminal = _terminal_scalafix_fixture(scenario, task)
        Then("the metrics identify either a retained edit or the observed unchanged pass")
        terminal.outcome shouldBe Some("completed")
        val json = parse(take(terminal.completion.get.metrics.get.toJsonStringC)).fold(throw _, identity)
        val metrics = GoalPhaseNativeMetadata.normalizePublicJson(json).toOption.get.as[GoalPhasePhaseMetrics.Summary].toOption.get
        val tool = metrics.deterministicRepairs.get.tools.find(_.tool == "scalafix").get
        if (changed) {
          tool.count shouldBe Some(1)
          tool.coverage shouldBe "partial"
          metrics.deterministicRepairs.get.observations.exists(row => row.tool.contains("scalafix") &&
            row.changed.contains(true) && row.revalidated.contains(true) && row.retained.contains(true) &&
            row.rolledBack.contains(false) && row.validation.nonEmpty) shouldBe true
        } else {
          tool.count shouldBe None
          tool.coverage shouldBe "unavailable"
          val pass = metrics.deterministicRepairs.get.zeroPasses.toVector.flatten.find(_.tool == "scalafix").get
          pass.step shouldBe "step-1"
          pass.paths should contain (_compiler_path)
          pass.validation.nonEmpty shouldBe true
          pass.commit.nonEmpty shouldBe true
          val row = metrics.selectionCounts.get.find(_.identity == "repair:scalafix:pass:" + pass.identity).get
          row.completed shouldBe Some(0)
          row.coverage shouldBe "complete"
        }
        Files.readString(source) shouldBe "object RepairExample {}\n"
      }
    }
  }

  private def _check_formatter(configuration: Option[String], original: String,
    expected: Option[String]): Unit = {
      val programs = expected.map(_ => Path.of(sys.env("SM_WORKFLOW_SPEC_FORMATTER_PROGRAMS")).toRealPath())
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "completed",
        formatter = programs.isEmpty, captureFormatterCompileInputs = true, managedFormatterPrograms = programs,
        managedFormatterConfiguration = configuration.filter(_ => programs.nonEmpty),
        legacyFormatterWithoutDialect = programs.isEmpty)
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-managed-formatter")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val issued = scenario.readGoalPhaseResult(scenario.advance(task))
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      Files.createDirectories(source.getParent)
      Files.writeString(source, original)
      val configFile = repository.resolve(".scalafmt.conf")
      def projectConfiguration = Option.when(Files.exists(configFile))(Files.readString(configFile))
      projectConfiguration shouldBe configuration
      val result = V.GoalPhaseWorkResult("completed", "Fixture prepares a source for formatter admission",
        Vector.empty, None, None, None, None, None, None, None, None,
        dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val submitted = scenario.call("command", issued.submitOperation.get, Vector("--sessionId", issued.submitSessionId.get,
        "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
        "--resultReference", NativeCallerExecutionFixture.json(V.WorkflowArtifactReference("managed-formatter", "1").toRecord()).noSpaces,
        "--executionEvidence", _fixture_execution(issued, V.WorkflowArtifactReference("managed-formatter", "1"))))
      withClue(submitted.invocation.logs) { submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true }
      val reviewed = scenario.readGoalPhaseResult(scenario.advance(task))
      val work = reviewed.work.getOrElse(fail(reviewed.message))
      work.kind shouldBe "ReviewStep"
      val formatted = Files.readString(source)
      expected match {
        case Some(value) =>
          formatted should not be original
          formatted should include (value)
        case None =>
          formatted shouldBe original
          _check_unavailable_formatter_receipt(scenario, original)
      }
      val snapshot = work.candidate.getOrElse(fail("Missing formatted candidate"))
      scenario.candidateSource(snapshot.tree, _compiler_path) shouldBe formatted
      val inputs = Files.list(scenario.root.resolve("formatter-compile-inputs"))
      val captured = try inputs.toArray.map(_.asInstanceOf[Path]).toVector
        .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
      // BSP source discovery can evaluate the source generator before formatting.
      captured.headOption shouldBe Some(original)
      captured.lastOption shouldBe Some(formatted)
      work.review.get.checks.find(_.identity == "compile").flatMap(_.exitCode) shouldBe Some(0)
      projectConfiguration shouldBe configuration
  }

  private def _retained_formatter_previews(scenario: F.Scenario): Vector[Json] = {
    val database = scenario.root.resolve("workflow.sqlite").toUri.toASCIIString
    val connection = new org.sqlite.JDBC().connect("jdbc:sqlite:" + database + "?mode=ro", new java.util.Properties())
    try {
      val query = connection.createStatement()
      try {
        val rows = query.executeQuery("SELECT mechanicalPayload FROM continuations WHERE id GLOB 'mechanical:*%3Ascala-cleanup%3Ascalafmt%3A*%3Apreview-result@1'")
        val receipts = Vector.newBuilder[Json]
        try while (rows.next()) {
          val record = parse(rows.getString(1).stripPrefix("cncf.workflow-json.v1:")).fold(throw _, identity)
          receipts += record.hcursor.downField("payload").downField("value").downField("payload")
            .focus.getOrElse(fail("Missing formatter receipt payload"))
        } finally rows.close()
        receipts.result()
      } finally query.close()
    } finally connection.close()
  }

  private def _check_unavailable_formatter_receipt(scenario: F.Scenario, source: String): Unit = {
    val retained = _retained_formatter_previews(scenario)
    retained.size shouldBe 1
    val preview = retained.head.hcursor
    preview.get[String]("path").toOption shouldBe Some(_compiler_path)
    preview.get[String]("stage").toOption shouldBe Some("preview")
    preview.get[String]("outcome").toOption shouldBe Some("unavailable")
    preview.get[String]("inputHash").toOption shouldBe Some(GoalPhaseNativeScalaCleanup.hashText(source))
    preview.get[String]("sourceHash").toOption shouldBe Some(GoalPhaseNativeScalaCleanup.hashText(source))
    preview.downField("program").focus.exists(_.isNull) shouldBe true
    preview.get[String]("diagnostic").toOption.getOrElse(fail("Missing unavailable reason")) should include ("runner.dialect")
    preview.downField("effectiveConfiguration").focus shouldBe None
  }

  "Packaged Scala formatter" should {
    if (sys.env.contains("SM_WORKFLOW_SPEC_FORMATTER_PROGRAMS")) {
      _managed_formatter_case in {
        _check_formatter(None, "object RepairExample { val value=1 }\n", Some("val value = 1"))
      }
      _managed_formatter_override_case in {
        val configuration = """maxColumn = 90
          |project.excludeFilters = ["src/test/.*"]
          |fileOverride {
          |  "glob:**/RepairExample.scala" {
          |    indent.main = 6
          |  }
          |}
          |""".stripMargin
        val source = "object RepairExample {\n  val value=if true then 1 else 2\n  val next=value+1\n}\n"
        _check_formatter(Some(configuration), source, Some("\n      val next = value + 1"))
      }
    }

    _legacy_formatter_unavailable_case in {
      _check_formatter(Some("version = \"3.8.6\"\n"), "object RepairExample { val value=1 }\n", None)
    }

    _structural_paired_case in {
      Given("a real Scala 3 formatter with a per-file project override and structural FixCheck")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val overrideConfig = """fileOverride {
        |  "glob:**/RepairExample.scala" { indent.main = 3 }
        |}
        |""".stripMargin
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "completed", formatter = true,
        structuralLint = true, captureFormatterCompileInputs = true, legacyFormatterProjectOverride = Some(overrideConfig))
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val configPath = scenario.root.resolve(".textus/config.json")
      val config = parse(Files.readString(configPath)).fold(error => fail(error.message), identity)
      Files.writeString(configPath, config.mapObject(_.add("sm-workflow.fix-check", Json.fromBoolean(true))).spaces2)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("p34-05-structural-paired")
      scenario.retain(task, scenario.start().business[V.GoalPhaseStartResult])
      _formatter_adopt_strategies(scenario, task)
      val implementation = scenario.readGoalPhaseResult(scenario.advance(task))
      implementation.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      val configFile = repository.resolve(".scalafmt.conf")
      val originalConfig = Files.readString(configFile)
      Files.createDirectories(source.getParent)
      val original = """object RepairExample {
        | def indentIf(n: Int): Int =
        |   if n > 0 then 1 else 0
        | def braceIf(n: Int): Int = { if (n > 0) { 1 } else { 0 } }
        | def indentMatch(n: Int): Int =
        |   n match
        |     case 0 => 0
        |     case _ => 1
        | def braceMatch(n: Int): Int = { n match { case 0 => 0; case _ => 1 } }
        |}
        |object IndentedStructure:
        |  val value = 1
        |""".stripMargin
      Files.writeString(source, original)
      def submit(work: V.GoalPhaseAdvanceResult, label: String): Unit = {
        val request = work.work.getOrElse(fail("Missing issued work"))
        val base = V.GoalPhaseWorkResult("completed", label, Vector.empty, None, None, None, None, None,
          None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val result = if (request.kind == "RepairStep") {
          val assigned = request.issues.toVector.flatMap(_.issues).filter(issue =>
            issue.repository == request.selectedPlan.repository && request.stepIdentity.contains(issue.step) &&
              issue.status != "RESOLVED" && issue.status != "DEFERRED")
          assigned should not be empty
          base.copy(issueReport = Some(V.GoalPhaseIssueReport(assigned.map(issue =>
            V.GoalPhaseIssueDisposition(issue.identity, "FIXED", "Use braces for the structural declaration", None)), Vector.empty)))
        } else base
        val submitted = scenario.call("command", work.submitOperation.get, Vector("--sessionId", work.submitSessionId.get,
          "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
          "--resultReference", NativeCallerExecutionFixture.json(V.WorkflowArtifactReference(label, "1").toRecord()).noSpaces,
          "--executionEvidence", _fixture_execution(work, V.WorkflowArtifactReference(label, "1"))))
        submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      }
      def successor(): V.GoalPhaseAdvanceResult = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(8)
        .find(_.work.exists(result => Set("ReviewStep", "RepairStep")(result.kind))).getOrElse(fail("No successor issued"))
      def checkLeaves(text: String): Unit = {
        text should include ("\n   def indentIf")
        val starts = Vector("def indentIf", "def braceIf", "def indentMatch", "def braceMatch", "object IndentedStructure").map(text.indexOf(_))
        starts.head should be >= 0
        starts shouldBe starts.distinct.sorted
        val Vector(indentIf, braceIf, indentMatch, braceMatch) = starts.zip(starts.tail).map {
          case (from, until) => text.substring(from, until)
        }: @unchecked
        indentIf should include ("if n > 0 then")
        indentIf should not include ("{")
        braceIf should include regex """if\s*\(n > 0\)\s*\{"""
        indentMatch should include regex """n match\s*\n\s+case 0"""
        indentMatch should not include ("{")
        braceMatch should include regex """n match\s*\{"""
      }
      submit(implementation, "structural-paired-implementation")
      val repair = successor()
      repair.work.map(_.kind) shouldBe Some("RepairStep")
      val failure = repair.work.flatMap(_.checkFailure).getOrElse(fail("Missing structural FixCheck failure")).validation
      failure.checks.find(_.identity == "compile").flatMap(_.exitCode) shouldBe Some(0)
      val lint = failure.checks.find(_.identity == "scala-lint").getOrElse(fail("Missing structural FixCheck"))
      val formatted = Files.readString(source)
      checkLeaves(formatted)
      formatted should include ("object IndentedStructure:")
      val violationLine = formatted.linesIterator.takeWhile(!_.startsWith("object IndentedStructure:")).size + 1
      lint.sbt.map(_.outcome) shouldBe Some("failed")
      val violations = failure.diagnostics.map(NativeCallerExecutionFixture.json(_))
        .filter(_.hcursor.get[String]("check").toOption.contains("scala-lint"))
        .flatMap(_.hcursor.get[Vector[Json]]("groups").toOption.toVector.flatten)
        .filter(_.hcursor.get[String]("kind").toOption.contains("lint-violation"))
        .flatMap(_.hcursor.get[String]("message").toOption)
        .filter(_.contains("rule=NoStructuralIndentation"))
      violations.size shouldBe 1
      violations.head should include ("path=" + _compiler_path)
      val reportedLine = """ line=(\d+) """.r.findFirstMatchIn(violations.head)
        .map(_.group(1).toInt).getOrElse(fail("Missing structural violation location"))
      reportedLine should (be >= violationLine and be <= formatted.linesIterator.size)
      scenario.candidateSource(failure.candidate.tree, _compiler_path) shouldBe formatted
      val repaired = formatted.replace("object IndentedStructure:\n", "object IndentedStructure {\n") + "}\n"
      repaired should not be formatted
      Files.writeString(source, repaired)
      submit(repair, "structural-paired-repair")
      val reviewed = successor()
      reviewed.work.map(_.kind) shouldBe Some("ReviewStep")
      val review = reviewed.work.flatMap(_.review).getOrElse(fail("Missing review"))
      review.checks.find(_.identity == "compile").flatMap(_.exitCode) shouldBe Some(0)
      review.checks.find(_.identity == "scala-lint").flatMap(_.exitCode) shouldBe Some(0)
      val finalSource = Files.readString(source)
      checkLeaves(finalSource)
      finalSource should include ("object IndentedStructure {")
      finalSource.split("object IndentedStructure", 2).head shouldBe formatted.split("object IndentedStructure", 2).head
      scenario.candidateSource(reviewed.work.flatMap(_.candidate).getOrElse(fail("Missing candidate")).tree, _compiler_path) shouldBe finalSource
      Files.readString(configFile) shouldBe originalConfig
      val inputs = Files.list(scenario.root.resolve("formatter-compile-inputs"))
      val captured = try inputs.toArray.map(_.asInstanceOf[Path]).toVector
        .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
      captured should contain (formatted)
      captured.lastOption shouldBe Some(finalSource)
    }

    "retry formatting after a syntax repair before reviewing the repaired candidate" in {
      Given("an explicitly configured formatter and an owned source that cannot be parsed")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "completed", formatter = true,
        captureFormatterCompileInputs = true)
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.headOption.getOrElse(fail("Candidate command is empty"))),
        car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-formatter-syntax-repair")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val issued = scenario.readGoalPhaseResult(scenario.advance(task))
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      val source = Path.of(scenario.host.target.root).resolve(_compiler_path)
      Files.createDirectories(source.getParent)
      val invalid = "object RepairExample {\n  val value =\n}\n"
      Files.writeString(source, invalid)
      def submit(work: V.GoalPhaseAdvanceResult, label: String): Unit = {
        val base = V.GoalPhaseWorkResult("completed", label, Vector.empty, None, None, None, None, None,
          None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val request = work.work.getOrElse(fail("Missing issued work"))
        val result = if (request.kind == "RepairStep") {
          val assigned = request.issues.toVector.flatMap(_.issues).filter(issue =>
            issue.repository == request.selectedPlan.repository && request.stepIdentity.contains(issue.step) &&
              issue.status != "RESOLVED" && issue.status != "DEFERRED")
          assigned should not be empty
          assigned.forall(_.source == "TEST") shouldBe true
          base.copy(issueReport = Some(V.GoalPhaseIssueReport(assigned.map(issue =>
            V.GoalPhaseIssueDisposition(issue.identity, "FIXED", "Fixture syntax correction for fresh compilation", None)),
            Vector.empty)))
        } else base
        val reference = V.WorkflowArtifactReference(label, "1")
        val submitted = scenario.call("command", work.submitOperation.getOrElse(fail("Missing submit operation")),
          Vector("--sessionId", work.submitSessionId.getOrElse(fail("Missing submit session")),
            "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
            "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
            "--executionEvidence", _fixture_execution(work, reference)))
        submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      }
      submit(issued, "formatter-syntax-implementation")
      When("the formatting parse failure reaches compiler diagnosis and an ordinary repair")
      val repair = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(8)
        .find(_.work.exists(result => Set("ReviewStep", "RepairStep")(result.kind))).getOrElse(fail("No successor was issued"))
      repair.work.map(_.kind) shouldBe Some("RepairStep")
      Files.readString(source) shouldBe invalid
      val failedPreview = _retained_formatter_previews(scenario).filter(row =>
        row.hcursor.get[String]("outcome").toOption.contains("failed"))
      failedPreview.size shouldBe 1
      failedPreview.head.hcursor.get[String]("sourceHash").toOption shouldBe Some(GoalPhaseNativeScalaCleanup.hashText(invalid))
      val diagnostic = failedPreview.head.hcursor.get[String]("diagnostic").toOption.getOrElse(fail("Missing formatter parse diagnostic"))
      diagnostic should include ("RepairExample.scala")
      val firstFailure = repair.work.flatMap(_.checkFailure).getOrElse(fail("Missing first compiler failure")).validation
      val firstCompile = firstFailure.checks.find(_.identity == "compile").getOrElse(fail("Missing first Compile"))
      firstCompile.exitCode shouldBe Some(1)
      _failure_messages(firstFailure, "compile").exists(_.contains("Syntax Error")) shouldBe true
      val firstCandidate = firstFailure.candidate
      scenario.candidateSource(firstCandidate.tree, _compiler_path) shouldBe invalid
      // This is a controlled caller edit submitted through the public work contract, not a live AI invocation.
      Files.writeString(source, "object RepairExample {\n  val value: Int=\"wrong\"\n}\n")
      submit(repair, "formatter-syntax-partial-repair")
      val remaining = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(8)
        .find(_.work.exists(result => Set("ReviewStep", "RepairStep")(result.kind))).getOrElse(fail("No partial-repair successor was issued"))
      remaining.work.map(_.kind) shouldBe Some("RepairStep")
      remaining.issuedWorkContext should not be repair.issuedWorkContext
      val secondFailure = remaining.work.flatMap(_.checkFailure).getOrElse(fail("Missing residual compiler failure")).validation
      val secondCompile = secondFailure.checks.find(_.identity == "compile").getOrElse(fail("Missing residual Compile"))
      secondCompile.exitCode shouldBe Some(1)
      _failure_messages(secondFailure, "compile").exists(_.contains("Type Mismatch Error")) shouldBe true
      secondFailure.candidate should not be firstFailure.candidate
      val secondCandidate = secondFailure.candidate
      secondCandidate.tree should not be firstCandidate.tree
      val partiallyRepaired = Files.readString(source)
      partiallyRepaired should include ("\"wrong\"")
      scenario.candidateSource(secondCandidate.tree, _compiler_path) shouldBe partiallyRepaired
      Files.writeString(source, "object RepairExample {\n  val value=1\n}\n")
      submit(remaining, "formatter-syntax-repair")
      val reviewed = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(8)
        .find(_.work.exists(result => Set("ReviewStep", "RepairStep")(result.kind))).getOrElse(fail("No repaired successor was issued"))
      Then("the repaired source is formatted and successfully compiled before review")
      reviewed.work.map(_.kind) shouldBe Some("ReviewStep")
      reviewed.work.getOrElse(fail("Missing review work")).review.getOrElse(fail("Missing review"))
        .checks.find(_.identity == "compile").flatMap(_.exitCode) shouldBe Some(0)
      Files.readString(source) should include ("val value = 1")
      val finalSource = Files.readString(source)
      val finalCandidate = reviewed.work.flatMap(_.candidate).getOrElse(fail("Missing review candidate"))
      scenario.candidateSource(finalCandidate.tree, _compiler_path) shouldBe finalSource
      val inputs = Files.list(scenario.root.resolve("formatter-compile-inputs"))
      val captured = try inputs.toArray.map(_.asInstanceOf[Path]).toVector
        .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
      captured should contain (partiallyRepaired)
      captured.lastOption shouldBe Some(finalSource)
    }

    Vector((false, false), (true, false), (false, true)).foreach { (scala3, excluded) =>
      s"format a compile-clean candidate (scala3=$scala3, excluded=$excluded)" in {
      Given("an explicitly registered formatter and an isolated project")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
        val cleanup = !scala3 && !excluded
        val scenario = F.freshPackagedMetals(car, scala3, metalsServerSource, "completed", formatter = true,
          excludeFormatter = excluded, scalafixRule = Option.when(cleanup)("RedundantSyntax"), history = cleanup,
          structuralLint = scala3, stringInterpolationCleanup = cleanup, captureFormatterCompileInputs = true)
        _install_empty_http_plan(scenario)
        _formatter_strategy_config(scenario)
        if (scala3 && !excluded) {
          val configPath = scenario.root.resolve(".textus/config.json")
          val config = parse(Files.readString(configPath)).fold(error => fail(error.message), identity)
          Files.writeString(configPath, config.mapObject(_.add("sm-workflow.fix-check", Json.fromBoolean(true))).spaces2)
        }
        val descriptor = _isolated_test_descriptor(scenario)
        scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.headOption.getOrElse(fail("Candidate command is empty"))),
          car, Some(command(2)), Some(descriptor)))
        val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
        withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
        scenario.selectPreparedImport(prepared)
        val task = scenario.ownTask("packaged-formatter")
        val started = scenario.start().business[V.GoalPhaseStartResult]
        scenario.retain(task, started)
        _formatter_adopt_strategies(scenario, task)
        val issued = scenario.readGoalPhaseResult(scenario.advance(task))
        issued.work.map(_.kind) shouldBe Some("ImplementStep")
        val source = Path.of(scenario.host.target.root).resolve("src/main/scala/RepairExample.scala")
        Files.createDirectories(source.getParent)
        val header = if (cleanup || excluded)
          "/**\n  * @since   Nov. 1, 2025\n  * @version Nov. 1, 2025\n  * @author  Fixture\n  */\n" else ""
        val original = if (scala3) """package example
          |object RepairExample {
          |  def compose(body: => Int): Int = body
          |  def compute(n: Int): Int =
          |    if n>0 then
          |      n+1
          |    else
          |      0
          |  val value=compose {
          |    val input=2
          |    compute(input)
          |  }
          |}
          |""".stripMargin else header + (if (cleanup) "final " else "") + "object RepairExample {\n  val value=1\n" +
            (if (cleanup) "  val label = s\"ready\"\n" else "") + "}\n"
        Files.writeString(source, original)
        val result = V.GoalPhaseWorkResult("completed", "Fixture compile-clean candidate", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val reference = V.WorkflowArtifactReference("packaged-formatter-implementation", "1")
        val operation = issued.submitOperation.getOrElse(fail("Issued work has no submission operation"))
        val session = issued.submitSessionId.getOrElse(fail("Issued work has no submission session"))
        When("the ordinary workflow inspects and validates the candidate")
        val submitted = scenario.call("command", operation, Vector("--sessionId", session,
          "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
          "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
          "--executionEvidence", _fixture_execution(issued, reference)))
        submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        val next = scenario.readGoalPhaseResult(scenario.advance(task))
        Then("the included candidate is formatted and the excluded candidate keeps its history under explicit none")
        next.work.map(_.kind) shouldBe Some("ReviewStep")
        val expectedChecks = Vector("compile" -> Some(0)) ++
          Option.when(scala3)("scala-lint" -> Some(0))
        next.work.getOrElse(fail("Missing work")).review.getOrElse(fail("Missing review")).checks.map(check => check.identity -> check.exitCode) shouldBe expectedChecks
        val candidate = Files.readString(source)
        val snapshots = scenario.root.resolve("formatter-compile-inputs")
        val inputs = Files.list(snapshots)
        val captured = try inputs.toArray.map(_.asInstanceOf[Path]).toVector
          .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
        captured.headOption shouldBe Some(candidate)
        if (excluded) candidate shouldBe original
        else {
          val formatted = candidate
          formatted should not be original
          formatted should include ("object RepairExample {")
          if (scala3) {
            formatted should include ("val value = compose {")
            formatted should include ("def compute(n: Int): Int =\n")
            formatted should include ("if n > 0 then")
            val actual = parse(Files.readString(Path.of(scenario.host.target.root).resolve("target/scala-lint/actual.conf"))).fold(throw _, identity)
            actual.hcursor.get[Vector[String]]("rules").fold(throw _, identity) should contain ("NoStructuralIndentation")
            actual.hcursor.downField("NoStructuralIndentation").get[Vector[String]]("structuralDslSymbols").fold(throw _, identity) should
              contain ("example/RepairExample.compose().")
          }
          if (cleanup) {
            Files.readString(source) should not include ("final object")
            formatted should include ("val label = \"ready\"")
            formatted should include ("@since   Nov.  1, 2025")
            formatted should include ("@author  Fixture")
            formatted should not include ("@version Nov.  1, 2025")
          }
        }
        val repeated = scenario.readGoalPhaseResult(scenario.advance(task))
        repeated.work.map(_.kind) shouldBe Some("ReviewStep")
        Files.readString(source) shouldBe candidate
      }
    }
  }

  // An ignored case stays visible in the report of a run without this registration.
  private def _discovery_case(name: String)(body: => Any): Unit =
    if (_target_discovery_programs.nonEmpty) name in body
    else name.ignore(body)

  "Packaged Scalafix compiler repair" should {
    _discovery_case(_installed_scalafix_default_case) {
      Given("an ordinary packaged Phase with a controlled Metals server, a real Scalafix process and no project tool settings")
      val car = sys.props.get("smworkflow.spec.routedScalafixCar").map(Path.of(_)).getOrElse(
        Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "refactor",
        scalafixRule = Some("ProcedureSyntax"), declareProcedurePolicy = false, metalsBeforeProcedure = true,
        managedFormatterPrograms = _target_discovery_programs)
      val companion = sys.props.get("smworkflow.spec.routedScalafixAiCar").map(value => Path.of(value).toRealPath()).toVector
      if (companion.isEmpty) _install_empty_http_plan(scenario)
      else {
        val assembly = scenario.root.resolve(".textus/assembly.yaml")
        // The selected CARs supply the components. Keep the fixture's participant and host policy.
        Files.writeString(assembly, Files.readString(assembly).replace(
          "components:\n  - namespace: org.simplemodeling.textus\n    id: SmWorkflow\n    version: " + F.componentVersion + "\n",
          "components: []\n"))
      }
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2)), Some(descriptor), companion))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-procedure-syntax")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val issued = scenario.readGoalPhaseResult(scenario.advance(task))
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      Files.exists(repository.resolve("project.yaml")) shouldBe false
      Files.exists(repository.resolve(".scalafix.conf")) shouldBe false
      Files.createDirectories(source.getParent)
      Files.writeString(source, "object RepairExample {\n  def run { println(\"ok\") }\n}\n")
      val result = V.GoalPhaseWorkResult("completed", "Fixture procedure syntax", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val reference = V.WorkflowArtifactReference("packaged-procedure-implementation", "1")
      val operation = issued.submitOperation.getOrElse(fail("Issued work has no submission operation"))
      val session = issued.submitSessionId.getOrElse(fail("Issued work has no submission session"))
      When("the ordinary workflow observes and repairs the compiler diagnostic")
      val submitted = scenario.call("command", operation, Vector("--sessionId", session,
        "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
        "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
        "--executionEvidence", _fixture_execution(issued, reference)))
      submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val first = scenario.readGoalPhaseResult(scenario.advance(task))
      val next = if (first.work.exists(_.kind == "ReviewStep") || first.work.exists(_.kind == "RepairStep")) first
        else scenario.readGoalPhaseResult(scenario.advance(task))
      Then("the corrected candidate recompiles without AI")
      next.work.map(_.kind) shouldBe Some("ReviewStep")
      Files.readString(source) should include (": Unit =")
      val events = _repair_log_events(repository)
      def _position_(tool: String, state: String, reason: String): Int = events.indexWhere(event =>
        _repair_log_field(event, "tool") == tool && _repair_log_field(event, "event") == state &&
          _repair_log_field(event, "reason") == reason)
      val positions = Vector(_position_("metals", "result", "no-action"),
        _position_("scalafix", "dispatch", "fixed-process-admitted"), _position_("scalafix", "launched", "Exited(0)"),
        _position_("scalafix", "result", "completed"), _position_("scalafix", "adoption", "updated"),
        _position_("scalafix", "revalidation", "passed"))
      withClue(events.map(event => (event.hcursor.get[String]("tool").toOption,
          event.hcursor.get[String]("event").toOption, event.hcursor.get[String]("reason").toOption))) {
        positions.head should be >= 0
        positions shouldBe positions.distinct.sorted
        events.exists(event => _repair_log_field(event, "tool") == "semantic-repair") shouldBe false
      }
    }

    _discovery_case("restore the original file after diagnostic repair and formatting fail revalidation") {
      Given("one packaged workspace with the pinned diagnostic rewrite and formatter")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "completed", formatter = true,
        scalafixRule = Some("ProcedureSyntax"), rejectFormattedCandidate = true,
        managedFormatterPrograms = _target_discovery_programs)
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.headOption.getOrElse(fail("Candidate command is empty"))),
        car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-combined-rollback")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val work = scenario.readGoalPhaseResult(scenario.advance(task))
      work.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      Files.createDirectories(source.getParent)
      val original = "object RepairExample {\n  def run { val value=1; println(value) }\n}\n"
      Files.writeString(source, original)
      val result = V.GoalPhaseWorkResult("completed", "Fixture diagnostic and formatter revalidation", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val reference = V.WorkflowArtifactReference("packaged-combined-rollback-implementation", "1")
      val submitted = scenario.call("command", work.submitOperation.getOrElse(fail("Missing submit operation")), Vector("--sessionId", work.submitSessionId.getOrElse(fail("Missing submit session")),
        "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
        "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
        "--executionEvidence", _fixture_execution(work, reference)))
      submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      When("the native Compile check rejects the formatted successor")
      val next = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(5)
        .find(_.work.exists(result => Set("ReviewStep", "RepairStep")(result.kind))).getOrElse(fail("No successor was issued"))
      Then("the fallback receives a candidate restored to its original source")
      next.work.map(_.kind) shouldBe Some("RepairStep")
      val compiled = Files.readString(repository.resolve("target/observed-formatted-candidate.txt"))
      compiled should include (": Unit =")
      compiled should include ("val value = 1")
      Files.readString(source) shouldBe original
    }

    "leave a real procedure syntax error to ordinary repair when target discovery is not registered" in {
      Given("the same packaged Phase without a program that can identify the build target of a source")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "refactor",
        scalafixRule = Some("ProcedureSyntax"), declareProcedurePolicy = false, metalsBeforeProcedure = true)
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.headOption.getOrElse(fail("Candidate command is empty"))),
        car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-procedure-unavailable")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val issued = scenario.readGoalPhaseResult(scenario.advance(task))
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      Files.createDirectories(source.getParent)
      val original = "object RepairExample {\n  def run { println(\"ok\") }\n}\n"
      Files.writeString(source, original)
      val result = V.GoalPhaseWorkResult("completed", "Fixture procedure syntax without discovery", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val reference = V.WorkflowArtifactReference("packaged-procedure-unavailable-implementation", "1")
      val submitted = scenario.call("command", issued.submitOperation.getOrElse(fail("Missing submit operation")),
        Vector("--sessionId", issued.submitSessionId.getOrElse(fail("Missing submit session")),
          "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
          "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
          "--executionEvidence", _fixture_execution(issued, reference)))
      submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      When("the ordinary workflow observes a compiler error whose caret selects an opening brace")
      val next = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(5)
        .find(_.work.exists(work => Set("ReviewStep", "RepairStep")(work.kind))).getOrElse(fail("No successor was issued"))
      Then("no automatic edit is made and the issued repair names the original error")
      next.work.map(_.kind) shouldBe Some("RepairStep")
      Files.readString(source) shouldBe original
      val failure = next.work.flatMap(_.checkFailure).getOrElse(fail("Missing compiler failure")).validation
      failure.diagnostics.map(NativeCallerExecutionFixture.json(_).noSpaces).mkString should include ("Procedure syntax no longer supported")
      _repair_log_events(repository).exists(event => _repair_log_field(event, "tool") == "scalafix" &&
        _repair_log_field(event, "event") == "dispatch") shouldBe false
    }
  }

  "Packaged combined semantic cleanup" should {
    "repair an invalid import, refresh SemanticDB, organize imports, normalize history, and format one candidate" in {
      Given("an isolated Scala 3.3.8 project with explicitly selected providers and semantic configuration")
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize
      val command = F.candidateCommand(car)
      val scenario = F.freshPackagedMetals(car, true, metalsServerSource, "completed", formatter = true,
        scalafixRule = Some("OrganizeImports"), history = true)
      _install_empty_http_plan(scenario)
      _formatter_strategy_config(scenario)
      val descriptor = _isolated_test_descriptor(scenario)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.headOption.getOrElse(fail("Candidate command is empty"))),
        car, Some(command(2)), Some(descriptor)))
      val prepared = scenario.prepareHostInput("prepareGoalStart", scenario.selectedGoalPreparationInput.toRecord())
      withClue(prepared.invocation.logs) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
      val task = scenario.ownTask("packaged-combined-semantic")
      val started = scenario.start().business[V.GoalPhaseStartResult]
      scenario.retain(task, started)
      _formatter_adopt_strategies(scenario, task)
      val issued = scenario.readGoalPhaseResult(scenario.advance(task))
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      val repository = Path.of(scenario.host.target.root)
      val source = repository.resolve(_compiler_path)
      val original = "/**\n  * @since   Nov. 1, 2025\n  * @version Nov. 1, 2025\n  * @author  Fixture\n  */\n" +
        "import MissingPackage.Member\nimport javax.crypto.Mac\nimport javax.crypto.Cipher\n" +
        "object RepairExample { val value=List(classOf[Mac], classOf[Cipher]) }\n"
      Files.writeString(source, original)
      val result = V.GoalPhaseWorkResult("completed", "Fixture combined semantic candidate", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val reference = V.WorkflowArtifactReference("packaged-combined-semantic-implementation", "1")
      When("the actual packaged workflow handles the diagnostic and final candidate")
      val submitted = scenario.call("command", issued.submitOperation.getOrElse(fail("Missing submit operation")), Vector("--sessionId", issued.submitSessionId.getOrElse(fail("Missing submit session")),
        "--result", NativeCallerExecutionFixture.json(result.toRecord()).noSpaces,
        "--resultReference", NativeCallerExecutionFixture.json(reference.toRecord()).noSpaces,
        "--executionEvidence", _fixture_execution(issued, reference)))
      submitted.business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
      val next = Iterator.continually(scenario.readGoalPhaseResult(scenario.advance(task))).take(12)
        .find(_.work.exists(result => Set("ReviewStep", "RepairStep")(result.kind))).getOrElse(fail("No successor was issued"))
      Then("the final candidate retains history, sorted imports and formatting after successful compilation")
      next.work.map(_.kind) shouldBe Some("ReviewStep")
      next.work.getOrElse(fail("Missing work")).review.getOrElse(fail("Missing review")).checks.map(check => check.identity -> check.exitCode) shouldBe Vector("compile" -> Some(0))
      val finaltext = Files.readString(source)
      finaltext should not include ("MissingPackage")
      finaltext.indexOf("import javax.crypto.Cipher") should be < finaltext.indexOf("import javax.crypto.Mac")
      finaltext should include ("val value =")
      finaltext should include ("@since   Nov.  1, 2025")
      finaltext should include ("@author  Fixture")
      finaltext should not include ("@version Nov.  1, 2025")
      Files.isRegularFile(repository.resolve("target/semanticdb/META-INF/semanticdb/" + _compiler_path + ".semanticdb")) shouldBe true
      val snapshots = scenario.root.resolve("compiler-inputs")
      val inputs = Files.list(snapshots)
      val captured = try inputs.toArray.map(_.asInstanceOf[Path]).toVector
        .sortBy(_.getFileName.toString.stripSuffix(".scala").toInt).map(Files.readString(_)) finally inputs.close()
      val initial = captured.find(_.contains("import MissingPackage.Member")).getOrElse(fail("Missing failed compiler input"))
      val repaired = initial.replace("import MissingPackage.Member\n", "")
      captured should contain (repaired)
      captured should contain (finaltext)
      Files.readString(scenario.root.resolve("successful-compiles.txt")).linesIterator.toVector shouldBe Vector(
        GoalPhaseNativeScalaCleanup.hashText(repaired), GoalPhaseNativeScalaCleanup.hashText(finaltext))
      Files.readString(scenario.root.resolve("metals.trace")) should include ("only:[\"quickfix\"]")
    }
  }

  "Scala formatter preview admission" should {
    "bind a finite source to a literal path and fixed capability" in {
      Given("a bounded source and selected formatter configuration")
      val input = WorkflowScalaToolProcess.Input("src/main/scala/Example.scala", "object Example {}\n",
        Map(".scalafmt.conf" -> "version = 3.8.6\n"))
      When("the fixed preview request is admitted")
      val request = WorkflowScalaToolProcess.requestC(input).toOption.getOrElse(fail("Invalid preview input"))
      Then("the request retains its fixed boundary and rejects invalid inputs")
      request.capability.value shouldBe WorkflowScalaToolProcess.capability
      request.arguments shouldBe empty
      request.workingDirectory shouldBe empty
      WorkflowScalaToolProcess.requestC(input.copy(path = "../Example.scala")).isSuccess shouldBe false
      WorkflowScalaToolProcess.requestC(input.copy(configFiles = Map.empty)).isSuccess shouldBe false
      WorkflowScalaToolProcess.requestC(input.copy(source = "x" * 1048577)).isSuccess shouldBe false
      WorkflowProjectDeclaration.scalaVersionTextC(Some("build:\n  scalaVersion: \"3.3.8\"\n")).toOption shouldBe Some(Some("3.3.8"))
      WorkflowProjectDeclaration.scalaVersionTextC(Some("build:\n  scalaVersion: null\n")).toOption shouldBe Some(None)
      WorkflowProjectDeclaration.scalaVersionTextC(Some("build:\n  scalaVersion: [3, 3, 8]\n")).isSuccess shouldBe false
    }
  }

}
