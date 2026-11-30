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
    "preserve capture 364 scope across API and pinned-reference encodings and fail closed" in {
      import WorkflowAiDispatch.*
      val issuedPath = sys.props.get("smworkflow.spec.capture364Issued").map(value => Path.of(value))
      val measurementPath = sys.props.get("smworkflow.spec.capture364Measurement").map(value => Path.of(value))
      val repository = sys.props.get("smworkflow.spec.capture364Repository").map(value => Path.of(value))
      assume(issuedPath.exists(path => Files.isRegularFile(path)) && measurementPath.exists(path => Files.isRegularFile(path)) &&
        repository.exists(path => Files.isDirectory(path)),
        "Select the retained 363 response, 364 measurement and candidate repository for offline replay")
      val issued = _parse(Files.readString(issuedPath.get, UTF_8)).hcursor
      val measured = _parse(Files.readString(measurementPath.get, UTF_8)).hcursor
      val work = issued.downField("response").downField("work")
      val candidate = work.downField("candidate")
      val head = _field[String](candidate, "head")
      val tree = _field[String](candidate, "tree")
      val receipt = _field[String](work, "checks_receipt")
      head shouldBe "b4813e735ea3c56b94a303dcee3c62e68637d074"
      tree shouldBe "7bdd6ae7a3f9312e284bf2f246b442d65e3ae909"
      val conditions = _field[Vector[Json]](work.downField("selected_plan").downField("acceptance"), "conditions")
        .map(value => _field[String](value.hcursor, "identity") + ": " + _field[String](value.hcursor, "description"))
      val checks = _field[Vector[Json]](work.downField("review"), "checks")
        .map(value => _field[String](value.hcursor, "identity"))
      checks shouldBe Vector("compile", "test-admission")
      val resource = _field[String](issued.downField("reference"), "resource")
      val scope = Scope(_field[String](measured, "workIdentity"), WorkflowAiThinkingPolicy.WorkKind.ReviewStep,
        _field[String](work, "purpose"),
        Some(tree), conditions, Vector("base:" + head, receipt) ++ checks, "GoalPhaseWorkResult")
      val dispatch = GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, "ordinary",
        GoalPhaseDispatchPolicy.chain("ordinary"), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges)
      val refs = Vector(Reference("base", head), Reference("candidate", tree), Reference(resource, "1450"))
      val diff = _field[String](work.downField("review"), "diff")
      val unchanged = _field[Vector[Json]](measured, "unchangedFilesIncludedInFull")
      val material = unchanged.map { row =>
        val path = _field[String](row.hcursor, "path")
        val process = new ProcessBuilder("git", "-C", repository.get.toString, "show", tree + ":" + path)
          .redirectErrorStream(true).start()
        val bytes = process.getInputStream.readAllBytes()
        process.waitFor() shouldBe 0
        val source = new String(bytes, UTF_8)
        // Capture 364 measured the serialized file section, including its path and framing.
        Json.obj("path" -> Json.fromString(path), "content" -> Json.fromString(source))
          .noSpaces.getBytes(UTF_8).length shouldBe _field[Int](row.hcursor, "bytes")
        path + "\n" + source
      }
      val added = _field[Vector[Json]](measured, "addedFilesIncludedInFull")
      added.foreach(row => diff should include (_field[String](row.hcursor, "path")))
      // Added files are already in the complete diff; unchanged candidate material is included once.
      val unit = UnitOfWork(scope, dispatch, refs, Vector(diff) ++ material)
      val codex = encode(unit, Route("codex", "gpt-6.1-terra", "high"), reviewMaximumBytes, _ => true).toOption.get
      val api = encode(unit, Route("api", "gpt-6-astra", "runtime-configured"), reviewMaximumBytes, _ => true).toOption.get
      api.scope shouldBe codex.scope
      api.scope.acceptance shouldBe conditions
      api.scope.evidence should contain(receipt)
      api.packet.hcursor.get[Vector[String]]("content").toOption.get.size shouldBe (1 + unchanged.size)
      encode(unit, Route("codex", "gpt-6.1-terra", "high"), reviewMaximumBytes, _ != refs.last).isLeft shouldBe true
      select(dispatch, Vector(Candidate("ordinary", Route("api", "gpt-6-astra", "runtime-configured"),
        available = false, admittedByPolicy = false, reason = "fixture capability unavailable"))).route shouldBe None
      val lowerBound = _field[Int](measured, "lowerBoundBeforeOtherSourcesAndMetadataBytes")
      val limit = _field[Int](measured, "maximumBytes")
      lowerBound should be > limit
      // Exercise the limit using a synthetic payload of the retained measured lower-bound size;
      // this is not a claim that the synthetic bytes are the original provider packet.
      encode(unit.copy(content = Vector("x" * lowerBound)), Route("api", "gpt-6-astra", "runtime-configured"),
        limit, _ => true).isLeft shouldBe true
      _field[Boolean](measured, "providerWasDispatched") shouldBe false
    }
    "retain a whole long referenced method or refuse an insufficient material budget" in {
      val changed = "Changed.scala"
      val required = "Required.scala"
      val changedText = "object Changed { val result = Required.longMethod() }\n"
      val longBody = (1 to 40).map(i => s"    val branch$i = $i\n").mkString
      val requiredText = "object Required {\n  def longMethod(): Int = {\n" + longBody +
        "    if (branch40 == 40) branch39 else 0\n  }\n}\n"
      val objectId = "a" * 40
      val diff = s"diff --git a/$changed b/$changed\n" +
        s"index 1234..aaaa 100644\n--- a/$changed\n+++ b/$changed\n" +
        "@@ -1 +1 @@\n-object Changed { val result = 0 }\n+" + changedText
      def blob(text: String) = Some(("100644", objectId,
        GitBlobContent(text.getBytes(UTF_8).toVector, Some(text))))
      val rows = Vector(blob(changedText), blob(requiredText))
      def read(paths: Vector[org.goldenport.cncf.processexecution.GitPath]) = {
        paths.map(_.value) shouldBe Vector(changed, required)
        Consequence.success(rows)
      }
      val full = GoalPhaseNativeReviewPackage.assembleMeasuredC(Vector(changed), diff, 100000, read,
        Vector(required)).toOption.get
      full.files.get.toMap.apply(required) shouldBe requiredText
      full.files.get.toMap.apply(changed) shouldBe changedText
      val expectedBytes = Json.arr(full.files.get.map { (name, content) =>
        Json.obj("name" -> Json.fromString(name), "content" -> Json.fromString(content))
      }*).noSpaces.getBytes(UTF_8).length
      full.minimumBytes shouldBe Some(expectedBytes.toLong)
      val refused = GoalPhaseNativeReviewPackage.assembleMeasuredC(Vector(changed), diff, 500, read,
        Vector(required)).toOption.get
      refused.files shouldBe None
      refused.minimumBytes shouldBe Some(expectedBytes.toLong)
      expectedBytes should be > 500
      val missing = GoalPhaseNativeReviewPackage.assembleMeasuredC(Vector(changed), diff, 100000,
        _ => Consequence.success(Vector(blob(changedText), None)), Vector(required)).toOption.get
      missing.files shouldBe None
      missing.minimumBytes shouldBe None
    }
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
      val observation = GoalPhaseNativeReviewPackage.assembleMeasuredC(changed, diff, budget, selected => {
        selected.map(_.value) shouldBe paths
        Consequence.success(blobs)
      }, requiredPaths = owned).toOption.getOrElse(fail("Candidate material could not be observed"))
      if (observation.files.isEmpty) {
        // A size refusal must be attributable to complete observed source,
        // never missing candidate blobs or unverifiable patch identity.
        val unbounded = GoalPhaseNativeReviewPackage.assembleMeasuredC(changed, diff, Int.MaxValue, selected => {
          selected.map(_.value) shouldBe paths
          Consequence.success(blobs)
        }, requiredPaths = owned).toOption.getOrElse(fail("Expected complete candidate observation"))
        unbounded.files should not be empty
        observation.minimumBytes shouldBe unbounded.minimumBytes
        observation.minimumBytes.get should be > budget.toLong
        val files = unbounded.files.get
        files.map(_._1) shouldBe paths.zip(blobs).map { (path, blob) =>
          blob.fold(GoalPhaseNativeReviewPackage.deletedName(path))(_ => path)
        }
        files.zip(blobs).foreach { case ((name, text), blob) =>
          if (text != GoalPhaseNativeReviewPackage.addedContent)
            blob.foreach(value => withClue(name) { text shouldBe value._3.text.get })
        }
        println(Json.obj("outcome" -> Json.fromString("required-material-oversize"),
          "requiredMaterialBytes" -> Json.fromLong(observation.minimumBytes.get),
          "packetLowerBoundBytes" -> Json.fromLong(limit.toLong - budget + observation.minimumBytes.get),
          "materialBudgetBytes" -> Json.fromInt(budget), "candidateTree" -> Json.fromString(tree)).noSpaces)
      } else {
        val material = observation.files.get
        val packet = GoalPhaseApiReview.nativePackageC(actual, resource, material, limit, requiredPaths = owned)
          .toOption.flatten.getOrElse(fail("The retained review package did not fit"))
        val admitted = GoalPhaseApiReview.packageC(packet, actual, resource, limit).toOption
        val packageJson = _parse(packet)
        val sharedScope = WorkflowAiDispatch.Scope(_field[String](issued.downField("reference"), "identity"),
          _field[WorkflowAiThinkingPolicy.WorkKind](work, "kind"), _field[String](work, "purpose"), Some(tree),
          Vector(packageJson.hcursor.downField("contract").focus.get.noSpaces),
          Vector(_field[String](work, "checks_receipt")), "GoalPhaseWorkResult")
        val serialized = WorkflowAiDispatch.finalizeNativeReview(sharedScope, packet, limit).toOption.get

        Then("the admitted package preserves its complete diff and validation identities and covers the exact paths")
        admitted shouldBe Some(true)
        serialized.packet.noSpaces shouldBe packageJson.noSpaces
        WorkflowAiDispatch.finalizeNativeReview(sharedScope.copy(candidate = Some("different-tree")), packet, limit).isLeft shouldBe true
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
        files.zip(blobs).foreach { (file, blob) =>
          val name = _field[String](file.hcursor, "name")
          val text = _field[String](file.hcursor, "content")
          if (!diff.contains(s"new file mode") || text != GoalPhaseNativeReviewPackage.addedContent)
            blob.foreach(value => withClue(name) { text shouldBe value._3.text.get })
        }
        val size = packet.getBytes(UTF_8).length
        size should be < limit
        println(Json.obj("inputBytes" -> Json.fromInt(size), "fileSectionCount" -> Json.fromInt(files.size),
          "candidateTree" -> Json.fromString(tree), "fullDiffUtf8Bytes" -> Json.fromInt(diff.getBytes(UTF_8).length)).noSpaces)
      }
    }
  }
}
