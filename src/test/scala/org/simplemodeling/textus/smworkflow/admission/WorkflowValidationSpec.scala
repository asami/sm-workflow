/**
 * @since   Dec.  4, 2026
 * @version Dec.  4, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.decode
import io.circe.syntax.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowValidation.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowValidationSpec extends AnyWordSpec with Matchers {
  "A common validation attempt" should {
    "retain termination independently of verdict and preserve unknown coverage and tool evidence" in {
      val request = Request("tests", Purpose.Test, Selection(SelectionKind.Selected, Vector("suite")),
        "registered", "workspace", Some("project-env"), None, None, "nonempty")
      val attempt = Attempt(request, Process(ProcessState.Exited, Some(0)), Verdict.Unverified,
        Evidence(Vector("diagnostic"), Vector.empty, Vector("capture"),
          Some(Coverage(None, Some(0L), None, Some(false))), "sbt", Json.obj("native" -> Json.True)))
      decode[Attempt](attempt.asJson.noSpaces) shouldBe Right(attempt)
      attempt.verdict shouldBe Verdict.Unverified
      attempt.evidence.coverage.get.skipped shouldBe None
    }
    "retain a declaration and reject unknown enum values" in {
      val declaration = Declaration("test", Vector("**/*.py"), "python", "project", Some("venv"),
        Vector("tests"), "nonempty")
      decode[Declaration](declaration.asJson.noSpaces) shouldBe Right(declaration)
      decode[Verdict]("\"invented\"").isLeft shouldBe true
    }
  }
}
