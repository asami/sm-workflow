package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.record.Record
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.value as V

/** Semantic intent for Phase planning and bounded Tasks. Execution policy
  * owns model, effort, worker identity and permission.
  * @since   Oct.  8, 2026
  *  version Oct. 11, 2026
  *  version Oct. 16, 2026
  * @version Nov. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseWorkClassification {
  enum Kind { case PLANNING, ANALYSIS, DESIGN, CODING, REVIEW, JUDGMENT }
  enum Complexity { case TRIVIAL, SIMPLE, STANDARD, COMPLEX }
  enum Domain { case PROGRAMMING, ENGINEERING }
  enum Footprint { case SMALL, MEDIUM, LARGE }

  // These dimensions describe the task, not an executor or an authorization.
  // UNKNOWN is an assessment; absence of the entire taxonomy denotes legacy data.
  enum Purpose { case UNKNOWN, IMPLEMENTATION, REPAIR, REVIEW, JUDGMENT, PLANNING }
  enum ReasoningDifficulty { case UNKNOWN, ROUTINE, STANDARD, DIFFICULT }
  enum ChangeScope { case UNKNOWN, NONE, LOCAL, CROSS_BOUNDARY }
  enum ContextBreadth { case UNKNOWN, SELF_CONTAINED, LOCAL, CROSS_BOUNDARY }
  enum Acquisition { case UNKNOWN, PROVIDED, STATIC, DYNAMIC, EXPLORATION }
  enum Continuity { case UNKNOWN, STATELESS, SESSION_DEPENDENT }
  enum ContextSufficiency {
    case UNKNOWN, SELF_CONTAINED, STATICALLY_RESOLVABLE, DYNAMICALLY_RESOLVABLE,
      EXPLORATION_REQUIRED, SESSION_DEPENDENT
  }
  /** An observation about available context, independent of reasoning effort.
    * Unknown is not a provider decline and grants no additional source access.
    */
  final case class ContextAssessment(sufficiency: ContextSufficiency, requiredEvidence: Vector[String],
    missingEvidence: Vector[String], provenance: String, requirementProvenance: String, candidateHead: Option[String],
    candidateTree: Option[String], acquisitionSlots: Int, maxSelectionsPerSlot: Int)

  private def _assessment_text(s: String): Boolean = s != null && s.nonEmpty && s == s.trim &&
    s.length <= 1024 && !s.exists(_.isControl)
  def validateAssessmentC(value: Option[ContextAssessment]): Consequence[Unit] = {
    val valid = try value != null && value.forall { a =>
      a != null && a.sufficiency != null && a.requiredEvidence != null && a.missingEvidence != null &&
        a.requiredEvidence.size <= 20 && a.missingEvidence.size <= 20 &&
        a.requiredEvidence.distinct == a.requiredEvidence && a.missingEvidence.distinct == a.missingEvidence &&
        a.requiredEvidence.forall(_assessment_text) && a.missingEvidence.forall(_assessment_text) &&
        a.missingEvidence.forall(a.requiredEvidence.contains) && _assessment_text(a.provenance) &&
        _assessment_text(a.requirementProvenance) && a.candidateHead != null && a.candidateTree != null &&
        a.candidateHead.forall(_assessment_text) && a.candidateTree.forall(_assessment_text) &&
        a.candidateHead.isDefined == a.candidateTree.isDefined && a.acquisitionSlots == 2 && a.maxSelectionsPerSlot == 20
    } catch { case scala.util.control.NonFatal(_) => false }
    if (valid) Consequence.unit else Consequence.stateConflict("Context assessment is malformed")
  }

  def admitAssessmentC(request: GoalPhaseNativeWork.Request, value: Option[ContextAssessment]): Consequence[Unit] = for {
    _ <- validateAssessmentC(value)
    _ <- value match {
      case None => Consequence.unit
      case Some(actual) if request != null =>
        val issued = NativeWorkflowIssuedWorkContext.contextAssessment(request)
        if (actual.candidateHead == issued.candidateHead && actual.candidateTree == issued.candidateTree &&
            actual.provenance == issued.provenance && actual.requirementProvenance == issued.requirementProvenance &&
            issued.requiredEvidence.forall(actual.requiredEvidence.contains) &&
            (issued.candidateHead.nonEmpty || actual.missingEvidence.contains("candidate-identity"))) Consequence.unit
        else Consequence.stateConflict("Context assessment crosses its issued candidate or provenance")
      case _ => Consequence.stateConflict("Context assessment has no issued work")
    }
  } yield ()

  def assessmentFromPublicC(value: Option[V.GoalPhaseContextAssessment]): Consequence[Option[ContextAssessment]] =
    if (value == null) Consequence.stateConflict("Context assessment option is null") else value match {
      case None => Consequence.success(None)
      case Some(v) if v != null => for {
        sufficiency <- ContextSufficiency.values.find(_.toString == v.sufficiency).map(Consequence.success)
          .getOrElse(Consequence.stateConflict("Unknown context sufficiency"))
        assessment = ContextAssessment(sufficiency, v.requiredEvidence, v.missingEvidence, v.provenance,
          v.requirementProvenance, v.candidateHead, v.candidateTree, v.acquisitionSlots, v.maxSelectionsPerSlot)
        _ <- validateAssessmentC(Some(assessment))
      } yield Some(assessment)
      case _ => Consequence.stateConflict("Context assessment is null")
    }

  def assessmentPublic(value: Option[ContextAssessment]): Option[V.GoalPhaseContextAssessment] = value.map(a =>
    V.GoalPhaseContextAssessment(a.sufficiency.toString, a.requiredEvidence, a.missingEvidence, a.provenance,
      a.requirementProvenance, a.candidateHead, a.candidateTree, a.acquisitionSlots, a.maxSelectionsPerSlot))

  def validatePublicAssessmentC(value: Record): Consequence[Unit] =
    if (value == null) Consequence.stateConflict("Context assessment result is null") else for {
      text <- value.toJsonStringC
      json <- io.circe.parser.parse(text).left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
        .fold(Consequence.stateConflict(_), Consequence.success)
      _ <- json.hcursor.downField("contextAssessment").focus match {
        case None => Consequence.unit
        case Some(v) => v.as[ContextAssessment].left.map(_.message).fold(Consequence.stateConflict(_), a => {
          val canonical = a.asJson.mapObject(_.filter { case (key, nested) =>
            !Set("candidateHead", "candidateTree")(key) || !nested.isNull
          })
          if (canonical == v) validateAssessmentC(Some(a)) else Consequence.stateConflict("Context assessment shape differs")
        })
      }
    } yield ()
  enum Quality { case UNKNOWN, ROUTINE, SPECIFICATION, INVARIANT, ARCHITECTURAL }
  enum Verifiability { case UNKNOWN, DETERMINISTIC, TESTABLE, JUDGMENT_REQUIRED }
  enum FailureImpact { case UNKNOWN, LOW, MODERATE, HIGH }
  enum TaskForm {
    case UNKNOWN, DETERMINISTIC_REPAIR, COMPILER_REPAIR, LOCAL_SEMANTIC_REPAIR,
      DIFFICULT_TYPE_OR_LOGIC_REPAIR, EXPLORATION_DEPENDENT_REPAIR,
      LINT_REVIEW, SMELL_REVIEW, LOCAL_SEMANTIC_REVIEW, SPECIFICATION_REVIEW,
      INVARIANT_REVIEW, ARCHITECTURAL_REVIEW, CLASSIFICATION_JUDGMENT,
      STRATEGY_SELECTION, ROOT_CAUSE_ANALYSIS, CONVERGENCE_JUDGMENT, TAKE_OVER_JUDGMENT
  }
  final case class Taxonomy(purpose: Purpose, reasoningDifficulty: ReasoningDifficulty,
    changeScope: ChangeScope, contextBreadth: ContextBreadth, acquisition: Acquisition,
    continuity: Continuity, quality: Quality, verifiability: Verifiability,
    failureImpact: FailureImpact, taskForm: TaskForm) {
    def valid: Boolean = purpose != null && reasoningDifficulty != null && changeScope != null &&
      contextBreadth != null && acquisition != null && continuity != null && quality != null &&
      verifiability != null && failureImpact != null && taskForm != null
  }

  // Requirements describe the issued work, not an assessment of an executor,
  // its entitlement, or evidence that missing context has been acquired.
  enum ToolRequirement { case UNKNOWN }
  enum OutputContract { case IMPLEMENTATION_RESULT, REPAIR_RESULT, REVIEW_RESULT, UNKNOWN }
  final case class CapabilityRequirements(reasoning: ReasoningDifficulty, context: ContextBreadth,
    acquisition: Acquisition, continuity: Continuity, tools: ToolRequirement, output: OutputContract,
    validationChecks: Option[Vector[String]], classificationProvenance: String,
    contextAssessment: ContextAssessment)

  def capabilityRequirements(request: GoalPhaseNativeWork.Request,
    assessment: ContextAssessment): CapabilityRequirements = {
    val taxonomy = selectedClassification(request.kind, request.stepIdentity, request.selectedPlan).flatMap(_.taxonomy)
    val checks = request.kind match {
      case "ReviewPhase" => Some(request.selectedPlan.phaseChecks)
      case _ => request.stepIdentity.flatMap(id => request.selectedPlan.steps.find(_.identity == id))
        .map(_.checks)
    }
    val output = request.kind match {
      case "ImplementStep" => OutputContract.IMPLEMENTATION_RESULT
      case "RepairStep" => OutputContract.REPAIR_RESULT
      case "ReviewStep" | "ReviewPhase" => OutputContract.REVIEW_RESULT
      case _ => OutputContract.UNKNOWN
    }
    CapabilityRequirements(taxonomy.fold(ReasoningDifficulty.UNKNOWN)(_.reasoningDifficulty),
      taxonomy.fold(ContextBreadth.UNKNOWN)(_.contextBreadth), taxonomy.fold(Acquisition.UNKNOWN)(_.acquisition),
      taxonomy.fold(Continuity.UNKNOWN)(_.continuity), ToolRequirement.UNKNOWN, output, checks,
      if (taxonomy.isDefined) "selected-plan-taxonomy-declaration" else "unassessed", assessment)
  }

  final case class Classification(kind: Kind, complexity: Complexity, domain: Domain, footprint: Footprint,
    nature: Option[String] = None, taxonomy: Option[Taxonomy] = None) {
    def validateC: Consequence[Classification] =
      if (kind == null || complexity == null || domain == null || footprint == null || nature == null ||
          taxonomy == null || taxonomy.exists(t => t == null || !t.valid) ||
          nature.exists(n => !Set("mechanical", "parent-inline", "deterministic", "hardest")(n)) ||
          (nature.contains("mechanical") && kind != Kind.CODING))
        Consequence.stateConflict("WorkClassification is incomplete")
      else Consequence.success(this)

    def requirementC(base: ExecutionRequirement): Consequence[ExecutionRequirement] =
      if (base == null) Consequence.stateConflict("WorkClassification has no logical execution requirement")
      else for {
        _ <- validateC
        admitted <- base.validateC
        _ <- if ((kind == Kind.REVIEW) == admitted.reviewRequired) Consequence.unit else
          Consequence.stateConflict("WorkClassification kind contradicts the assigned review boundary")
        derived <- semanticRequirementC(admitted)
      } yield derived

    /** Split semantic kind is independent of its inherited review obligation. */
    private[smworkflow] def semanticRequirementC(base: ExecutionRequirement): Consequence[ExecutionRequirement] =
      if (base == null) Consequence.stateConflict("WorkClassification has no logical execution requirement")
      else for {
        _ <- validateC
        admitted <- base.validateC
        level = if (kind == Kind.REVIEW) {
          if (complexity == Complexity.COMPLEX || footprint == Footprint.LARGE) ReasoningLevel.Critical
          else ReasoningLevel.Standard
        } else complexity match {
          case Complexity.TRIVIAL | Complexity.SIMPLE => ReasoningLevel.Routine
          case Complexity.STANDARD => ReasoningLevel.Standard
          case Complexity.COMPLEX => ReasoningLevel.Deep
        }
        workname = kind.toString.toLowerCase.capitalize
        domainname = if (kind == Kind.CODING) domain.toString.toLowerCase.capitalize else ""
        intensity = level.value.toLowerCase.capitalize
      } yield admitted.copy(reasoning = level,
        reasoningClass = Some(ReasoningClassReference(workname + domainname +
          (if (nature.contains("mechanical")) "Mechanical" else intensity))))
  }

  /** Each assignment describes the three semantic frontiers independently. */
  final case class Assignment(implementation: Classification, repair: Classification, review: Classification) {
    def validateC: Consequence[Assignment] =
      if (implementation == null || repair == null || review == null ||
          implementation.kind != Kind.CODING || repair.kind != Kind.CODING || review.kind != Kind.REVIEW)
        Consequence.stateConflict("GoalPhase classification must bind implementation, repair and independent review")
      else for { _ <- implementation.validateC; _ <- repair.validateC; _ <- review.validateC } yield this

    def validateTaskC(taskKind: String): Consequence[Assignment] = {
      val expected = if (taskKind == "documentation") Kind.DESIGN else Kind.CODING
      if (!Set("code", "documentation")(taskKind) || implementation == null || repair == null || review == null ||
          implementation.kind != expected || repair.kind != expected || review.kind != Kind.REVIEW)
        Consequence.stateConflict("Task classification must bind its implementation, repair and independent review")
      else for {
        _ <- implementation.validateC
        _ <- repair.validateC
        _ <- review.validateC
        _ <- if (Vector(implementation, repair, review).exists(_.nature.contains("deterministic")))
          Consequence.stateConflict("Deterministic work cannot replace a Task semantic assignment") else Consequence.unit
      } yield this
    }
  }

  def taskInputC(value: Option[V.WorkflowTaskWorkClassification]): Consequence[Option[Assignment]] = value match {
    case None => Consequence.success(None)
    case Some(work) if work != null => for {
      implementation <- _task_classification_c(work.implementation)
      repair <- _task_classification_c(work.repair)
      review <- _task_classification_c(work.review)
    } yield Some(Assignment(implementation, repair, review))
    case _ => Consequence.stateConflict("Task workClassification is incomplete")
  }

  def taskValue(value: Assignment): V.WorkflowTaskWorkClassification =
    V.WorkflowTaskWorkClassification(_task_value(value.implementation), _task_value(value.repair), _task_value(value.review))

  private def _task_classification_c(value: V.WorkflowSemanticWorkClassification): Consequence[Classification] = {
    def _member_c_[A](field: String, value: String, values: Array[A]): Consequence[A] =
      values.find(_.toString == value).map(Consequence.success).getOrElse(
        Consequence.stateConflict("Unsupported WorkClassification " + field))
    if (value == null || value.taxonomy == null) Consequence.stateConflict("Task workClassification is incomplete")
    else for {
      kind <- _member_c_("kind", value.kind, Kind.values)
      complexity <- _member_c_("complexity", value.complexity, Complexity.values)
      domain <- _member_c_("domain", value.domain, Domain.values)
      footprint <- _member_c_("footprint", value.footprint, Footprint.values)
      taxonomy <- value.taxonomy match {
        case None => Consequence.success(None)
        case Some(t) if t != null => for {
          purpose <- _member_c_("purpose", t.purpose, Purpose.values)
          reasoning <- _member_c_("reasoningDifficulty", t.reasoningDifficulty, ReasoningDifficulty.values)
          scope <- _member_c_("changeScope", t.changeScope, ChangeScope.values)
          context <- _member_c_("contextBreadth", t.contextBreadth, ContextBreadth.values)
          acquisition <- _member_c_("acquisition", t.acquisition, Acquisition.values)
          continuity <- _member_c_("continuity", t.continuity, Continuity.values)
          quality <- _member_c_("quality", t.quality, Quality.values)
          verifiability <- _member_c_("verifiability", t.verifiability, Verifiability.values)
          impact <- _member_c_("failureImpact", t.failureImpact, FailureImpact.values)
          form <- _member_c_("taskForm", t.taskForm, TaskForm.values)
        } yield Some(Taxonomy(purpose, reasoning, scope, context, acquisition, continuity, quality, verifiability, impact, form))
        case _ => Consequence.stateConflict("Task taxonomy is incomplete")
      }
      result <- Classification(kind, complexity, domain, footprint, value.nature, taxonomy).validateC
    } yield result
  }

  private def _task_value(value: Classification): V.WorkflowSemanticWorkClassification =
    V.WorkflowSemanticWorkClassification(value.kind.toString, value.complexity.toString, value.domain.toString,
      value.footprint.toString, value.nature, value.taxonomy.map(t => V.WorkflowTaskTaxonomy(
        t.purpose.toString, t.reasoningDifficulty.toString, t.changeScope.toString, t.contextBreadth.toString,
        t.acquisition.toString, t.continuity.toString, t.quality.toString, t.verifiability.toString,
        t.failureImpact.toString, t.taskForm.toString)))

  /** Reconstruct only retained semantic intent. Invocation-time mapping owns
    * concrete placement; a phase-wide repair has no selected Step to invent.
    */
  def selectedClassification(kind: String, stepIdentity: Option[String],
    selectedPlan: GoalPhaseOrderedProgression.Plan): Option[Classification] =
    if (kind == "ReviewPhase") selectedPlan.phaseReviewClassification
      else if (kind == "RepairStep" && stepIdentity.isEmpty) {
        selectedPlan.steps.map(_.workClassification.map(_.repair)).distinct match {
          case Vector(Some(value)) => Some(value)
          case _ => None
        }
      } else stepIdentity.flatMap(identity => selectedPlan.steps.find(_.identity == identity))
        .flatMap(_.workClassification).map { work => kind match {
          case "ImplementStep" => work.implementation
          case "RepairStep" => work.repair
          case _ => work.review
        }}

  def requirementC(kind: String, stepIdentity: Option[String],
    selectedPlan: GoalPhaseOrderedProgression.Plan, base: ExecutionRequirement): Consequence[ExecutionRequirement] =
    selectedClassification(kind, stepIdentity, selectedPlan) match {
      case Some(value) => value.requirementC(base)
      case None => Consequence.success(base)
    }

  private def _enum_encoder[A]: Encoder[A] = Encoder.encodeString.contramap(_.toString)
  private def _enum_decoder[A](values: Array[A]): Decoder[A] = Decoder.decodeString.emap(value =>
    values.find(_.toString == value).toRight("Unsupported task taxonomy value: " + value))
  given Encoder[Purpose] = _enum_encoder
  given Decoder[Purpose] = _enum_decoder(Purpose.values)
  given Encoder[ReasoningDifficulty] = _enum_encoder
  given Decoder[ReasoningDifficulty] = _enum_decoder(ReasoningDifficulty.values)
  given Encoder[ChangeScope] = _enum_encoder
  given Decoder[ChangeScope] = _enum_decoder(ChangeScope.values)
  given Encoder[ContextBreadth] = _enum_encoder
  given Decoder[ContextBreadth] = _enum_decoder(ContextBreadth.values)
  given Encoder[Acquisition] = _enum_encoder
  given Decoder[Acquisition] = _enum_decoder(Acquisition.values)
  given Encoder[Continuity] = _enum_encoder
  given Decoder[Continuity] = _enum_decoder(Continuity.values)
  given Encoder[ContextSufficiency] = _enum_encoder
  given Decoder[ContextSufficiency] = _enum_decoder(ContextSufficiency.values)
  given Encoder[ContextAssessment] = deriveEncoder
  given Decoder[ContextAssessment] = deriveDecoder
  given Encoder[Quality] = _enum_encoder
  given Decoder[Quality] = _enum_decoder(Quality.values)
  given Encoder[Verifiability] = _enum_encoder
  given Decoder[Verifiability] = _enum_decoder(Verifiability.values)
  given Encoder[FailureImpact] = _enum_encoder
  given Decoder[FailureImpact] = _enum_decoder(FailureImpact.values)
  given Encoder[TaskForm] = _enum_encoder
  given Decoder[TaskForm] = _enum_decoder(TaskForm.values)
  given Encoder[Taxonomy] = deriveEncoder
  given Decoder[Taxonomy] = deriveDecoder
  given Encoder[ToolRequirement] = _enum_encoder
  given Encoder[OutputContract] = _enum_encoder
  given Encoder[CapabilityRequirements] = deriveEncoder

  given Encoder[Classification] = Encoder.instance(value => Json.obj(
    "kind" -> Json.fromString(value.kind.toString), "complexity" -> Json.fromString(value.complexity.toString),
    "domain" -> Json.fromString(value.domain.toString), "footprint" -> Json.fromString(value.footprint.toString)).mapObject { fields =>
      val withNature = value.nature.fold(fields)(n => fields.add("nature", Json.fromString(n)))
      value.taxonomy.fold(withNature)(t => withNature.add("taxonomy", summon[Encoder[Taxonomy]].apply(t)))
    })
  given Decoder[Classification] = Decoder.instance { cursor =>
    def enumeration[A](key: String, values: Array[A]): Decoder.Result[A] =
      cursor.get[String](key).flatMap(value => values.find(_.toString == value).toRight(
        io.circe.DecodingFailure("Unsupported WorkClassification " + key, cursor.history)))
    for {
      kind <- enumeration("kind", Kind.values)
      complexity <- enumeration("complexity", Complexity.values)
      domain <- enumeration("domain", Domain.values)
      footprint <- enumeration("footprint", Footprint.values)
      nature <- cursor.get[Option[String]]("nature")
      taxonomy <- cursor.downField("taxonomy").focus match {
        case None => Right(None)
        case Some(json) if json.isNull => Left(io.circe.DecodingFailure("Null task taxonomy", cursor.history))
        case Some(_) => cursor.get[Taxonomy]("taxonomy").map(Some(_))
      }
      value = Classification(kind, complexity, domain, footprint, nature, taxonomy)
      _ <- Either.cond(value.validateC.isSuccess, (), io.circe.DecodingFailure("Invalid work nature", cursor.history))
    } yield value
  }
  given Encoder[Assignment] = deriveEncoder
  given Decoder[Assignment] = deriveDecoder
}
