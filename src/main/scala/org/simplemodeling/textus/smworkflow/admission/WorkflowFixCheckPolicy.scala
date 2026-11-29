/**
 * @since   Nov. 29, 2026
 * @version Nov. 29, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.configuration.ConfigurationValue

/** Host defaults for FixCheck. Each applicable setting can disable the check. */
private[smworkflow] object WorkflowFixCheckPolicy {
  val global = _boolean_key("sm-workflow.fix-check")
  val phase = _boolean_key("sm-workflow.goal-phase.fix-check-all")
  val step = _boolean_key("sm-workflow.goal-phase.step.fix-check")

  def globalEnabledC(parameters: ComponentInitializationParameters): Consequence[Boolean] =
    parameters.resolve(global).map(_.value.getOrElse(true))

  def globalEnabledC(core: ActionCall.Core): Consequence[Boolean] =
    // Real calls use only trusted Component initialization parameters. Direct fixtures have no Component.
    core.component.map(component => globalEnabledC(component.initializationParameters))
      .getOrElse(Consequence.success(true))

  private def _boolean_key(name: String): ComponentParameterKey[Boolean] =
    ComponentParameterKey.optional(name, ComponentParameterDecoder[Boolean] {
      case ConfigurationValue.BooleanValue(value) => Consequence.success(value)
      case _ => Consequence.configurationInvalid(name + " requires a Boolean host setting")
    })
}
