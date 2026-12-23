package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.simplemodeling.textus.smworkflow.value as V
import StandaloneFixExecution as S

/** Attribution of the adopted conditions of one Task or FIX to its sources. It
  * describes the complete input that the Human selection already binds. It adds
  * no condition, path or authority, and it never reads a source document.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RequirementAdoption {
  val proposalKind = "investigation-proposal"
  val combinedKind = "combined"
  /** Kinds that a Task can name without attribution. */
  val plainKinds: Set[String] = Set("journal", "direct-instruction")
  val sourceKinds: Set[String] = plainKinds ++ Set("specification", "issue", "review", proposalKind)
  val instruction: String = "The adopted conditions and owned paths are the complete request. requirementAdoption names the source " +
    "of each condition. Text of a source that no adopted condition states is not a requirement. "

  final case class Source(kind: String, reference: ContextReference)
  final case class Requirement(condition: String, sources: Vector[ContextReference])
  /** The approval that a person gave for one recorded investigation proposal. */
  final case class Approval(proposal: ContextReference, approval: ContextReference, approvedPaths: Vector[String],
    approvedConditions: Vector[String])
  final case class Adoption(sources: Vector[Source], requirements: Vector[Requirement], proposalApprovals: Vector[Approval]) {
    def sourceKind: String = sources.map(_.kind).distinct match {
      case Vector(kind) => kind
      case _ => combinedKind
    }
  }
  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  given Encoder[Source] = deriveEncoder
  given Decoder[Source] = deriveDecoder
  given Encoder[Requirement] = deriveEncoder
  given Decoder[Requirement] = deriveDecoder
  given Encoder[Approval] = deriveEncoder
  given Decoder[Approval] = deriveDecoder
  given Encoder[Adoption] = deriveEncoder
  given Decoder[Adoption] = deriveDecoder

  def fromPublic(value: V.WorkflowRequirementAdoption): Adoption = Adoption(
    value.sources.toVector.map(source => Source(source.kind, _reference(source.reference))),
    value.requirements.toVector.map(requirement => Requirement(requirement.condition, requirement.sources.toVector.map(_reference))),
    value.proposalApprovals.toVector.map(approval => Approval(_reference(approval.proposal), _reference(approval.approval),
      approval.approvedPaths.toVector, approval.approvedConditions.toVector)))

  /** Facts that stay true for the whole life of the request. */
  def inputC(input: S.Input): Consequence[Unit] = input.requirementAdoption match {
    case None =>
      _require_c(input.task.forall(task => plainKinds(task.sourceKind)), "this source kind requires the source of each adopted condition")
    case Some(adoption) =>
      val references = adoption.sources.map(_.reference)
      val attributed = adoption.requirements.flatMap(_.sources)
      val proposals = adoption.sources.filter(_.kind == proposalKind).map(_.reference)
      for {
        _ <- _require_c(input.delegation.isEmpty && input.reviewOrigin.isEmpty && input.commitSelection.isEmpty,
          "only a Task or an ordinary FIX accepts requirement sources")
        _ <- _require_c(adoption.sources.forall(source => sourceKinds(source.kind)), "a source has an unsupported kind")
        _ <- _require_c(references == input.sourceReferences && references.distinct == references,
          "the requirement sources must equal the source references of the request")
        _ <- _require_c(adoption.requirements.map(_.condition) == input.conditions,
          "every adopted condition needs exactly one entry in the original order")
        _ <- _require_c(adoption.requirements.forall(requirement => requirement.sources.nonEmpty &&
          requirement.sources.distinct == requirement.sources && requirement.sources.forall(references.contains)),
          "every adopted condition must name listed sources")
        _ <- _require_c(references.forall(attributed.contains), "every source must support an adopted condition")
        _ <- _require_c(input.task.forall(_.sourceKind == adoption.sourceKind), "the source kind differs from the listed sources")
        _ <- _require_c(adoption.proposalApprovals.map(_.proposal) == proposals,
          "every investigation proposal needs its own approval before work starts")
        _ <- _require_c(adoption.proposalApprovals.forall(approval => _text(approval.approval.identity) && _text(approval.approval.revision) &&
          !references.exists(_.identity == approval.approval.identity)), "a proposal cannot approve itself")
        _ <- _require_c(adoption.proposalApprovals.forall(approval => approval.approvedPaths.nonEmpty &&
          approval.approvedPaths.forall(GoalPhasePurposeRepair.path)), "the approved paths are invalid")
        _ <- _require_c(adoption.proposalApprovals.forall(approval => adoption.requirements.filter(_.sources.contains(approval.proposal))
          .forall(requirement => approval.approvedConditions.contains(requirement.condition))),
          "a condition from an investigation proposal is not approved")
      } yield ()
  }

  /** The original scope. A later path correction has its own Human direction. */
  def startC(input: S.Input): Consequence[Unit] = {
    val approvals = input.requirementAdoption.toVector.flatMap(_.proposalApprovals)
    _require_c(approvals.isEmpty || input.ownedPaths.forall(S.owned(_, approvals.flatMap(_.approvedPaths))),
      "an owned path is outside the approved scope of the investigation proposal")
  }

  /** The addition to a provider request. A request without attribution stays as it was. */
  def packet(input: S.Input): Option[(String, Json)] = input.requirementAdoption.map(adoption => instruction -> adoption.asJson)

  /** The same limit for a caller that reads the sources itself. */
  def callerInstruction(input: S.Input): Option[String] = packet(input).map(_._1)

  private def _reference(value: V.WorkflowArtifactReference): ContextReference = ContextReference(value.identity, value.revision)
  private def _text(value: String): Boolean = value.trim.nonEmpty && !value.exists(_.isControl)
  private def _require_c(condition: Boolean, message: String): Consequence[Unit] =
    if (condition) Consequence.unit else Consequence.stateConflict("Requirement adoption: " + message)
}
