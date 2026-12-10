/**
 * @since   Dec. 10, 2026
 * @version Dec. 10, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.record.Record
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeRun as F

/** Step design uses the same native intent/result and attributed dispatch as
  * Phase design. Its applicability is a projection, not a whole-Plan revision:
  * an unrelated future edit does not invalidate a still applicable decision.
  * No design or preferred model grants an execution or allowance capability.
  */
private[smworkflow] object GoalPhaseStepStrategy {
  final case class Binding(session: String, planIdentity: String, step: O.Step,
    base: O.Snapshot, predecessors: Vector[O.ClosedStep],
    phaseSteps: Vector[GoalPhaseStrategy.Step], criteria: Json,
    integration: Vector[String])
  final case class Design(sourceAnchors: Vector[String], invariants: Vector[String],
    approach: Vector[String], expectedBehavior: Vector[String], evidenceNeeds: Vector[String],
    testTargets: Vector[String], reviewQuestions: Vector[String], repairPolicy: String)
  given Encoder[Binding] = deriveEncoder
  given Decoder[Binding] = deriveDecoder
  given Encoder[Design] = deriveEncoder
  given Decoder[Design] = deriveDecoder

  private def text(value: String): Boolean = value != null && value.trim.nonEmpty
  private def texts(values: Vector[String]): Boolean = values != null && values.nonEmpty && values.forall(text)

  def bindingC(state: O.State, phase: GoalPhaseStrategy.Attempt): Consequence[Binding] = for {
    _ <- if (state.stage == O.Stage.Implementation && state.cursor < state.plan.steps.size &&
      state.completed.map(_.step) == state.plan.steps.take(state.cursor).map(_.identity) &&
      O.acceptedPredecessorsValid(state) && GoalPhaseStrategy.adopted(phase,
        GoalPhaseStrategy.Binding(phase.binding.session, state.plan, state.base))) Consequence.unit
      else F.invalid("Step strategy requires its adopted Phase and legitimately accepted ordered predecessors")
    design <- phase.design.map(Consequence.success).getOrElse(F.invalid("Adopted Phase design is absent"))
    step = state.plan.steps(state.cursor)
    // All earlier accepted outputs can affect the durable base, including a
    // predecessor not named as a direct dependency. Keep the actual receipts.
    relevant = (state.completed.map(_.step) :+ step.identity).toSet
    result = Binding(phase.binding.session, state.plan.identity, step, state.candidateBase,
      state.completed, design.steps.filter(s => relevant(s.identity)),
      state.plan.effectiveAcceptance.map(_.asJson).orElse(state.plan.acceptance.map(_.asJson)).getOrElse(Json.Null),
      design.integration)
  } yield result

  def validateC(binding: Binding, design: Design): Consequence[Unit] = {
    val valid = binding != null && binding.step != null && text(binding.session) && text(binding.planIdentity) &&
      binding.base != null && Vector(binding.base.head, binding.base.tree).forall(v => v != null &&
        v.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) && binding.predecessors != null &&
      binding.predecessors.forall(O.validStepAcceptance) && design != null &&
      texts(design.sourceAnchors) && design.sourceAnchors.forall(binding.step.ownedPaths.contains) &&
      texts(design.invariants) && texts(design.approach) && texts(design.expectedBehavior) &&
      texts(design.evidenceNeeds) && design.testTargets == binding.step.checks &&
      texts(design.reviewQuestions) && text(design.repairPolicy)
    if (valid) Consequence.unit else F.invalid("Step strategy crosses its scope, mandatory checks or typed guidance contract")
  }

  def requestedDesigner(binding: Binding): String = binding.step.workClassification match {
    case Some(assignment) if assignment.implementation.complexity != GoalPhaseWorkClassification.Complexity.COMPLEX &&
        !assignment.implementation.taxonomy.exists(t =>
          t.reasoningDifficulty == GoalPhaseWorkClassification.ReasoningDifficulty.DIFFICULT ||
          t.reasoningDifficulty == GoalPhaseWorkClassification.ReasoningDifficulty.UNKNOWN ||
          t.changeScope == GoalPhaseWorkClassification.ChangeScope.CROSS_BOUNDARY ||
          t.quality == GoalPhaseWorkClassification.Quality.ARCHITECTURAL) => "gpt-6-sol"
    case _ => "gpt-6-astra" // absent classification is uncertainty, not evidence of routine work
  }
  def selectionReason(binding: Binding): String = if (requestedDesigner(binding) == "gpt-6-sol")
    "Recognized bounded implementation classification" else "Complex or unclassified implementation decisions"

  private val string = Record.dataAuto("type" -> "string")
  private val strings = Record.dataAuto("type" -> "array", "items" -> string)
  val schema: Record = {
    val fields = Vector("sourceAnchors", "invariants", "approach", "expectedBehavior", "evidenceNeeds",
      "testTargets", "reviewQuestions").map(_ -> strings) :+ ("repairPolicy" -> string)
    Record.dataAuto("type" -> "object", "additionalProperties" -> false,
      "required" -> fields.map(_._1), "properties" -> Record.dataAuto(fields*))
  }

  def adopted(value: GoalPhaseStrategy.Attempt, binding: Binding): Boolean =
    value.stepBinding.contains(binding) && value.disposition == "adopted" && value.design.isEmpty &&
      value.stepDesign.exists(validateC(binding, _).isSuccess) && GoalPhaseStrategy.attributed(value)

  /** Only a validated, current decision is consumed at the issuance boundary.
    * The adopted purpose remains first; guidance never changes owned authority.
    */
  def guidance(value: GoalPhaseStrategy.Attempt, binding: Binding): Option[String] =
    Option.when(adopted(value, binding))(value.stepDesign.get).map(design =>
      "\nStep strategy " + value.request + " (selected " + value.requestedDesigner +
        "; observed " + value.observedDesigner.map(o => o.provider + "/" + o.model).getOrElse("unavailable") +
        "; usage " + value.evidence.getOrElse("ai.usage.input_tokens", "unknown") + "):\n" + design.asJson.noSpaces +
        "\nAccepted predecessor evidence:\n" + binding.predecessors.asJson.noSpaces)
}
