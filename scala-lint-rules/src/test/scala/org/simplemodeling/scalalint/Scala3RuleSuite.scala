package org.simplemodeling.scalalint

/** Inputs are compiled by the actual pinned Scala 3 compiler, not semantic mocks.
  * @since   Nov. 19, 2026
  * @version Nov. 19, 2026
  * @author  ASAMI, Tomoharu
  */
final class Scala3RuleSuite extends scalafix.testkit.AbstractSemanticRuleSuite with org.scalatest.funsuite.AnyFunSuiteLike {
  testsToRun.foreach { fixture =>
    val name = fixture.path.testName
    if (Scala3RuleSuite.hasClasspathGap(props.scalaVersion) && Scala3RuleSuite.affectedFixtures(name))
      ignore(name) { evaluateTestBody(fixture) }
    else
      runOn(fixture)
  }
}

object Scala3RuleSuite {
  // P283-06: Scalafix 0.12.1 cannot resolve these Scala 3.9.0 external
  // signatures. Re-enable after the actual classpath lookup is qualified.
  // https://github.com/scalacenter/scalafix/issues/2049
  private[scalalint] def hasClasspathGap(scalaVersion: String): Boolean = scalaVersion == "3.9.0"

  private val affectedFixtures = Set(
    "scala/fixture/ResultGoldenport.scala",
    "scala/fixture/EqualityCollectionArrays.scala",
    "scala/fixture/EqualityMembership.scala",
    "scala/fixture/ResultHandling.scala",
    "scala/fixture/EqualityMutable.scala",
    "scala/fixture/EqualityArrays.scala",
    "scala/fixture/SafetyPlaceholder.scala"
  )
}
