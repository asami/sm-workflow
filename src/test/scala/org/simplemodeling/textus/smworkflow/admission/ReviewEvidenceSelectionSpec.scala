package org.simplemodeling.textus.smworkflow.admission

import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Finds declarations in candidate text and traces each acceptance condition of a review to its evidence.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class ReviewEvidenceSelectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _quotes = "\"\"\""
  private def _declarations(text: String): Vector[Declaration] = scan(text) match {
    case Scan.Parsed(values) => values
    case Scan.Unparsable(reason) => fail(reason)
  }
  private def _ranges(text: String): Vector[(String, Int, Int)] = _declarations(text).map(d => (d.name, d.firstLine, d.lastLine))

  "A declaration" should {
    "include its body, its annotations and its comment in both layouts" in {
      Given("one class with braces and one with indentation")
      val braces =
        """package sample
          |
          |/** A comment with { and " inside. */
          |@deprecated("use } instead",
          |  "1")
          |final class First(value: Int)
          |  extends Base {
          |  // }
          |  def text: String = s"${if (value > 0) "{" else "}"} $value"
          |
          |  private def _sum(a: Int,
          |    b: Int): Int =
          |    a +
          |      b
          |}
          |""".stripMargin
      val indented =
        """package sample
          |
          |class Second(value: Int):
          |  def one: Int =
          |    val local = value
          |    local + 1
          |  end one
          |
          |  def two = one
          |
          |object Third:
          |  given Ordering[Second] with
          |    def compare(x: Second, y: Second) = 0
          |""".stripMargin
      When("they are scanned")
      Then("each range is complete")
      _ranges(braces) shouldBe Vector(("First", 3, 15), ("text", 8, 9), ("_sum", 11, 14))
      _ranges(indented) shouldBe Vector(("Second", 3, 9), ("one", 4, 7), ("local", 5, 5), ("two", 9, 9),
        ("Third", 11, 13), ("Ordering[Second] with", 12, 13), ("compare", 13, 13))
      And("signatures are the text without the body")
      _declarations(braces).map(_.signature) shouldBe Vector("final class First(value: Int) extends Base", "def text: String",
        "private def _sum(a: Int, b: Int): Int")
      _declarations(braces).map(_.qualified) shouldBe Vector("sample.First", "sample.First.text", "sample.First._sum")
      _declarations(indented).filter(_.local).map(_.name) shouldBe Vector("local")
    }

    "be a test block with its title" in {
      Given("nested ScalaTest blocks")
      val text = "class ASpec {\n  \"An order\" when {\n    \"open\" should {\n      \"keep { its total\" in {\n        check(1)\n      }\n    }\n  }\n}\n"
      When("they are scanned")
      val tests = _declarations(text).filter(_.kind == DeclarationKind.Test)
      Then("titles and verbs give the reported name")
      tests.map(d => (d.name, d.firstLine, d.lastLine)) shouldBe
        Vector(("An order when", 2, 8), ("open should", 3, 7), ("keep { its total", 4, 6))
    }

    "not be taken from strings, comments or interpolations" in {
      Given("declarations inside literals")
      val text = "object A {\n  val text = " + _quotes + "\n  def no = 1 {\n" + _quotes + "\n  /* def no2 = 1 /* { */ */\n" +
        "  val more = s" + _quotes + "${\n    def no3 = \"}\"\n    1 }\n  class No4 {" + _quotes + "\n  val c = '{'\n  def yes = 1\n}\n"
      When("the text is scanned")
      Then("only the real ones are found")
      _declarations(text).map(_.name).filterNot(_ == "no3") shouldBe Vector("A", "text", "more", "c", "yes")
    }

    "have the generated range for any nesting, layout and content" in {
      Given("generated declarations with literals and comments that hold brackets")
      final case class Expected(name: String, first: Int, last: Int)
      val filler = Gen.oneOf("println(\"{\")", "// } comment", "/* { /* ( */ */", "val `odd }name` = '}'", "f(1,\n@2)", "x match {\n@  case 1 => 2\n@}",
        "s\"${g(\"}\")}\"", "")
      def _tree_(depth: Int, name: String): Gen[(Boolean, Boolean, String, Vector[String], Vector[Any])] = for {
        braces <- Gen.oneOf(true, false)
        comment <- Gen.oneOf(true, false)
        body <- Gen.choose(1, 3).flatMap(n => Gen.listOfN(n, filler))
        count <- if (depth == 0) Gen.const(0) else Gen.choose(0, 2)
        children <- (0 until count).foldLeft(Gen.const(Vector.empty[Any])) { (saved, i) =>
          for { values <- saved; child <- _tree_(depth - 1, name + "x" + i) } yield values :+ child }
      } yield (braces, comment, name, body.toVector, children)
      def _render_(tree: Any, indent: Int, line: Int): (Vector[String], Vector[Expected]) = tree match {
        case (braces: Boolean, comment: Boolean, name: String, body: Vector[?], children: Vector[?]) =>
          val pad = " " * indent
          val head = Option.when(comment)(pad + "/** Text { */").toVector :+ (pad + "def " + name + "(a: Int): Int =" + (if (braces) " {" else ""))
          // The last statement separates the comments of the body from the first child.
          val filled = (body.collect { case text: String => text }.flatMap(_.split("\n", -1)).map(t => if (t.isEmpty) "" else pad + "  " + t.stripPrefix("@"))) :+ (pad + "  b")
          val (inner, found) = children.foldLeft((filled, Vector.empty[Expected])) { case ((lines, saved), child) =>
            val (more, values) = _render_(child, indent + 2, line + head.size + lines.size)
            (lines ++ more, saved ++ values)
          }
          val text = head ++ inner ++ Vector(pad + "  a") ++ Option.when(braces)(pad + "}")
          (text, Expected(name, line, line + text.size - 1) +: found)
        case _ => (Vector.empty, Vector.empty)
      }
      When("they are rendered and scanned")
      val property = Prop.forAll(_tree_(3, "a")) { tree =>
        val (lines, expected) = _render_(tree, 2, 2)
        val text = ("object O {" +: lines :+ "}").mkString("\n") + "\n"
        val found = _declarations(text).filter(_.name.matches("a(?:x[0-9])*")).map(d => Expected(d.name, d.firstLine, d.lastLine))
        found.sortBy(_.name) == expected.sortBy(_.name)
      }
      Then("every range is the rendered one")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(200), property).passed shouldBe true
    }

    "be recognised after an annotation on its line" in {
      Given("annotations with and without arguments")
      val text = "object S {\n  @annotation.nowarn def r(v: Int): Int = {\n    v\n  }\n  @deprecated(\"a (b\", f(1)) @inline private def q: Int = 1\n  /** Text */\n  @x\n  val z = 1\n}\n"
      When("they are scanned")
      Then("each declaration has its own complete range")
      _ranges(text) shouldBe Vector(("S", 1, 9), ("r", 2, 4), ("q", 5, 5), ("z", 6, 8))
      And("an annotation that ends on the line of its declaration is reported")
      scan("object S {\n  @a(\n    1) def r: Int = 1\n}\n") shouldBe a[Scan.Unparsable]
    }

    "be the same with line ends of two characters" in {
      Given("a text with such line ends")
      val text = "package p\n\nobject A {\n  /** Text */\n  def r(v: Int): Int = {\n    \"\"\"a\nb\"\"\".size\n  }\n  val z = 1 // x\n}\n"
      When("it is scanned")
      Then("the declarations are those of the text with line feeds")
      scan(text.replace("\n", "\r\n")) shouldBe scan(text)
      scan(text).all.map(_.name) shouldBe Vector("A", "r", "z")
    }

    "be refused when the text is not balanced" in {
      Given("texts whose structure cannot be known")
      val texts = Vector("object A {\n", "object A }\n", "val a = \"open\n", "/* open\n", "object A {\r}\r", "object A {\n\f}\n", "object A {\n\tval a = 1\n}\n",
        "object A { val a = 1 }; object B {\n  val b = 1\n}\n")
      When("they are scanned")
      Then("each has a reason and gives no declaration")
      texts.foreach { text =>
        scan(text) shouldBe a[Scan.Unparsable]
        scan(text).all shouldBe Vector.empty
      }
    }
  }

  private val _order = "src/main/scala/sample/Order.scala"
  private val _shop = "src/main/scala/sample/Shop.scala"
  private val _other = "src/main/scala/other/Report.scala"
  private val _stock = "src/main/scala/sample/Stock.scala"
  private val _document = "docs/spec/order.md"
  private val _files = Vector(
    _order ->
      """package sample
        |
        |object Order {
        |  def total(values: Vector[Int]): Int = {
        |    val sum = values.sum
        |    Tax.add(sum)
        |  }
        |
        |  def unchanged: Int = 1
        |}
        |""".stripMargin,
    _shop ->
      """package sample
        |
        |object Shop {
        |  def pay(values: Vector[Int]): Int = Order.total(values)
        |  def show(report: Any): String = report.total.toString
        |}
        |object Tax {
        |  def add(value: Int): Int = value + 1
        |}
        |""".stripMargin,
    _other ->
      """package other
        |
        |import sample.{Order as O}
        |
        |object Report {
        |  val total = O.total(Vector(1))
        |  val text = "Order.total"
        |}
        |""".stripMargin,
    _stock ->
      """package sample
        |
        |final class Stock(size: Int) {
        |  def left(sold: Int): Int = {
        |    val value = size - sold
        |    value
        |  }
        |}
        |""".stripMargin,
    _document -> "# Order\n\nText\n\n## Total\n\nA total includes the tax.\n\n## Other\n\nMore\n")
  private val _diff =
    s"""diff --git a/$_order b/$_order
       |index 1..2 100644
       |--- a/$_order
       |+++ b/$_order
       |@@ -3,5 +3,5 @@ package sample
       | object Order {
       |   def total(values: Vector[Int]): Int = {
       |     val sum = values.sum
       |-    sum
       |+    Tax.add(sum)
       |   }
       |""".stripMargin
  private val _candidate = Candidate("sample", "tree-1")
  private val _conditions = Vector(
    ReviewEvidenceSelection.Condition("AC-01", "The total includes the tax", Vector(Location(_document, Some(Range(5, 7))))),
    ReviewEvidenceSelection.Condition("AC-02", "Stock is unchanged"))
  private def _index(files: Vector[(String, String)] = _files): Index = Index.of(files.map((path, text) => SourceFile(path, "blob:" + path, text)))
  private def _input(diff: String = _diff): ReviewEvidenceSelection.Input = ReviewEvidenceSelection.Input(_candidate, _conditions,
    Vector(_order, _stock), diff, Vector(ReviewEvidenceSelection.Check("compile", Verdict.Passed, "receipt:compile")))
  private def _lookups(calls: Int = 100): Names = new Lookups[Found](_candidate, LookupLimits(calls, 1000), () => 0L)
  private def _select(input: ReviewEvidenceSelection.Input = _input(), index: Index = _index(), lookups: Names = _lookups()): ReviewEvidenceSelection.Selection =
    ReviewEvidenceSelection.select(input, lookups, index).fold(failure => fail(failure.toString), identity)
  private def _of(selection: ReviewEvidenceSelection.Selection, relation: String): Vector[Item] =
    selection.collection.items.filter(_.identity.startsWith(relation + ":"))
  private def _confirmed(item: Item): Option[Boolean] = item.extension.flatMap(_.value.hcursor.get[Boolean]("confirmed").toOption)

  /** The definitions and the gaps about names for changed lines of one file. */
  private def _definitions_of(text: String, other: (String, String), lines: Vector[Int] = Vector.empty): (Vector[String], Vector[String]) = {
    val path = "src/main/scala/c/C.scala"
    val all = text.linesIterator.toVector
    val rows = all.zipWithIndex.map((line, i) => (if (lines.isEmpty && line.startsWith("object") || lines.contains(i + 1)) "+" else " ") + line)
    val diff = s"diff --git a/$path b/$path\n--- a/$path\n+++ b/$path\n@@ -1,${rows.count(_.startsWith(" "))} +1,${all.size} @@\n" + rows.mkString("\n") + "\n"
    val selection = _select(_input(diff), _index(Vector(path -> text, other)))
    (_of(selection, "definition").map(_.fact).collect { case Fact.Symbol(name, _, _) => name },
      selection.collection.gaps.filter(_.requirement == "AC-01").map(_.detail).filter(_.contains("connection")).distinct)
  }

  "The evidence of a review" should {
    "trace every condition to the change, definitions, uses, contract and checks" in {
      Given("a change in one method and two conditions")
      When("the evidence is selected")
      val selection = _select()
      Then("each condition lists its items by relation, and only the first one has contract text")
      selection.trace.map(t => t.condition -> t.items.map(_._1).toSet) shouldBe Vector(
        "AC-01" -> Set("change", "definition", "use", "contract", "check", "outline"),
        "AC-02" -> Set("change", "definition", "use", "check", "outline"))
      selection.collection.gaps.filterNot(_.detail.contains("not its type")).map(g => g.requirement -> g.detail) shouldBe
        Vector("AC-02" -> "the condition names no contract text")
      And("the change is its complete enclosing declaration with the removed line")
      val change = _of(selection, "change").head
      change.fact shouldBe Fact.Excerpt(Location(_order, Some(Range(4, 7))),
        LanguageText("scala", _files.head._2.linesIterator.slice(3, 7).mkString("\n")))
      change.extension.flatMap(_.value.hcursor.downField("removed").focus).map(_.noSpaces) shouldBe Some("[[6,\"    sum\"]]")
      change.extension.flatMap(_.value.hcursor.get[String]("blob").toOption) shouldBe Some("blob:" + _order)
      And("the contract is the named section")
      _of(selection, "contract").map(_.serves) shouldBe Vector(Vector("AC-01"))
    }

    "mark what rests on names as unconfirmed" in {
      Given("a definition in another object, a use through its owner and a use through a renamed import")
      When("the evidence is selected")
      val selection = _select()
      Then("they are inferences")
      _of(selection, "definition").map(_.fact).toSet shouldBe Set[Fact](Fact.Symbol("add", LanguageText("scala", "def add(value: Int): Int"),
        Some(Location(_shop, Some(Range(8, 8))))), Fact.Symbol("Tax", LanguageText("scala", "object Tax"), Some(Location(_shop, Some(Range(7, 9))))))
      _of(selection, "use").map(_.identity) should contain allOf (s"use:$_shop:4", s"use:$_other:6")
      (_of(selection, "definition") ++ _of(selection, "use")).foreach { item =>
        item.origin shouldBe Origin.Inference
        _confirmed(item) shouldBe Some(false)
      }
      And("text inside a literal is no use")
      _of(selection, "use").map(_.identity) should not contain s"use:$_other:7"
    }

    "give an unchanged owned file as path, blob and declarations" in {
      Given("an owned file without a change")
      When("the evidence is selected")
      val outline = _of(_select(), "outline").filter(_.identity.contains(_stock))
      Then("its text is not included")
      outline.map(_.fact) shouldBe Vector(Fact.Symbol(_stock, LanguageText("scala",
        "3 final class Stock(size: Int)\n4 def left(sold: Int): Int"), Some(Location(_stock, None))))
      outline.head.extension.flatMap(_.value.hcursor.get[String]("blob").toOption) shouldBe Some("blob:" + _stock)
    }

    "search each name once on unchanged input" in {
      Given("one set of lookups for two selections")
      val lookups = _lookups()
      When("the same evidence is selected twice")
      val first = _select(lookups = lookups)
      val calls = lookups.calls
      val second = _select(lookups = lookups)
      Then("the second selection searches nothing and is equal")
      calls should be > 0
      lookups.calls shouldBe calls
      encode(first.collection) shouldBe encode(second.collection)
    }

    "name what it does not contain" in {
      Given("a deleted file, a binary file, a file without a structure and no lookups")
      val broken = "src/main/scala/sample/Broken.scala"
      val diff = _diff +
        """diff --git a/src/main/scala/sample/Gone.scala b/src/main/scala/sample/Gone.scala
          |deleted file mode 100644
          |--- a/src/main/scala/sample/Gone.scala
          |+++ /dev/null
          |@@ -1 +0,0 @@
          |-object Gone
          |diff --git a/logo.png b/logo.png
          |index 1..2 100644
          |Binary files a/logo.png and b/logo.png differ
          |""".stripMargin +
        s"diff --git a/$broken b/$broken\nnew file mode 100644\n--- /dev/null\n+++ b/$broken\n@@ -0,0 +1 @@\n+object Broken {\n"
      When("the evidence is selected")
      val selection = _select(_input(diff), _index(_files :+ (broken -> "object Broken {\n")), _lookups(calls = 0))
      Then("every condition has a gap for each of them")
      _conditions.foreach { condition =>
        val gaps = selection.collection.gaps.filter(_.requirement == condition.identity)
        gaps.map(_.detail).mkString("\n") should (include("Gone.scala is deleted") and include("logo.png has a binary change") and
          include("Broken.scala cannot be divided") and include("definitions not searched"))
      }
      And("the changed line of the file without a structure is still included")
      _of(selection, "change").map(_.identity) should contain(s"change:$broken:1")
    }

    "find definitions by the complete path of a package" in {
      Given("one definition and changed lines that name it in different ways")
      val target = "src/main/scala/a/Order.scala" -> "package a.b\n\nfinal case class Order(id: Int)\nobject Tools {\n  def make(id: Int): Order = Order(id)\n}\n"
      val texts = Vector("package c\n\nimport a.b.*\n\nobject C { val value = Order(1) }\n", "package c\n\nobject C { val value = a.b.Order(1) }\n",
        "package a\npackage b\npackage c\n\nobject C { val value = Order(1) }\n", "package c\n\nimport a.b\n\nobject C { val value = b.Order(1) }\n",
        "package c\n\nimport a.b.{Order as O}\n\nobject C { val value = O(1) }\n", "package c\n\nimport a.b.Tools.*\n\nobject C { val value = make(1) }\n")
      When("their evidence is selected")
      val found = texts.map(text => _definitions_of(text, target))
      Then("each one has the definition")
      found.map(_._1) shouldBe Vector.fill(5)(Vector("Order")) :+ Vector("make")
      And("the same name without a connection is a gap, also when another import says nothing about it")
      _definitions_of("package c\n\nobject C { val value = Order(1) }\n", target) shouldBe
        (Vector.empty, Vector("names that the candidate defines, without a visible connection: Order"))
      _definitions_of("package c\n\nimport lib.Order\n\nobject C { val value = Order(1) }\n", target) shouldBe (Vector.empty, Vector.empty)
    }

    "end a local name with its brackets, and read interpolated code" in {
      Given("an imported name that a lambda in the same member also uses")
      val target = "src/main/scala/a/Order.scala" -> "package a\n\nobject Order {\n  def total(id: Int): Int = id\n}\n"
      def _text_(line: String): String = s"package c\n\nimport a.Order.total\n\nobject C {\n  def run(xs: Vector[Int]): Any = {\n    val ys = xs.map(total => total + 1)\n    $line\n  }\n}\n"
      When("the evidence is selected for calls, an interpolation and local names")
      Then("only the real references have the definition")
      Vector("total(2)", "s\"a ${total(2)} b\"", "s\"$total\"", "xs.map(x => total(x))").foreach(line => _definitions_of(_text_(line), target, Vector(8))._1 shouldBe Vector("total"))
      Vector("xs.map(total => total)", "xs.collect { case total => total }", "for { total <- xs } yield total", "f(total = 1)", "\"total(2)\"")
        .foreach(line => _definitions_of(_text_(line), target, Vector(8))._1 shouldBe Vector.empty)
    }

    "find the users of a changed type, a removed name, an inherited member and another module" in {
      Given("a file with each change and one user of each")
      val changed = "src/main/scala/sample/Base.scala"
      val files = Vector(changed -> "package sample\n\nfinal case class Item(id: Int, total: Int)\nclass Base {\n  def help: Int = 2\n}\nobject Sum {\n  def sum(value: Int): Int = value\n}\n",
        "src/main/scala/sample/Mid.scala" -> "package sample\n\nclass Mid extends Base\n",
        "src/main/scala/sample/Leaf.scala" -> "package sample\n\nclass Leaf extends Mid {\n  val inherited = help\n  val made = Item(1, 2)\n  val gone = Sum.total(1)\n  val text = s\"${Sum.sum(1)}\"\n}\n",
        "app/src/main/scala/app/App.scala" -> "package app\n\nobject App {\n  val value = sample.Sum.sum(1)\n}\n")
      val diff = s"diff --git a/$changed b/$changed\n--- a/$changed\n+++ b/$changed\n@@ -3,8 +3,7 @@ package sample\n-final case class Item(id: Int)\n+final case class Item(id: Int, total: Int)\n" +
        " class Base {\n-  def help: Int = 1\n+  def help: Int = 2\n }\n object Sum {\n-  def total(value: Int): Int = value\n-  def sum(value: Int): Int = 0\n+  def sum(value: Int): Int = value\n }\n"
      When("the evidence is selected")
      val selection = _select(_input(diff), _index(files))
      Then("the users in the module are listed")
      _of(selection, "use").map(_.identity).filter(_.contains("Leaf")).map(_.split(':').last.toInt).sorted shouldBe Vector(4, 5, 6, 7)
      And("the use in another module is listed as possible, because no text shows the dependency")
      _of(selection, "use").map(_.identity) should contain("use:app/src/main/scala/app/App.scala:4")
    }

    "connect members of a value and of a self type in both directions" in {
      Given("a class, and files that name its member through a value import, a self type and an upper-case value")
      val target = "src/main/scala/c/Order.scala" -> "package c\n\nclass Order {\n  def total(v: Int): Int = v\n}\n"
      val certain = Vector("trait S { self: Order =>\n  def r: Int = total(1)\n}", "trait S:\n  self: Other & Order =>\n  def r: Int = total(1)")
      val possible = Vector("class S(order: Order) {\n  import order.*\n  def r: Int = total(1)\n}", "class S(order: Order) {\n  import order.total\n  def r: Int = total(1)\n}",
        "class S {\n  val order = make()\n  import order.{total as t}\n  def r: Int = t(1)\n}", "object S {\n  val Current = new Order\n  def r: Int = Current.total(1)\n}")
      val unrelated = Vector("class S(order: lib.Other) {\n  import order.*\n  def r: Int = total(1)\n}", "import lib.math.*\nclass S {\n  def r: Int = total(1)\n}",
        "class S {\n  def r: Int = Library.total(1)\n}")
      val path = "src/main/scala/c/C.scala"
      def _call_(text: String): Int = text.linesIterator.indexWhere(l => l.contains("def r")) + 1
      def _definition_(body: String): Vector[String] = _definitions_of("package c\n" + body + "\n", target, Vector(_call_("package c\n" + body)))._1
      def _use_(body: String): (Boolean, Boolean) = {
        val text = "package c\n" + body + "\n"
        val diff = s"diff --git a/${target._1} b/${target._1}\n--- a/${target._1}\n+++ b/${target._1}\n@@ -4,1 +4,1 @@\n-  def total(v: Int): Int = 0\n+  def total(v: Int): Int = v\n"
        val selection = _select(_input(diff), _index(Vector(path -> text, target)))
        _of(selection, "use").exists(_.identity == s"use:$path:${_call_(text)}") ->
          selection.collection.gaps.exists(_.detail == "lines that name such a member, but not its type or its module: total")
      }
      When("the call changes, and when the member changes")
      Then("each call has its definition, and each member its use")
      (certain ++ possible).foreach { body =>
        withClue(body)(_definition_(body) should contain("total"))
        withClue(body)(_use_(body) shouldBe (true, false))
      }
      And("a value of a library type and a package of a library have neither")
      unrelated.foreach(body => withClue(body)((_definition_(body), _use_(body)) shouldBe (Vector.empty, (false, false))))
    }

    "connect an inherited member through every name of an object" in {
      Given("a class, an object that inherits its member, and files that reach the member through the object")
      val target = "src/main/scala/p/Order.scala" -> ("package p\n\nclass Order {\n  def total(v: Int): Int = v\n}\nobject Main extends Order\n" +
        "object Outer {\n  object Inner extends Order\n  type Alias = Order\n}\n")
      val bodies = Vector("trait S { self: p.Main.type =>\n  def r: Int = total(1)\n}", "import p.Main as M\ntrait S { self: M.type =>\n  def r: Int = total(1)\n}",
        "import p.Main as M\nobject S {\n  def r: Int = M.total(1)\n}", "object S {\n  def r: Int = p.Main.total(1)\n}", "import p.Outer\nobject S {\n  def r: Int = Outer.Inner.total(1)\n}",
        "import p.Main\nobject S {\n  import Main.*\n  def r: Int = total(1)\n}", "import p.Main.total\nobject S {\n  def r: Int = total(1)\n}",
        "import p.Main.{total as t}\nobject S {\n  def r: Int = t(1)\n}", "import p.Order as O\nclass S extends O {\n  def r: Int = total(1)\n}",
        "import p.Outer.Alias\nclass S extends Alias {\n  def r: Int = total(1)\n}", "import p.Order\nobject S {\n  val o = new Order {\n    def r: Int = total(1)\n  }\n}")
      val others = Vector("import p.Outer\nobject S {\n  def r: Int = Outer.total(1)\n}", "import p.Outer.*\nobject S {\n  def r: Int = total(1)\n}")
      val path = "src/main/scala/c/C.scala"
      def _found_(body: String): (Boolean, Boolean) = {
        val text = "package c\n" + body + "\n"
        val line = text.linesIterator.indexWhere(_.contains("def r")) + 1
        val diff = s"diff --git a/${target._1} b/${target._1}\n--- a/${target._1}\n+++ b/${target._1}\n@@ -4,1 +4,1 @@\n-  def total(v: Int): Int = 0\n+  def total(v: Int): Int = v\n"
        _definitions_of(text, target, Vector(line))._1.contains("total") ->
          _of(_select(_input(diff), _index(Vector(path -> text, target))), "use").exists(_.identity == s"use:$path:$line")
      }
      When("the call changes, and when the member changes")
      Then("each call has its definition, and the member has each use")
      bodies.foreach(body => withClue(body)(_found_(body) shouldBe (true, true)))
      And("an object without the member has neither")
      others.foreach(body => withClue(body)(_found_(body) shouldBe (false, false)))
    }

    "find the users of a deleted file" in {
      Given("a deleted object that another file still uses")
      val gone = "src/main/scala/sample/Gone.scala"
      val diff = s"diff --git a/$gone b/$gone\ndeleted file mode 100644\n--- a/$gone\n+++ /dev/null\n@@ -1,5 +0,0 @@\n-package sample\n-\n-object Gone {\n-  def old: Int = 1\n-}\n"
      When("the evidence is selected")
      val selection = _select(_input(diff), _index(Vector("src/main/scala/sample/User.scala" -> "package sample\n\nobject User {\n  val a = Gone.old\n}\n")))
      Then("the user is listed")
      _of(selection, "use").map(_.identity) shouldBe Vector("use:src/main/scala/sample/User.scala:4")
    }

    "name a changed file that has no changed line" in {
      Given("a rename, another file mode and a new empty file")
      val moved = "src/main/scala/sample/Moved.scala"
      val diff = s"diff --git a/old.scala b/$moved\nsimilarity index 100%\nrename from old.scala\nrename to $moved\n" +
        "diff --git a/run.sh b/run.sh\nold mode 100644\nnew mode 100755\ndiff --git a/empty.txt b/empty.txt\nnew file mode 100644\nindex 0..0\n"
      When("the evidence is selected")
      val selection = _select(_input(diff).copy(ownedPaths = Vector(moved)), _index(Vector(moved -> "object Moved\n", "run.sh" -> "x\n", "empty.txt" -> "")))
      Then("each one is a gap, and the renamed owned file also has its outline")
      selection.collection.gaps.filter(_.requirement == "AC-01").map(_.detail) should contain allOf (moved + " is renamed from old.scala",
        "run.sh has the new file mode 100755", "empty.txt is a new empty file")
      _of(selection, "outline").map(_.identity) shouldBe Vector("outline:" + moved)
    }

    "share lookups with the evidence of a failed test, and stop at the limit" in {
      Given("a changed test that calls a method, and one set of lookups")
      val spec = "src/test/scala/sample/OrderSpec.scala"
      val text = "package sample\n\nclass OrderSpec {\n  \"An order\" should {\n    \"add\" in {\n      Order.total(Vector(1))\n    }\n  }\n}\n"
      val diff = s"diff --git a/$spec b/$spec\n--- a/$spec\n+++ b/$spec\n@@ -6,1 +6,1 @@\n-      Order.total(Vector(2))\n+      Order.total(Vector(1))\n"
      val index = _index(_files :+ (spec -> text))
      val alone = _select(_input(diff), index)
      val lookups = _lookups()
      When("the failed test is selected first")
      val failed = IncrementalSbtFailureDiagnosis.FailedTest("sample.OrderSpec", "An order should add", "1", None, None, Vector.empty,
        IncrementalSbtFailureDiagnosis.FailedTestSource.Report)
      FailedTestEvidence.select(FailedTestEvidence.Input(_candidate, "test", "log", Vector(failed), diff, Vector.empty), lookups, index).isRight shouldBe true
      val after = _select(_input(diff), index, lookups)
      Then("the review has the same evidence")
      encode(after.collection) shouldBe encode(alone.collection)
      _of(after, "definition").size shouldBe 2
      And("a search without a result is recorded, and a refused one is not run")
      alone.events.collect { case LookupEvent.Called(key, _, _) => key.fact } should contain(s"definition:$spec:Vector")
      _select(_input(diff), index, _lookups(calls = 0)).events.forall { case LookupEvent.Skipped(_, _) => true; case _ => false } shouldBe true
    }

    "refuse a diff that it cannot read" in {
      Given("a hunk that lost a line")
      val cut = _diff.replace("     val sum = values.sum\n", "")
      When("the evidence is selected")
      Then("there is no selection")
      ReviewEvidenceSelection.select(_input(cut), _lookups(), _index()).left.toOption.map(_.getClass) shouldBe
        Some(classOf[ReviewEvidenceSelection.Failure.InvalidDiff])
      ReviewEvidenceSelection.select(_input("text"), _lookups(), _index()).isLeft shouldBe true
    }

    "contain every changed line for any change of a file" in {
      Given("a file with generated added and removed lines")
      val lines = _files.head._2.linesIterator.toVector ++ Vector.tabulate(30)(i => s"object Extra$i { val value = $i }")
      val generated = for {
        added <- Gen.someOf(lines.indices.map(_ + 1))
        removed <- Gen.someOf(lines.indices.map(_ + 1))
      } yield (added.toVector.sorted, removed.toVector.sorted)
      When("the changed blocks are selected")
      val property = Prop.forAll(generated) { (added, removed) =>
        val rows = lines.zipWithIndex.flatMap { (line, i) =>
          Option.when(removed.contains(i + 1))("-old " + i).toVector :+ ((if (added.contains(i + 1)) "+" else " ") + line) }
        val old = rows.count(!_.startsWith("+"))
        val diff = s"diff --git a/$_order b/$_order\n--- a/$_order\n+++ b/$_order\n@@ -1,$old +1,${lines.size} @@\n" + rows.mkString("\n") + "\n"
        val change = changes(diff).fold(fail(_), _.head)
        val result = blocks(change, Source(SourceFile(_order, "blob", lines.mkString("\n") + "\n")))
        result.flatMap(_.added) == added && result.flatMap(_.removed).map(_._1) == removed &&
          result.zip(result.drop(1)).forall((a, b) => a.lastLine < b.firstLine)
      }
      Then("each changed line is in exactly one block")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(100), property).passed shouldBe true
    }
  }
}
