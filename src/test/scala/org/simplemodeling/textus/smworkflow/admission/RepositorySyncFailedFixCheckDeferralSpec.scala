/**
 * @since   Dec. 16, 2026
 * @version Dec. 16, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncMergeCheckContinuation as M
import RepositorySyncNativeMergeValidation as C
import RepositorySyncNativeProgressStore as N
import RepositorySyncValidationContinuation as A
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class RepositorySyncFailedFixCheckDeferralSpec extends AnyWordSpec with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  private val _checks = Vector(C.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
    C.Check("fix-check", 2, WorkflowSbtValidation.Kind.FixCheck),
    C.Check("test", 3, WorkflowSbtValidation.Kind.Test))

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val base = super.process_plan(root, scenario, goal)
    val executable = root.resolve("fixture-check")
    val plans = Vector(SbtOperation.Compile, SbtOperation.FixCheck, SbtOperation.Test).zipWithIndex.map {
      case (operation, index) => TypedSbtHostPlanFixture.plan(root, executable, Vector(index + 1), operation = operation)
    }
    def _entries_(plan: Json, key: String): Vector[Json] =
      plan.hcursor.get[Vector[Json]](key).fold(error => fail(error.message), identity)
    val programs = plans.flatMap(_entries_(_, "sbtPrograms"))
    val gitids = _entries_(base, "gitPrograms").map(program =>
      program.hcursor.get[Json]("capability").fold(error => fail(error.message), identity))
    val sbtids = programs.map(program => program.hcursor.get[Json]("capability").fold(error => fail(error.message), identity))
    def _extend_(key: String, field: String): Json = Json.fromValues(
      _entries_(base, key).filterNot(entry => entry.hcursor.get[String](field).exists(_.startsWith("sm-workflow-repository-validation-"))) ++
        plans.flatMap(_entries_(_, key)))
    base.mapObject(fields => fields.add("sbtPrograms", Json.fromValues(programs))
      .add("workspaces", _extend_("workspaces", "identity"))
      .add("workspaceGrants", _extend_("workspaceGrants", "workspaceId"))
      .add("grants", Json.fromValues(_entries_(base, "grants").map(_.mapObject(
        _.add("capabilities", Json.fromValues((gitids ++ sbtids).distinct)))))))
  }

  private def _fixture_program(root: Path): Unit = {
    val file = root.resolve("fixture-check")
    Files.writeString(file,
      """#!/bin/sh
        |set -eu
        |for argument in "$@"; do
        |  case "$argument" in
        |    compile) echo compile >> ../check-invocations; exit 0 ;;
        |    fixCheck) echo fixCheck >> ../check-invocations; echo "fixture lint failure"; exit 1 ;;
        |    test)
        |      echo test >> ../check-invocations
        |      echo "[info] Total number of tests run: 1"
        |      echo "[info] Suites: completed 1, aborted 0"
        |      echo "[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0"
        |      echo "[info] All tests passed."
        |      exit 0 ;;
        |  esac
        |done
        |exit 6
        |""".stripMargin)
    file.toFile.setExecutable(true) shouldBe true
  }

  "RepositorySync deferral through public Operations" should {
    "expose validation continuation from the packaged runtime" in {
      Given("the normally packaged candidate CAR and an isolated runtime home")
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/fixcheck-deferral").toAbsolutePath)
      val root = Files.createTempDirectory(parent, "packaged-")
      val home = Files.createDirectory(root.resolve("home"))
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
      val ai = Path.of(sys.props("user.home"),
        ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.3-SNAPSHOT/textus-ai-runtime-0.2.3-SNAPSHOT.car")
      val command = NativeWorkflowCliFixture.candidateCommand(car) ++ Vector(
        "--component-file", ai.toString, s"--textus.test.home.path=$home",
        "--textus.test.home.inherit.runtime=false", "--textus.test.home.inherit.credentials=false",
        "--textus.test.home.inherit.local-data=false", "--textus.test.home.inherit.repositories=true",
        "org.simplemodeling.textus.SmWorkflow.meta.help", "org.simplemodeling.textus.SmWorkflow.RepositorySyncService")
      val output = root.resolve("help.log")

      When("the ordinary CNCF launcher reads the packaged RepositorySync service help")
      val process = new ProcessBuilder(command*).directory(root.toFile).redirectErrorStream(true)
        .redirectOutput(output.toFile).start()
      val ended = try process.waitFor(90, TimeUnit.SECONDS)
        finally if (process.isAlive) {
          val _ = process.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
        }

      Then("both validation continuation operations are visible")
      ended shouldBe true
      withClue(Files.readString(output))(process.exitValue() shouldBe 0)
      val help = Files.readString(output)
      help should include("describeRepositorySyncValidationContinuation")
      help should include("adoptRepositorySyncValidationContinuation")
    }

    "retain a confirmed FixCheck failure and issue normal review after the remaining checks on the same resolved tree" in {
      Given("a divergent isolated repository, a resolved conflict and three registered typed checks")
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/fixcheck-deferral").toAbsolutePath)
      val root = Files.createTempDirectory(parent, "merge-")
      _fixture_program(root)
      val original = ThreeWorkflowNormalHostFixture.definition(root)
      val assessment = RepositorySyncMergeAssessment.Policy("required", "required", "off",
        "The fixture requires FixCheck and independent review", Vector.empty)
      val host = original.copy(repository = original.repository.copy(validation =
        original.repository.validation.copy(checks = _checks, assessment = Some(assessment))))
      val input = host.repository.input
      val interrupt = (point: String) => if (point == "merge-check-recorded:fix-check")
        Consequence.stateConflict[Unit]("Fixture observes the completed failure before repair") else Consequence.unit
      _with_runtime_(root, "Conflict", host = Some(host), nativeAcknowledgement = Some(interrupt)) {
        (owner, component, actor, prepare) =>
          def _call_(operation: String, fields: List[Property]): Consequence[OperationResponse] =
            owner.executeOperationResponseInContext(Request.of(component = component.name, service = "RepositorySyncService",
              operation = operation, properties = fields), actor)
          val selection = _repository_selection_(input, "fixture-fixcheck-selection", "fixture-fixcheck-start")
          prepare(call => call.setupC(_setup_commands_(root, "Conflict").size, Some(root), "Conflict")
            .flatMap(_ => _prepare_input_(call, input, selection, root, merged = true)))
          val started = read_value[V.RepositorySyncStartResult](take(_call_("startRepositorySync",
            NativeWorkflowOperationInputFixture.repository(input))))
          val parameters = NativeWorkflowOperationInputFixture.advance(started.sessionId)
          val conflict = read_value[V.RepositorySyncAdvanceResult](take(_call_("advanceRepositorySync", parameters)))
          val request = conflict.conflict.toVector.flatMap(_.conflicts)
          request.size shouldBe 1
          val resolution = V.RepositorySyncConflictResult("resolved", request.map(value =>
            V.RepositorySyncConflictResolution(value.identity, "resolved shared line\n")), "Accept fixture conflict resolution")
          val resultref = V.WorkflowArtifactReference("fixture-resolution", "1")
          read_value[V.RepositorySyncConflictSubmissionResult](take(_call_("submitRepositorySyncWorkResult",
            parameters ++ List(Property("result", resolution.toRecord(), None),
              Property("resultReference", resultref.toRecord(), None))))).accepted shouldBe true

          When("ordinary Advance records a nonzero FixCheck and public Describe observes that retained failure")
          _call_("advanceRepositorySync", parameters).isSuccess shouldBe false
          val before = Files.readAllLines(root.resolve("check-invocations"))
          val described = read_value[V.RepositorySyncValidationContinuationDescriptionResult](
            take(_call_(A.describeOperation, parameters)))
          val target = take(M.targetC(described.target))

          Then("only the executable prefix ran and the same indexed candidate offers an explicit deferral")
          before.toArray.toVector shouldBe Vector("compile", "fixCheck")
          described.choices shouldBe Vector(M.deferFailedFixCheck, "Defer")
          target.check shouldBe _checks(1)
          target.successfulPrefix.map(_.identity) shouldBe Vector("index-local", "index-remote", "compile")
          val reference = V.WorkflowArtifactReference("fixture-fixcheck-deferral", "1")
          val rationale = "Defer this observed lint failure to the fixture maintenance phase."
          val binding = take(M.bindingC(target.componentInstance, target, M.deferFailedFixCheck, rationale,
            target.context.participantIdentity, ContextReference(reference.identity, reference.revision), ended = true, accepted = false))
          prepare(_.evidenceC(NativeExternalEvidence.Purpose.RepositoryValidationContinuation,
            ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision),
            ContextReference(reference.identity, reference.revision), target.context.participantIdentity, binding))
          val direction = V.RepositorySyncValidationContinuationAdoptionInput(started.sessionId, described.target,
            M.deferFailedFixCheck, rationale, reference, true, false,
            V.WorkflowExecutionEvidence(Vector(reference), Some(target.context.participantIdentity), None, None))
          def _adopt_(value: V.RepositorySyncValidationContinuationAdoptionInput): Consequence[OperationResponse] =
            _call_(A.adoptionOperation, List(Property("input", value.toRecord(), None)))

          When("the public adoption receives unsafe variants followed by the same candidate's genuine fixture direction")
          val crossed = M.targetRecord(target.copy(indexTree = "f" * 40))
          Vector(direction.copy(target = crossed), direction.copy(priorExecutionEnded = false),
            direction.copy(acceptOriginalUncertainty = true)).foreach(value => _adopt_(value).isSuccess shouldBe false)
          val adopted = read_value[V.RepositorySyncValidationContinuationAdoptionResult](take(_adopt_(direction)))
          Then("adoption records the deferral without executing another check")
          adopted.accepted shouldBe true
          adopted.outcome shouldBe "fix-check-deferred"
          Files.readAllLines(root.resolve("check-invocations")) shouldBe before

          When("separate ordinary Advance executes the remaining check")
          val review = read_value[V.RepositorySyncAdvanceResult](take(_call_("advanceRepositorySync", parameters)))
          Then("the original candidate reaches independent review with passing prefix and no duplicate FixCheck")
          review.submitOperation shouldBe Some("submitNativeMergeReview")
          review.review.map(_.indexTree) shouldBe Some(target.indexTree)
          review.review.map(_.validationReason).mkString should include("FixCheck deferred (fix-check)")
          Files.readAllLines(root.resolve("check-invocations")).toArray.toVector shouldBe Vector("compile", "fixCheck", "test")
          prepare { call =>
            for {
              failed <- call.nativeStageC(input, InstanceIdentity(started.sessionId), root, "validation-result-3")
              updated <- call.nativeStageC(input, InstanceIdentity(started.sessionId), root,
                N.candidateKey(M.namespace(target), "merge-validated"))
            } yield {
              failed.flatMap(_.payload.validation).map(_.receipts.last.exitCode) shouldBe Some(Some(1))
              failed.flatMap(_.payload.validation).map(_.receipts.last.stdout) shouldBe Some("fixture lint failure\n")
              updated.flatMap(_.payload.validation).map(_.receipts.map(_.identity)) shouldBe
                Some(Vector("index-local", "index-remote", "compile", "test"))
              updated.flatMap(_.payload.mergeCheckContinuation).map(_.rationale) shouldBe Some(rationale)
              ()
            }
          }
      }
    }
  }
}
