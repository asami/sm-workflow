package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowEvidenceForm as F

/** The shared evidence form, used through an adapter for a small invented language.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowEvidenceFormSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _candidate = F.Candidate("ledger-books", "tree-1")
  private val _older = F.Candidate("ledger-books", "tree-0")
  private val _source = "books/january.ledger"
  private val _lines = Vector("account cash", "account rent", "move 10 cash rnt")

  private def _item(identity: String, serves: String, fact: F.Fact, origin: F.Origin = F.Origin.ToolFact,
    candidate: F.Candidate = _candidate): F.Item = F.Item(identity, Vector(serves), origin, candidate, fact)
  private def _place(line: Int, first: Int, last: Int): F.Location = F.Location(_source,
    Some(F.Range(line, line, Some(F.Columns(first, last, F.ColumnUnit.CodePoint)))))

  /** Ledger is a plain-text language of accounts and moves. It has no compiler
    * protocol and no class or package. */
  private object LedgerAdapter {
    private val _edit = F.Edit(_place(3, 14, 16), "rnt", "rent")
    val build: F.BuildProvider = request => F.Answer.Complete(request.requirements.map(r =>
      _item("balance-" + r.identity, r.identity, F.Fact.TestFailure("balance", "january", "every move names an account",
        Some(_place(3, 14, 16)), "unknown account", Some("rent"), Some("rnt")))))
    val diagnostic: F.DiagnosticProvider = request => F.Answer.Complete(request.requirements.map(r =>
      _item("unknown-" + r.identity, r.identity, F.Fact.Diagnostic(F.DiagnosticKind.Static, F.Severity.Error,
        Some("L2"), "unknown account rnt", Some(_place(3, 14, 16)), Vector(F.Related(_place(2, 9, 12), "similar name"))))
        .copy(extension = Some(F.Extension("ledger", Json.obj("page" -> Json.fromInt(4)))))))
    val semantic: F.SemanticProvider = request => F.Answer.Complete(request.requirements.map(r =>
      _item("account-" + r.identity, r.identity, F.Fact.Symbol("rent",
        F.LanguageText("ledger", "account rent"), Some(_place(2, 9, 12))))))
    val codeAction: F.CodeActionProvider = request => F.Answer.Complete(request.requirements.map(r =>
      _item("rename-" + r.identity, r.identity, F.Fact.Action("Use rent", Vector(_edit)), F.Origin.ToolSuggestion)))
    val rewrite: F.RewriteProvider = request => F.Answer.Complete(request.requirements.map(r =>
      _item("spelling-" + r.identity, r.identity, F.Fact.Rewrite("near-account", Vector(_edit)))))
    val all: Vector[F.Provider] = Vector(build, diagnostic, semantic, codeAction, rewrite)
  }

  private def _request(roles: Vector[F.Role], task: F.TaskKind = F.TaskKind.FailedTest): F.Request =
    F.Request(task, _candidate, Vector(F.Requirement("move-3", "The third move names an account", roles)))
  private def _answers(request: F.Request, providers: Vector[F.Provider]): Vector[(F.Role, F.Answer)] =
    providers.map(p => p.role -> p.answer(request))
  private def _excerpt(first: Int, last: Int, text: String): F.Item = _item("lines-" + first + "-" + last, "move-3",
    F.Fact.Excerpt(F.Location(_source, Some(F.Range(first, last))), F.LanguageText("ledger", text)))

  "The workflow evidence form" should {
    "let each provider role be enabled on its own" in {
      Given("a requirement that every role could answer and any subset of the synthetic providers")
      val request = _request(F.Role.values.toVector)
      val property = Prop.forAll(Gen.someOf(LedgerAdapter.all)) { selected =>
        F.collect(request, _answers(request, selected.toVector)).exists { collection =>
          val enabled = selected.map(_.role).toSet
          collection.items.flatMap(_.fact.role).toSet == enabled &&
            collection.gaps.flatMap(_.role).toSet == F.Role.values.toSet -- enabled &&
            collection.gaps.forall(_.reason == F.GapReason.Unsupported) &&
            collection.open.isEmpty == (enabled.size == F.Role.values.length)
        }
      }
      When("only the selected providers answer")
      val checked = Test.check(Test.Parameters.default, property)
      Then("their facts are present and every other role is a named gap")
      checked.passed shouldBe true
    }

    "keep unsupported unknown partial stale and empty answers apart" in {
      Given("one answer of each kind for the same requirement")
      val request = _request(Vector(F.Role.Semantic))
      val fact = _answers(request, Vector(LedgerAdapter.semantic)).head._2 match {
        case F.Answer.Complete(items) => items
        case other => fail("unexpected answer " + other)
      }
      val answers = Vector[(F.Answer, F.GapReason, Int)](
        (F.Answer.Unsupported("no symbols in this language"), F.GapReason.Unsupported, 0),
        (F.Answer.Unknown("the tool stopped"), F.GapReason.Unknown, 0),
        (F.Answer.Partial(fact, "accounts of other books"), F.GapReason.Partial, 1),
        (F.Answer.Stale(_older), F.GapReason.Stale, 0),
        (F.Answer.Complete(Vector.empty), F.GapReason.Absent, 0))
      When("each answer is collected")
      val results = answers.map((answer, _, _) => F.collect(request, Vector(F.Role.Semantic -> answer)))
      Then("the requirement stays open with its own reason, and only a partial answer supplies facts")
      results.zip(answers).foreach { case (result, (_, reason, count)) =>
        val collection = result.fold(refusal => fail(refusal.toString), identity)
        collection.gaps.map(_.reason) shouldBe Vector(reason)
        collection.items.size shouldBe count
        collection.open.map(_.identity) shouldBe Vector("move-3")
      }
    }

    "express a review and a failed test with excerpts of the candidate" in {
      Given("a review that needs no provider and a failed test that needs its build result")
      val review = _request(Vector.empty, F.TaskKind.Review)
      val failed = _request(Vector(F.Role.Build))
      When("the same excerpt is added to both")
      val excerpt = _excerpt(1, 3, _lines.mkString("\n"))
      val collections = Vector(F.collect(review, Vector.empty, Vector(excerpt)),
        F.collect(failed, _answers(failed, Vector(LedgerAdapter.build)), Vector(excerpt)))
      Then("both are complete, and the text keeps its language and lines")
      collections.map(_.map(_.gaps)) shouldBe Vector(Right(Vector.empty), Right(Vector.empty))
      collections.foreach { result =>
        val json = io.circe.parser.parse(result.map(F.encode).getOrElse(fail("refused"))).getOrElse(fail("no JSON"))
        val item = json.hcursor.downField("items").values.toVector.flatten
          .find(_.hcursor.get[String]("kind").contains("Excerpt")).getOrElse(fail("no excerpt"))
        item.hcursor.downField("fact").downField("content").get[String]("language") shouldBe Right("ledger")
        item.hcursor.downField("fact").downField("location").get[Vector[Int]]("lines") shouldBe Right(Vector(1, 3))
      }
    }

    "encode the same evidence identically whatever the order of its arrival" in {
      Given("all synthetic answers, excerpts and repeated items")
      val request = _request(F.Role.values.toVector)
      val answers = _answers(request, LedgerAdapter.all)
      val excerpts = _lines.zipWithIndex.map((text, index) => _excerpt(index + 1, index + 1, text))
      val expected = F.collect(request, answers, excerpts).map(F.encode)
      val property = Prop.forAll(Gen.long) { seed =>
        val random = new scala.util.Random(seed)
        val actual = F.collect(request, random.shuffle(answers), random.shuffle(excerpts ++ excerpts.take(2)))
        actual.map(F.encode) == expected &&
          actual.map(F.encodedBytes) == expected.map(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
      }
      When("they arrive in another order or more than once")
      val checked = Test.check(Test.Parameters.default, property)
      Then("the text and its measured size do not change")
      expected.isRight shouldBe true
      checked.passed shouldBe true
    }

    "keep observed facts suggestions and native data distinguishable" in {
      Given("a diagnostic with native data and a proposed action")
      val request = _request(Vector(F.Role.Diagnostic, F.Role.CodeAction))
      When("both are encoded")
      val text = F.collect(request, _answers(request, Vector(LedgerAdapter.diagnostic, LedgerAdapter.codeAction)))
        .map(F.encode).getOrElse(fail("refused"))
      val items = io.circe.parser.parse(text).toOption.flatMap(_.hcursor.downField("items").values).toVector.flatten
      def _origin_(kind: String) = items.find(_.hcursor.get[String]("kind").contains(kind))
        .flatMap(_.hcursor.get[String]("origin").toOption)
      Then("the origin of each stays visible and the native data keeps its owner")
      _origin_("Diagnostic") shouldBe Some("ToolFact")
      _origin_("Action") shouldBe Some("ToolSuggestion")
      items.flatMap(_.hcursor.downField("extension").get[String]("owner").toOption) shouldBe Vector("ledger")
      text should include ("CodePoint")
    }

    "accept a fact only for requirements that name its role" in {
      Given("one requirement for each provider role")
      val roles = F.Role.values.toVector
      val request = F.Request(F.TaskKind.CompilerError, _candidate,
        roles.map(role => F.Requirement(role.toString, "Needs " + role, Vector(role))))
      def _answer_(provider: F.Provider, serves: Vector[F.Role]): (F.Role, F.Answer) = {
        val single = F.Request(request.task, _candidate, Vector(F.Requirement("one", "one", Vector(provider.role))))
        provider.answer(single) match {
          case F.Answer.Complete(items) => provider.role -> F.Answer.Complete(items.map(_.copy(serves = serves.map(_.toString))))
          case other => fail("unexpected answer " + other)
        }
      }
      val property = Prop.forAll(Gen.oneOf(LedgerAdapter.all), Gen.oneOf(roles)) { (provider, other) =>
        val result = F.collect(request, Vector(_answer_(provider, Vector(provider.role, other).distinct)))
        if (other == provider.role) result.exists(_.items.size == 1)
        else result.left.exists { case F.Refusal.UnrequestedRole(_) => true; case _ => false }
      }
      When("a provider also serves a requirement of another role")
      val checked = Test.check(Test.Parameters.default, property)
      Then("the item is refused, and its own requirement alone is accepted")
      checked.passed shouldBe true
    }

    "refuse evidence that does not belong to the request" in {
      Given("one defective item of each kind")
      val request = _request(Vector(F.Role.Semantic))
      val symbol = new F.Fact.Symbol("rent", F.LanguageText("ledger", "account rent"), None)
      val good = _item("a", "move-3", symbol)
      def _semantic_(items: F.Item*) = F.collect(request, Vector(F.Role.Semantic -> F.Answer.Complete(items.toVector)))
      When("each is collected")
      val results = Vector(
        _semantic_(good.copy(candidate = _older)),
        _semantic_(good.copy(serves = Vector("move-9"))),
        _semantic_(good.copy(fact = F.Fact.Check("balance", F.Verdict.Passed))),
        _semantic_(good, good.copy(fact = symbol.copy(name = "cash"))),
        F.collect(request, Vector.empty, Vector(_excerpt(1, 3, "account cash"))),
        F.collect(request, Vector(F.Role.Semantic -> F.Answer.Complete(Vector(good)),
          F.Role.Semantic -> F.Answer.Unknown("again"))),
        F.collect(request.copy(requirements = request.requirements ++ request.requirements), Vector.empty))
      Then("nothing is merged and each refusal names its cause")
      results shouldBe Vector(Left(F.Refusal.CrossedCandidate("a")), Left(F.Refusal.UnknownRequirement("a")),
        Left(F.Refusal.WrongRole("a")), Left(F.Refusal.ConflictingItem("a")), Left(F.Refusal.InvalidItem("lines-1-3")),
        Left(F.Refusal.DuplicateRole(F.Role.Semantic)), Left(F.Refusal.InvalidRequest))
      And("the correct item alone is accepted")
      _semantic_(good).map(_.gaps) shouldBe Right(Vector.empty)
    }
  }
}
