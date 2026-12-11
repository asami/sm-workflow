package org.simplemodeling.textus.smworkflow.admission

import io.circe.Codec
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.configuration.ConfigurationValue

/**
 * @since   Dec. 11, 2026
 * @version Dec. 11, 2026
 */
private[smworkflow] object WorkflowCodexLaunch {
  private val _efforts = Set("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")

  final case class Field(source: String, value: Option[String])
  object Field {
    given Codec.AsObject[Field] = Codec.AsObject.from(deriveDecoder[Field],
      deriveEncoder[Field].mapJsonObject(_.filter { case (_, value) => !value.isNull }))
  }

  final case class Selection(model: Field, effort: Field) derives Codec.AsObject {
    def valid: Boolean = _field_valid(model, _model_valid) && _field_valid(effort, _efforts.contains)
  }

  val defaultModel = _key("sm-workflow.default-model", _model_valid)
  val defaultEffort = _key("sm-workflow.default-reasoning-effort", _efforts.contains)

  private def _model_valid(value: String): Boolean =
    value != null && value != "unknown" && value.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")

  private def _field_valid(field: Field, predicate: String => Boolean): Boolean =
    field != null && field.value != null && (field.source match {
      case "work" | "host" => field.value.exists(predicate)
      case "inherited" => field.value.isEmpty
      case _ => false
    })

  private def _key(name: String, valid: String => Boolean): ComponentParameterKey[String] =
    ComponentParameterKey.optional(name, ComponentParameterDecoder[String] {
      case ConfigurationValue.StringValue(value) if valid(value) => Consequence.success(value)
      case _ => Consequence.configurationInvalid(name + " requires a valid Codex launch value")
    })

  def resolve(model: Option[String], effort: Option[String], hostModel: Option[String], hostEffort: Option[String]): Selection = {
    def _field_(work: Option[String], host: Option[String]): Field =
      work.map(value => Field("work", Some(value))).orElse(host.map(value => Field("host", Some(value))))
        .getOrElse(Field("inherited", None))
    val selectedmodel = _field_(model, hostModel)
    val requested = _field_(effort, hostEffort)
    val selectedeffort = if (selectedmodel.value.contains("gpt-6-astra") && requested.value.isEmpty)
      Field("work", Some("medium"))
    else requested
    Selection(selectedmodel, selectedeffort)
  }

  private def _resolve_c(parameters: ComponentInitializationParameters, model: Option[String], effort: Option[String]):
      Consequence[Selection] = for {
    hostModel <- if (model.nonEmpty) Consequence.success(Option.empty[String]) else parameters.resolve(defaultModel).map(_.value)
    hostEffort <- if (effort.nonEmpty) Consequence.success(Option.empty[String]) else parameters.resolve(defaultEffort).map(_.value)
    selected = resolve(model, effort, hostModel, hostEffort)
    _ <- if (selected.valid) Consequence.unit else Consequence.configurationInvalid("Invalid explicit Codex launch preference")
  } yield selected

  def resolveC(core: ActionCall.Core, model: Option[String], effort: Option[String]): Consequence[Selection] =
    core.component.map(component => _resolve_c(component.initializationParameters, model, effort))
      .getOrElse(Consequence.success(resolve(model, effort, None, None)))
}
