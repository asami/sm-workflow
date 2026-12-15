package org.simplemodeling.scalalint

import scala.meta._
import scalafix.v1.{ApplyTree, OriginalTree, SemanticTree}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Synthetic analysis must preserve candidate order without rescanning a document.
  * @since   Dec. 14, 2026
  * @version Dec. 14, 2026
  */
final class SafetySemanticAnalysisSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _calls(text: String): Vector[Term.Apply] =
    text.parse[Source].get.collect { case call: Term.Apply => call }.toVector

  "Document-local synthetic analysis" should {
    "convert each synthetic once as both calls and unrelated synthetics grow" in {
      Given("documents containing calls interleaved with twice as many unrelated synthetics")
      Vector(128, 1024).foreach { size =>
        val values = Vector.tabulate(3 * size)(i => s"val entry$i = factory($i)")
        val calls = _calls(values.mkString("object Fixture {\n", "\n", "\n}"))
        var conversions = 0
        val analysis = new SafetySemantic.Analysis(calls.iterator.map { call =>
          conversions += 1
          OriginalTree(call)
        })

        When("every third call is queried twice with the same document analysis")
        val selected = calls.grouped(3).map(_.head).toVector
        val matches = (selected ++ selected).map(call => analysis.related(call.fun.pos).toVector)

        Then("conversion is linear in the synthetic count and only enclosing trees are returned")
        conversions shouldBe 3 * size
        matches shouldBe (selected ++ selected).map(call => Vector(OriginalTree(call)))
      }
    }

    "keep original traversal order, inclusive enclosure and document isolation" in {
      Given("overlapping ranges from independent documents with the same source offsets")
      val one = _calls("object Fixture { val value = alpha(1); val other = other(2) }")
      val two = _calls("object Fixture { val value = bravo(1); val other = other(2) }")
      val target = one.head.fun
      val narrow = OriginalTree(target)
      val enclosing = OriginalTree(one.head)
      val nested = ApplyTree(enclosing, List(narrow, OriginalTree(one.last)))
      val first = new SafetySemantic.Analysis(Iterator(narrow, nested))
      val second = new SafetySemantic.Analysis(Iterator(OriginalTree(two.head)))

      When("the two analyses resolve positioned calls, including repeated matches in one synthetic")
      val related = first.related(target.pos).toVector
      val independent = second.related(two.head.fun.pos).toVector

      Then("the same synthetic contributes its full preorder once, without crossing documents")
      related shouldBe Vector[SemanticTree](narrow, nested, enclosing, narrow, OriginalTree(one.last))
      independent shouldBe Vector(OriginalTree(two.head))
      first.related(one.last.fun.pos).toVector shouldBe Vector(nested, enclosing, narrow, OriginalTree(one.last))
      first.related(Position.None).toVector shouldBe empty
    }
  }
}
