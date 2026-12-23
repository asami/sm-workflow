package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalTaskRelatedDelivery as D
import RepositorySyncNativeMergeValidation as B
import StandaloneFixExecution as S
import StandaloneFixExecution.given
import TaskComposition as C
import WorkflowSbtValidation as Sbt

/** Ordered work units of one Task and the outcome of its related repositories.
  * Results, candidates and check receipts are specification-owned facts.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class TaskCompositionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case other => fail("Composition fixture admission failed: " + other)
  }
  private def _refusal(value: Consequence[?]): String = value match {
    case Consequence.Failure(conclusion) => conclusion.displayMessage
    case other => fail("Expected a refusal: " + other)
  }
  private def _property(prop: Prop): Unit =
    Test.check(Test.Parameters.default.withMinSuccessfulTests(100), prop).passed shouldBe true

  private val _checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, Sbt.Kind.Compile),
    GoalPhaseNativeValidation.Check("focused", 2, Sbt.Kind.TestOnly))
  private def _unit(name: String, dependencies: String*) =
    C.WorkUnit(name, "Implement " + name, Vector("src/" + name + ".scala"), Vector(name + "-holds"), dependencies.toVector)
  private def _input(units: Vector[C.WorkUnit], related: Vector[C.Related] = Vector.empty) = S.Input("sm-workflow", "composed-task",
    "Implement the adopted behavior", Vector("src"), _checks.map(_.identity),
    if (units.isEmpty) Vector("behavior") else units.flatMap(_.conditions).sorted,
    Vector(ContextReference("request", "1")), false, scalaLint = "off", task = Some(S.Task("direct-instruction", Vector.empty)),
    composition = Option.when(units.nonEmpty || related.nonEmpty)(C.Composition(units, related)))
  private def _started(input: S.Input): S.State = _take(S.startC(input, "participant", _checks))
  private def _candidate(step: Int) = S.Candidate("a" * 40, f"$step%040x", Vector("src/file.scala"), "fixture-owned change " + step)
  private def _result(state: S.State, questions: Vector[String] = Vector.empty): S.Result = {
    val due = C.due(state).getOrElse(state.input.conditions)
    S.Result("completed", "Implemented the assigned work", Vector.empty,
      state.input.conditions.map(name => S.Condition(name, due.contains(name), "Assessed for " + name)), questions)
  }
  private def _receipt(check: GoalPhaseNativeValidation.Check, success: Boolean) = B.Receipt(check.identity, "exited",
    Some(if (success) 0 else 1), if (success) "" else "[error] (Compile / compileIncremental) Compilation failed", "",
    Some(Sbt.Facts(check.kind, if (success) Sbt.Outcome.Succeeded else Sbt.Outcome.Failed,
      if (success && check.kind == Sbt.Kind.TestOnly) Some(Sbt.Selection(Vector("fixture.BehaviorSpec"), 1, 2)) else None, None)))
  private def _observed(state: S.State, check: GoalPhaseNativeValidation.Check, success: Boolean = true): S.State =
    _take(S.observedC(_take(S.intentC(state)), _receipt(check, success)))
  private def _submitted(state: S.State, step: Int, questions: Vector[String] = Vector.empty): S.State =
    _take(S.completedC(S.Work("task", step.toString, state.stage, state), _result(state, questions), ContextReference("result-" + step, "1")))
  private def _captured(state: S.State, step: Int): S.State = _take(S.candidateC(state, _candidate(step)))
  private def _checked(state: S.State): S.State = _take(S.assessC(_checks.foldLeft(state)(_observed(_, _))))
  private def _finish(state: S.State, step: Int): S.State = _checked(_captured(_submitted(state, step), step))
  /** One failed compilation and its counted repair before the checks pass. */
  private def _repaired(state: S.State, step: Int): S.State = {
    val failed = _observed(_captured(_submitted(state, step), step), _checks.head, false)
    failed.stage shouldBe "Repair"
    _checked(_captured(_submitted(failed, step + 100), step + 100))
  }
  private def _names(state: S.State): Vector[String] = state.finishedUnits.toVector.flatten.map(_.identity)

  /** Units in a random declared order whose dependencies have no cycle. */
  private val _compositions: Gen[Vector[C.WorkUnit]] = for {
    size <- Gen.choose(2, 7)
    names = (1 to size).map("unit" + _).toVector
    choices <- Gen.listOfN(size * size, Gen.oneOf(true, false))
    units = names.zipWithIndex.map { case (name, index) =>
      _unit(name, names.take(index).zipWithIndex.collect { case (needed, other) if choices(index * size + other) => needed }*)
    }
    positions <- Gen.listOfN(size, Gen.choose(0, 1000))
  } yield units.zip(positions).sortBy(_._2).map(_._1)

  "The order of work units" should {
    "place every unit after its dependencies and otherwise keep the declared order" in {
      Given("any admitted composition")
      When("the Task derives its order")
      Then("each unit occurs once after its dependencies, and independent units keep their positions")
      _property(Prop.forAll(_compositions) { units =>
        val ordered = C.ordered(_input(units)).map(_.identity)
        ordered.sorted == units.map(_.identity).sorted &&
          units.forall(unit => unit.dependencies.forall(name => ordered.indexOf(name) < ordered.indexOf(unit.identity))) &&
          C.ordered(_input(units.map(_.copy(dependencies = Vector.empty)))).map(_.identity) == units.map(_.identity)
      })
    }

    "refuse a composition that does not describe the adopted Task exactly" in {
      Given("one admitted composition of two units and a related repository")
      val units = Vector(_unit("first"), _unit("second", "first"))
      val related = Vector(C.Related("other-repository", "other-request"))
      val valid = _input(units, related)
      S.inputC(valid).isSuccess shouldBe true
      def _with_(changed: Vector[C.WorkUnit], others: Vector[C.Related] = related) =
        valid.copy(composition = Some(C.Composition(changed, others)))
      val first = units.head
      val cases = Vector(
        "composition is empty" -> _with_(Vector.empty, Vector.empty),
        "2 to 16 work units" -> _with_(units.take(1)),
        "2 to 16 work units" -> _with_((1 to 17).map(n => _unit("unit" + n)).toVector),
        "its own identity" -> _with_(Vector(first, units(1).copy(identity = "first"))),
        "outside the owned paths" -> _with_(Vector(first.copy(ownedPaths = Vector("docs/other.md")), units(1))),
        "exactly one work unit" -> _with_(Vector(first.copy(conditions = Vector("unknown")), units(1))),
        "exactly one work unit" -> _with_(Vector(first.copy(conditions = units.flatMap(_.conditions)), units(1))),
        "only on other work units" -> _with_(Vector(first.copy(dependencies = Vector("missing")), units(1))),
        "only on other work units" -> _with_(Vector(first.copy(dependencies = Vector("first")), units(1))),
        "form a cycle" -> _with_(Vector(first.copy(dependencies = Vector("second")), units(1))),
        "its own repository identity" -> _with_(units, Vector(C.Related("sm-workflow", "other-request"))),
        "its own repository identity" -> _with_(units, related ++ related),
        "different delivery request identity" -> _with_(units, related :+ C.Related("third-repository", "other-request")),
        "only an ordinary Task" -> valid.copy(task = None))
      cases.foreach { (reason, input) =>
        When("a request violates one rule: " + reason)
        Then("the request is refused before a Session exists")
        _refusal(S.inputC(input)) should include (reason)
      }
    }

    "adopt the public request without a change of its units" in {
      Given("a public Task request with two units and a related repository")
      val reference = NonEmptyVector.one(V.WorkflowArtifactReference("request", "1"))
      def _public_(composition: Option[V.GoalTaskComposition]) = V.GoalTaskInput("sm-workflow", "composed-task", "Implement both parts",
        NonEmptyVector.one("src"), NonEmptyVector.of("compile", "focused"), NonEmptyVector.of("first-holds", "second-holds"), reference,
        false, "code", "off", 10, "direct-instruction", Vector.empty, None, None, composition)
      def _part_(name: String, dependencies: Vector[String]) = V.GoalTaskWorkUnit(name, "Implement " + name,
        NonEmptyVector.one("src/" + name + ".scala"), NonEmptyVector.one(name + "-holds"), dependencies)
      When("the Task adopts it")
      val adopted = _take(S.goalTaskInputC(_public_(Some(V.GoalTaskComposition(
        Vector(_part_("second", Vector("first")), _part_("first", Vector.empty)),
        Vector(V.GoalTaskRelatedRepository("other-repository", "other-request")))))))
      Then("the declared units remain and the dependency decides their order")
      adopted.composition shouldBe Some(C.Composition(Vector(_unit("second", "first"), _unit("first")),
        Vector(C.Related("other-repository", "other-request"))))
      C.ordered(adopted).map(_.identity) shouldBe Vector("first", "second")
      _take(S.goalTaskInputC(_public_(None))).composition shouldBe None
    }
  }

  "The progress of work units" should {
    "check every unit, keep one set of counters and request one integrated review" in {
      Given("any admitted composition in which some units need a repair")
      When("each unit is implemented, checked and retained")
      Then("the units finish in order, the counters never restart and only the last unit leads to the review")
      _property(Prop.forAll(_compositions, Gen.listOfN(2, Gen.choose(0, 6))) { (units, failures) =>
        val order = C.ordered(_input(units))
        val end = order.zipWithIndex.foldLeft(_started(_input(units))) { case (state, (unit, index)) =>
          state.stage shouldBe "Implement"
          C.active(state) shouldBe Some(unit)
          _names(state) shouldBe order.take(index).map(_.identity)
          val next = if (failures.contains(index)) _repaired(state, index + 1) else _finish(state, index + 1)
          next.automaticCount shouldBe failures.distinct.count(_ <= index)
          next.reviewReference shouldBe None
          next.commit shouldBe None
          // A new runtime reads the same frontier from its retained form.
          next.asJson.as[S.State].toOption shouldBe Some(next)
          next
        }
        end.stage == "Review" && C.active(end).isEmpty && _names(end) == order.map(_.identity) &&
          end.finishedUnits.get.map(_.candidateTree).distinct.size == order.size && end.conditionReport.forall(_.satisfied)
      })
    }

    "accept a unit only with its own and the earlier conditions" in {
      Given("the first of two units")
      val state = _started(_input(Vector(_unit("first"), _unit("second", "first"))))
      val valid = _result(state)
      valid.conditions.map(condition => condition.identity -> condition.satisfied) shouldBe
        Vector("first-holds" -> true, "second-holds" -> false)
      def _submit_(result: S.Result) = S.completedC(S.Work("task", "1", "Implement", state), result, ContextReference("result", "1"))
      When("a result leaves its own condition open or claims a later one")
      Then("the result is refused, and the exact result is accepted")
      Vector(false, true).foreach(value =>
        _submit_(valid.copy(conditions = valid.conditions.map(_.copy(satisfied = value)))).isSuccess shouldBe false)
      _submit_(valid).isSuccess shouldBe true
    }

    "stop at an undecided unit and leave the later units unstarted" in {
      Given("a finished first unit and a second unit that needs a decision")
      val second = _finish(_started(_input(Vector(_unit("first"), _unit("second", "first"), _unit("third", "second")))), 1)
      When("the worker reports the open decision")
      val stopped = _take(S.completedC(S.Work("task", "2", "Implement", second),
        _result(second).copy(outcome = "decision-needed", summary = "The meaning of the second unit is open",
          unresolvedQuestions = Vector("Which meaning applies?")), ContextReference("result-2", "1")))
      Then("the Task waits for a person with the first unit retained and no commit")
      stopped.stage shouldBe "Human"
      _names(stopped) shouldBe Vector("first")
      C.active(stopped).map(_.identity) shouldBe Some("second")
      stopped.commit shouldBe None
    }

    "keep a question of an earlier unit open until the integrated review" in {
      Given("a first unit that reports a question")
      val state = _started(_input(Vector(_unit("first"), _unit("second", "first"))))
      val first = _checked(_captured(_submitted(state, 1, Vector("Is the name final?")), 1))
      When("the second unit reports none")
      val reviewed = _finish(first, 2)
      Then("the reviewer still receives the question")
      reviewed.stage shouldBe "Review"
      reviewed.unresolvedQuestions shouldBe Vector("Is the name final?")
    }

    "return a finding of the integrated review to the whole Task" in {
      Given("two finished units under review")
      val units = Vector(_unit("first"), _unit("second", "first"))
      val review = _finish(_finish(_started(_input(units)), 1), 2)
      val finding = _result(review).copy(outcome = "repair", findings = Vector("The first unit misses a boundary"),
        conditions = review.input.conditions.map(name => S.Condition(name, false, "Needs the boundary")))
      When("the reviewer requests a repair")
      val repair = _take(S.completedC(S.Work("task", "9", "Review", review), finding, ContextReference("review", "1")))
      repair.stage shouldBe "Repair"
      val again = _checked(_captured(_submitted(repair, 10), 10))
      Then("no unit restarts and the same review follows the repair")
      again.stage shouldBe "Review"
      again.finishedUnits shouldBe review.finishedUnits
      again.automaticCount shouldBe 1
    }

    "tell the worker its unit and the reviewer the whole Task" in {
      Given("a Task with two units")
      val state = _started(_input(Vector(_unit("second", "first"), _unit("first"))))
      When("work is requested at each frontier")
      val first = C.instruction(state).get
      val second = C.instruction(_finish(state, 1)).get
      val review = C.instruction(_finish(_finish(state, 1), 2)).get
      Then("the request names only the current unit and its due conditions")
      first should include ("Work only on unit 1, first: Implement first")
      first should include ("when they hold: first-holds.")
      second should include ("Work only on unit 2, second")
      second should include ("first-holds, second-holds")
      review should include ("All 2 work units of this Task passed their checks")
      C.packet(state).get._2.hcursor.get[Vector[String]]("dueConditions").toOption shouldBe Some(Vector("first-holds"))
    }
  }

  "An admitted supplemental check in the first unit" should {
    "stay valid while another worker continues with the second unit" in {
      Given("a first unit whose selection lacks a test-only check, and a person who adds it")
      val compile = _checks.take(1)
      val input = _input(Vector(_unit("first"), _unit("second", "first"))).copy(checks = compile.map(_.identity))
      val started = _take(S.startC(input, "participant", compile))
      val passed = _observed(_captured(_submitted(started, 1), 1), compile.head)
      val original = BoundedWorkRuntime.Payload(passed, "/fixture", "main", "a" * 40,
        implementationWorker = Some("first-worker"), implementationWorkers = Some(Vector("first-worker")))
      val extra = GoalTaskValidationContinuation.missing(original)
      extra.map(_.kind) shouldBe Vector(Sbt.Kind.TestOnly)
      val target = GoalTaskValidationContinuation.Target("component", "session", "participant", 8,
        Json.obj("frontier" -> true.asJson), original, extra)
      val direction = GoalTaskValidationContinuation.Direction(target.asJson, "AuthorizeMissingChecks", "Human direction",
        "participant", ContextReference("human", "1"))
      val adopted = original.copy(state = passed.copy(stage = "Validate", selected = compile ++ extra), validationContinuation = Some(direction))
      def _admitted_(payload: BoundedWorkRuntime.Payload) =
        GoalTaskValidationContinuation.retainedC(payload, "component", "session", 20).isSuccess
      _admitted_(adopted) shouldBe true
      When("the added check passes and a different worker submits the second unit")
      val second = _take(S.assessC(_observed(adopted.state, extra.head)))
      _names(second) shouldBe Vector("first")
      val submitted = adopted.copy(state = _submitted(second, 2), implementationWorker = Some("second-worker"),
        implementationWorkers = Some(Vector("first-worker", "second-worker")))
      Then("the Task continues, and a replaced or unknown worker still refuses")
      _admitted_(submitted) shouldBe true
      _admitted_(submitted.copy(implementationWorkers = Some(Vector("second-worker")))) shouldBe false
      _admitted_(submitted.copy(implementationWorker = Some("foreign"))) shouldBe false
      _admitted_(adopted.copy(implementationWorkers = Some(Vector("first-worker", "second-worker")))) shouldBe false
    }
  }

  "A Task without a composition" should {
    "keep its retained form, conditions and instructions" in {
      Given("an ordinary Task")
      val state = _started(_input(Vector.empty))
      When("it is retained and finished")
      val review = _finish(state, 1)
      Then("no composition field appears and the first successful checks lead to the review")
      state.asJson.hcursor.downField("finishedUnits").succeeded shouldBe false
      state.input.asJson.hcursor.downField("composition").succeeded shouldBe false
      state.asJson.as[S.State].toOption shouldBe Some(state)
      review.stage shouldBe "Review"
      review.finishedUnits shouldBe None
      C.instruction(state) shouldBe None
      C.packet(state) shouldBe None
    }

    "refuse a retained frontier that does not match the units" in {
      Given("retained states of a composed and of an ordinary Task")
      val composed = _finish(_started(_input(Vector(_unit("first"), _unit("second", "first")))), 1)
      val finished = composed.finishedUnits.get
      When("a stored frontier names another unit, an empty list or units of a plain Task")
      Then("the stored state is not accepted")
      Vector(composed.copy(finishedUnits = Some(finished.map(_.copy(identity = "second")))),
        composed.copy(finishedUnits = Some(Vector.empty)),
        _started(_input(Vector.empty)).copy(finishedUnits = Some(finished))).foreach(state =>
        state.asJson.as[S.State].isLeft shouldBe true)
    }
  }

  "The outcome of related repositories" should {
    "report a started commit without a recorded result as unconfirmed" in {
      Given("a Task and a destination whose commit has no recorded result")
      val state = _started(_input(Vector.empty))
      When("their outcomes are read")
      Then("neither is reported as ordinary work in progress")
      Vector("CommitIntent", "CommitUnknown").foreach { stage =>
        D.task(state.copy(stage = stage)).status shouldBe D.unconfirmed
        D.related(state.copy(stage = stage)).status shouldBe D.unconfirmed
      }
      D.task(state).status shouldBe D.inprogress
    }

    "be complete only when the Task and every related delivery finished" in {
      Given("any outcomes of the Task and its related repositories")
      val own = Gen.oneOf(D.committed, D.nochange, D.stopped, D.inprogress, D.unconfirmed)
      val others = Gen.nonEmptyListOf(Gen.oneOf(D.delivered, D.committed, D.stopped, D.inprogress, D.unconfirmed, D.notobserved))
      def _outcome_(status: String) =
        D.Outcome(status, "fixture", Option.when(Set(D.committed, D.delivered)(status))("c" * 40))
      When("they are combined")
      Then("an unfinished or unobserved repository never becomes part of a complete outcome")
      _property(Prop.forAll(own, others) { (task, related) =>
        val complete = Set(D.committed, D.nochange)(task) && related.forall(_ == D.delivered)
        val some = (task +: related).exists(Set(D.committed, D.delivered))
        D.overall(_outcome_(task), related.map(_outcome_).toVector) ==
          (if (complete) "complete" else if (some) "partial" else "open")
      })
    }
  }
}
