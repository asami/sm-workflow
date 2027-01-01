/**
 * @since   Nov. 30, 2026
 * @version Dec.  1, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.configuration.ConfigurationValue

/** This configuration classifies workflow work. Textus AI resolves model bindings. */
private[smworkflow] object WorkflowAiThinkingPolicy {
  enum WorkKind(val wire: String, val generic: Boolean = false) {
    case ImplementStep extends WorkKind("ImplementStep")
    case RepairStep extends WorkKind("RepairStep")
    case ReviewStep extends WorkKind("ReviewStep")
    case ReviewPhase extends WorkKind("ReviewPhase")
    case TriageStep extends WorkKind("TriageStep")
    case Review extends WorkKind("Review")
    case Repair extends WorkKind("Repair")
    case RepositoryReview extends WorkKind("RepositoryReview")
    case RepositoryRepair extends WorkKind("RepositoryRepair")
    case Implementation extends WorkKind("implementation", true)
    case IndependentReview extends WorkKind("independent-review", true)
    case ProgramRepair extends WorkKind("program-repair", true)
    case CompilerRepair extends WorkKind("compiler-repair", true)
    case StrategicDesign extends WorkKind("strategic-design", true)
    case Classification extends WorkKind("classification", true)
    case Extraction extends WorkKind("extraction", true)
    case ScopedAnalysis extends WorkKind("scoped-analysis", true)
    case TaskInstructionGeneration extends WorkKind("task-instruction-generation", true)

    def isReview: Boolean = this match {
      case Review | ReviewStep | ReviewPhase | RepositoryReview | IndependentReview => true
      case _ => false
    }
  }

  object WorkKind {
    def fromWire(value: String): Either[String, WorkKind] =
      values.find(_.wire == value).toRight("Unknown workflow AI work kind")

    def readC(value: String): Consequence[WorkKind] =
      fromWire(value).fold(Consequence.configurationInvalid, Consequence.success)

    given io.circe.Codec[WorkKind] = io.circe.Codec.from(
      io.circe.Decoder.decodeString.emap(fromWire), io.circe.Encoder.encodeString.contramap(_.wire))
  }

  enum ExecutionClass(val wire: String) {
    case SimpleWork extends ExecutionClass("simple-work")
    case SimpleThinking extends ExecutionClass("simple-thinking")
    case StandardWork extends ExecutionClass("standard-work")
    case AdvancedThinking extends ExecutionClass("advanced-thinking")
    case DeepThinking extends ExecutionClass("deep-thinking")
  }

  object ExecutionClass {
    given io.circe.Codec[ExecutionClass] = io.circe.Codec.from(
      io.circe.Decoder.decodeString.emap(value => values.find(_.wire == value).toRight("Unknown execution class")),
      io.circe.Encoder.encodeString.contramap(_.wire))
  }

  enum ReviewPurpose(val wire: String, val minimum: ExecutionClass) {
    case Implementation extends ReviewPurpose("implementation", ExecutionClass.StandardWork)
    case FocusedRereview extends ReviewPurpose("focused-rereview", ExecutionClass.StandardWork)
    case Integration extends ReviewPurpose("integration", ExecutionClass.AdvancedThinking)
  }

  object ReviewPurpose {
    given io.circe.Codec[ReviewPurpose] = io.circe.Codec.from(
      io.circe.Decoder.decodeString.emap(value => values.find(_.wire == value).toRight("Unknown review purpose")),
      io.circe.Encoder.encodeString.contramap(_.wire))
  }

  /** Work requirements for an already issued independent review. */
  final case class ReviewRouting(purpose: ReviewPurpose, executionClass: ExecutionClass) derives io.circe.Codec.AsObject {
    def valid: Boolean = purpose != null && executionClass != null && executionClass.ordinal >= purpose.minimum.ordinal
    def forIntegration: ReviewRouting = reviewRouting(ReviewPurpose.Integration, Some(executionClass.wire))
  }

  def reviewRouting(purpose: ReviewPurpose, issuedClass: Option[String] = None): ReviewRouting = {
    val captured = issuedClass.flatMap(value => ExecutionClass.values.find(_.wire == value))
    ReviewRouting(purpose, captured.filter(_.ordinal >= purpose.minimum.ordinal).getOrElse(purpose.minimum))
  }

  def nativeReviewRouting(kind: WorkKind, issuedClass: Option[String] = None): ReviewRouting =
    reviewRouting(if (kind == WorkKind.ReviewStep) ReviewPurpose.Implementation else ReviewPurpose.Integration, issuedClass)

  enum RepairPurpose(val wire: String, val kind: WorkKind, val minimum: ExecutionClass) {
    case CompilerDiagnostic extends RepairPurpose("compiler-diagnostic", WorkKind.CompilerRepair, ExecutionClass.SimpleThinking)
    case TestFailure extends RepairPurpose("test-failure", WorkKind.ProgramRepair, ExecutionClass.StandardWork)
    case ReviewFinding extends RepairPurpose("review-finding", WorkKind.ProgramRepair, ExecutionClass.StandardWork)
    case UnexplainedFailure extends RepairPurpose("unexplained-failure", WorkKind.ProgramRepair, ExecutionClass.AdvancedThinking)
  }

  final case class RepairRouting(purpose: RepairPurpose, executionClass: ExecutionClass)

  def repairRouting(failure: Option[WorkflowSbtValidation.Facts], reviewOrigin: Boolean,
    issuedClass: Option[String]): RepairRouting = {
    import WorkflowSbtValidation.{Kind, Outcome}
    val purpose = failure match {
      case Some(facts) if facts.kind == Kind.Compile && facts.outcome == Outcome.Failed => RepairPurpose.CompilerDiagnostic
      case Some(facts) if Set(Kind.Test, Kind.TestOnly)(facts.kind) && facts.outcome == Outcome.Failed &&
          (facts.reason.contains("FailedTests") || facts.selection.exists(_.testsRun > 0)) => RepairPurpose.TestFailure
      case None if reviewOrigin => RepairPurpose.ReviewFinding
      case _ => RepairPurpose.UnexplainedFailure
    }
    val captured = issuedClass.flatMap(value => ExecutionClass.values.find(_.wire == value))
    RepairRouting(purpose, captured.filter(_.ordinal >= purpose.minimum.ordinal).getOrElse(purpose.minimum))
  }

  enum ThinkingModel(val wire: String) {
    case LightweightThinking extends ThinkingModel("lightweight-thinking")
    case StandardThinking extends ThinkingModel("standard-thinking")
    case IndependentTechnicalReview extends ThinkingModel("independent-technical-review")
    case BoundedSourceCorrection extends ThinkingModel("bounded-source-correction")
    case StrategicDesign extends ThinkingModel("strategic-design")
  }
  private[admission] def standardModel(kind: WorkKind): ThinkingModel = kind match {
    case WorkKind.ReviewStep | WorkKind.ReviewPhase | WorkKind.Review | WorkKind.RepositoryReview | WorkKind.IndependentReview =>
      ThinkingModel.IndependentTechnicalReview
    case WorkKind.RepairStep | WorkKind.Repair | WorkKind.RepositoryRepair | WorkKind.ProgramRepair | WorkKind.CompilerRepair =>
      ThinkingModel.BoundedSourceCorrection
    case WorkKind.StrategicDesign => ThinkingModel.StrategicDesign
    case WorkKind.Classification | WorkKind.Extraction => ThinkingModel.LightweightThinking
    case WorkKind.ImplementStep | WorkKind.TriageStep | WorkKind.Implementation | WorkKind.ScopedAnalysis | WorkKind.TaskInstructionGeneration =>
      ThinkingModel.StandardThinking
  }

  private[admission] final case class Selection(bindings: Map[WorkKind, ThinkingModel])

  private[admission] val _declaration = ComponentParameterKey.optional[Selection](
    "sm-workflow.ai.thinking-models", ComponentParameterDecoder {
      case ConfigurationValue.ObjectValue(values) if values.nonEmpty =>
        values.toVector.sortBy(_._1).foldLeft(Consequence.success(Map.empty[WorkKind, ThinkingModel])) {
          case (bindings, (work, ConfigurationValue.StringValue(model))) => bindings.flatMap { current =>
            WorkKind.fromWire(work) match {
              case Right(kind) => ThinkingModel.values.find(_.wire == model) match {
                case Some(thinking) => Consequence.success(current.updated(kind, thinking))
                case None => Consequence.configurationInvalid("Unknown abstract AI thinking model")
              }
              case Left(message) => Consequence.configurationInvalid(message)
            }
          }
          case (bindings, _) => bindings.flatMap(_ =>
            Consequence.configurationInvalid("AI thinking model identifier must be a string"))
        }.map(Selection.apply)
      case _ => Consequence.configurationInvalid("The AI thinking model mapping must be a nonempty object")
    })

  private[admission] def _select_c(core: ActionCall.Core, work: WorkflowAiDispatch.GenericWork)
      : Consequence[Option[ThinkingModel]] =
    core.component match {
      case Some(component) => component.initializationParameters.resolve(_declaration).flatMap { resolution =>
        resolution.value match {
          case None => Consequence.success(Some(standardModel(work.scope.kind)))
          case Some(selection) =>
            val kinds = Vector(work.scope.kind) ++ work.workKind
            val selected = kinds.iterator.flatMap(selection.bindings.get).nextOption()
            selected match {
              case Some(value) => Consequence.success(Some(value))
              case None => Consequence.configurationInvalid("No abstract AI thinking model is configured for this workflow work kind")
            }
        }
      }
      case None => Consequence.configurationInvalid("Cannot resolve sm-workflow.ai.thinking-models without a workflow component")
    }
}
