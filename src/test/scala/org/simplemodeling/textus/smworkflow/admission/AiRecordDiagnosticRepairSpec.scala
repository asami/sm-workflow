package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import AiRecordDiagnosticRepair.{Context, Material}
import AiRecordDiagnosticService.Target

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class AiRecordDiagnosticRepairSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _targets = Vector(Target.DailyOneMillion, Target.DailyTenMillion, Target.Prepaid)
  private val _context = Context("S1", Vector(Material("Contract", "ALLOWLISTED-CONTRACT"),
    Material("Another", "UNREQUESTED-CONTENT")))
  private val _patch = _reply("patch", Some("S1"), Some("    else None"))
  private val _need = _reply("need_context", needed = Vector("Contract"))

  private def _reply(status: String, editid: Option[String] = None, replacement: Option[String] = None,
      needed: Vector[String] = Vector.empty): Json =
    Json.obj("status" -> Json.fromString(status), "edit_id" -> editid.fold(Json.Null)(Json.fromString),
      "replacement" -> replacement.fold(Json.Null)(Json.fromString),
      "needed" -> Json.fromValues(needed.map(Json.fromString)), "reason" -> Json.fromString("Fixture response"))

  private def _round(target: Target, output: Json, state: String = "api-completed"): Json = {
    val group = target.dailyPool.fold(Json.Null)(Json.fromString)
    Json.obj("target" -> Json.fromString(target.wire), "disposition" -> Json.fromString(state),
      "provider" -> Json.fromString(if (target == Target.Local) "ollama" else "openai"),
      "reservationBasis" -> (if (target == Target.Prepaid) Json.fromString("provider-prepaid-balance")
        else target.dailyPool.fold(Json.Null)(_ => Json.fromString("verified-daily-reservation"))),
      "modelGroup" -> group, "output" -> output,
      "attempts" -> Json.arr(Json.obj("disposition" -> Json.fromString("completed"),
        "modelGroup" -> group, "route" -> target.route.fold(Json.Null)(Json.fromString))))
  }

  "A structured AI repair diagnostic" should {
    "send only requested material in one second round on each of the original three routes" in {
      Given("one approved contract and one unrequested document")
      for (target <- _targets) {
        var sent = Vector.empty[(Target, String)]
        When("the first round asks for the contract and the next returns S1")
        val result = AiRecordDiagnosticRepair.runC(target, "Original prompt and S1", _context, 8192) { (route, text) =>
          sent :+= route -> text
          Consequence.success(_round(route, if (sent.size == 1) _need else _patch))
        }.toOption.get
        Then("the two calls use the exact same target and only the approved requested text is added")
        sent.map(_._1) shouldBe Vector(target, target)
        sent.head._2 should not include "ALLOWLISTED-CONTRACT"
        sent.last._2 should startWith (sent.head._2)
        sent.last._2 should include ("ALLOWLISTED-CONTRACT")
        sent.last._2 should not include "UNREQUESTED-CONTENT"
        result.hcursor.downField("output").get[String]("edit_id").toOption shouldBe Some("S1")
        result.hcursor.get[Vector[Json]]("rounds").toOption.map(_.size) shouldBe Some(2)
      }
    }

    "pin the resolved cloud group after normal and keep the second need_context as evidence for defer" in {
      Given("normal routing admitted a result from the ten-million-token group")
      var sent = Vector.empty[Target]
      When("the provider requests context on both rounds")
      val result = AiRecordDiagnosticRepair.runC(Target.Normal, "Original prompt", _context, 8192) { (route, _) =>
        sent :+= route
        Consequence.success(_round(Target.DailyTenMillion, _need))
      }.toOption.get
      Then("the resolved group is used once more and there is no third request")
      sent shouldBe Vector(Target.Normal, Target.DailyTenMillion)
      result.hcursor.downField("output").get[String]("status").toOption shouldBe Some("defer")
      result.hcursor.get[String]("followUpReason").toOption shouldBe Some("context-still-insufficient")
      val rounds = result.hcursor.get[Vector[Json]]("rounds").toOption.get
      rounds.last.hcursor.downField("output").get[String]("status").toOption shouldBe Some("need_context")
    }

    "refuse unapproved material, a mismatched or local route, and a changed edit ID without another call" in {
      Given("responses outside the admitted edit or provider boundaries")
      val refusals = Vector(
        (Target.Prepaid, _round(Target.Prepaid, _reply("need_context", needed = Vector("Contract", "Unapproved"))),
          "requested-context-not-approved"),
        (Target.DailyOneMillion, _round(Target.DailyTenMillion, _need), "no-eligible-followup-route"),
        (Target.Normal, _round(Target.Local, _need), "no-eligible-followup-route"),
        (Target.Prepaid, _round(Target.Prepaid, _reply("patch", Some("S2"), Some("other"))), "invalid-repair-response")
      )
      When("each response is admitted")
      for ((target, first, reason) <- refusals) {
        var calls = 0
        val result = AiRecordDiagnosticRepair.runC(target, "Original prompt", _context, 8192) { (_, _) =>
          calls += 1
          Consequence.success(first)
        }.toOption.get
        Then("the effective reply is defer and exactly one provider response is preserved")
        calls shouldBe 1
        result.hcursor.downField("output").get[String]("status").toOption shouldBe Some("defer")
        result.hcursor.get[String]("followUpReason").toOption shouldBe Some(reason)
        result.hcursor.get[Vector[Json]]("rounds").toOption shouldBe Some(Vector(first))
      }
    }

    "leave an uncertain round uncertain and refuse context whose UTF-8 bytes exceed the bound" in {
      Given("an unresolved provider result and a multibyte approved document")
      val target = Target.Prepaid
      val uncertain = _round(target, _need, state = "api-uncertain")
      val oversized = Context("S1", Vector(Material("Contract", "日" * 410)))
      var calls = 0
      When("the original result is uncertain or the selected material exceeds the remaining bytes")
      val first = AiRecordDiagnosticRepair.runC(target, "Original prompt", _context, 8192) { (_, _) =>
        calls += 1
        Consequence.success(uncertain)
      }.toOption.get
      val second = AiRecordDiagnosticRepair.runC(target, "Original prompt", oversized, 1024) { (_, _) =>
        calls += 1
        Consequence.success(_round(target, _need))
      }.toOption.get
      Then("neither case sends any follow-up")
      calls shouldBe 2
      first.hcursor.get[String]("disposition").toOption shouldBe Some("api-uncertain")
      second.hcursor.get[String]("followUpReason").toOption shouldBe Some("requested-context-exceeds-input-limit")
    }

    "read only finite uniquely identified inline evidence" in {
      Given("valid inline evidence and a duplicate alternative")
      val material = Record.dataAuto("id" -> "Contract", "text" -> "scope")
      When("the repair contract is read")
      val valid = AiRecordDiagnosticRepair.readC(Record.dataAuto("editId" -> "S1", "documents" -> Vector(material)))
      val invalid = AiRecordDiagnosticRepair.readC(
        Record.dataAuto("editId" -> "S1", "documents" -> Vector(material, material)))
      Then("exactly the declared inline contents are admitted")
      valid.toOption shouldBe Some(Context("S1", Vector(Material("Contract", "scope"))))
      invalid.isSuccess shouldBe false
    }

    "retain the completed round when the follow-up returns a typed error" in {
      Given("a completed daily response and a second-round preparation error")
      val target = Target.DailyOneMillion
      val first = _round(target, _need).mapObject(_.add("requestId", Json.fromString("first"))
        .add("workKind", Json.fromString("program-repair")).add("totalTokens", Json.fromInt(42)))
      val configuration = Consequence.configurationInvalid[Unit]("textus.ai.bounded-task.openai-daily-local-policy").conclusion
      val preparation = Consequence.operationIllegal[Unit]("ai.task.generic.preparation", "Fixture preparation").conclusion
      val notsent = Consequence.operationIllegal[Unit](WorkflowAiDispatch.preparationNoSendCode, "Fixture known no-send").conclusion
      val dispatch = Consequence.operationIllegal[Unit]("ai.task.dispatch", "Fixture typed dispatch").conclusion
      val adapter = Consequence.operationIllegal[Unit]("ai.dispatch.adapter", "Fixture adaptation").conclusion

      When("typed failures with and without a no-send attestation are returned")
      val cases = Vector((configuration ++ preparation ++ notsent ++ dispatch ++ adapter) -> "not-dispatched",
        (configuration ++ dispatch ++ adapter) -> "unconfirmed")
      for ((cause, effect) <- cases) {
        var calls = Vector.empty[Target]
        val result = AiRecordDiagnosticRepair.runC(target, "Original prompt", _context, 8192) { (route, _) =>
          calls :+= route
          if (calls.size == 1) Consequence.success(first) else Consequence.Failure(cause)
        }.toOption.get.hcursor

        Then("the first round is preserved and the error reports whether no-send was established")
        result.get[String]("disposition").toOption shouldBe Some("followup-error")
        result.get[String]("requestId").toOption shouldBe Some("first")
        result.get[String]("workKind").toOption shouldBe Some("program-repair")
        result.downField("output").focus shouldBe Some(Json.Null)
        result.get[Vector[Json]]("rounds").toOption shouldBe Some(Vector(first))
        result.downField("followUpError").get[String]("dispatchEffect").toOption shouldBe Some(effect)
        calls shouldBe Vector(target, target)
      }
    }
  }
}
