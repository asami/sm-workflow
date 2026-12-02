package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.configuration.ConfigurationValue

/** Resolve a known configuration gap before selecting another admitted effect.
  * The owner supplies the already available ordinary alternative, if any.
  * @since Dec. 3, 2026
  */
private[smworkflow] object WorkflowConfigurationRecovery {
  enum Mode {
    case Error, Continue
  }

  val key = ComponentParameterKey.optional("sm-workflow.configuration.missing", ComponentParameterDecoder[Mode] {
    case ConfigurationValue.StringValue("error") => Consequence.success(Mode.Error)
    case ConfigurationValue.StringValue("continue") => Consequence.success(Mode.Continue)
    case _ => Consequence.configurationInvalid("sm-workflow.configuration.missing requires error or continue")
  })

  /** Stable labels from the admitting owner. Keep raw diagnostics in their receipt. */
  final case class Missing(operation: String, requirement: String, reason: String)
  final case class Alternative[A](name: String, proceed: () => Consequence[A])

  private[admission] def configuredC(core: ActionCall.Core): Consequence[Mode] =
    core.component.map(_.initializationParameters.resolve(key).map(_.value.getOrElse(Mode.Error)))
      .getOrElse(Consequence.success(Mode.Error))

  def resolveC[A](core: ActionCall.Core, missing: Missing, alternative: Option[Alternative[A]] = None,
    retain: (String, Option[String]) => Unit = (_, _) => ()): Consequence[A] =
    configuredC(core).flatMap(mode => decideC(mode, missing, alternative, retain))

  private[admission] def decideC[A](mode: Mode, missing: Missing, alternative: Option[Alternative[A]],
    retain: (String, Option[String]) => Unit): Consequence[A] = {
    val selected = Option.when(mode == Mode.Continue)(alternative).flatten
    val decision = if (selected.nonEmpty) "continue" else "error"
    val name = selected.map(_.name)
    retain(decision, name)
    report(missing, decision, name)
    selected match {
      case Some(value) => value.proceed()
      case None =>
        val why = if (mode == Mode.Continue) " No admitted workaround is available." else ""
        Consequence.configurationInvalid(s"${missing.operation} requires ${missing.requirement} (${missing.reason}).$why")
    }
  }

  private[admission] def report(missing: Missing, decision: String, alternative: Option[String]): Unit = {
    val event = Json.obj("operation" -> missing.operation.asJson, "requirement" -> missing.requirement.asJson,
      "reason" -> missing.reason.asJson, "decision" -> decision.asJson, "alternative" -> alternative.asJson)
    System.err.println("[sm-workflow-configuration-event] " + event.noSpaces)
  }
}
