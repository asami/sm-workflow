package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import io.circe.Json
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers
import RepositorySyncNativeMergeValidation.Receipt
import SplitPhaseExplicitPartitionFixture.take
import WorkflowSbtValidation.{Facts, Kind, Outcome}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class ReviewCheckEvidenceSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val owner = ReviewCheckEvidence.Owner("fixture-session", "a" * 40, "fixture-session:ordered-validation:12:validation", "1")
  private def capture(value: String, truncated: Boolean = false): ProcessExecutionCapture = {
    val bytes = value.getBytes(UTF_8).toVector
    ProcessExecutionCapture(bytes, bytes.size, truncated)
  }
  private def project(value: Record): Json =
    io.circe.parser.parse(take(value.toJsonStringC)).fold(error => fail(error.message), identity)

  private def receipt(stdout: String, stderr: String = "", truncated: Boolean = false, failed: Boolean = false): Receipt = {
    val code = if (failed) 1 else 0
    val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(code),
      capture(stdout, truncated), capture(stderr), Vector.empty, 20L, "fixture-validation")
    Receipt("compile", "exited", Some(code), stdout, stderr,
      Some(Facts(Kind.Compile, if (failed) Outcome.Failed else Outcome.Succeeded, None, None)), Some(process))
  }

  "Review check evidence" should {
    "carry one bounded summary independent of successful output size" in {
      Given("small and large captures for the same exact issued review scope")
      val small = receipt("same candidate\n")
      val large = receipt("候補を検証🙂\n" * 30000)
      When("the public review is prepared")
      val summary = project(ReviewCheckEvidence.summary(owner, large))
      val baseline = project(ReviewCheckEvidence.summary(owner, small))
      Then("only the size of the metadata changes, with no raw capture in the summary")
      math.abs(summary.noSpaces.getBytes(UTF_8).length - baseline.noSpaces.getBytes(UTF_8).length) should be < 20
      summary.noSpaces should not include "候補を検証"
      summary.noSpaces should not include "contentBase64"
      summary.hcursor.get[String]("candidateTree").toOption shouldBe Some(owner.tree)
      summary.hcursor.get[String]("validationReceipt").toOption shouldBe Some(owner.validation)
      summary.hcursor.downField("streams").downField("stdout").get[Long]("byteCount").toOption shouldBe
        Some(large.processObservation.get.stdout.byteCount)
    }

    "recollect exact UTF-8 ranges and expose lost or ambiguous captures" in {
      Given("the complete original receipt and its exact requested stream")
      val check = receipt("first\n二行🙂\nlast\n")
      val range = ReviewCheckEvidence.Range("compile", "stdout", 2, 2)
      def read(values: Vector[Receipt]) = project(take(ReviewCheckEvidence.excerptC(null, owner, values, range)))
      When("the same range is read again")
      val selected = read(Vector(check))
      Then("the range is unchanged and an unrelated or truncated receipt cannot answer it")
      selected.hcursor.get[String]("text").toOption shouldBe Some("二行🙂\n")
      read(Vector(check)) shouldBe selected
      read(Vector(check, check)).hcursor.get[String]("status").toOption shouldBe Some("unavailable")
      read(Vector(check.copy(identity = "another-check"))).hcursor.get[String]("status").toOption shouldBe Some("unavailable")
      read(Vector(receipt(check.stdout, truncated = true))).hcursor.get[String]("status").toOption shouldBe Some("unavailable")
      val old = read(Vector(check.copy(processObservation = None)))
      old.hcursor.get[String]("text").toOption shouldBe Some("二行🙂")
      old.hcursor.get[String]("completeness").toOption shouldBe Some("legacy-text-range")
      val crossed = project(take(ReviewCheckEvidence.excerptC(null, owner, Vector(check),
        range.copy(validationReceipt = Some("foreign:validation")))))
      crossed.hcursor.get[String]("status").toOption shouldBe Some("unavailable")
    }

    "keep the issued validation reference bounded across large native captures" in {
      Given("small captures and typed captures beyond the 16 MiB and 64 MiB inline boundaries")
      val marker = "完了🙂\n".getBytes(UTF_8).toVector
      Vector(128, 16 * 1024 * 1024 + 1, 64 * 1024 * 1024 + 1).foreach { length =>
        val bytes = marker ++ Vector.fill(length)(65.toByte)
        val captured = ProcessExecutionCapture(bytes, bytes.size.toLong, false)
        val seed = receipt("complete")
        val actual = seed.copy(processObservation = seed.processObservation.map(_.copy(stdout = captured)))
        When("the corresponding issued-work binding and one line are prepared")
        val proof = ReviewCheckEvidence.reference(owner, Vector(actual))
        val summary = proof.checks.head
        val line = project(take(ReviewCheckEvidence.excerptC(null, owner, Vector(actual),
          ReviewCheckEvidence.Range("compile", "stdout", 1, 1))))
        Then("the reference contains its length and digest without copying the body")
        summary.noSpaces.getBytes(UTF_8).length should be < 1500
        summary.hcursor.downField("streams").downField("stdout").get[Long]("byteCount").toOption shouldBe Some(bytes.size.toLong)
        summary.hcursor.downField("streamSha256").get[String]("stdout").toOption.get.length shouldBe 64
        line.hcursor.get[String]("text").toOption shouldBe Some("完了🙂\n")
        project(take(ReviewCheckEvidence.excerptC(null, owner, Vector(actual),
          ReviewCheckEvidence.Range("compile", "stdout", 2, 2)))).hcursor.get[String]("status").toOption shouldBe
          Some(if (length > 16384) "unavailable" else "available")
      }
    }

    "show counts from a retained typed ADMISSION selection" in {
      Given("a test receipt with two observed Admission cases")
      val check = receipt("success").copy(identity = "test-admission",
        sbt = Some(Facts(Kind.Test, Outcome.Succeeded, None, None, testScope = Some("admission"),
          admissionCases = Some(Vector(WorkflowSbtValidation.AdmissionCase("suite", "one"),
            WorkflowSbtValidation.AdmissionCase("suite", "two"))))))
      When("the review evidence is summarized")
      val summary = project(ReviewCheckEvidence.summary(owner, check))
      Then("it reports the observed tests and suite without their stream text")
      summary.hcursor.get[Int]("testsRun").toOption shouldBe Some(2)
      summary.hcursor.get[Int]("completedSuites").toOption shouldBe Some(1)
    }

    "preserve exact DelegateTask test facts while excluding raw streams" in {
      Given("a successful TestOnly receipt with a typed suite selection")
      val facts = Facts(Kind.TestOnly, Outcome.Succeeded,
        Some(WorkflowSbtValidation.Selection(Vector("fixture.FocusedSpec"), 1, 2)), None)
      val check = receipt("captured text stays in the owning receipt\n").copy(identity = "test-only", sbt = Some(facts))
      When("the public and AI review projection summarizes the check")
      val result = ReviewCheckEvidence.delegateSummary(owner, check)
      Then("the selected suite, exit code and test count are still available")
      result.hcursor.downField("facts").downField("selection").get[Vector[String]]("testClasses").toOption shouldBe
        Some(Vector("fixture.FocusedSpec"))
      result.hcursor.get[Int]("exitCode").toOption shouldBe Some(0)
      result.hcursor.get[Int]("testsRun").toOption shouldBe Some(2)
      result.noSpaces should not include "captured text stays"
    }

    "retain failed outcomes and bounded diagnostics" in {
      Given("a failed process with substantial diagnostics")
      val check = receipt("no success", "失敗🙂" * 5000, failed = true)
      When("only the compact check evidence is requested")
      val summary = project(ReviewCheckEvidence.summary(owner, check))
      Then("the failed outcome remains visible and its diagnostic is bounded")
      summary.hcursor.get[String]("verdict").toOption shouldBe Some("failed")
      val diagnostic = summary.hcursor.get[String]("diagnostic").toOption.get
      diagnostic.codePointCount(0, diagnostic.length) shouldBe 512
      ReviewCheckEvidence.rangeC("""{"check":"compile","stream":"stderr","firstLine":1,"lastLine":129}""").isSuccess shouldBe false
    }
  }
}
