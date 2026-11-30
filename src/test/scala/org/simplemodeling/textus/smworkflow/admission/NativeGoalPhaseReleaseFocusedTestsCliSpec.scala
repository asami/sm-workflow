package org.simplemodeling.textus.smworkflow.admission

import io.circe.parser.parse
import java.nio.file.Files
import org.simplemodeling.textus.smworkflow.value as V

/** Qualifies ordinary Release Advance using real typed SBT processes.
  * @since   Dec.  1, 2026
  * @version Dec.  1, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalPhaseReleaseFocusedTestsCliSpec extends GoalPhaseRepairInventoryCliFixture {
  override protected def known_repair_limit: Int = 2
  private def terminalChecks(call: NativeWorkflowCliFixture.Result): Vector[(String, String)] =
    Files.readString(call.invocation.stderr).linesIterator
      .filter(_.startsWith("[cncf-sbt-event] "))
      .flatMap(line => parse(line.stripPrefix("[cncf-sbt-event] ")).toOption)
      .filter(_.hcursor.get[String]("state").contains("terminal"))
      .map(event => event.hcursor.get[String]("operation").toOption.get ->
        event.hcursor.get[String]("termination").toOption.get)
      .toVector

  "Release repair validation order" should afterWord(
    "in spec:goal-phase-repair-continuation, example:E-RELEASE-FOCUS, rules:R-RELEASE-FOCUS") {
    Vector(
      ("reuse the first FULL after a test repair and product comment edit", false, true,
        Vector("test-only" -> "Exited(0)")),
      ("run TestOnly before the required FULL when product code also changes", true, true,
        Vector("test-only" -> "Exited(0)", "test" -> "Exited(0)")),
      ("issue the next ordinary repair when the narrow TestOnly still fails", false, false,
        Vector("test-only" -> "Exited(1)"))
    ).zipWithIndex.foreach { case ((name, mixed, passes, expected), number) =>
      name in {
        Given("an existing all-closed Phase with a real failed FULL and a fixed suite program")
        val episode = _episode("phase-inventory-focused-" + number)
        val cli = episode.cli
        val productComment = !mixed && passes
        val owned = Vector(focusedSource) ++ Option.when(mixed || productComment)(mixedSource)
        val proposal = _proposal.copy(plan = _proposal.plan.copy(phaseRepairInventory = owned))
        cli.submit(episode.repair, _result("decision-needed", Some(proposal)), "focused-inventory")
        val repair = cli.view(cli.advance())
        val repo = episode.root.resolve("repository")
        val suite = repo.resolve(focusedSource)
        val sentinel = "val ready = Files.isRegularFile(root.resolve(\"phase-ready\"))"
        Files.readString(suite) should include(sentinel)
        Files.writeString(suite, Files.readString(suite).replace(sentinel, "val ready = " + passes))
        if (mixed) {
          val product = repo.resolve(mixedSource)
          Files.writeString(product, Files.readString(product).replace("val value = 42", "val value = 43"))
        }
        if (productComment) {
          val product = repo.resolve(mixedSource)
          val original = Files.readString(product)
          Files.writeString(product, original.replace("  val value = 42",
            "  // The readiness suite does not change the product value.\n  val value = 42"))
        }
        cli.submit(repair, _result("completed"), "focused-release-repair")
        When("ordinary Advance validates the changed candidate in the same Session")
        val advance = cli.advance()
        val response = cli.view(advance)
        Then("the typed process order is exact and retained work is collected without another launch")
        terminalChecks(advance) shouldBe expected
        if (passes) {
          response.work.get.kind shouldBe "ReviewPhase"
          response.work.get.completed shouldBe repair.work.get.completed
          response.repairProgress shouldBe episode.repair.repairProgress
          val again = cli.advance()
          cli.view(again) shouldBe response
          terminalChecks(again) shouldBe empty
        } else {
          response.work.get.kind shouldBe "RepairStep"
          response.work.get.completed shouldBe repair.work.get.completed
          response.repairProgress.get.ordinaryCount shouldBe 2
        }
        phaseExecutions(episode.root).size shouldBe (1 + expected.size)
        inKnownEpisode(episode.root, componentInstance = "default") { opened =>
          val current = opened.current(cli.session)
          current.history.take(episode.history.history.size) shouldBe episode.history.history
          current.history.count(_.causation.value.startsWith("ordered-qualification-selected:")) shouldBe 1
        }
      }
    }
  }
}
