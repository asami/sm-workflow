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
  * @version Dec.  3, 2026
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
    "refuse reconciliation when grouped retained evidence is incomplete" in {
      GoalPhaseNativeReviewAttempt.reconcileGrouped(null, "work", Set.empty) shouldBe Left("grouped-review-incomplete")
    }
    "prepare two disjoint packet scopes and reject incomplete or oversized partitions" in {
      val packet = Json.obj("workResource" -> Json.fromString("work"),
        "candidate" -> Json.obj("tree" -> Json.fromString("tree")), "checksReceipt" -> Json.fromString("checks"),
        "review" -> Json.obj("diff" -> Json.fromString("complete diff")),
        "files" -> Json.arr(Json.obj("name" -> Json.fromString("A"), "content" -> Json.fromString("source A")),
          Json.obj("name" -> Json.fromString("B"), "content" -> Json.fromString("source B"))))
      val groups = Vector(Vector("A"), Vector("B"))
      val pair = GoalPhaseApiReview.splitGroupedPacket(packet, groups, 100000).get
      pair.size shouldBe 2
      pair.map(_.scope.paths) shouldBe groups
      pair.head.scope.packetSha256 should not be pair(1).scope.packetSha256
      pair.foreach { p =>
        val parsed = _parse(p.text).hcursor
        parsed.downField("review").get[String]("diff").toOption shouldBe Some("complete diff")
        parsed.downField("group").get[String]("instructions").toOption.get should include ("interactions")
      }
      GoalPhaseApiReview.splitGroupedPacket(packet, Vector(Vector("A"), Vector("A")), 100000) shouldBe None
      GoalPhaseApiReview.splitGroupedPacket(packet, Vector(Vector("A"), Vector("missing")), 100000) shouldBe None
      GoalPhaseApiReview.splitGroupedPacket(packet, groups, 1) shouldBe None
    }
    "retain cross-group source context even when interaction uses a shared key rather than a filename" in {
      val paths = Vector("src/Producer.scala", "src/Consumer.scala")
      val sources = Vector(paths(0) -> "object Producer { val config = Map(\"feature.enabled\" -> \"yes\") }",
        paths(1) -> "object Consumer { def enabled(config: Map[String, String]) = config(\"feature.enabled\") == \"true\" }")
      val groups = GoalPhaseApiReview.stepReviewPartitions(paths, paths, sources).get
      val packet = Json.obj("workResource" -> Json.fromString("work"),
        "candidate" -> Json.obj("tree" -> Json.fromString("tree")), "checksReceipt" -> Json.fromString("checks"),
        "review" -> Json.obj("diff" -> Json.fromString("complete diff")),
        "files" -> Json.fromValues(sources.map { (name, body) =>
          Json.obj("name" -> Json.fromString(name), "content" -> Json.fromString(body))
        }))
      val pair = GoalPhaseApiReview.splitGroupedPacket(packet, groups, 100000).get
      pair.foreach { group =>
        val files = _parse(group.text).hcursor.downField("files").focus.flatMap(_.asArray).get
        files.map(_.hcursor.get[String]("content").toOption.get).toVector shouldBe sources.map(_._2)
        group.scope.identity should startWith ("complete-context-group-")
      }
      // The full context is subject to the normal per-call gate; it cannot be silently omitted to fit.
      GoalPhaseApiReview.splitGroupedPacket(packet, groups, 1) shouldBe None
    }
    "allocate initial Step sources without splitting explicit cross-file references" in {
      import GoalPhaseApiReview.stepReviewPartitions
      val paths = Vector("src/A.scala", "src/B.scala", "src/C.scala")
      val files = Vector("src/A.scala" -> "object A { val b: B = ??? }",
        "src/B.scala" -> "class B", "src/C.scala" -> "object C")
      stepReviewPartitions(paths, paths, files) shouldBe Some(Vector(paths.take(2), paths.drop(2)))
      stepReviewPartitions(paths, paths, files.updated(2, "src/C.scala" -> "object C { val a: A = ??? }")) shouldBe None
      stepReviewPartitions(paths, paths :+ "src/Outside.scala", files) shouldBe None
      stepReviewPartitions(paths, paths, files.dropRight(1)) shouldBe None
      stepReviewPartitions(Vector("one/A.scala", "two/A.scala"), Vector("one/A.scala", "two/A.scala"),
        Vector("one/A.scala" -> "object A", "two/A.scala" -> "object A")) shouldBe None
    }
    "resolve added-file markers for partitioning without changing review packets" in {
      val paths = Vector("src/A.scala", "src/B.scala", "src/C.scala")
      val bodies = Vector("object A { val b: B = ??? }\n", "class B\n", "object C\n")
      val diff = paths.zip(bodies).map { (path, body) =>
        s"diff --git a/$path b/$path\nnew file mode 100644\nindex 0000000..1234567\n--- /dev/null\n+++ b/$path\n@@ -0,0 +1 @@\n+$body"
      }.mkString
      val marker = GoalPhaseNativeReviewPackage.addedContent
      val compact = paths.map(_ -> marker)
      val resolved = GoalPhaseNativeReviewPackage.partitionSources(paths, diff, compact).get
      resolved shouldBe paths.zip(bodies)
      GoalPhaseApiReview.stepReviewPartitions(paths, paths, resolved) shouldBe
        Some(Vector(paths.take(2), paths.drop(2)))
      GoalPhaseApiReview.stepReviewPartitions(paths, paths, compact) shouldBe None
      GoalPhaseNativeReviewPackage.partitionSources(paths, diff.dropRight(1), compact) shouldBe None
      GoalPhaseNativeReviewPackage.partitionSources(paths, diff, compact :+ ("src/Unknown.scala" -> marker)) shouldBe None
    }
    "bind grouped scopes to distinct packets and disjoint paths on the same work" in {
      import GoalPhaseNativeReviewAttempt.{GroupScope, validGroupScopes}
      val a = GroupScope("first", "work", "tree", "checks", Vector("A"), "a" * 64)
      val b = GroupScope("second", "work", "tree", "checks", Vector("B"), "b" * 64)
      def valid(first: GroupScope, second: GroupScope) = validGroupScopes("work", "tree", "checks", first, second)
      valid(a, b) shouldBe true
      valid(a, b.copy(identity = "first")) shouldBe false
      valid(a, b.copy(paths = Vector("A"))) shouldBe false
      valid(a, b.copy(packetSha256 = a.packetSha256)) shouldBe false
      valid(a, b.copy(workResource = "other")) shouldBe false
      valid(a, b.copy(candidateTree = "other")) shouldBe false
      valid(a, b.copy(checksReceipt = "other")) shouldBe false
      valid(a, b.copy(paths = Vector.empty)) shouldBe false
      valid(a, b.copy(packetSha256 = "invalid")) shouldBe false
    }
    "partition only two disconnected declared components with fully owned changes" in {
      import GoalPhaseApiReview.{ReviewPartitionStep as Step, reviewPartitions}
      val steps = Vector(Step("a", Vector.empty, Vector("A")), Step("b", Vector.empty, Vector("B")))
      reviewPartitions(steps, Vector("A", "B")) shouldBe Some(Vector(Vector("A"), Vector("B")))
      reviewPartitions(steps.updated(1, Step("b", Vector("a"), Vector("B"))), Vector("A", "B")) shouldBe None
      reviewPartitions(steps.updated(1, Step("b", Vector.empty, Vector("A", "B"))), Vector("A", "B")) shouldBe None
      reviewPartitions(steps, Vector("A", "outside")) shouldBe None
      reviewPartitions(steps.updated(1, Step("b", Vector("unknown"), Vector("B"))), Vector("A", "B")) shouldBe None
    }
    "prefer a locally fitting complete or single-gap packet without losing the full API fallback" in {
      import GoalPhaseApiReview.NativePackagePreparation.*
      def packet(content: String) = Json.obj("files" -> Json.arr(Json.obj("name" -> Json.fromString("A.scala"),
        "content" -> Json.fromString(content)))).noSpaces
      def selection(count: Int, last: Int) = Json.obj("schema" -> Json.fromString("sm-workflow.review-source-selection.v1"),
        "path" -> Json.fromString("A.scala"), "blob" -> Json.fromString("a" * 40), "lineCount" -> Json.fromInt(count),
        "ranges" -> Json.arr(Json.obj("firstLine" -> Json.fromInt(1), "lastLine" -> Json.fromInt(last))),
        "complete" -> Json.fromBoolean(false)).noSpaces
      val full = packet("full source")
      val bounded = packet(selection(20, 10))
      val multiGap = packet(selection(1000, 10))
      var calls = Vector.empty[(Int, Boolean)]
      def choose(limit: Int, first: GoalPhaseApiReview.NativePackagePreparation) = {
        calls = Vector.empty
        GoalPhaseApiReview.selectNativePackageC(limit) { (size, compact) =>
          calls :+= size -> compact
          Consequence.success(if (compact) first else Ready(full))
        }.toOption.get
      }
      choose(524288, Ready(bounded)) shouldBe Ready(bounded)
      calls shouldBe Vector(100000 -> true)
      choose(524288, Ready(multiGap)) shouldBe Ready(full)
      calls shouldBe Vector(100000 -> true, 524288 -> false)
      choose(524288, Oversized(110000, 100000)) shouldBe Ready(full)
      calls shouldBe Vector(100000 -> true, 524288 -> false)
      choose(50000, Ready(bounded)) shouldBe Ready(bounded)
      calls shouldBe Vector(50000 -> true)
      choose(50000, Unavailable) shouldBe Ready(full)
      calls shouldBe Vector(50000 -> true, 50000 -> false)
    }
    "close a source gap only when the same blob's complete line union is retained" in {
      val blob = "a" * 40
      val selection = Json.obj("schema" -> Json.fromString("sm-workflow.review-source-selection.v1"),
        "path" -> Json.fromString("A.scala"), "blob" -> Json.fromString(blob), "lineCount" -> Json.fromInt(3),
        "ranges" -> Json.arr(Json.obj("firstLine" -> Json.fromInt(1), "lastLine" -> Json.fromInt(2))),
        "complete" -> Json.fromBoolean(false)).noSpaces
      val packet = Json.obj("schema" -> Json.fromString("sm-workflow.supplied-review.v2"), "kind" -> Json.fromString("ReviewStep"),
        "continuationId" -> Json.fromString("work"), "candidate" -> Json.obj("tree" -> Json.fromString("tree")),
        "checksReceipt" -> Json.fromString("checks"), "contract" -> Json.obj("stepIdentity" -> Json.fromString("S")),
        "coverage" -> Json.obj("groups" -> Json.arr(Json.obj("criteria" -> Json.arr(), "paths" -> Json.arr(Json.fromString("A.scala"))))),
        "files" -> Json.arr(Json.obj("name" -> Json.fromString("A.scala"), "content" -> Json.fromString(selection)))).noSpaces
      val request = Json.obj("candidate" -> Json.fromString("tree"), "continuation" -> Json.fromString("work"),
        "criterion" -> Json.fromString("S"), "checksReceipt" -> Json.fromString("checks"), "path" -> Json.fromString("A.scala"),
        "blob" -> Json.fromString(blob), "firstLine" -> Json.fromInt(3), "lastLine" -> Json.fromInt(3))
      def followup(id: String, first: Int, last: Int) = Json.obj("schema" -> Json.fromString("sm-workflow.review-source-followup.v1"),
        "request" -> request.mapObject(_.add("firstLine", Json.fromInt(first)).add("lastLine", Json.fromInt(last))),
        "evidence" -> Json.obj("work" -> Json.fromString("work"), "candidate" -> Json.fromString("tree"),
          "criterion" -> Json.fromString("S"), "ranges" -> Json.arr(Json.obj("path" -> Json.fromString("A.scala"),
            "blob" -> Json.fromString(id), "firstLine" -> Json.fromInt(first), "lastLine" -> Json.fromInt(last),
            "text" -> Json.fromString("line"))))).noSpaces
      GoalPhaseNativeReviewPackage.sourceGapsClosed(packet, followup(blob, 3, 3)) shouldBe true
      GoalPhaseNativeReviewPackage.sourceGapsClosed(packet, followup(blob, 2, 2)) shouldBe false
      GoalPhaseNativeReviewPackage.sourceGapsClosed(packet, followup("b" * 40, 3, 3)) shouldBe false
    }
    "mark bounded tree selections as incomplete and preserve changed context" in {
      val path = "A.scala"
      val source = "after\n" + ("// retained source line\n" * 200)
      val diff = "diff --git a/A.scala b/A.scala\nindex 1234567..abcdef0 100644\n--- a/A.scala\n+++ b/A.scala\n@@ -1 +1 @@\n-before\n+after\n"
      val blob = GitBlobContent(source.getBytes(UTF_8).toVector, Some(source))
      def build(limit: Int) = GoalPhaseNativeReviewPackage.assembleC(Vector(path), diff, limit, _ =>
        Consequence.success(Vector(Some(("100644", "abcdef0123456789abcdef0123456789abcdef01", blob)))))
      val bounded = build(2000).toOption.flatten.get
      val selection = GoalPhaseNativeReviewPackage.selectedRanges(bounded.head._2).get
      selection.map(_.path) shouldBe Vector(path)
      selection.head.firstLine shouldBe 1
      val packet = Json.obj("files" -> Json.arr(Json.obj("name" -> Json.fromString(path),
        "content" -> Json.fromString(bounded.head._2)))).noSpaces
      GoalPhaseNativeReviewPackage.hasSourceGaps(packet) shouldBe true
      build(100).toOption.flatten shouldBe None
      val full = build(10000).toOption.flatten.get
      GoalPhaseNativeReviewPackage.selectedRanges(full.head._2) shouldBe None
      GoalPhaseNativeReviewPackage.hasSourceGaps(Json.obj("files" -> Json.arr(Json.obj("content" -> Json.fromString(source)))).noSpaces) shouldBe false
    }
    "admit only a bound owned source request with a distinct shape" in {
      val packet = Json.obj("schema" -> Json.fromString("sm-workflow.supplied-review.v2"),
        "kind" -> Json.fromString("ReviewStep"), "continuationId" -> Json.fromString("work"),
        "candidate" -> Json.obj("tree" -> Json.fromString("tree")), "checksReceipt" -> Json.fromString("checks"),
        "contract" -> Json.obj("stepIdentity" -> Json.fromString("S")),
        "coverage" -> Json.obj("groups" -> Json.arr(Json.obj("criteria" -> Json.arr(),
          "paths" -> Json.arr(Json.fromString("A.scala"))))))
      val request = Json.obj("candidate" -> Json.fromString("tree"), "continuation" -> Json.fromString("work"),
        "criterion" -> Json.fromString("S"), "checksReceipt" -> Json.fromString("checks"),
        "path" -> Json.fromString("A.scala"), "blob" -> Json.fromString(""),
        "firstLine" -> Json.fromInt(1), "lastLine" -> Json.fromInt(2))
      def result(req: Json) = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "summary" -> Json.fromString("Need source"), "findings" -> Json.arr(), "missingEvidence" -> req)
      def read(req: Json) = GoalPhaseApiReview.reviewMissingSource(packet.noSpaces, result(req), "work", "tree", "checks")
      read(request).map(_.path) shouldBe Some("A.scala")
      read(request.mapObject(_.add("path", Json.fromString("other.scala")))) shouldBe None
      read(request.mapObject(_.add("candidate", Json.fromString("other")))) shouldBe None
      read(request.mapObject(_.add("checkIdentity", Json.fromString("compile")))) shouldBe None
      read(request.mapObject(_.add("lastLine", Json.fromInt(501)))) shouldBe None
    }
    "bind purpose-only check evidence to the issued step identity" in {
      val packet = Json.obj("schema" -> Json.fromString("sm-workflow.supplied-review.v2"),
        "kind" -> Json.fromString("ReviewStep"), "continuationId" -> Json.fromString("work"),
        "candidate" -> Json.obj("tree" -> Json.fromString("tree")),
        "checksReceipt" -> Json.fromString("checks"),
        "contract" -> Json.obj("stepIdentity" -> Json.fromString("S")),
        "coverage" -> Json.obj("groups" -> Json.arr(Json.obj("criteria" -> Json.arr()))),
        "review" -> Json.obj("checks" -> Json.arr(Json.obj("identity" -> Json.fromString("compile")))))
      def result(criterion: String) = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "summary" -> Json.fromString("Need check output"), "findings" -> Json.arr(),
        "missingEvidence" -> Json.obj("candidate" -> Json.fromString("tree"),
          "continuation" -> Json.fromString("work"), "criterion" -> Json.fromString(criterion),
          "checksReceipt" -> Json.fromString("checks"), "checkIdentity" -> Json.fromString("compile"),
          "stream" -> Json.fromString("stdout"), "firstLine" -> Json.fromInt(1), "lastLine" -> Json.fromInt(2)))
      GoalPhaseApiReview.reviewMissingEvidence(packet.noSpaces, result("S"), "work", "tree", "checks").nonEmpty shouldBe true
      GoalPhaseApiReview.reviewMissingEvidence(packet.noSpaces, result("other"), "work", "tree", "checks") shouldBe None
      GoalPhaseApiReview.reviewMissingEvidence(packet.noSpaces, result("S"), "work", "other", "checks") shouldBe None
      val phase = packet.mapObject(_.add("kind", Json.fromString("ReviewPhase")))
      GoalPhaseApiReview.reviewMissingEvidence(phase.noSpaces, result("S"), "work", "tree", "checks") shouldBe None
    }
    "bind one cross-file coverage group to its candidate, checks and complete material" in {
      val diff = "diff --git a/A.scala b/A.scala\nindex 1234..aaaa 100644\n--- a/A.scala\n+++ b/A.scala\n" +
        "@@ -1 +1 @@\n-old A\n+new A\n" +
        "diff --git a/B.scala b/B.scala\nindex 1234..bbbb 100644\n--- a/B.scala\n+++ b/B.scala\n" +
        "@@ -1 +1 @@\n-old B\n+new B\n"
      val work = Json.obj("kind" -> Json.fromString("ReviewStep"), "stepIdentity" -> Json.fromString("S"),
        "candidate" -> Json.obj("head" -> Json.fromString("head"), "tree" -> Json.fromString("tree")),
        "checksReceipt" -> Json.fromString("checks"),
        "review" -> Json.obj("diff" -> Json.fromString(diff), "changedPaths" -> Json.arr(Json.fromString("A.scala"), Json.fromString("B.scala"))),
        "selectedPlan" -> Json.obj("steps" -> Json.arr(Json.obj("identity" -> Json.fromString("S"),
          "ownedPaths" -> Json.arr(Json.fromString("A.scala"), Json.fromString("B.scala"))))))
      val ledger = GoalPhaseApiReview.nativeCoverage(work, "work@1").get
      val group = ledger.hcursor.downField("groups").downArray
      group.get[Vector[String]]("paths").toOption shouldBe Some(Vector("A.scala", "B.scala"))
      val material = Vector("A.scala" -> "new A\n", "B.scala" -> "new B\n").map { (name, content) =>
        Json.obj("name" -> Json.fromString(name), "content" -> Json.fromString(content))
      }
      GoalPhaseApiReview.coverageMaterialMatches(ledger, work, material) shouldBe true
      GoalPhaseApiReview.coverageMaterialMatches(ledger, work, material.take(1)) shouldBe false
      val changed = work.mapObject(_.add("candidate", Json.obj("head" -> Json.fromString("head"), "tree" -> Json.fromString("other"))))
      GoalPhaseApiReview.nativeCoverage(changed, "work@1") should not be Some(ledger)
      GoalPhaseApiReview.nativeCoverage(work, "work@2") should not be Some(ledger)
    }
    "deduplicate only identical acceptance values while retaining canonical criteria" in {
      val criteria = Json.obj("conditions" -> Json.arr(Json.obj(
        "identity" -> Json.fromString("criterion-1"), "description" -> Json.fromString("日本語"))))
      val other = Json.obj("conditions" -> Json.arr(Json.fromString("different")))
      val contract = Json.obj(
        "selectedPlan" -> Json.obj("acceptance" -> criteria, "effectiveAcceptance" -> other),
        "acceptance" -> criteria, "effectiveAcceptance" -> criteria)
      val compact = GoalPhaseApiReview.compactReviewContract(contract)
      compact.hcursor.downField("selectedPlan").downField("acceptance").get[String]("$ref").toOption shouldBe
        Some("/contract/acceptance")
      compact.hcursor.downField("acceptance").focus shouldBe Some(criteria)
      compact.hcursor.downField("selectedPlan").downField("effectiveAcceptance").focus shouldBe Some(other)
      compact.hcursor.downField("effectiveAcceptance").focus shouldBe Some(criteria)
      val large = Json.fromString("日本語" * 1000)
      val duplicated = Json.obj("selectedPlan" -> Json.obj("acceptance" -> large), "acceptance" -> large)
      val compactLarge = GoalPhaseApiReview.compactReviewContract(duplicated)
      compactLarge.noSpaces.getBytes(UTF_8).length should be < duplicated.noSpaces.getBytes(UTF_8).length
    }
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
        // V2 is generated and attested by the native typed tree route; it is not
        // accepted from an arbitrary public supplied-package resource.
        admitted shouldBe Some(false)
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
