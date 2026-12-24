/**
 * @since   Dec. 10, 2026
 *  version Dec. 14, 2026
 *  version Dec. 22, 2026
 * @version Dec. 24, 2026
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
    testTargets: Vector[String], reviewQuestions: Vector[String], repairPolicy: String,
    testNotes: Option[Vector[String]] = None)
  given Encoder[Binding] = deriveEncoder
  given Decoder[Binding] = deriveDecoder
  given Encoder.AsObject[Design] = deriveEncoder[Design].mapJsonObject(fields =>
    if (fields("testNotes").contains(Json.Null)) fields.remove("testNotes") else fields)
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

  def applicationValid(value: Application): Boolean = Option(value).exists { application =>
    applicationSchema.equals(application.schema) && Vector(application.session, application.planIdentity,
      application.planRevision, application.workKind, application.phaseReference).forall(text) &&
      Option(application.step).exists(_.forall(text)) && application.generation >= 0 &&
      Option(application.candidate).exists(candidate => _object_id(candidate.head) && _object_id(candidate.tree)) &&
      Option(application.stepReferences).exists { references =>
        references.forall(text) && references.distinct.equals(references)
      } && texts(application.mandatoryChecks) &&
      Option(application.instructions).exists { instructions =>
        val identities: Vector[String] = instructions.flatMap(instruction => Option(instruction).map(_.identity))
        instructions.nonEmpty && instructions.forall(instruction => Option(instruction).exists(item => text(item.identity) && text(item.text))) &&
          identities.distinct.size == instructions.size &&
          instructions.lastOption.contains(Instruction("strategy-safeguards", safeguards))
      } && applicationDigest(application).equals(application.digest)
  }

  private def _object_id(value: String): Boolean =
    Option(value).exists(_.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})"))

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
        _covers_phase_plan(phase.binding.plan, request.selectedPlan) &&
        GoalPhaseStrategy.adopted(phase, phase.binding))
  }

  /** The design stays applicable when the current Plan only appends repair paths
    * or makes adopted Phase conditions optional. Every other change needs a new design.
    */
  private def _covers_phase_plan(designed: O.Plan, current: O.Plan): Boolean = {
    val required = current.copy(acceptance = designed.acceptance, effectiveAcceptance = designed.effectiveAcceptance)
    val inventory = O.phaseRepairInventoryPathsC(designed, required).isSuccess
    if (required == current) inventory
    else {
      val previous = required.copy(revision = designed.revision)
      O.phaseAcceptanceDeferralConditionsC(previous, current).isSuccess && (previous == designed || inventory)
    }
  }

  def applicationC(request: GoalPhaseNativeWork.Request, phase: GoalPhaseStrategy.Attempt,
    steps: Map[String, GoalPhaseStrategy.Attempt], legacySteps: Set[String] = Set.empty,
    toolchainInventoryExtension: Boolean = false): Consequence[Application] = {
    val inventory = toolchainInventoryExtension && Set("ReviewStep", "RepairStep")(request.kind) &&
      request.stepIdentity.exists(id => O.currentInventoryPathsC(phase.binding.plan, request.selectedPlan, id).isSuccess)
    val strategyrequest = if (inventory) request.copy(selectedPlan = phase.binding.plan) else request
    for {
      _ <- if (_phase_adopted_for(strategyrequest, phase)) Consequence.unit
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
          lazy val expected: Vector[GoalPhaseStrategy.Step] = {
            val stepids: Vector[String] = binding.predecessors.map(_.step) :+ id
            design.steps.filter(step => stepids.exists(_.equals(step.identity)))
          }
          binding.step.identity == id && binding.session == request.instanceIdentity && binding.planIdentity == request.selectedPlan.identity &&
            strategyrequest.selectedPlan.steps.lift(index).contains(binding.step) &&
            binding.predecessors == request.completed.take(index) &&
            (accepted || (binding.phaseSteps.equals(expected) &&
            binding.criteria == request.selectedPlan.effectiveAcceptance.map(_.asJson)
              .orElse(request.selectedPlan.acceptance.map(_.asJson)).getOrElse(Json.Null) &&
            binding.integration == design.integration)) && adopted(attempt, binding)
        }
      }) Consequence.unit else F.invalid("Applicable work has missing or stale adopted Step strategy instructions")
      instructions = Vector(Instruction("phase:" + phase.request, design.asJson.noSpaces)) ++
        attempts.flatMap(attempt => attempt.stepDesign.map(design => Instruction("step:" + attempt.request, design.asJson.noSpaces))) ++
        legacy.flatMap(id => request.completed.find(_.step.equals(id)).map(receipt =>
          Instruction("legacy:" + id, "Accepted before the first durable Phase strategy boundary; no Step design is claimed. Receipt: " +
            receipt.asJson.noSpaces))) :+
        Instruction("strategy-safeguards", safeguards)
      draft = Application(applicationSchema, request.instanceIdentity, request.selectedPlan.identity,
        request.selectedPlan.revision, request.kind, request.stepIdentity, request.generation,
        requestCandidate(request), phase.request, attempts.map(_.request),
        request.stepIdentity.flatMap(id => request.selectedPlan.steps.find(_.identity == id).map(_.checks))
          .getOrElse(request.selectedPlan.phaseChecks), instructions, "")
      value = draft.copy(digest = applicationDigest(draft))
      _ <- if (applicationMatches(value, request)) Consequence.unit else F.invalid("Invalid strategy application binding")
    } yield value
  }

  def render(value: Application): String =
    "Adopted revision-bound strategy application (preserve every instruction):\n" + value.asJson.noSpaces

  private def text(value: String): Boolean = Option(value).exists(_.trim.nonEmpty)
  private def texts(values: Vector[String]): Boolean = Option(values).exists(items => items.nonEmpty && items.forall(text))

  def bindingC(state: O.State, phase: GoalPhaseStrategy.Attempt): Consequence[Binding] =
    _binding_c(state, phase, false, if (O.acceptedPredecessorsValid(state)) Consequence.unit
      else F.invalid("Step strategy requires legitimately accepted ordered predecessors"))

  def bindingWithPlanningC(state: O.State, phase: GoalPhaseStrategy.Attempt,
    candidates: Vector[GoalPhaseNativeCandidate.Payload], reconstructedValidation: Boolean = false,
    adoptedRepair: Boolean = false):
    Consequence[(Binding, Vector[GoalPhaseRepairPlanningContinuation.AcceptedPredecessor])] = for {
    predecessors <- GoalPhaseRepairPlanningContinuation.acceptedPredecessorsC(state, candidates)
    binding <- _binding_c(state, phase, reconstructedValidation, Consequence.unit, adoptedRepair)
  } yield binding -> predecessors

  private def _binding_c(state: O.State, phase: GoalPhaseStrategy.Attempt, reconstructedValidation: Boolean,
    predecessors: => Consequence[Unit], adoptedRepair: Boolean = false): Consequence[Binding] = for {
    _ <- if ((state.stage == O.Stage.Implementation || reconstructedValidation && state.stage == O.Stage.Validation ||
      adoptedRepair && state.stage == O.Stage.Repair) &&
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
    relevantsteps: Vector[String] = state.completed.map(_.step) :+ step.identity
    relevant = relevantsteps.toSet
    result = Binding(phase.binding.session, state.plan.identity, step, state.candidateBase,
      state.completed, design.steps.filter(s => relevant(s.identity)),
      state.plan.effectiveAcceptance.map(_.asJson).orElse(state.plan.acceptance.map(_.asJson)).getOrElse(Json.Null),
      design.integration)
  } yield result

  def validateC(binding: Binding, design: Design): Consequence[Unit] =
    designIssue(binding, design).fold(Consequence.unit)(F.invalid)

  def designIssue(binding: Binding, design: Design): Option[String] = {
    if (!Option(binding).exists { current =>
        Option(current.step).nonEmpty && text(current.session) && text(current.planIdentity) &&
          Option(current.base).exists(base => _object_id(base.head) && _object_id(base.tree)) &&
          Option(current.predecessors).exists(_.forall(O.validStepAcceptance))
      })
      Some("binding: expected an adopted Step with a valid base and accepted predecessors")
    else Option(design).fold(Option("design: expected an object")) { current =>
      if (!texts(current.sourceAnchors) || !current.sourceAnchors.forall(binding.step.ownedPaths.contains))
        Some("sourceAnchors: expected nonempty anchors within the adopted Step scope")
      else if (!java.util.Objects.equals(binding.step.checks, current.testTargets)) Some("testTargets: expected the registered Step checks")
      else if (!Option(current.testNotes).exists(_.forall(notes => Option(notes).exists(_.forall(text)))))
        Some("testNotes: expected explanatory text")
      else if (!text(current.repairPolicy)) Some("repairPolicy: expected nonempty design guidance")
      else Vector("invariants" -> current.invariants, "approach" -> current.approach,
        "expectedBehavior" -> current.expectedBehavior, "evidenceNeeds" -> current.evidenceNeeds,
        "reviewQuestions" -> current.reviewQuestions)
        .collectFirst { case (name, values) if !texts(values) => name + ": expected nonempty design guidance" }
    }
  }

  def isRoutine(binding: Binding): Boolean = binding.step.workClassification match {
    case Some(assignment) if assignment.implementation.complexity != GoalPhaseWorkClassification.Complexity.COMPLEX &&
        !assignment.implementation.taxonomy.exists(t =>
          t.reasoningDifficulty == GoalPhaseWorkClassification.ReasoningDifficulty.DIFFICULT ||
          t.reasoningDifficulty == GoalPhaseWorkClassification.ReasoningDifficulty.UNKNOWN ||
          t.changeScope == GoalPhaseWorkClassification.ChangeScope.CROSS_BOUNDARY ||
          t.quality == GoalPhaseWorkClassification.Quality.ARCHITECTURAL) => true
    case _ => false // absent classification is uncertainty, not evidence of routine work
  }
  def requestedFamily(binding: Binding): String = if (isRoutine(binding)) "terra" else "astra"
  def requestedDesigner(binding: Binding): String = if (requestedFamily(binding) == "terra") "gpt-6-terra" else "gpt-6-astra"
  def selectionReason(binding: Binding): String = if (requestedFamily(binding) == "terra")
    "Recognized bounded implementation classification" else "Complex or unclassified implementation decisions"

  private val string = Record.dataAuto("type" -> "string")
  private val strings = Record.dataAuto("type" -> "array", "items" -> string)
  val schema: Record = {
    val fields = Vector("sourceAnchors", "invariants", "approach", "expectedBehavior", "evidenceNeeds",
      "testNotes", "reviewQuestions").map(_ -> strings) :+ ("repairPolicy" -> string)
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
    value.stepDesign.filter(_ => adopted(value, binding)).map(design =>
      "\nStep strategy " + value.request + " (selected " + value.requestedDesigner +
        "; observed " + value.observedDesigner.map(o => o.provider + "/" + o.model.getOrElse("unknown")).getOrElse("unknown") +
        "; usage " + value.evidence.getOrElse("ai.usage.input_tokens", "unknown") + "):\n" + design.asJson.noSpaces +
        "\nAccepted predecessor evidence:\n" + binding.predecessors.asJson.noSpaces)
}
