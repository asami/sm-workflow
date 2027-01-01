package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.Path
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Executable specification of the compiler repair shared by every entry point.
  * @since   Dec. 23, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class CompilerCauseRepairSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import CompilerCauseRepair.*

  private val _root = Path.of("/fixture")
  private val _library = "src/main/scala/Library.scala"
  private def _use(index: Int): String = s"src/main/scala/Use$index.scala"
  private val _library_text = (Vector.tabulate(40)(i => s"// line ${i + 1}") ++
    Vector("object Library {", "  def renamed(value: Int): Int = value", "}")).mkString("\n")
  private def _use_text(index: Int): String =
    (Vector.fill(60)("// unrelated") ++ Vector(s"object Use$index {", "  val result = Library.original(1)", "}")).mkString("\n")
  private def _for_counts(check: Int => Unit): Unit = {
    val property = Prop.forAll(Gen.choose(2, 12)) { count => check(count); true }
    Test.check(Test.Parameters.default.withMinSuccessfulTests(30), property).passed shouldBe true
  }
  private def _missing(index: Int, line: Int = 62): Finding = Finding(_use(index), line, Some(24), Some("E008"),
    Some("val result = Library.original(1)"), "-- [E008] Not Found Error\nvalue original is not a member of object Library")

  private def _view(blocks: Vector[(String, Int, String)], omitted: Int = 0): IncrementalSbtFailureDiagnosis.View = {
    val groups = blocks.zipWithIndex.map { case ((path, line, message), index) =>
      val header = s"[error] -- [E008] Not Found Error: /fixture/$path:$line:24 "
      val context = Vector(header, s"[error] $line |  val result = Library.original(1)", "[error]    |  ^^^^", s"[error]    |  $message")
        .mkString("\n")
      IncrementalSbtFailureDiagnosis.Group("compiler-error", header, Vector(IncrementalSbtFailureDiagnosis.Occurrence(
        "stdout", index * 4 + 1, index * 4 + 4, index * 4 + 1, index * 4 + 4, context, omitted, None, None, None, None,
        Some(IncrementalSbtFailureDiagnosis.Location("/fixture/" + path, line, Some(24))), None, Vector.empty, Vector.empty)), 1, 0)
    }
    IncrementalSbtFailureDiagnosis.View("compile", "Compile", "1", GoalPhaseOrderedProgression.Snapshot("head", "tree"),
      "exited", Some(1), "retained-console-capture", "recognized-patterns-only", Vector.empty, groups, 0,
      IncrementalSbtFailureDiagnosis.Execution("tests-not-selected", "reported-summary-only", None, None, None, Vector.empty))
  }

  "Compiler findings" should {
    "keep the location, code and message of every owned diagnostic" in {
      Given("a complete diagnosis with two located errors")
      val view = _view(Vector((_use(1), 62, "value original is not a member of object Library"), (_use(2), 62, "Not found: other")))
      When("the shared repair reads it")
      val result = findings(view, _root, Set(_use(1), _use(2)))
      Then("each error is one finding with its own evidence")
      result.map(_.map(f => (f.path, f.line, f.code))) shouldBe
        Right(Vector((_use(1), 62, Some("E008")), (_use(2), 62, Some("E008"))))
      result.map(_.head.message.linesIterator.toVector.last) shouldBe Right("value original is not a member of object Library")
    }

    "refuse an incomplete or unowned inventory instead of repairing a part of it" in {
      Given("one truncated diagnostic and one outside the owned files")
      val truncated = _view(Vector((_use(1), 62, "Not found: other")), omitted = 10)
      val unowned = _view(Vector((_use(1), 62, "Not found: other"), (_use(2), 62, "Not found: other")))
      When("the shared repair reads them")
      Then("both are refused with their reason")
      findings(truncated, _root, Set(_use(1))) shouldBe Left("diagnostic-context-truncated")
      findings(unowned, _root, Set(_use(1))) shouldBe Left("compiler-source-not-owned")
    }
  }

  "Cause grouping" should {
    "put every use of one changed definition in one cause for any number of files" in {
      _for_counts { count =>
        Given("one definition and uses that no longer match it")
        val files = (_library -> _library_text) +: Vector.tabulate(count)(i => _use(i) -> _use_text(i))
        When("the findings are grouped")
        val result = causes(files, Vector.tabulate(count)(i => _missing(i)))
        Then("there is one cause at the definition and it holds all uses")
        result.map(_.definition.map(_.path)) shouldBe Vector(Some(_library))
        result.map(_.findings.size) shouldBe Vector(count)
      }
    }

    "keep errors apart when no shared definition is proven, even if their text is equal" in {
      _for_counts { count =>
        Given("the same message in several files without a candidate definition")
        val files = Vector.tabulate(count)(i => _use(i) -> _use_text(i))
        When("the findings are grouped")
        val result = causes(files, Vector.tabulate(count)(i => _missing(i)))
        Then("each file remains its own cause")
        result.map(_.definition) shouldBe Vector.fill(count)(None)
      }
    }

    "keep equal errors on different lines of one file apart" in {
      _for_counts { count =>
        Given("the same failing expression on several lines of one file")
        val files = Vector(_use(1) -> _use_text(1))
        When("the findings are grouped")
        val result = causes(files, Vector.tabulate(count)(i => _missing(1, line = 10 + i)))
        Then("each line is its own cause with its own surrounding context")
        result.map(_.findings.map(_.line)) shouldBe Vector.tabulate(count)(i => Vector(10 + i))
        context("tree", files, result.last).toOption.get.ranges.map(_.firstLine) shouldBe Vector(math.max(1, count - 3))
      }
    }

    "not take a local value or a member of an unrelated type as the definition of a missing name" in {
      Given("two missing names, and a third file that declares the same name in another scope")
      val missing = Vector(1, 2).map(i => Finding(_use(i), 62, Some(3), Some("E006"), Some("count + 1"), "Not found: count"))
      val local = "object Library {\n  def total: Int = {\n    val count = 0\n    count\n  }\n}"
      val member = "object Library {\n  val count = 0\n}"
      def _removal_(line: Int, text: String): String =
        s"diff --git a/$_library b/$_library\n--- a/$_library\n+++ b/$_library\n@@ -$line,1 +$line,0 @@\n-$text\n"
      When("the findings are grouped with the declaration present or removed")
      Then("the uses stay independent")
      Vector(local -> "", member -> "", local.replace("    val count = 0\n", "") -> _removal_(3, "    val count = 0"),
        member.replace("  val count = 0\n", "") -> _removal_(2, "  val count = 0")).foreach { (text, diff) =>
        val files = Vector(_library -> text, _use(1) -> _use_text(1), _use(2) -> _use_text(2))
        causes(files, missing, diff).map(_.definition) shouldBe Vector(None, None)
      }
    }

    "join the uses of a removed member only inside its own type" in {
      Given("a removed private member, two uses in its type and one use in another type of the file")
      val text = "object Library {\n  def first: Int = count\n  def second: Int = count\n}\nobject Other {\n  def third: Int = count\n}"
      val diff = s"diff --git a/$_library b/$_library\n--- a/$_library\n+++ b/$_library\n@@ -1,3 +1,2 @@\n object Library {\n-  private val count = 0\n   def first: Int = count\n"
      val missing = Vector(2, 3, 6).map(line => Finding(_library, line, Some(20), Some("E006"), Some("count"), "Not found: count"))
      When("the findings are grouped")
      val result = causes(Vector(_library -> text), missing, diff)
      Then("the two uses share the removal and the third stays independent")
      result.map(_.findings.map(_.line)) shouldBe Vector(Vector(2, 3), Vector(6))
      result.map(_.definition) shouldBe Vector(Some(Definition(_library, 2, "count", true)), None)
    }

    "compare the whole owner name and the visible package" in {
      Given("one Config type in package lib and uses in packages lib and app")
      def _config_(name: String): String = s"package $name\n\nfinal class Config(val value: Int)\n"
      def _source_(name: String, imports: String = ""): String = s"package $name\n$imports\nobject Use {\n  val result = config.port\n}\n"
      def _errors_(owner: String): Vector[Finding] = Vector(1, 2).map(i => Finding(_use(i), 5, Some(3), Some("E008"),
        Some("val result = config.port"), s"value port is not a member of $owner"))
      def _shared_(owner: String, uses: String*): Boolean =
        causes((_library -> _config_("lib")) +: uses.toVector.zipWithIndex.map((text, i) => _use(i + 1) -> text), _errors_(owner)).size == 1
      When("the diagnostics name the owner with and without its package")
      Then("only the same or a visible type joins them")
      _shared_("lib.Config", _source_("app"), _source_("app")) shouldBe true
      _shared_("other.Config", _source_("app"), _source_("app")) shouldBe false
      _shared_("Config", _source_("lib"), _source_("lib")) shouldBe true
      _shared_("Config", _source_("app", "import lib.Config"), _source_("app", "import lib.Config")) shouldBe true
      _shared_("Config", _source_("app"), _source_("app")) shouldBe false
      _shared_("object Config", _source_("lib"), _source_("lib")) shouldBe false
    }

    "join calls that no longer match one changed method" in {
      Given("a method with a new parameter and two calls")
      val files = Vector(_library -> _library_text, _use(1) -> _use_text(1), _use(2) -> _use_text(2))
      def _calls_(message: String) = causes(files, Vector(1, 2).map(i => Finding(_use(i), 62, Some(24), Some("E171"),
        Some("Library.renamed()"), message)))
      When("the diagnostics name the method and its owner, or another owner")
      Then("only the named owner joins them")
      _calls_("missing argument for parameter value of method renamed in object Library: (value: Int): Int")
        .map(_.definition) shouldBe Vector(Some(Definition(_library, 42, "renamed", false)))
      _calls_("missing argument for parameter value of method renamed in object Other: (value: Int): Int").size shouldBe 2
    }

    "leave an ambiguous definition unattributed" in {
      Given("two files that declare the same object")
      val files = Vector(_library -> _library_text, "src/main/scala/Other.scala" -> _library_text, _use(1) -> _use_text(1))
      When("a use is grouped")
      Then("no definition is guessed")
      causes(files, Vector(_missing(1))).map(_.definition) shouldBe Vector(None)
    }

    "attribute missing names to a definition removed by this candidate" in {
      Given("a candidate diff that removes a type and two uses of it")
      val diff = s"diff --git a/$_library b/$_library\n--- a/$_library\n+++ b/$_library\n@@ -40,2 +40,1 @@\n // line 40\n-final case class Removed(value: Int)\n"
      val values = Vector(1, 2).map(i => Finding(_use(i), 62, Some(3), Some("E006"), Some("val x = Removed(1)"), "Not found: Removed"))
      val files = Vector(_library -> _library_text, _use(1) -> _use_text(1), _use(2) -> _use_text(2))
      When("the findings are grouped with and without the diff")
      Then("only the retained removal joins them")
      causes(files, values, diff).map(_.definition) shouldBe Vector(Some(Definition(_library, 41, "Removed", true)))
      causes(files, values).size shouldBe 2
    }
  }

  "Repair selection and context" should {
    "issue the shared definition first and defer the other causes until recompilation" in {
      Given("an independent error reported before a shared cause")
      val files = Vector(_library -> _library_text, _use(1) -> _use_text(1), _use(2) -> _use_text(2), _use(3) -> _use_text(3))
      val other = Finding(_use(3), 5, None, Some("E007"), Some("val x: Int = true"), "Type Mismatch")
      When("one repair is selected")
      val selected = select(causes(files, Vector(other, _missing(1), _missing(2)))).get
      Then("only the shared cause is selected")
      selected.cause.definition.map(_.path) shouldBe Some(_library)
      selected.deferred.map(_.representative) shouldBe Vector(other)
    }

    "supply the definition and one representative use without whole files" in {
      _for_counts { count =>
        Given("a shared cause used by several files")
        val files = (_library -> _library_text) +: Vector.tabulate(count)(i => _use(i) -> _use_text(i))
        val cause = causes(files, Vector.tabulate(count)(i => _missing(i))).head
        When("its context is assembled")
        val result = context("tree", files, cause).toOption.get
        Then("two bounded excerpts and one line for each other use are sent")
        result.ranges.map(_.path) shouldBe _library +: Vector.tabulate(count)(_use)
        result.ranges.drop(2).foreach(range => (range.firstLine, range.lastLine) shouldBe (62, 62))
        result.ranges.foreach { range =>
          val text = files.toMap.apply(range.path)
          range.text.length should be < text.length
          text should include(range.text)
        }
        result.paths.toSet shouldBe files.map(_._1).toSet
      }
    }

    "report unavailable evidence instead of inventing a context" in {
      Given("a finding beyond the end of its file")
      val files = Vector(_use(1) -> _use_text(1))
      val cause = causes(files, Vector(_missing(1, line = 900))).head
      When("its context is assembled")
      Then("the reason is explicit")
      context("tree", files, cause) shouldBe Left("diagnostic-out-of-range")
    }
  }

  "Recompilation" should {
    "select work only from the new diagnosis, so that a cleared error creates none" in {
      Given("a shared cause and an independent error in the first compilation")
      val files = Vector(_library -> _library_text, _use(1) -> _use_text(1), _use(2) -> _use_text(2), _use(3) -> _use_text(3))
      val member = "value original is not a member of object Library"
      val first = _view(Vector((_use(1), 62, member), (_use(2), 62, member), (_use(3), 5, "Not found: other")))
      val initial = prepare(first, _root, "tree-1", files, "")
      initial.map((context, deferred) => (context.cause.findings.size, deferred.size)) shouldBe Right((2, 1))
      When("the next compilation reports only the independent error")
      val next = prepare(_view(Vector((_use(3), 5, "Not found: other"))), _root, "tree-2", files, "")
      Then("the cleared cause is absent and the remaining one is bound to the new candidate")
      next.map((context, deferred) => (context.candidate, context.cause.representative.path, deferred.size)) shouldBe
        Right(("tree-2", _use(3), 0))
    }

    "count deferred causes without issuing their diagnostics" in {
      Given("one selected cause and one deferred cause")
      val files = Vector(_library -> _library_text, _use(1) -> _use_text(1), _use(2) -> _use_text(2), _use(3) -> _use_text(3))
      val other = Finding(_use(3), 5, None, Some("E007"), Some("val x: Int = true"), "Deferred type mismatch")
      val selected = select(causes(files, Vector(other, _missing(1), _missing(2)))).get
      When("the request is assembled")
      val result = packet(context("tree", files, selected.cause).toOption.get, selected.deferred)
      Then("the packet names its candidate and other uses, and keeps the deferred error out")
      result.hcursor.get[String]("candidate") shouldBe Right("tree")
      result.hcursor.get[Int]("deferredCauses") shouldBe Right(1)
      result.hcursor.downField("sameCause").downN(0).get[String]("path") shouldBe Right(_use(2))
      result.noSpaces should not include "Deferred type mismatch"
      result.noSpaces should not include _use(3)
    }
  }

  "The retained request" should {
    "keep its candidate, target and source references when optional evidence is missing" in {
      Given("a diagnostic without a code or a column")
      val files = Vector(_use(1) -> _use_text(1))
      val sparse = Finding(_use(1), 62, None, None, None, "Not found: other")
      When("the shared request is assembled")
      val material = context("tree", files, causes(files, Vector(sparse)).head).toOption.get
      val result = packet(material, Vector.empty).hcursor
      Then("the repair can continue and each gap is explicit")
      result.get[String]("candidate") shouldBe Right("tree")
      result.downField("diagnostic").get[String]("path") shouldBe Right(_use(1))
      result.downField("diagnostic").get[Int]("line") shouldBe Right(62)
      result.downField("diagnostic").get[Option[String]]("code") shouldBe Right(None)
      result.downField("diagnostic").get[Option[Int]]("column") shouldBe Right(None)
      result.get[Option[io.circe.Json]]("definition") shouldBe Right(None)
      result.downField("sourceRanges").downN(0).get[String]("path") shouldBe Right(_use(1))
    }
  }

  "Additional evidence" should {
    val files = Vector(_library -> _library_text, _use(1) -> _use_text(1))
    def _context_ = context("tree", files, causes(files, Vector(_missing(1))).head).toOption.get

    "add only the requested lines" in {
      Given("a bounded context and a request for earlier lines")
      When("the request is granted")
      val result = extend(_context_, files, Vector((_library, 3, 5))).toOption.get
      Then("the requested lines join the issued ranges")
      result.ranges.map(range => (range.path, range.firstLine, range.lastLine)) should contain ((_library, 3, 5))
      result.ranges.size shouldBe _context_.ranges.size + 1
      result.cause shouldBe _context_.cause
    }

    "refuse requests that are repeated, foreign or unbounded" in {
      Given("a bounded context")
      When("unsuitable ranges are requested")
      Then("each request is refused with its reason")
      extend(_context_, files, Vector((_library, 41, 42))) shouldBe Left("duplicate-evidence")
      extend(_context_, files, Vector.empty) shouldBe Left("duplicate-evidence")
      extend(_context_, files, Vector(("src/main/scala/Foreign.scala", 1, 2))) shouldBe Left("invalid-range")
      extend(_context_, files, Vector((_library, 1, 900))) shouldBe Left("invalid-range")
      extend(_context_, files, Vector((_library, 0, 2))) shouldBe Left("invalid-range")
    }
  }

  "The built-in correction of a bounded Task" should {
    "change only the exact retained compiler shape in its owned candidate file" in {
      Given("one complete retained failure with the supported member error")
      val source = "            .fold(error => fail(error.message), identity)"
      val column = source.indexOf(".message") + 1
      val output = Vector(s"[error] -- [E008] Not Found Error: /fixture/$_library:41:$column ", s"[error] 41 |$source",
        "[error]    |                                ^^^^^^^^^^^^^",
        "[error]    |                       value message is not a member of io.circe.Error",
        "[error] one error found", "[error] (Compile / compileIncremental) Compilation failed").mkString("\n") + "\n"
      val bytes = output.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
        ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
        Vector.empty, 1L, "fixture-compile")
      val kind = WorkflowSbtValidation.Kind.Compile
      val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), output, "",
        Some(WorkflowSbtValidation.Facts(kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
      val view = IncrementalSbtFailureDiagnosis.extract(receipt, kind, "1", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40))
      val text = "// unrelated\n" * 40 + source + "\n"
      def _edit_(path: String, content: String): Option[(String, String)] =
        DeterministicRepair.compilerEdit(receipt, kind, view, _root, "b" * 40, Vector(path -> content))
      When("the exact, changed and unowned sources are offered")
      Then("only the exact source receives the correction")
      _edit_(_library, text) shouldBe Some(_library -> text.replace("error.message", "error.getMessage"))
      _edit_(_library, text.replace("error.message", "other.message")) shouldBe None
      _edit_(_use(1), text) shouldBe None
    }
  }

  "Coherent edits" should {
    "correct every use of one cause and leave all other text unchanged" in {
      _for_counts { count =>
        Given("one cause used by several files")
        val files = (_library -> _library_text) +: Vector.tabulate(count)(i => _use(i) -> _use_text(i))
        val material = context("tree", files, causes(files, Vector.tabulate(count)(i => _missing(i))).head).toOption.get
        When("one proposal edits each reported line")
        val result = applyEdits(material, files,
          Vector.tabulate(count)(i => Edit(_use(i), 62, 62, "original", "renamed"))).toOption.get
        Then("only those lines change and the untouched definition is not returned")
        result shouldBe Vector.tabulate(count)(i => _use(i) -> _use_text(i).replace("Library.original", "Library.renamed"))
      }
    }

    "refuse edits that are stale, ambiguous, overlapping or outside the issued ranges" in {
      Given("the context of one use")
      val files = Vector(_library -> _library_text, _use(1) -> _use_text(1))
      val material = context("tree", files, causes(files, Vector(_missing(1))).head).toOption.get
      def _edit_(line: Int, expected: String, replacement: String = "renamed"): Edit =
        Edit(_use(1), line, line, expected, replacement)
      When("unsuitable proposals are applied")
      Then("no file is produced and the reason is explicit")
      applyEdits(material, files, Vector.empty) shouldBe Left("invalid-edit")
      applyEdits(material, files, Vector(_edit_(62, "original", "original"))) shouldBe Left("invalid-edit")
      applyEdits(material, files, Vector(_edit_(62, "absent"))) shouldBe Left("stale-edit")
      applyEdits(material, files, Vector(_edit_(62, "r"))) shouldBe Left("ambiguous-edit")
      applyEdits(material, files, Vector(_edit_(1, "unrelated"))) shouldBe Left("edit-outside-issued-range")
      applyEdits(material, files, Vector(_edit_(62, "original"), _edit_(62, "original(1)"))) shouldBe Left("overlapping-edits")
    }
  }

  "Facts beside a cause" should {
    /** A prepared cause with this number of uses, and the sources of its candidate. */
    def _prepared_(count: Int): (Context, Vector[(String, String)], WorkflowEvidenceSelection.Index) = {
      val files = (_library -> _library_text) +: Vector.tabulate(count)(i => _use(i) -> _use_text(i))
      val cause = causes(files, Vector.tabulate(count)(i => _missing(i))).head
      (context("tree", files, cause).toOption.get, files, WorkflowEvidenceSelection.Index.of(files.map((path, text) =>
        WorkflowEvidenceSelection.SourceFile(path, "blob:" + path, text))))
    }

    "leave the cause, its ranges and its candidate as they are" in {
      _for_counts { count =>
        Given("a cause with several uses")
        val (original, files, index) = _prepared_(count)
        When("facts are added")
        val result = enrich(original, "", Right(index), "request", 524288)
        Then("only the evidence is new, and without it the request is the former one")
        result.context.copy(evidence = None) shouldBe original
        result.context.evidence should not be empty
        packet(original, Vector.empty).hcursor.downField("evidence").focus shouldBe None
        packet(result.context, Vector.empty).mapObject(_.remove("evidence")) shouldBe packet(original, Vector.empty)
        result.context.evidence.get.noSpaces should not include "is not a member of"
        result.decision.hcursor.get[String]("candidate").toOption shouldBe Some("tree")
        And("an interrupted collection can be repeated with the same result")
        enrich(original, "", Right(index), "request", 524288) shouldBe result
        And("the facts permit no edit outside the ranges")
        applyEdits(result.context, files, Vector(Edit(_library, 1, 1, "// line 1", "changed"))) shouldBe Left("edit-outside-issued-range")
      }
    }

    "send the original diagnostics once with the reason when nothing can be collected" in {
      Given("sources that cannot be read, and a request that already fills the limit")
      val (original, _, index) = _prepared_(2)
      When("facts are requested")
      val unread = enrich(original, "", Left("candidate-sources-unavailable"), "request", 524288)
      val full = enrich(original, "", Right(index), "x" * 524288, 524288)
      Then("the complete cause goes on with one explicit gap")
      Vector(unread -> "candidate-sources-unavailable", full -> "input-byte-limit-exceeded").foreach { (result, reason) =>
        val sent = packet(result.context, Vector.empty)
        sent.mapObject(_.remove("evidence")) shouldBe packet(original, Vector.empty)
        sent.hcursor.downField("evidence").downField("gaps").downN(0).get[String]("detail").toOption shouldBe Some(reason)
        result.decision.hcursor.get[String]("status").toOption shouldBe Some("ordinary-input")
      }
    }
  }
}
