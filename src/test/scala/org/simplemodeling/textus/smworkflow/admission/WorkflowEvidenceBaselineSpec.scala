package org.simplemodeling.textus.smworkflow.admission

import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowEvidenceBaseline as B
import WorkflowEvidenceBaseline.CompilerParity as P

/** Measures earlier inputs and names the recorded compiler failures that later Steps compare with.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowEvidenceBaselineSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _diagnostics(paths: (String, Int)*): Vector[P.Diagnostic] =
    paths.toVector.map { case (path, line) => P.Diagnostic(path, line, P.Severity.Error, "recorded") }

  // Failures of ordinary checks between December 14 and 23, 2026. The candidate is a Git tree.
  private val _native_run = "src/main/scala/org/simplemodeling/textus/smworkflow/admission/StandaloneFixNativeRun.scala"
  private val _merge_validation = "src/main/scala/org/simplemodeling/textus/smworkflow/admission/RepositorySyncNativeMergeValidation.scala"
  private val _delegate_spec = "src/test/scala/org/simplemodeling/textus/smworkflow/admission/DelegateTaskRepairContinuationOperationSpec.scala"
  private val _cases = Vector(
    B.CompilerCase("compile-local", B.CompilerOperation.Compile, B.CauseScope.Local,
      "3d8c781e5947758ef73bcbce3bbddb0c49da9685", _diagnostics(
        "src/main/scala/org/simplemodeling/textus/smworkflow/admission/RepositorySyncNativeConvergence.scala" -> 183)),
    B.CompilerCase("compile-shared", B.CompilerOperation.Compile, B.CauseScope.SharedDefinition,
      "2b1ac563ff0ec0f7a99a2091ea0567a5732613f1", _diagnostics(
        _merge_validation -> 515, _merge_validation -> 530, _native_run -> 1262)),
    B.CompilerCase("test-compile-local", B.CompilerOperation.TestCompile, B.CauseScope.Local,
      "2f742387cb0558df1d12ac67ba91600b6ba30ce3", _diagnostics(
        "src/test/scala/org/simplemodeling/textus/smworkflow/admission/WorkflowSbtOutputBoundarySpec.scala" -> 77)),
    B.CompilerCase("test-compile-shared", B.CompilerOperation.TestCompile, B.CauseScope.SharedDefinition,
      "3e4eeedaba5860615f853b2677ccb9b49e4493e2", _diagnostics(_delegate_spec -> 42, _delegate_spec -> 48)))

  "The size baseline" should {
    "separate the diff, changed files, unchanged owned files, contract and checks" in {
      Given("a candidate with a changed file, an owned folder, a deleted file and an unrelated file")
      val files = Vector("a/Changed.scala" -> 100L, "a/Same.scala" -> 40L, "ab/Other.scala" -> 7L, "docs/plan.md" -> 9L)

      When("its input is measured")
      val size = B.measure("日本", Vector("a/Changed.scala", "a/Deleted.scala"), Vector("a", "docs/plan.md"), files, "terms", "out")

      Then("each part counts UTF-8 bytes once and a folder does not own its similarly named neighbor")
      size shouldBe B.Size(6L, 100L, 49L, 5L, 3L)
      size.total shouldBe 163L
      size.withoutCompleteFiles shouldBe 14L
    }

    "never count one file as both changed and unchanged" in {
      val paths = Gen.listOf(Gen.oneOf("a/A", "a/B", "b/A", "b/B", "c")).map(_.toVector.distinct)
      val property = Prop.forAll(paths, paths) { (changed, owned) =>
        val files = Vector("a/A", "a/B", "b/A", "b/B", "c").map(_ -> 1L)
        val size = B.measure("", changed, owned, files, "", "")
        size.changedFiles == changed.size && size.unchangedOwnedFiles == owned.filterNot(changed.contains(_)).size
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }

    "report every case of a kind and name those whose inputs are gone" in {
      Given("three reviews, one without its inputs, and a repair without inputs")
      def _case_(identity: String, kind: B.WorkKind, material: B.Material): B.FrozenCase =
        B.FrozenCase(identity, kind, "S1", "tree-" + identity, material)
      val cases = Vector(
        _case_("r1", B.WorkKind.ReviewStep, B.Material.Retained(B.Size(10, 20, 30, 40, 50))),
        _case_("r2", B.WorkKind.ReviewStep, B.Material.Unavailable("tree-pruned")),
        _case_("r3", B.WorkKind.ReviewStep, B.Material.Retained(B.Size(30, 2, 3, 4, 5))),
        _case_("p1", B.WorkKind.RepairStep, B.Material.Unavailable("tree-pruned")))

      When("the cases are summarized")
      val summaries = B.summarize(cases)

      Then("the gone inputs stay listed and do not count as zero bytes")
      summaries.map(x => (x.kind, x.cases, x.unavailable)) shouldBe Vector(
        (B.WorkKind.ReviewStep, 3, Vector("r2")), (B.WorkKind.RepairStep, 1, Vector("p1")))
      summaries.head.diff shouldBe Some(B.Spread(10, 10, 30))
      summaries.head.changedFiles shouldBe Some(B.Spread(2, 2, 20))
      summaries(1).diff shouldBe None
    }
  }

  "The replay of the frozen cases" should {
    val local = GoalPhaseBoundedContext.Budget.local
    val free = GoalPhaseBoundedContext.Budget.free(524288)
    val larger = GoalPhaseBoundedContext.Budget.free(786432)
    def _replay_(identity: String, contract: Int, firsts: Vector[B.First], parts: Vector[Int] = Vector.empty,
      gap: Option[String] = None): B.Replay = B.Replay(identity, "review", contract, firsts, parts, gap)
    def _first_(budget: GoalPhaseBoundedContext.Budget, bytes: Int, followup: Boolean = false): B.First =
      B.First(budget.inputBytes, bytes, followup)

    "name the smallest route that takes a case, or why none does" in {
      Given("cases for each class")
      val cases = Vector(
        _replay_("both", 40000, Vector(_first_(free, 90000), _first_(local, local.firstRoom))) -> B.Placement.Suitable(B.Route.Local, false),
        _replay_("local-reserve", 40000, Vector(_first_(local, local.firstRoom + 1), _first_(free, 90000))) -> B.Placement.Suitable(B.Route.Free, false),
        _replay_("followup", 40000, Vector(_first_(free, free.firstRoom, true))) -> B.Placement.Suitable(B.Route.Free, true),
        _replay_("split", 193216, Vector.empty, Vector(120000, 90000, 80000, 100000)) -> B.Placement.Split(2),
        _replay_("large-part", 193216, Vector.empty, Vector(1000, 200001)) -> B.Placement.Outside("one-part-exceeds-the-limit"),
        _replay_("one", 193216, Vector(_first_(larger, 400000))) -> B.Placement.Outside("no-part-to-split"),
        _replay_("no-evidence", 1000, Vector(_first_(local, 2000)), gap = Some("only-the-suite-is-named")) -> B.Placement.Outside("only-the-suite-is-named"))

      When("they are placed")
      val placed = cases.map(value => B.place(value._1, local, free))

      Then("each one has its class, and the room for a follow-up stays free")
      placed shouldBe cases.map(_._2)
    }

    "keep every case in the counts of its cause" in {
      val sizes = Gen.choose(1, 900000)
      val cases = Gen.listOf(for {
        cause <- Gen.oneOf("review", "failed-test", "compile")
        contract <- Gen.choose(1, 200000)
        firsts <- Gen.listOf(Gen.zip(Gen.oneOf(local, free, larger), sizes, Gen.oneOf(true, false)))
        parts <- Gen.listOf(sizes)
        gap <- Gen.option(Gen.const("gap"))
        gone <- Gen.oneOf(true, false, false)
      } yield (cause, contract, firsts.toVector.map(_first_(_, _, _)), parts.toVector, gap, gone)).map(_.toVector.zipWithIndex)
      val property = Prop.forAll(cases) { values =>
        val names = values.map((value, i) => s"c$i" -> value._1)
        val replays = values.collect { case ((cause, contract, firsts, parts, gap, false), i) => B.Replay(s"c$i", cause, contract, firsts, parts, gap) }
        val found = B.distribute(names, replays, local, free)
        found.map(_.cases).sum == values.size && found.forall(value => value.cases == value.missing.size + value.placements.map(_._2).sum) &&
          found.flatMap(_.missing).size == values.size - replays.size
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }

    "give each request of a split no more than its room" in {
      val property = Prop.forAll(Gen.nonEmptyListOf(Gen.choose(1, 200000)), Gen.choose(0, 190000)) { (parts, contract) =>
        val room = free.firstRoom - contract
        B.place(_replay_("s", contract, Vector.empty, parts.toVector), local, free) match {
          case B.Placement.Split(requests) => requests <= parts.size && requests.toLong * room >= parts.map(_.toLong).sum
          case B.Placement.Outside(_) => parts.exists(_ > room)
          case _ => false
        }
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }

    "name a case that a larger limit loses" in {
      val kept = _replay_("kept", 1000, Vector(_first_(free, 300000), _first_(larger, 310000)))
      val lost = _replay_("lost", 1000, Vector(_first_(free, 300000)))
      B.lost(Vector(kept, lost), free, larger) shouldBe Vector("lost")
      B.lost(Vector(kept), free, larger) shouldBe Vector.empty
    }
  }

  "The accepted answers" should {
    val cases = Vector("t1" -> "failed-test", "t2" -> "failed-test", "t3" -> "failed-test", "t4" -> "failed-test", "c1" -> "compile")

    "count every eligible case, also without an attempt" in {
      Given("one accepted answer, one that needed a second attempt, an unknown time and a case that a tool settled")
      val attempts = Vector(
        B.Attempt("t1", B.Route.Free, 1, true, Some(70000), Some(1000)),
        B.Attempt("t2", B.Route.Free, 1, false, Some(80000), None),
        B.Attempt("t2", B.Route.Free, 2, true, Some(90000), Some(3000)),
        B.Attempt("t4", B.Route.Local, 1, true, Some(5), Some(5)))

      When("the cohorts are formed")
      val found = B.cohorts(cases, attempts, Set("t4"))

      Then("failed attempts add their tokens, an unknown time stays unknown, and a cohort without an attempt is listed")
      found.map(value => (value.cause, value.route, value.eligible, value.attempted, value.acceptedFirst, value.accepted, value.tokens, value.millis)) shouldBe Vector(
        ("failed-test", B.Route.Local, 3, 0, 0, 0, None, None),
        ("failed-test", B.Route.Free, 3, 2, 1, 2, Some(240000L), None),
        ("compile", B.Route.Local, 1, 0, 0, 0, None, None),
        ("compile", B.Route.Free, 1, 0, 0, 0, None, None))
      found(1).tokensPerAcceptance shouldBe Some(120000L)
      found(1).millisPerAcceptance shouldBe None
      found.head.tokensPerAcceptance shouldBe None
    }

    "enable a cohort only with an accepted answer and proven quality" in {
      def _cohort_(accepted: Int): B.Cohort = B.Cohort("failed-test", B.Route.Free, 3, accepted, accepted, accepted, None, None)
      B.decide(_cohort_(1), 2, Some(true)) shouldBe B.Decision.Enable
      B.decide(_cohort_(1), 2, Some(false)) shouldBe B.Decision.Retain
      B.decide(_cohort_(1), 2, None) shouldBe B.Decision.Investigate
      B.decide(_cohort_(0), 2, Some(true)) shouldBe B.Decision.Investigate
      B.decide(_cohort_(1), 0, Some(true)) shouldBe B.Decision.Investigate
    }
  }

  private val _start = java.time.Instant.parse("2026-12-12T00:00:00Z")
  private def _event(opportunity: String, event: String, reason: String, second: Int, route: String = "included-ai",
    continuation: Option[String] = None, attempt: Option[String] = None, session: String = "s"): B.RouteEvent =
    B.RouteEvent(session, opportunity, continuation, attempt, "tree", route, event, reason, _start.plusSeconds(second))
  private def _work(revision: Long, tried: Vector[String] = Vector.empty, reason: Option[String] = None, session: String = "s"): B.RetainedWork =
    B.RetainedWork(session, s"repair:$revision", B.WorkKind.RepairStep, "tree", revision, tried, reason)
  private def _launched(opportunity: String, attempt: String, second: Int, answered: Boolean = true): Vector[B.RouteEvent] = Vector(
    _event(opportunity, "launched", "provider-receipt-confirmed", second, "openai-daily", attempt = Some(attempt)),
    _event(opportunity, "route-result", if (answered) "completed" else "failed", second, "openai-daily", attempt = Some(attempt)))

  "The joined records" should {
    "count an opportunity once and keep the attempts of a reissue apart" in {
      Given("a request that was sent, its reissue and a check that led to two repairs")
      val works = Vector(_work(5, Vector("review:1")), _work(8, Vector("repair:7")), _work(12, Vector("repair:11")))
      val events = _launched("review:1", "a", 1) ++ _launched("repair:5", "b", 2) ++ Vector(
        _event("check:6", "not-dispatched", "ranges-invalid", 3, attempt = Some("repair:7")),
        _event("check:6", "not-dispatched", "runner-unavailable", 4, attempt = Some("repair:11")))

      When("the rows are joined with the retained work")
      val found = B.reconcile(events, works)

      Then("both launches belong to one work, and each repair has its own refusal")
      found.joined.map(_.opportunities) shouldBe Vector(Vector("repair:5", "review:1"), Vector("check:6"), Vector("check:6"))
      found.joined.map(_.launches.map(_.attempt)) shouldBe Vector(Vector("a", "b"), Vector.empty, Vector.empty)
      found.joined.map(_.reason) shouldBe Vector(None, Some("ranges-invalid"), Some("runner-unavailable"))
      found.unmatched shouldBe Vector.empty
    }

    "give the same result for repeated and reordered rows, and lose no work and no row" in {
      val event = for {
        opportunity <- Gen.oneOf("repair:1", "repair:2", "check:3", "other:4")
        continuation <- Gen.option(Gen.oneOf("repair:1", "repair:2", "repair:9"))
        attempt <- Gen.option(Gen.oneOf("a", "b", "c"))
        (name, reason) <- Gen.oneOf("launched" -> "x", "route-result" -> "completed", "not-dispatched" -> "r1", "result" -> "r2")
        route <- Gen.oneOf("included-ai", "openai-daily")
        second <- Gen.choose(0, 1000000)
      } yield _event(opportunity, name, reason, second, route, continuation, attempt)
      val works = Vector(_work(1), _work(2, Vector("a")), _work(9, Vector("b", "check:3")))
      val property = Prop.forAll(Gen.listOf(event).map(_.distinctBy(_.at).toVector), Gen.long) { (events, seed) =>
        val found = B.reconcile(events, works)
        val again = B.reconcile(new scala.util.Random(seed).shuffle(events ++ events), works.reverse)
        val unmatched = events.filter(e => found.unmatched.contains(e.session -> e.opportunity)).size
        again.joined == found.joined && again.unmatched == found.unmatched && again.silences == found.silences &&
          again.repeated == events.size && found.repeated == 0 && found.joined.map(_.work) == works &&
          found.joined.map(_.events).sum + unmatched == events.size
      }
      Test.check(Test.Parameters.default.withMinSuccessfulTests(200), property).passed shouldBe true
    }

    "show the works for which the log has no row" in {
      Given("retained work before, between and after the events of its Session, and a Session without a log")
      val works = Vector(_work(1), _work(2), _work(3), _work(4), _work(5), _work(6), _work(1, session = "t"))
      val events = Vector(_event("repair:2", "not-dispatched", "r", 10), _event("repair:5", "not-dispatched", "r", 50))

      When("the rows are joined")
      val found = B.reconcile(events, works)

      Then("each interval has its limits and its works, and an open limit stays open")
      val second = Some(_start.plusSeconds(10))
      val fifth = Some(_start.plusSeconds(50))
      found.silences shouldBe Vector(
        B.Silence("s", None, second, Vector("repair:1")),
        B.Silence("s", second, fifth, Vector("repair:3", "repair:4")),
        B.Silence("s", fifth, None, Vector("repair:6")),
        B.Silence("t", None, None, Vector("repair:1")))
    }

    "prefer the first specific refusal and recover a reason that the log lost" in {
      val scope = "incomplete-context: no finite scope"
      val works = Vector(_work(1, reason = Some(scope)), _work(2, reason = Some("later")), _work(3), _work(4))
      val found = B.reconcile(Vector(
        _event("repair:1", "not-dispatched", B.unclassifiedReason, 1),
        _event("repair:2", "not-dispatched", "provider-context-incomplete", 1),
        _event("repair:2", "not-dispatched", "runner-unavailable", 2),
        _event("repair:3", "not-dispatched", B.unclassifiedReason, 1),
        _event("repair:4", "result", "included-provider-result", 1)), works).joined
      found.map(_.reason) shouldBe Vector(Some(scope), Some("provider-context-incomplete"), Some(B.unclassifiedReason), None)
      found.map(_.lostInLog) shouldBe Vector(true, false, false, false)
      found(1).reasons shouldBe Vector("provider-context-incomplete", "runner-unavailable")
    }

    "keep Sessions apart and show an AI opportunity without a work" in {
      val found = B.reconcile(Vector(
        _event("repair:1", "not-dispatched", "r", 1, session = "t"),
        _event("review:7", "launched", "x", 2, "openai-daily"),
        _event("check:8", "completed", "tool", 3, "sbt")), Vector(_work(1)))
      found.joined.map(_.events) shouldBe Vector(0)
      found.unmatched shouldBe Vector("s" -> "review:7", "t" -> "repair:1")
    }

    "report the total usage only when every launched attempt was settled" in {
      val launches = Vector("a", "b", "a").map(B.Launch(_, "openai-daily", true))
      val open = B.usage(launches, Vector("a" -> 10L, "z" -> 5L))
      open shouldBe B.Usage(Vector("a"), Vector("b"), Vector("z"), 10L)
      open.total shouldBe None
      B.usage(launches, Vector("a" -> 10L, "b" -> 7L)).total shouldBe Some(17L)
      B.usage(Vector.empty, Vector.empty).total shouldBe Some(0L)
    }
  }

  "The paired compiler cases" should {
    "cover both compile checks, each with a local cause and a shared definition" in {
      B.uncovered(_cases) shouldBe Vector.empty
      _cases.map(_.identity).distinct.size shouldBe 4
      _cases.map(_.candidate).foreach(_ should fullyMatch regex "[0-9a-f]{40}")
      _cases.filter(_.operation == B.CompilerOperation.Compile).flatMap(_.diagnostics).foreach(_.source should startWith("src/main/"))
      _cases.filter(_.operation == B.CompilerOperation.TestCompile).flatMap(_.diagnostics).foreach(_.source should startWith("src/test/"))
    }

    "name an open combination and a shared cause with one diagnostic" in {
      B.uncovered(_cases.tail) shouldBe Vector(B.CompilerOperation.Compile -> B.CauseScope.Local)
      val single = _cases.map(x => if (x.identity == "test-compile-shared") x.copy(diagnostics = x.diagnostics.take(1)) else x)
      B.uncovered(single) shouldBe Vector(B.CompilerOperation.TestCompile -> B.CauseScope.SharedDefinition)
    }
  }
}
