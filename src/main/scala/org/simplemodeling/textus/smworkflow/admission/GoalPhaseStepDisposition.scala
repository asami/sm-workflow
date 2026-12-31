package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference

/** Accounts for the original Step's obligations independently of execution outcomes. */
private[smworkflow] object GoalPhaseStepDisposition {
  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder

  enum Kind {
    case Deferred, PartiallyDeferred
  }
  object Kind {
    given Encoder[Kind] = Encoder.encodeString.contramap(_.toString)
    given Decoder[Kind] = Decoder.decodeString.emap {
      case "Deferred" => Right(Deferred)
      case "PartiallyDeferred" => Right(PartiallyDeferred)
      case _ => Left("Unknown Step disposition")
    }
  }

  final case class Scope(plan: ContextReference, step: String, conditions: Vector[String])
  object Scope {
    given Encoder[Scope] = deriveEncoder
    given Decoder[Scope] = deriveDecoder
  }

  final case class Acceptance(condition: String, evidence: ContextReference)
  object Acceptance {
    given Encoder[Acceptance] = deriveEncoder
    given Decoder[Acceptance] = deriveDecoder
  }

  final case class Transfer(scope: Scope, destination: ContextReference, reason: String,
    accepted: Vector[Acceptance], deferred: Vector[String], open: Vector[String],
    preserved: Vector[ContextReference])
  object Transfer {
    given Encoder[Transfer] = deriveEncoder
    given Decoder[Transfer] = deriveDecoder
  }

  final case class Recorded(transfer: Transfer, directive: ContextReference, kind: Kind)
  object Recorded {
    given Encoder[Recorded] = deriveEncoder
    given Decoder[Recorded] = deriveDecoder[Recorded].emap { record =>
      if (valid(record)) Right(record) else Left("Inconsistent retained Step disposition")
    }
  }

  /** The owner supplies the original scope and only acceptance that remains applicable.
    * The directive is admitted by the structural replan owner before recording.
    */
  def recordC(original: Scope, transfer: Transfer, authority: ContextReference,
    applicableAcceptance: Vector[Acceptance]): Consequence[Recorded] =
    if (!_reference(authority)) Consequence.stateConflict("Step deferral requires an admitted directive")
    else validateC(original, transfer, applicableAcceptance).map(_ => Recorded(transfer, authority, _kind(transfer)))

  def validateC(original: Scope, transfer: Transfer, applicableAcceptance: Vector[Acceptance]): Consequence[Unit] = {
    if (!_valid_transfer(transfer))
      Consequence.stateConflict("Step deferral requires a destination, a directive and a complete disjoint accounting of its original conditions")
    else if (transfer.scope != original)
      Consequence.stateConflict("Step deferral crosses its original Plan revision or owned conditions")
    else if (!transfer.accepted.forall(applicableAcceptance.contains))
      Consequence.stateConflict("Step deferral can credit only applicable acceptance of the original conditions")
    else Consequence.unit
  }

  def valid(record: Recorded): Boolean =
    record != null && _valid_transfer(record.transfer) && _reference(record.directive) && record.kind == _kind(record.transfer)

  private def _kind(transfer: Transfer): Kind =
    if (transfer.accepted.isEmpty) Kind.Deferred else Kind.PartiallyDeferred

  private def _valid_transfer(transfer: Transfer): Boolean = transfer != null && transfer.scope != null &&
    _reference(transfer.scope.plan) && _text(transfer.scope.step) && _reference(transfer.destination) &&
    _text(transfer.reason) && transfer.accepted != null && transfer.deferred != null && transfer.open != null &&
    transfer.preserved != null && transfer.preserved.forall(_reference) &&
    transfer.preserved.distinct == transfer.preserved && transfer.deferred.nonEmpty &&
    transfer.accepted.forall(value => value != null && _reference(value.evidence)) &&
    _partitions_scope(transfer.scope.conditions, transfer.accepted.map(_.condition) ++ transfer.deferred ++ transfer.open)

  private def _partitions_scope(original: Vector[String], allocated: Vector[String]): Boolean =
    original != null && original.nonEmpty && original.forall(_text) &&
    original.distinct == original && allocated.distinct == allocated && allocated.toSet == original.toSet

  private def _reference(value: ContextReference): Boolean =
    value != null && _text(value.identity) && _text(value.revision)

  private def _text(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
}
