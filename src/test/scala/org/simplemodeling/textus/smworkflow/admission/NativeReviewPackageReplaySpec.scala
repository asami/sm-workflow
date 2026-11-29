package org.simplemodeling.textus.smworkflow.admission

import io.circe.{ACursor, Decoder, Json}
import io.circe.jawn.JawnParser
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{GitBlobContent, GitObjectId}
import org.goldenport.record.io.RecordDecoder
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration
import org.simplemodeling.textus.smworkflow.value as V

/** Offline package qualification against an explicitly selected retained ReviewStep.
  * @since   Nov. 30, 2026
  * @version Nov. 30, 2026
  */
@org.scalatest.DoNotDiscover
@org.goldenport.cncf.validation.annotation.ValidationSpecification(declaration = classOf[LocalTestDeclaration])
final class NativeReviewPackageReplaySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _parser = JawnParser(allowDuplicateKeys = false)

  private def _parse(value: String): Json =
    _parser.parse(value).toOption.getOrElse(fail("Expected complete JSON"))

  private def _field[A: Decoder](cursor: ACursor, name: String): A =
    cursor.get[A](name).toOption.getOrElse(fail(s"Missing or invalid replay field $name"))

  private def _blob(row: Json): Option[(String, String, GitBlobContent)] = {
    val fields = row.asObject.getOrElse(fail("Expected a candidate blob row")).keys.toSet
    if (fields == Set("path")) None
    else {
      fields shouldBe Set("path", "mode", "objectId", "text")
      val cursor = row.hcursor
      val mode = _field[String](cursor, "mode")
      val objectid = _field[String](cursor, "objectId")
      val source = _field[String](cursor, "text")
      val bytes = source.getBytes(UTF_8)
      GitObjectId.parseC(objectid).isSuccess shouldBe true
      new String(bytes, UTF_8).equals(source) shouldBe true
      Some((mode, objectid, GitBlobContent(bytes.toVector, Some(source))))
    }
  }

  "A retained native ReviewStep package" should {
    "fit the configured cap with its complete issued diff, checks, and candidate path coverage" in {
      Given("the exact retained public work response and ordered candidate-tree observations")
      val input = Path.of(sys.props.getOrElse("smworkflow.spec.nativeReviewPackageReplay",
        fail("Select an absolute replay fixture via -Dsmworkflow.spec.nativeReviewPackageReplay")))
      input.isAbsolute shouldBe true
      val fixture = _parse(Files.readString(input, UTF_8)).hcursor
      val limit = _field[Int](fixture, "limit")
      val issued = fixture.downField("issued")
      _field[String](issued, "availability") shouldBe "available"
      val resource = _field[String](issued.downField("reference"), "resource")
      val response = _field[Json](issued, "response")
      val canonical = GoalPhaseNativeMetadata.normalizePublicJson(response)
        .fold(message => fail(message), identity)
      val record = new RecordDecoder().json(canonical.noSpaces).toOption
        .getOrElse(fail("Expected a retained business record"))
      val actual = V.GoalPhaseAdvanceResult.createC(record).toOption
        .getOrElse(fail("Expected a retained GoalPhase Advance result"))
      val work = response.hcursor.downField("work")
      _field[String](work, "kind") shouldBe "ReviewStep"
      val stepid = _field[String](work, "step_identity")
      val steps = _field[Vector[Json]](work.downField("selected_plan"), "steps")
        .filter(step => _field[String](step.hcursor, "identity") == stepid)
      steps.size shouldBe 1
      val owned = _field[Vector[String]](steps.head.hcursor, "owned_paths")
      val review = work.downField("review")
      val changed = _field[Vector[String]](review, "changed_paths")
      val diff = _field[String](review, "diff")
      val tree = _field[String](work.downField("candidate"), "tree")
      GitObjectId.parseC(tree).isSuccess shouldBe true
      val paths = (changed ++ owned).distinct
      val rows = _field[Vector[Json]](fixture, "blobs")
      rows.map(row => _field[String](row.hcursor, "path")) shouldBe paths
      val blobs = rows.map(_blob)

      When("the ordinary native review package builders assemble that exact retained evidence")
      val budget = GoalPhaseApiReview.nativeMaterialLimitC(actual, resource, limit).toOption.flatten
        .getOrElse(fail("The issued review has no candidate material budget"))
      val material = GoalPhaseNativeReviewPackage.assembleC(changed, diff, budget, selected => {
        selected.map(_.value) shouldBe paths
        Consequence.success(blobs)
      }, requiredPaths = owned).toOption.flatten.getOrElse(fail("The retained candidate material did not fit"))
      val packet = GoalPhaseApiReview.nativePackageC(actual, resource, material, limit, requiredPaths = owned)
        .toOption.flatten.getOrElse(fail("The retained review package did not fit"))
      val admitted = GoalPhaseApiReview.packageC(packet, actual, resource, limit).toOption

      Then("the admitted package preserves its complete diff and validation identities and covers the exact paths")
      admitted shouldBe Some(true)
      val payload = _parse(packet).hcursor
      val packedreview = payload.downField("review")
      _field[String](packedreview, "diff").equals(diff) shouldBe true
      _field[Vector[String]](packedreview, "changedPaths") shouldBe changed
      _field[String](payload.downField("candidate"), "tree") shouldBe tree
      _field[String](payload, "checksReceipt") shouldBe _field[String](work, "checks_receipt")
      val checks = _field[Vector[Json]](review, "checks").map(check => _field[String](check.hcursor, "identity"))
      _field[Vector[Json]](packedreview, "checks").map(check => _field[String](check.hcursor, "identity")) shouldBe checks
      val files = _field[Vector[Json]](payload, "files")
      val names = paths.zip(blobs).map { (path, blob) =>
        blob.fold(GoalPhaseNativeReviewPackage.deletedName(path))(_ => path)
      }
      files.map(file => _field[String](file.hcursor, "name")) shouldBe names
      val size = packet.getBytes(UTF_8).length
      size should be < limit
      println(Json.obj("inputBytes" -> Json.fromInt(size), "fileSectionCount" -> Json.fromInt(files.size),
        "candidateTree" -> Json.fromString(tree), "fullDiffUtf8Bytes" -> Json.fromInt(diff.getBytes(UTF_8).length)).noSpaces)
    }
  }
}
