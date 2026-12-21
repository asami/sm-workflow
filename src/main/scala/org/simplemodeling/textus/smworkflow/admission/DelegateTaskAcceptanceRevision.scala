package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import StandaloneFixExecution as S

/** An admitted change to condition text at the original ordered positions. */
private[smworkflow] object DelegateTaskAcceptanceRevision {
  val choice = "ReviseAcceptanceConditions"
  final case class Amendment(session: String, frontier: Long, participant: String,
    reference: ContextReference, previous: Vector[String], revised: Vector[String])
  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  given Encoder[Amendment] = deriveEncoder
  given Decoder[Amendment] = deriveDecoder

  private def exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
  private def valid(value: Vector[String]): Boolean =
    value != null && value.nonEmpty && value.size <= 64 && value.distinct == value &&
      value.forall(text => exact(text) && text.length <= 8192)
  private def invalid[A](message: String): Consequence[A] =
    DelegateTaskNativeRun.invalid("DelegateTask acceptance revision: " + message)

  def inputC(input: S.Input, revised: Vector[String]): Consequence[S.Input] =
    if (!valid(revised) || revised.size != input.conditions.size || revised == input.conditions ||
        input.conditions.zip(revised).exists((old, current) => old != current && input.conditions.contains(current)))
      invalid("supply changed condition text at the same ordered positions")
    else {
      val mapping = input.conditions.zip(revised).toMap
      val updated = input.copy(conditions = revised,
        submissionConditions = input.submissionConditions.map(_.map(mapping)))
      S.inputC(updated).map(_ => updated)
    }

  def stateC(state: S.State, session: String, frontier: Long, reference: ContextReference,
    revised: Vector[String]): Consequence[S.State] = for {
    input <- inputC(state.input, revised)
    prior = state.acceptanceRevisions.getOrElse(Vector.empty)
    _ <- if (!prior.exists(_.reference == reference)) Consequence.unit
      else invalid("Human evidence already belongs to an earlier condition revision")
    amendment = Amendment(session, frontier, state.participant, reference, state.input.conditions, revised)
    unaffected = state.input.conditions.zip(revised).collect { case (old, current) if old == current => old }.toSet
  } yield state.copy(input = input, acceptanceRevisions = Some(prior :+ amendment),
    conditionReport = state.conditionReport.filter(row => unaffected(row.identity)))

  /** Fold authorized destination amendments from an already selected input.
    * All other fields are compared by the owning scope/delivery boundary.
    */
  def applyC(input: S.Input, amendments: Vector[Amendment], session: String, participant: String): Consequence[S.Input] = {
    val usable = amendments.forall(a => a != null && a.session == session && a.participant == participant &&
      a.frontier > 0 && a.reference != null && exact(a.reference.identity) && exact(a.reference.revision))
    if (!usable || amendments.map(_.frontier).distinct.sorted != amendments.map(_.frontier) ||
        amendments.map(_.reference).distinct.size != amendments.size)
      invalid("condition history crosses the destination, participant or ordered amendment")
    else amendments.foldLeft(Consequence.success(input)) { (prior, amendment) => for {
      current <- prior
      _ <- if (current.conditions == amendment.previous) Consequence.unit
        else invalid("condition revision does not continue the preceding criteria")
      next <- inputC(current, amendment.revised)
    } yield next }
  }
}
