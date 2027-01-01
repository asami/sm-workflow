/**
 * @since   Dec. 28, 2026
 * @version Dec. 28, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.ProcessExecutionInput
import org.goldenport.cncf.workflow.ContextReference
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeReviewAttempt as A

/** Each route is judged by its own properties, and a refusal names its own reason. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowAiRouteEligibilitySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import WorkflowAiDispatch.{RouteBilling, RouteFit, RouteProperties}

  private val _free = RouteProperties("openai-daily", 2, WorkflowAiDispatch.reviewMaximumBytes, None, true, RouteBilling.VerifiedFree)
  private val _schema = Json.obj("type" -> "object".asJson)
  private val _program = "claude-large-fixture"
  private val _binding = A.Binding("session", 10, "ReviewStep", Some("step"), ContextReference("plan", "2"),
    "36", "repository", 1, GoalPhaseOrderedProgression.Snapshot("head", "tree"), "retained-checks",
    "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None)
    .copy(claudeProgram = Some(_program))
  private val _limit = WorkflowAiDispatch.reviewMaximumBytes
  private val _resource = WorkflowRetainedWork.resource(WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema,
    "sm-workflow", "GoalPhaseWorkflow", "1", _binding.session, _binding.continuation, _binding.revision.toString,
    GoalPhaseNativeRun.completionOperation.operation, GoalPhaseNativeWork.inputCodec.typeIdentity))

  private def _for_all[A](a: Gen[A])(body: A => org.scalatest.Assertion): org.scalatest.Assertion =
    _check(Prop.forAllNoShrink(a) { value =>
      body(value)
      true
    })

  private def _for_all[A, B](a: Gen[A], b: Gen[B])(body: (A, B) => org.scalatest.Assertion): org.scalatest.Assertion =
    _check(Prop.forAllNoShrink(a, b) { (first, second) =>
      body(first, second)
      true
    })

  private def _for_all[A, B, C](a: Gen[A], b: Gen[B], c: Gen[C])(
    body: (A, B, C) => org.scalatest.Assertion): org.scalatest.Assertion =
    _check(Prop.forAllNoShrink(a, b, c) { (first, second, third) =>
      body(first, second, third)
      true
    })

  private def _check(property: Prop): org.scalatest.Assertion = {
    val result = Test.check(Test.Parameters.default, property)
    withClue(result.status.toString)(result.passed shouldBe true)
  }

  private def _oversized(bytes: Long): A.Attempt = A.Attempt(_binding, Some(A.packageOversized(bytes, _limit)))

  "The routes of one AI request" which {
    "have their own limits" should {
      "judge every route by its own limit and keep the order" in {
        _for_all(Gen.choose(1L, 2000000L)) { bytes =>
          Given("the free route, the ordinary Claude route and the large Claude route in any order")
          val routes = Vector(ClaudeCode.largeReviewRoute, _free, ClaudeCode.reviewRoute)
          When("a request of some size is judged")
          val fits = WorkflowAiDispatch.routeFits(routes, bytes)
          Then("each route appears once, and only its own limit excludes it")
          fits shouldBe Vector(_free, ClaudeCode.reviewRoute, ClaudeCode.largeReviewRoute).map { route =>
            if (bytes <= route.inputBytes) RouteFit.Eligible(route) else RouteFit.TooLarge(route, bytes)
          }
        }
      }

      "take another route from its properties alone" in {
        Given("a fixture route with a small limit")
        val added = RouteProperties("fixture-route", 0, 1000, Some(5000L), false, RouteBilling.Local)
        When("it is added to the others")
        val fits = WorkflowAiDispatch.routeFits(Vector(_free, added), 1001L)
        Then("it is judged first, and the others are not affected")
        fits shouldBe Vector(RouteFit.TooLarge(added, 1001L), RouteFit.Eligible(_free))
      }

      "give a request to the first route that can take it" in {
        _for_all(Gen.choose(1L, 2000000L)) { bytes =>
          Given("the two Claude routes")
          val routes = Vector(ClaudeCode.largeReviewRoute, ClaudeCode.reviewRoute)
          When("a route is selected")
          val selected = WorkflowAiDispatch.firstFit(routes, bytes)
          Then("a larger route is used only above the limit of the smaller one")
          selected shouldBe (if (bytes <= ClaudeCode.reviewRoute.inputBytes) Some(ClaudeCode.reviewRoute)
            else Option.when(bytes <= ClaudeCode.largeReviewRoute.inputBytes)(ClaudeCode.largeReviewRoute))
        }
        ClaudeCode.routeOfReview(oversized = false) shouldBe ClaudeCode.reviewRoute
        ClaudeCode.routeOfReview(oversized = true) shouldBe ClaudeCode.largeReviewRoute
      }

      "refuse a request for a route without a recipe" in {
        Given("a route that Claude does not know")
        val unknown = ClaudeCode.reviewRoute.copy(identity = "fixture-route")
        When("a review is requested for it")
        val request = ClaudeCode.reviewRequestC("review", _schema, unknown)
        Then("no request exists")
        request.toOption shouldBe None
      }
    }
  }

  "The Claude Code review route" which {
    "takes a review above the free limit" should {
      "ask for the large recipe with its own input limit and deadline" in {
        Given("a review larger than the ordinary recipe takes")
        val prompt = "x" * (_limit + 1)
        When("the request is built for both recipes")
        val ordinary = ClaudeCode.reviewRequestC(prompt, _schema, ClaudeCode.reviewRoute)
        val large = ClaudeCode.reviewRequestC(prompt, _schema, ClaudeCode.largeReviewRoute).toOption.getOrElse(fail("Expected a large request"))
        Then("only the large recipe takes it, without arguments, files or tools")
        ordinary.isSuccess shouldBe false
        large.capability.value shouldBe ClaudeCode.largeReviewCapability
        large.arguments shouldBe empty
        large.inputFiles shouldBe empty
        large.resourceTrees shouldBe empty
        large.requestedLimits.stdinBytes shouldBe Some(ClaudeCode.largeReviewRoute.inputBytes.toLong)
        large.requestedLimits.executionTimeoutMillis shouldBe ClaudeCode.largeReviewRoute.deadlineMillis
      }

      "refuse a request above its own limit" in {
        Given("a prompt as large as the whole limit")
        val prompt = "x" * ClaudeCode.largeReviewRoute.inputBytes
        When("the schema is added")
        val request = ClaudeCode.reviewRequestC(prompt, _schema, ClaudeCode.largeReviewRoute)
        Then("it is refused before a launch")
        request.isSuccess shouldBe false
      }

      "keep the ordinary recipe for an ordinary review" in {
        Given("a review within the ordinary limit")
        When("the request is built")
        val request = ClaudeCode.reviewRequestC("review", _schema, ClaudeCode.reviewRoute)
        Then("it equals the former request")
        request shouldBe ClaudeCode.requestC("review", _schema)
      }
    }

    "follows an unsent review" should {
      "be eligible after the size excluded only the free route" in {
        _for_all(Gen.choose(1L, 5000000L)) { extra =>
          Given("a review that was never sent because of the free limit")
          val prior = _oversized(_limit + extra)
          When("the Claude route is judged")
          Then("it may be asked, and the free route has no result")
          ClaudeCode.ReviewStore.eligible(prior) shouldBe true
          prior.outcome.flatMap(_.result) shouldBe None
        }
      }

      "stay closed for an unavailable package, an unknown outcome and a dependent reviewer" in {
        Given("outcomes that do not prove a size refusal, and a review without an independent origin")
        val outcomes = Vector(A.skipped("complete-review-package-unavailable"), A.skipped("complete-review-package-too-large"),
          A.Outcome("uncertain", "provider-outcome-unknown", None))
        val dependent = A.Attempt(_binding.copy(origin = None), Some(A.packageOversized(_limit + 1L, _limit)))
        When("each is judged")
        val eligible = outcomes.map(outcome => ClaudeCode.ReviewStore.eligible(A.Attempt(_binding, Some(outcome))))
        Then("none may be sent to Claude")
        eligible.distinct shouldBe Vector(false)
        ClaudeCode.ReviewStore.eligible(dependent) shouldBe false
      }

      "bind the large prompt to the retained refusal only" in {
        Given("one prompt above the free limit")
        val prompt = "x" * (_limit + 1)
        val other = A.Attempt(_binding, Some(A.skipped("no-verified-candidate")))
        When("a scope is built after a size refusal and after another refusal")
        val large = ClaudeCode.ReviewStore.scopeC(_resource, _oversized(_limit + 1L), prompt, _schema, Vector.empty, _program)
        val small = ClaudeCode.ReviewStore.scopeC(_resource, other, prompt, _schema, Vector.empty, _program)
        val crossed = ClaudeCode.ReviewStore.scopeC(_resource, _oversized(_limit + 1L), prompt, _schema, Vector.empty, "another-program")
        Then("only the size refusal admits it, for the selected program")
        large.isSuccess shouldBe true
        small.isSuccess shouldBe false
        crossed.isSuccess shouldBe false
      }
    }
  }

  "A bounded request of one Step" which {
    "carries the contract" should {
      "keep its own Step complete and only name the others" in {
        _for_all(Gen.choose(1, 6), Gen.choose(0, 5)) { (count, selected) =>
          Given("a plan with several Steps whose effective contract repeats the written one")
          val own = selected % count
          val steps = Vector.tabulate(count)(n => Json.obj("identity" -> s"S-$n".asJson, "purpose" -> s"purpose $n".asJson,
            "ownedPaths" -> Vector(s"path-$n").asJson))
          val conditions = Json.obj("conditions" -> Vector(Json.obj("identity" -> "AC-1".asJson, "description" -> "text".asJson)).asJson)
          val contract = Json.obj("stepIdentity" -> s"S-$own".asJson, "acceptance" -> conditions, "effectiveAcceptance" -> conditions,
            "issues" -> Vector("kept").asJson, "selectedPlan" -> Json.obj("phase" -> "36".asJson, "acceptance" -> conditions, "steps" -> steps.asJson))
          When("the contract is reduced")
          val cursor = GoalPhaseBoundedContext.stepContract(contract).hcursor
          Then("the own Step, all conditions and all issues stay, and every other Step keeps its identity and purpose")
          cursor.downField("selectedPlan").get[Vector[Json]]("steps") shouldBe Right(Vector(steps(own)))
          cursor.downField("selectedPlan").get[Vector[Json]]("otherSteps") shouldBe
            Right(steps.patch(own, Nil, 1).map(_.mapObject(_.remove("ownedPaths"))))
          cursor.downField("effectiveAcceptance").focus shouldBe Some(conditions)
          cursor.downField("acceptance").focus shouldBe None
          cursor.get[Vector[String]]("issues") shouldBe Right(Vector("kept"))
        }
      }

      "stay complete when the Step is unknown or the contracts differ" in {
        Given("a contract of an unknown Step, and one whose written condition is not in the effective contract")
        val conditions = (text: String) => Json.obj("conditions" -> Vector(Json.obj("identity" -> "AC-1".asJson, "description" -> text.asJson)).asJson)
        val plan = Json.obj("steps" -> Vector(Json.obj("identity" -> "S-1".asJson)).asJson)
        val unknown = Json.obj("stepIdentity" -> "S-9".asJson, "selectedPlan" -> plan)
        val differing = Json.obj("stepIdentity" -> "S-1".asJson, "acceptance" -> conditions("written"),
          "effectiveAcceptance" -> conditions("effective"), "selectedPlan" -> plan)
        When("they are reduced")
        val reduced = GoalPhaseBoundedContext.stepContract(differing)
        Then("nothing that a reviewer needs is lost")
        GoalPhaseBoundedContext.stepContract(unknown) shouldBe unknown
        reduced.hcursor.downField("acceptance").focus shouldBe Some(conditions("written"))
      }

      "name the omitted designs of the strategy and its complete digest" in {
        Given("a strategy with the designs of two Steps")
        val design = Json.obj("steps" -> Vector("S-1", "S-2").map(id => Json.obj("identity" -> id.asJson, "design" -> ("design " + id).asJson)).asJson)
        val application = GoalPhaseStepStrategy.Application("schema", "session", "plan", "1", "ReviewStep", Some("S-1"), 1L,
          GoalPhaseOrderedProgression.Snapshot("head", "tree"), "ref", Vector.empty, Vector("compile"),
          Vector(GoalPhaseStepStrategy.Instruction("phase:ref", design.noSpaces)), "digest-of-all")
        When("it is reduced for the Step and for the whole Phase")
        val step = GoalPhaseBoundedContext.stepStrategy(application)
        val phase = GoalPhaseBoundedContext.stepStrategy(application.copy(step = None))
        Then("the Step gets its own design, and the Phase the complete strategy")
        step.noSpaces should include ("design S-1")
        step.noSpaces should not include "design S-2"
        step.hcursor.get[Vector[String]]("omittedStepDesigns") shouldBe Right(Vector("S-2"))
        step.hcursor.get[String]("completeDigest") shouldBe Right("digest-of-all")
        step.hcursor.get[String]("schema") shouldBe Right(GoalPhaseBoundedContext.stepStrategySchema)
        phase shouldBe application.copy(step = None).asJson
      }
    }

    "is refused" should {
      "tell a missing scope from a scope above the limit" in {
        _for_all(Gen.choose(1, 2000)) { size =>
          Given("no scope, and a scope in multibyte text")
          val text = "あ" * size
          When("the refusals are named")
          val absent = GoalPhaseNativeProgramRepair.scopeRefusal(None, 10)
          val large = GoalPhaseNativeProgramRepair.scopeRefusal(Some(text), 1)
          Then("the first names the scope, and the second both sizes")
          absent shouldBe "repair-write-scope-unavailable"
          large shouldBe s"package-size-limit: request=${text.getBytes(UTF_8).length} bytes, limit=1 bytes"
          GoalPhaseRepairExecutionLog.providerReason(large, None) shouldBe ("package-size-limit" ->
            GoalPhaseRepairExecutionLog.Details(encodedBytes = Some(text.getBytes(UTF_8).length.toLong), maximumBytes = Some(1L)))
        }
      }
    }
  }

  "The place of a review finding" should {
    "be found by the end of its path when one owned file matches" in {
      Given("owned files, and a finding that names one of them with some of its directories")
      val text = Vector.fill(50)("line").mkString("\n")
      val files = Vector("src/main/a/First.scala", "src/main/b/Second.scala", "src/test/b/SecondSpec.scala").map(_ -> text)
      When("its place is resolved")
      _for_all(Gen.oneOf(files.map(_._1)), Gen.choose(0, 3), Gen.choose(1, 50)) { (path, directories, line) =>
        val name = path.split('/').takeRight(directories + 1).mkString("/")
        val found = GoalPhaseBoundedContext.reviewFindingRanges(files, Vector(s"The check in $name:$line is missing."), 0)
        Then("the range is that line of that file")
        found.map(_.map(range => (range.path, range.firstLine, range.lastLine))) shouldBe Some(Vector((path, line, line)))
      }
    }

    "stay open when two files match, no owned file matches or the line does not exist" in {
      Given("two owned files with the same name")
      val files = Vector("src/a/Same.scala" -> "one\ntwo", "src/b/Same.scala" -> "one\ntwo", "src/b/Other.scala" -> "one")
      def _resolve_(finding: String) = GoalPhaseBoundedContext.reviewFindingRanges(files, Vector(finding), 0)
      When("findings name them")
      Then("no scope is guessed")
      _resolve_("Same.scala:1 is wrong") shouldBe None
      _resolve_("Unknown.scala:1 is wrong") shouldBe None
      _resolve_("Other.scala:9 is wrong") shouldBe None
      _resolve_("Same.scala:1 and Other.scala:1 are wrong") shouldBe None
      _resolve_("b/Same.scala:2 is wrong").map(_.map(_.path)) shouldBe Some(Vector("src/b/Same.scala"))
    }
  }

  "An unavailable reference of delegated work" should {
    import BoundedWorkIncludedAi.ReferenceState
    "be out of scope, stale or absent by its identity and revision" in {
      _for_all(Gen.choose(1L, 50L), Gen.choose(-3L, 60L)) { (current, asked) =>
        Given("a Session at some revision and a reference to one of its checkpoints")
        val reference = ContextReference("s-1:standalone-state:" + asked, "1")
        When("the reference gave no context")
        val state = BoundedWorkIncludedAi.unresolvedReference("s-1", current, reference, evidence = true)
        Then("a revision outside the Session is stale, and a known one has nothing retained")
        state shouldBe (if (asked > 0 && asked <= current) ReferenceState.Absent else ReferenceState.Stale)
        BoundedWorkIncludedAi.unresolvedReference("s-1", current, reference.copy(revision = "2"), evidence = true) shouldBe ReferenceState.Stale
      }
    }

    "be out of scope when the runtime has no reader for it" in {
      Given("a document of another chat, as an accepted reference and as a source")
      val reference = ContextReference("https://example.invalid/request.md", "1")
      When("each is classified")
      val states = Vector(true, false).map(BoundedWorkIncludedAi.unresolvedReference("s-1", 3L, reference, _))
      Then("both are out of scope, which Phase 38 delivers")
      states.distinct shouldBe Vector(ReferenceState.OutOfScope)
    }

    "tell a missing file from an unreadable and a stale one" in {
      Given("a missing resource and a refused read")
      val missing = _conclusion(Consequence.operationNotFound[Unit]("request.md"))
      val refused = _conclusion(Consequence.stateConflict("read refused"))
      When("each failure is classified")
      val states = Vector(BoundedWorkIncludedAi.failedReference(missing, stale = false),
        BoundedWorkIncludedAi.failedReference(refused, stale = false), BoundedWorkIncludedAi.failedReference(missing, stale = true))
      Then("each has its own state")
      states shouldBe Vector(ReferenceState.Absent, ReferenceState.Unreadable, ReferenceState.Stale)
    }

    "be kept with the attempt, while an attempt without them keeps its form" in {
      Given("a repair that was not sent because two references gave no context")
      val input = StandaloneFixExecution.Input("repository", "request", "objective", Vector("a.scala"), Vector("compile"),
        Vector("condition"), Vector.empty, true)
      val boundary = BoundedWorkIncludedAi.Boundary("s-1", input, "Repair", "delegate-task", "/root", "main", "head",
        Some("tree"), 1L, 3L, None, None, Vector.empty)
      val gaps = Vector(ReferenceState.Absent, ReferenceState.OutOfScope).zipWithIndex.map((state, n) =>
        BoundedWorkIncludedAi.ReferenceGap(ContextReference("reference-" + n, "1"), state))
      val plain = BoundedWorkIncludedAi.Attempt(boundary, BoundedWorkIncludedAi.Status.NoSend,
        BoundedWorkIncludedAi.Reason.ReferenceContextUnavailable)
      val attempt = plain.copy(referenceGaps = Some(gaps))
      When("both are written and read again")
      val written = attempt.asJson
      Then("the states return, and the earlier form has no new field")
      written.as[BoundedWorkIncludedAi.Attempt] shouldBe Right(attempt)
      written.noSpaces should include ("out-of-scope")
      plain.asJson.asObject.exists(_.contains("referenceGaps")) shouldBe false
      plain.asJson.as[BoundedWorkIncludedAi.Attempt] shouldBe Right(plain)
    }
  }

  private def _conclusion(value: Consequence[Unit]): org.goldenport.Conclusion = value match {
    case Consequence.Failure(conclusion) => conclusion
    case Consequence.Success(_) => fail("Expected a failure")
  }
}
