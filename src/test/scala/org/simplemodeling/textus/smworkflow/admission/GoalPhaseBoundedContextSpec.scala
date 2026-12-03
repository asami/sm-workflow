/**
 * @since   Dec.  3, 2026
 * @version Dec.  3, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.wordspec.AnyWordSpec
import io.circe.Json
import io.circe.syntax.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseBoundedContextSpec extends AnyWordSpec {
  import GoalPhaseBoundedContext.*

  "Intervening review evidence" should {
    val old = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
    val current = GoalPhaseOrderedProgression.Snapshot("a" * 40, "c" * 40)
    val evidence = GoalPhaseNativeReview.InterveningEvidence(old, current, "result@1", "checks@1", "checks@2",
      Some(Vector(GoalPhaseNativeReview.ChangedBlob("a.scala", "100644", "100644", Some("d" * 40), Some("e" * 40), "M"))), None)
    "distinguish a known empty delta from unavailable evidence" in {
      assert(GoalPhaseNativeReview.interveningValid(evidence))
      assert(GoalPhaseNativeReview.interveningValid(evidence.copy(changes = Some(Vector.empty))))
      assert(GoalPhaseNativeReview.interveningValid(evidence.copy(changes = None, unavailableReason = Some("tree unavailable"))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(changes = None)))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(unavailableReason = Some("unknown"))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(changes = Some(evidence.changes.get ++ evidence.changes.get))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(currentCandidate = current.copy(tree = "bad"))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(changes = Some(Vector(
        GoalPhaseNativeReview.ChangedBlob("b.scala", "000000", "100644", None, Some("bad"), "A"))))))
    }
  }

  "Candidate-bound edits" should {
    val files = Vector("a.scala" -> "alpha beta gamma", "b.scala" -> "delta")
    "apply distinct edits to original text in reverse position order" in {
      assert(applyEdits("tree", "tree", files, Vector(Edit("a.scala", "alpha", "A"),
        Edit("a.scala", "gamma", "G"))) == Right(Vector("a.scala" -> "A beta G")))
    }
    "reject stale candidates, missing and unowned content" in {
      assert(applyEdits("tree", "other", files, Vector(Edit("a.scala", "alpha", "A"))) == Left("stale-candidate"))
      assert(applyEdits("tree", "tree", files, Vector(Edit("a.scala", "missing", "A"))) == Left("stale-edit"))
      assert(applyEdits("tree", "tree", files, Vector(Edit("c.scala", "alpha", "A"))) == Left("unowned-path"))
    }
    "reject ambiguous and overlapping edits before changing any file" in {
      assert(applyEdits("tree", "tree", Vector("a" -> "aaaa"), Vector(Edit("a", "aa", "b"))) == Left("ambiguous-edit"))
      assert(applyEdits("tree", "tree", files, Vector(Edit("a.scala", "alpha beta", "A"),
        Edit("a.scala", "beta gamma", "B"))) == Left("overlapping-edits"))
    }
  }

  "Diagnostic context selection" should {
    val sources = Vector("src/a.scala" -> (1 to 10).map(i => s"line $i").mkString("\n"))
    "retain the indicated candidate lines with their pinned coordinates" in {
      assert(diagnosticRanges(sources, "[error] /repo/src/a.scala:5:7: bad type", 1) ==
        Right(Vector(Range("src/a.scala", 4, 6, "line 4\nline 5\nline 6"))))
    }
    "select a localized diagnostic from a multi-file candidate" in {
      val multi = sources :+ ("src/b.scala" -> "unrelated source")
      assert(diagnosticRanges(multi, "[error] /repo/src/a.scala:5:7: bad type", 1) ==
        Right(Vector(Range("src/a.scala", 4, 6, "line 4\nline 5\nline 6"))))
    }
    "refuse missing and invalid locations rather than invent context" in {
      assert(diagnosticRanges(sources, "[error] compilation failed", 1) == Left("diagnostic-location-unavailable"))
      assert(diagnosticRanges(sources, "src/a.scala:11: bad type", 1) == Left("diagnostic-out-of-range"))
    }
    "bind source bytes to their Git blob identity" in {
      assert(blobId("a" * 40, "hello\n").contains("ce013625030ba8dba906f756967f9e9ca394464a"))
      assert(blobId("invalid", "hello\n").isEmpty)
    }
    "prefer a locally fitting packet and retain the full API fallback" in {
      val full = "x" * 150000
      val bounded = "é" * 50000
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, Some(bounded), 524288) == ((bounded, true)))
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, Some(bounded + "x"), 524288) == ((full, false)))
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, Some(bounded), 99999) == ((full, false)))
    }
  }

  "Retained repair prompt form" should {
    import GoalPhaseNativeProgramRepair.{Material, SourceFile, given}
    val legacy = Material("head", "tree", 1L, 2L, Vector.empty,
      Vector(SourceFile("a.scala", "source")), "work", 524288)
    "preserve the exact legacy encoding and distinguish new issued forms" in {
      val raw = legacy.asJson
      assert(!raw.asObject.get.contains("promptForm"))
      assert(raw.as[Material].toOption.contains(legacy))
      assert(raw.as[Material].toOption.get.asJson == raw)
      val bounded = legacy.copy(promptForm = Some("bounded"))
      assert(bounded.asJson.hcursor.get[String]("promptForm").toOption.contains("bounded"))
      assert(bounded.asJson.as[Material].toOption.contains(bounded))
      val full = legacy.copy(promptForm = Some("full"))
      assert(full.asJson.as[Material].toOption.contains(full))
    }
    "admit full-prompt scoped edits with or without diagnostic ranges, including legacy material" in {
      val row = Json.obj("path" -> "a.scala".asJson, "expected" -> "source".asJson,
        "replacement" -> "fixed".asJson)
      val diagnostic = Vector(Range("a.scala", 1, 1, "source"))
      for {
        form <- Vector(None, Some("full"))
        ranges <- Vector(Vector.empty[Range], diagnostic)
      } {
        val parsed = GoalPhaseNativeProgramRepair.parseEdit(row, legacy.copy(promptForm = form), ranges)
        assert(parsed.contains(("a.scala", Some("source"), "fixed")))
        val (path, expected, replacement) = parsed.get
        assert(applyEdits("tree", "tree", Vector("a.scala" -> "source"),
          Vector(Edit(path, expected.get, replacement))) == Right(Vector("a.scala" -> "fixed")))
      }
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, legacy.copy(promptForm = Some("bounded")), diagnostic).isEmpty)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row.deepMerge(Json.obj("path" -> "other".asJson)), legacy, diagnostic).isEmpty)
    }
    "require the pinned blob and issued range for bounded edits" in {
      val material = legacy.copy(tree = "a" * 40, promptForm = Some("bounded"))
      val row = Json.obj("path" -> "a.scala".asJson, "expected" -> "source".asJson,
        "replacement" -> "fixed".asJson, "blob" -> blobId(material.tree, "source").get.asJson,
        "firstLine" -> 1.asJson, "lastLine" -> 1.asJson)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, material, Vector(Range("a.scala", 1, 1, "source"))).nonEmpty)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, material, Vector.empty).isEmpty)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row.deepMerge(Json.obj("blob" -> "other".asJson)),
        material, Vector(Range("a.scala", 1, 1, "source"))).isEmpty)
    }
  }

  "Retained repair evidence requests" should {
    val binding = NativeIncludedWorkAttempt.Binding("session", 1, "phase-repair", "work", "tree",
      Json.obj("tree" -> "tree".asJson, "files" -> Vector(Json.obj("path" -> "a.scala".asJson, "text" -> "one\ntwo\nthree".asJson)).asJson))
    def response(candidate: String, continuation: String, path: String, first: Int, last: Int): Json =
      Json.obj("outcome" -> "insufficient-context".asJson, "missingEvidence" -> Json.obj(
        "candidate" -> candidate.asJson, "continuation" -> continuation.asJson, "reason" -> "need declaration".asJson,
        "ranges" -> Vector(Json.obj("path" -> path.asJson, "firstLine" -> first.asJson, "lastLine" -> last.asJson)).asJson))
    "retain only bounded requests tied to the same candidate and work" in {
      val valid = response("tree", "work", "a.scala", 1, 2)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, valid).exists(_.reason == "need declaration"))
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("other", "work", "a.scala", 1, 2)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("tree", "other", "a.scala", 1, 2)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("tree", "work", "other", 1, 2)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("tree", "work", "a.scala", 1, 4)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding.copy(kind = "phase-review"), valid).isEmpty)
    }
  }
}
