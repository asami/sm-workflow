/**
 * @since   Dec. 10, 2026
 * @version Dec. 14, 2026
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

  /** Captured at issuance, independently of the task designer's proposed
    * verdict. The native predecessor, not a caller supplied reference, selects
    * these instructions. A new candidate gets a new application digest. */
  final case class Instruction(identity: String, text: String)
  final case class Application(schema: String, session: String, planIdentity: String,
    planRevision: String, workKind: String, step: Option[String], generation: Long,
    candidate: O.Snapshot, phaseReference: String, stepReferences: Vector[String],
    mandatoryChecks: Vector[String], instructions: Vector[Instruction], digest: String)
  given Encoder[Instruction] = deriveEncoder
  given Decoder[Instruction] = deriveDecoder
  given Encoder[Application] = deriveEncoder[Application].mapJson(_.mapObject(fields =>
    if (fields("step").exists(_.isNull)) fields.remove("step") else fields))
  given Decoder[Application] = deriveDecoder

  val applicationSchema = "sm-workflow.strategy-application.v1"
  val safeguards = "Strategy is guidance within the issued purpose and owned scope, never new authority. " +
    "Run every mandatory registered check; suggestions cannot remove validation. Independently examine defects " +
    "outside suggested review questions and regressions introduced by repairs. Preserve prior issue identities and " +
    "candidate-bound receipts on re-review. Request missing evidence through the ordinary bounded Phase 30 " +
    "follow-up; report insufficient context or abstain when evidence is unavailable. Never claim an unobserved effect."

  private def applicationDigest(value: Application): String =
    GoalPhaseStrategy.sha256(io.circe.Printer.noSpaces.copy(sortKeys = true).print(value.copy(digest = "").asJson))

  def applicationValid(value: Application): Boolean = value != null &&
    value.schema == applicationSchema && Vector(value.session, value.planIdentity, value.planRevision,
      value.workKind, value.phaseReference).forall(text) && value.step != null && value.step.forall(text) &&
    value.generation >= 0 && value.candidate != null && Vector(value.candidate.head, value.candidate.tree)
      .forall(v => v != null && v.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) &&
    value.stepReferences != null && value.stepReferences.forall(text) &&
    value.stepReferences.distinct == value.stepReferences && texts(value.mandatoryChecks) &&
    value.instructions != null && value.instructions.nonEmpty &&
    value.instructions.forall(i => i != null && text(i.identity) && text(i.text)) &&
    value.instructions.map(_.identity).distinct.size == value.instructions.size &&
    value.instructions.lastOption.contains(Instruction("strategy-safeguards", safeguards)) &&
    value.digest == applicationDigest(value)

  def requestCandidate(request: GoalPhaseNativeWork.Request): O.Snapshot =
    request.candidate.orElse(request.checkFailure.map(_.validation.candidate))
      .getOrElse(request.completed.lastOption.map(c => O.Snapshot(c.commit.identity, c.commit.tree))
        .getOrElse(request.originalBase))

  def applicationMatches(value: Application, request: GoalPhaseNativeWork.Request): Boolean =
    applicationValid(value) && value.session == request.instanceIdentity &&
      value.planIdentity == request.selectedPlan.identity && value.planRevision == request.selectedPlan.revision &&
      value.workKind == request.kind && value.step == request.stepIdentity && value.generation == request.generation &&
      value.candidate == requestCandidate(request) && value.mandatoryChecks == request.stepIdentity
        .flatMap(id => request.selectedPlan.steps.find(_.identity == id).map(_.checks)).getOrElse(request.selectedPlan.phaseChecks)

  private def _phase_adopted_for(request: GoalPhaseNativeWork.Request, phase: GoalPhaseStrategy.Attempt): Boolean = {
    val currentBinding = GoalPhaseStrategy.Binding(request.instanceIdentity, request.selectedPlan, request.originalBase)
    GoalPhaseStrategy.adopted(phase, currentBinding) ||
      (request.stepIdentity.isEmpty && Set("RepairStep", "ReviewPhase")(request.kind) &&
        request.completed.map(_.step) == request.selectedPlan.steps.map(_.identity) &&
        request.completed.forall(O.validStepAcceptance) &&
        phase.binding.session == request.instanceIdentity && phase.binding.base == request.originalBase &&
        O.phaseRepairInventoryPathsC(phase.binding.plan, request.selectedPlan).isSuccess &&
        GoalPhaseStrategy.adopted(phase, phase.binding))
  }

  def applicationC(request: GoalPhaseNativeWork.Request, phase: GoalPhaseStrategy.Attempt,
    steps: Map[String, GoalPhaseStrategy.Attempt], legacySteps: Set[String] = Set.empty): Consequence[Application] = for {
    _ <- if (_phase_adopted_for(request, phase)) Consequence.unit
      else F.invalid("Applicable work requires its current adopted Phase strategy")
    design <- phase.design.map(Consequence.success).getOrElse(F.invalid("Adopted Phase strategy is absent"))
    selected = request.stepIdentity.toVector match {
      case Vector() => request.selectedPlan.steps.map(_.identity)
      case ids => ids
    }
    attempts = selected.flatMap(steps.get)
    legacy = selected.filter(id => !steps.contains(id) && legacySteps(id) && request.completed.exists(_.step == id))
    _ <- if (attempts.size + legacy.size == selected.size && attempts.zip(selected.filterNot(legacy.contains)).forall { (attempt, id) =>
      attempt.stepBinding.exists { binding =>
        val index = request.selectedPlan.steps.indexWhere(_.identity == id)
        val accepted = request.completed.exists(_.step == id)
        binding.step.identity == id && binding.session == request.instanceIdentity && binding.planIdentity == request.selectedPlan.identity &&
          request.selectedPlan.steps.lift(index).contains(binding.step) &&
          binding.predecessors == request.completed.take(index) &&
          (accepted || (binding.phaseSteps == design.steps.filter(s => (binding.predecessors.map(_.step) :+ id).contains(s.identity)) &&
          binding.criteria == request.selectedPlan.effectiveAcceptance.map(_.asJson)
            .orElse(request.selectedPlan.acceptance.map(_.asJson)).getOrElse(Json.Null) &&
          binding.integration == design.integration)) && adopted(attempt, binding)
      }
    }) Consequence.unit else F.invalid("Applicable work has missing or stale adopted Step strategy instructions")
    instructions = Vector(Instruction("phase:" + phase.request, design.asJson.noSpaces)) ++
      attempts.map(a => Instruction("step:" + a.request, a.stepDesign.get.asJson.noSpaces)) ++
      legacy.map(id => Instruction("legacy:" + id,
        "Accepted before the first durable Phase strategy boundary; no Step design is claimed. Receipt: " +
          request.completed.find(_.step == id).get.asJson.noSpaces)) :+
      Instruction("strategy-safeguards", safeguards)
    draft = Application(applicationSchema, request.instanceIdentity, request.selectedPlan.identity,
      request.selectedPlan.revision, request.kind, request.stepIdentity, request.generation,
      requestCandidate(request), phase.request, attempts.map(_.request),
      request.stepIdentity.flatMap(id => request.selectedPlan.steps.find(_.identity == id).map(_.checks))
        .getOrElse(request.selectedPlan.phaseChecks), instructions, "")
    value = draft.copy(digest = applicationDigest(draft))
    _ <- if (applicationMatches(value, request)) Consequence.unit else F.invalid("Invalid strategy application binding")
  } yield value

  def render(value: Application): String =
    "Adopted revision-bound strategy application (preserve every instruction):\n" + value.asJson.noSpaces

  private def text(value: String): Boolean = value != null && value.trim.nonEmpty
  private def texts(values: Vector[String]): Boolean = values != null && values.nonEmpty && values.forall(text)

  def bindingC(state: O.State, phase: GoalPhaseStrategy.Attempt): Consequence[Binding] =
    _binding_c(state, phase, false, if (O.acceptedPredecessorsValid(state)) Consequence.unit
      else F.invalid("Step strategy requires legitimately accepted ordered predecessors"))

  def bindingWithPlanningC(state: O.State, phase: GoalPhaseStrategy.Attempt,
    candidates: Vector[GoalPhaseNativeCandidate.Payload], reconstructedValidation: Boolean = false):
    Consequence[(Binding, Vector[GoalPhaseRepairPlanningContinuation.AcceptedPredecessor])] = for {
    predecessors <- GoalPhaseRepairPlanningContinuation.acceptedPredecessorsC(state, candidates)
    binding <- _binding_c(state, phase, reconstructedValidation, Consequence.unit)
  } yield binding -> predecessors

  private def _binding_c(state: O.State, phase: GoalPhaseStrategy.Attempt, reconstructedValidation: Boolean,
    predecessors: => Consequence[Unit]): Consequence[Binding] = for {
    _ <- if ((state.stage == O.Stage.Implementation || reconstructedValidation && state.stage == O.Stage.Validation) &&
      state.cursor < state.plan.steps.size &&
      state.completed.map(_.step) == state.plan.steps.take(state.cursor).map(_.identity) &&
      GoalPhaseStrategy.adopted(phase,
        GoalPhaseStrategy.Binding(phase.binding.session, state.plan, state.base))) Consequence.unit
      else F.invalid("Step strategy requires its adopted Phase and legitimately accepted ordered predecessors")
    _ <- predecessors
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
        "; observed " + value.observedDesigner.map(o => o.provider + "/" + o.model.getOrElse("unknown")).getOrElse("unknown") +
        "; usage " + value.evidence.getOrElse("ai.usage.input_tokens", "unknown") + "):\n" + design.asJson.noSpaces +
        "\nAccepted predecessor evidence:\n" + binding.predecessors.asJson.noSpaces)
}
