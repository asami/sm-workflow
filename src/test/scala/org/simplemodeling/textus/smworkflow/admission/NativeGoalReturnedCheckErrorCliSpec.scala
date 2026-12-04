package org.simplemodeling.textus.smworkflow.admission

import io.circe.parser.parse
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters.*
import org.goldenport.Consequence
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalReturnedCheckErrorCliSpec extends AnyWordSpec with Matchers
    with GoalPhaseValidationRecoveryOperationFixture {
  private val _primary = Path.of("").toAbsolutePath.normalize

  private def _advance_(root: Path, session: String, call: Int): io.circe.Json = {
    val logs = Files.createDirectories(root.resolve("cli-logs"))
    val stdout = logs.resolve(call.toString + ".stdout.json")
    val stderr = logs.resolve(call.toString + ".stderr")
    val argv = Vector(_primary.resolve("bin/launcher").toString, "--classpath-file",
      _primary.resolve("target/cncf.d/runtime-classpath.txt").toString, "--main-class", "org.goldenport.cncf.CncfMain", "--",
      "--force-exit", "--component-dev-dir", _primary.toString,
      "--textus.assembly.descriptor=" + root.resolve(".textus/assembly.yaml"),
      "--textus.subsystem.process-execution.packaged-scala-tools=[]", "command",
      SmWorkflowComponent.componentId.name + ".GoalPhaseService.advanceGoalPhase", "--sessionId", session, "--json")
    val process = new ProcessBuilder(argv.asJava).directory(root.toFile)
      .redirectOutput(stdout.toFile).redirectError(stderr.toFile).start()
    try {
      process.getOutputStream.close()
      if (!process.waitFor(240, TimeUnit.SECONDS)) fail("Fixture Advance did not terminate: " + stderr)
      withClue(Files.readString(stderr)) { process.exitValue() shouldBe 0 }
      parse(Files.readString(stdout)).fold(error => fail(error.message), identity)
    } finally {
      if (process.isAlive) {
        process.destroyForcibly()
        process.waitFor()
      }
      process.getInputStream.close()
      process.getErrorStream.close()
    }
  }

  "Ordinary GoalPhase Advance across an actual returned execution error" should {
    "resume the second check after a returned execution error without redoing the first check" in {
      val root = freshRecoveryRoot("cli-returned-execution-error")
      var identity = ""
      var sourceRevision = ""
      var failed = Option.empty[GoalPhaseNativeValidation.Saved]
      var obstructed = Option.empty[(Path, Path)]
      var workArea = Option.empty[Path]
      val acknowledge: String => Consequence[Unit] = point =>
        if (point == "goal-check-prepared:compile-second") Consequence {
          val area = workArea.get
          val temporary = area.resolveSibling(area.getFileName.toString + "-obstructed")
          Files.move(area, temporary)
          obstructed = Some(area -> temporary)
          ()
        } else Consequence.unit

      withRecoveryEpisode(root, initialize = true, sequential = true, acknowledgement = Some(acknowledge)) { episode =>
        identity = episode.start().sessionId
        episode.submitImplementation(episode.advance(identity)).accepted shouldBe true
        val space = episode.actor.scope.workAreaSpace
        val probe = take(space.createTempDir("returned-check-error-fixture"))
        workArea = Some(probe.getParent)
        val returned = try episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity))
          finally obstructed.foreach { case (original, temporary) => Files.move(temporary, original) }
        returned.isSuccess shouldBe false
        obstructed.nonEmpty shouldBe true
        val current = episode.current(identity)
        current.causation.value shouldBe "ordered-validation:check-result-1"
        sourceRevision = current.history.find(_.currentProgression.exists(_.value == "phase.Validation")).get.revision.value.toString
        failed = episode.retained(identity, sourceRevision, "check-result-1")
        val attempt = failed.get.payload
        attempt.receipts.map(_.identity) shouldBe Vector("compile")
        attempt.uncertainties.map(f => (f.checkIdentity, f.attempt, f.returnedError)) shouldBe
          Vector(("compile-second", 0, Some(true)))
        attempt.newAttempts shouldBe empty
        compileExecutions(root).size shouldBe 1
      }

      val review = _advance_(root, identity, 0).hcursor
      review.get[String]("session_id") shouldBe Right(identity)
      review.get[String]("kind") shouldBe Right("Request")
      review.downField("control_summary").downField("work").get[String]("kind") shouldBe Right("ReviewStep")
      val counts = review.downField("repair_progress")
      counts.get[Int]("automatic_count") shouldBe Right(0)
      counts.get[Int]("ordinary_count") shouldBe Right(0)
      counts.get[Int]("limit") shouldBe Right(2)
      val issued = review.downField("issued_work_context").focus
      issued.nonEmpty shouldBe true
      _advance_(root, identity, 1).hcursor.downField("issued_work_context").focus shouldBe issued
      compileExecutions(root).size shouldBe 2
      withRecoveryEpisode(root, sequential = true) { episode =>
        val prior = failed.get
        val retained = episode.retained(identity, sourceRevision, "check-result-1").get
        retained.payload shouldBe prior.payload
        retained.record.revision shouldBe prior.record.revision
        retained.record.history shouldBe prior.record.history
        val retry = episode.retained(identity, sourceRevision, "check-result-1-retry-1").get
        retry.payload.candidate shouldBe prior.payload.candidate
        retry.payload.receipts.take(1) shouldBe prior.payload.receipts
        retry.payload.receipts.map(_.identity) shouldBe Vector("compile", "compile-second")
        retry.payload.uncertainties shouldBe prior.payload.uncertainties
        retry.payload.newAttempts shouldBe empty
        episode.current(identity).history.take(prior.record.history.size) shouldBe prior.record.history
      }
    }

  }
}
