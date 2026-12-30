package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path, StandardCopyOption}
import scala.jdk.CollectionConverters.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{ProcessExecutionStream, ProcessOutputRange, SbtDurableExecutionAttempt, SbtOperation}
import org.goldenport.cncf.workflow.WorkflowComponentStorage
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.NativeStandaloneFixStartInput
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take
import StandaloneFixExecution as S
import S.given

/** Size, limit and damage of one managed check result, observed through the
  * public standalone FIX. A fixture program stands in for sbt, so that the
  * number of output bytes is exact. The runtime launches it, stores its output
  * and collects its result. No AI, network or commit runs here.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowSbtOutputBoundarySpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _mebibyte = 1024 * 1024
  private val _line = "0123456789abcde\n"
  private val _kind = WorkflowSbtValidation.Kind.Compile
  private val _checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, _kind))
  private val _input = V.StandaloneFixInput("sm-workflow", "output-boundary", "Qualify the retained check output",
    NonEmptyVector.one("src"), NonEmptyVector.one("compile"), NonEmptyVector.one("behavior"),
    NonEmptyVector.one(V.WorkflowArtifactReference("fixture-authority", "1")), false, "validation", "off", 10, None, compatibilityReview = None)

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val git = TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString))
    val limit = Files.readString(root.resolve("check-limit")).trim.toLong
    val plan = TypedSbtHostPlanFixture.plan(root, root.resolve("fixture-check"), Vector(1), Some(git),
      operation = SbtOperation.Compile)
    plan.mapObject(fields => fields.add("sbtPrograms", fields("sbtPrograms").get.mapArray(_.map(_.mapObject(program =>
      program.add("limits", program("limits").get.mapObject(_.add("stdoutBytes", limit.asJson))))))))
  }

  /** The last retained state and its serialized size. */
  private final case class Retained(state: S.State, bytes: Int, intent: Option[WorkflowSbtCompletion.Intent])

  private final class Episode(name: String, bytes: Int, exit: Int, limit: Int, last: String = "") {
    private val _parent = Files.createDirectories(Path.of("target/sm-workflow/work/output-boundary").toAbsolutePath)
    private val _root = Files.createTempDirectory(_parent, name + "-").toRealPath()
    private val _marker = _root.resolve("check-invocations")
    private val _original = ThreeWorkflowNormalHostFixture.definition(_root)
    private val _host = _original.copy(goal = _original.goal.copy(candidatePaths = Vector("src"),
      stepValidation = _original.goal.stepValidation.copy(checks = _checks)))
    private val _settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
      "sm-workflow", _root.resolve("repository").toString, "main", Vector("src"), _checks, None, None, None, None, None)
    private var _session = ""
    private var _stored = Set.empty[Path]

    private def _program(): Unit = {
      Files.writeString(_root.resolve("check-limit"), limit.toString)
      val file = _root.resolve("fixture-check")
      Files.writeString(file, s"""#!/bin/sh
        |set -eu
        |echo run >> ../check-invocations
        |yes 0123456789abcde | head -c $bytes
        |printf '%s' '$last'
        |exit $exit
        |""".stripMargin)
      file.toFile.setExecutable(true) shouldBe true
    }
    private def _current_c(call: Setup): Consequence[(WorkflowComponentStorage, InstanceRecord, BoundedWorkRuntime.Payload)] = {
      given org.goldenport.cncf.context.ExecutionContext = call.core.executionContext
      for {
        definition <- StandaloneFixRuntimeCatalog.loadC()
        store <- StandaloneFixNativeRun.storageC(_settings, definition, call.core)
        instances <- store.bindInstancesC()
        found <- instances.loadC(InstanceIdentity(_session))
        current <- found.map(Consequence.success).getOrElse(Consequence.stateConflict("Fixture Session is absent"))
        payload <- StandaloneFixNativeRun.loadPayloadC(store, _session, current.revision.value, call.core)
      } yield (store, current, payload)
    }
    private def _runtime[A](run: ((String, List[Property]) => Consequence[OperationResponse],
      (Setup => Consequence[Unit]) => Unit) => A): A = {
      var result = Option.empty[A]
      _with_runtime_(_root, "Equal", Some(_host), BoundedWorkExecutionAdmissionFixture.parameters) { (owner, component, actor, prepare) =>
        result = Some(run((operation, properties) => owner.executeOperationResponseInContext(Request.of(
          component = component.name, service = "StandaloneFixService", operation = operation, properties = properties), actor), prepare))
      }
      result.get
    }

    /** Specification-owned checkpoint: the implementation is complete and its check is due. */
    def start(launched: Boolean): Unit = {
      _program()
      _runtime { (call, prepare) =>
        val selection = take(NativeStandaloneFixStartInput.prepareC(Map("input" -> "selected.json",
          "selection-id" -> "boundary-selection", "participant" -> "participant", "origin" -> "ExplicitHuman",
          "idempotency-key" -> "boundary-start", "selection-collection" -> "entity:smworkflow.cli.goal_selection"),
          _ => _input.toRecord().toJsonStringC))
        val row = selection.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
        prepare(setup => setup.setupC(_setup_commands_(_root, "Equal").size).flatMap(_ =>
          setup.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))))
        _session = read_value[V.StandaloneFixView](take(call("startStandaloneFix", List(Property("input", _input.toRecord(), None),
          Property("selectionId", "boundary-selection", None), Property("participant", "participant", None),
          Property("idempotencyKey", "boundary-start", None))))).sessionId
        prepare { setup => for {
          retained <- _current_c(setup)
          (store, current, payload) = retained
          observed <- setup.observeC()
          tree <- RepositorySyncManagedGitObservation.indexTreeC(setup.core)
          candidate = S.Candidate(observed.head, tree, Vector.empty, "")
          due = payload.state.copy(stage = "Validate", candidate = Some(candidate))
          _ <- if (!launched) StandaloneFixNativeRun.saveC(_settings, store, current, payload.copy(state = due), setup.core)
            else for {
              // The process ends and its result is stored, but the caller loses the acknowledgement.
              state <- S.intentC(due)
              context <- WorkflowSbtCompletion.Context.createC(current.identity, None, current.revision.value.toString,
                S.snapshot(candidate), "compile", 0)
              target <- WorkflowManagedProcessExecution.managedValidationTargetC(setup.core, 1, _kind, None)
              intent <- WorkflowSbtCompletion.Intent.freshC(setup.core, context, target, SbtOperation.Compile)
              saved <- StandaloneFixNativeRun.saveC(_settings, store, current,
                payload.copy(state = state, validationSbtIntent = Some(intent)), setup.core)
              result <- WorkflowManagedProcessExecution.launchSbtCompletionC(setup.core, intent, None)
              _ <- result match {
                case SbtDurableExecutionAttempt.Observed(_) => Consequence.unit
                case other => Consequence.stateConflict("Fixture check has no stored result: " + other)
              }
            } yield saved
        } yield () }
      }
    }
    def advanceC(): Consequence[OperationResponse] =
      _runtime((call, _) => call("advanceStandaloneFix", List(Property("sessionId", _session, None))))
    def launches: Int = if (Files.exists(_marker)) Files.readAllLines(_marker).size else 0
    def retained: Retained = _runtime { (_, prepare) =>
      var result = Option.empty[Retained]
      prepare(setup => _current_c(setup).map { case (_, _, payload) =>
        result = Some(Retained(payload.state, payload.state.asJson.noSpaces.length, payload.validationSbtIntent))
      })
      (result.get.intent.toVector ++ result.get.state.receipts.flatMap(_.managedSbt).map(_.intent)).foreach(record)
      result.get
    }
    /** Bytes and one line range, read after every process of this case has ended. */
    def read(reference: WorkflowSbtCompletion.Reference, offset: Long, length: Int, line: Int): (String, Option[String]) =
      _runtime { (_, prepare) =>
        var result = Option.empty[(String, Option[String])]
        prepare(setup => for {
          range <- WorkflowManagedProcessExecution.readProcessOutputC(setup.core, reference.intent.executionId,
            ProcessExecutionStream.Stdout, offset, length)
          bytes <- range match {
            case ProcessOutputRange.Bytes(content) => Consequence.success(new String(content.toArray, "US-ASCII"))
            case other => Consequence.stateConflict("Stored output is unavailable: " + other)
          }
          excerpt <- WorkflowSbtCompletion.excerptC(setup.core, reference, ReviewCheckEvidence.Range("compile", "stdout", line, line))
        } yield { result = Some(bytes -> excerpt) })
        result.get
      }
    /** The receipt as a repair worker's request for saved lines reads it. */
    def output(receipt: RepositorySyncNativeMergeValidation.Receipt): RepositorySyncNativeMergeValidation.Receipt = _runtime { (_, prepare) =>
      var result = Option.empty[RepositorySyncNativeMergeValidation.Receipt]
      prepare(setup => WorkflowSbtCompletion.withOutputC(setup.core, receipt).map(value => { result = Some(value) }))
      result.get
    }
    /** The stored record of this case's own execution. */
    def record(intent: WorkflowSbtCompletion.Intent): Path = {
      val owners = Files.list(Path.of(System.getProperty("user.home"), ".cncf", "process-completions-v2"))
      val found = try owners.iterator().asScala.map(_.resolve(intent.executionId.value)).filter(Files.isDirectory(_)).toVector
        finally owners.close()
      found should have size 1
      _stored += found.head
      found.head
    }
    /** Run one case and then remove only the outputs that its own executions stored. */
    def use[A](body: => A): A = try body finally _stored.foreach { directory =>
      Vector("stdout", "stderr", "terminal.json").foreach(file => Files.deleteIfExists(directory.resolve(file)))
      Files.delete(directory)
    }
  }

  "A managed check result" should {
    "keep its verdict and a bounded state for small and very large output" in {
      Given("checks that write 1 KiB, 17 MiB and 65 MiB and then pass or fail")
      val cases = for (bytes <- Vector(1024, 17 * _mebibyte, 65 * _mebibyte); exit <- Vector(0, 1)) yield (bytes, exit)
      val sizes = cases.map { case (bytes, exit) =>
        withClue(s"$bytes bytes, exit $exit: ") {
          val episode = new Episode("size", bytes, exit, 128 * _mebibyte)
          episode.use {
            episode.start(launched = false)

            When("an ordinary Advance runs the check and later Advances continue")
            val advanced = episode.advanceC()
            episode.advanceC()
            val retained = episode.retained
            val receipt = withClue(advanced.toString.take(2000)) { retained.state.receipts.head }
            val reference = receipt.managedSbt.get

            Then("the verdict follows the exit and the check ran once")
            val passed = exit == 0
            receipt.sbt.get.outcome shouldBe (if (passed) WorkflowSbtValidation.Outcome.Succeeded else WorkflowSbtValidation.Outcome.Failed)
            RepositorySyncNativeMergeValidation.productSuccessful(receipt, _kind) shouldBe passed
            reference.exitCode shouldBe Some(exit)
            episode.launches shouldBe 1

            And("the state refers to the complete output without containing it")
            reference.stdoutBytes shouldBe bytes.toLong
            reference.stdoutComplete shouldBe true
            receipt.stdout shouldBe empty
            receipt.processObservation shouldBe None
            episode.read(reference, bytes.toLong - _line.length, _line.length, 2) shouldBe (_line -> Some(_line.trim))
            exit -> retained.bytes
          }
        }
      }

      And("a larger output does not make the retained state larger than a small one needs")
      sizes.map(_._2).max should be < 64 * 1024
      sizes.filter(_._1 == 0).map(_._2).max - sizes.filter(_._1 == 0).map(_._2).min should be < 256
    }

    "extract the error and return the saved lines when the output is larger than one read" in {
      Given("a failing check whose error follows 3 MiB of other output")
      val error = "[error] (Compile / compileIncremental) Compilation failed"
      val bytes = 3 * _mebibyte
      val episode = new Episode("diagnosis", bytes, 1, 16 * _mebibyte, error)
      episode.use {
        episode.start(launched = false)

        When("an ordinary Advance runs the check")
        val advanced = episode.advanceC()
        val retained = episode.retained
        val receipt = withClue(advanced.toString.take(2000)) { retained.state.receipts.head }

        Then("the bounded state contains the error at its original line")
        val group = receipt.managedSbt.get.diagnosis.get.groups.head
        group.kind shouldBe "compilation-failure"
        group.occurrences.head.firstLine shouldBe bytes / _line.length + 1
        receipt.stdout shouldBe empty
        retained.bytes should be < 64 * 1024

        And("the complete saved lines are available on request without another launch")
        val output = episode.output(receipt)
        output.stdout.length shouldBe bytes + error.length
        output.stdout should endWith(error)
        episode.launches shouldBe 1
      }
    }

    "accept output of exactly the configured limit and never pass with one byte more" in {
      Given("a check with a configured limit of 4096 bytes, 65536 bytes or the packaged default of 16 MiB")
      for (limit <- Vector(4096, 65536, 16 * _mebibyte); extra <- Vector(0, 1)) withClue(s"limit $limit, extra $extra: ") {
        val episode = new Episode("limit", limit + extra, 0, limit)
        episode.use {
          episode.start(launched = false)

          When("the check writes exactly the limit or one byte more and exits with zero")
          val advanced = episode.advanceC()
          val retained = episode.retained
          val receipt = withClue(advanced.toString.take(2000)) { retained.state.receipts.head }
          val reference = receipt.managedSbt.get

          Then("one launch gives a bounded state, and only complete output counts as a pass")
          retained.bytes should be < 64 * 1024
          RepositorySyncNativeMergeValidation.productSuccessful(receipt, _kind) shouldBe (extra == 0)
          reference.stdoutComplete shouldBe (extra == 0)
          reference.stdoutBytes shouldBe limit.toLong
          reference.termination shouldBe (if (extra == 0) "exited" else "output-limit-exceeded")
          if (extra > 0) receipt.sbt.get.outcome shouldBe WorkflowSbtValidation.Outcome.Incomplete
          episode.launches shouldBe 1
          if (extra == 0) {
            And("a later Advance keeps the pass without another launch")
            episode.advanceC()
            episode.launches shouldBe 1
          }
        }
      }
    }

    "refuse a damaged record without a new launch and collect it after the record is restored" in {
      Given("a check that finished before its caller received the result")
      def _shorten_(file: Path): () => Unit = {
        val bytes = Files.readAllBytes(file)
        Files.write(file, bytes.take(bytes.length - 1))
        () => { Files.write(file, bytes); () }
      }
      def _hide_(file: Path): () => Unit = {
        val aside = file.resolveSibling(file.getFileName.toString + ".aside")
        Files.move(file, aside)
        () => { Files.move(aside, file, StandardCopyOption.ATOMIC_MOVE); () }
      }
      val damages = Vector[(String, Path => () => Unit)](
        "shortened terminal record" -> (directory => _shorten_(directory.resolve("terminal.json"))),
        "missing terminal record" -> (directory => _hide_(directory.resolve("terminal.json"))),
        "shortened output" -> (directory => _shorten_(directory.resolve("stdout"))),
        "missing output" -> (directory => _hide_(directory.resolve("stdout"))))
      damages.foreach { case (label, damage) => withClue(label + ": ") {
        val episode = new Episode("damage", 1024, 0, 65536)
        episode.use {
          episode.start(launched = true)
          val before = episode.retained
          val intent = before.intent.get

          When("its stored record is damaged and the Session advances")
          val restore = damage(episode.record(intent))
          val refused = try episode.advanceC() finally restore()

          Then("the damage is reported for that execution and no verdict or launch is added")
          refused match {
            case Consequence.Failure(conclusion) => conclusion.show should include(intent.executionId.value)
            case other => fail("Expected a refusal: " + other.toString.take(500))
          }
          episode.retained shouldBe before
          episode.launches shouldBe 1

          And("the intact record gives the original verdict without another launch")
          episode.advanceC()
          val receipt = episode.retained.state.receipts.head
          receipt.managedSbt.map(_.intent) shouldBe Some(intent)
          RepositorySyncNativeMergeValidation.productSuccessful(receipt, _kind) shouldBe true
          episode.launches shouldBe 1
        }
      } }
    }
  }
}
