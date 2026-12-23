package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.simplemodeling.textus.smworkflow.value as V
import StandaloneFixExecution as S

/** Ordered work units of one Task and the related repositories that it names.
  * Units share the Session, the history, the checks and the repair counters of
  * their Task. This owner decides only which unit is next and which conditions
  * are due. It starts no Session and grants no authority.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object TaskComposition {
  val entryLimit = 16

  final case class WorkUnit(identity: String, objective: String, ownedPaths: Vector[String], conditions: Vector[String],
    dependencies: Vector[String])
  /** A delivery that another repository's DelegateTask Session owns. */
  final case class Related(repositoryIdentity: String, requestIdentity: String)
  final case class Composition(units: Vector[WorkUnit], relatedRepositories: Vector[Related])
  /** The implementation result and the candidate on which the unit's checks passed. */
  final case class Finished(identity: String, result: ContextReference, candidateHead: String, candidateTree: String,
    automaticCount: Int)
  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  given Encoder[WorkUnit] = deriveEncoder
  given Decoder[WorkUnit] = deriveDecoder
  given Encoder[Related] = deriveEncoder
  given Decoder[Related] = deriveDecoder
  given Encoder[Composition] = deriveEncoder
  given Decoder[Composition] = deriveDecoder
  given Encoder[Finished] = deriveEncoder
  given Decoder[Finished] = deriveDecoder

  def fromPublic(value: V.GoalTaskComposition): Composition = Composition(
    value.units.toVector.map(unit => WorkUnit(unit.identity, unit.objective, unit.ownedPaths.toVector, unit.conditions.toVector,
      unit.dependencies.toVector)),
    value.relatedRepositories.toVector.map(related => Related(related.repositoryIdentity, related.requestIdentity)))

  def inputC(input: S.Input): Consequence[Unit] = input.composition.fold(Consequence.unit) { composition =>
    val units = composition.units
    val related = composition.relatedRepositories
    val identities = units.map(_.identity)
    for {
      _ <- _require_c(input.task.nonEmpty && input.delegation.isEmpty && input.reviewOrigin.isEmpty && input.commitSelection.isEmpty,
        "only an ordinary Task accepts work units and related repositories")
      _ <- _require_c(units.nonEmpty || related.nonEmpty, "the composition is empty")
      _ <- _require_c(units.size != 1 && units.size <= entryLimit && related.size <= entryLimit,
        s"a Task accepts 2 to $entryLimit work units and up to $entryLimit related repositories")
      _ <- _require_c(units.forall(unit => _text(unit.identity) && _text(unit.objective)) && identities.distinct == identities,
        "every work unit needs its own identity and an objective")
      _ <- _require_c(units.forall(unit => unit.ownedPaths.nonEmpty && unit.ownedPaths.distinct == unit.ownedPaths &&
        unit.ownedPaths.forall(path => GoalPhasePurposeRepair.path(path) && S.owned(path, input.ownedPaths))),
        "a path of a work unit is outside the owned paths of the Task")
      _ <- _require_c(units.isEmpty || (units.forall(_.conditions.nonEmpty) &&
        units.flatMap(_.conditions).sorted == input.conditions.sorted), "every adopted condition must belong to exactly one work unit")
      _ <- _require_c(units.forall(unit => unit.dependencies.distinct == unit.dependencies &&
        !unit.dependencies.contains(unit.identity) && unit.dependencies.forall(identities.contains)),
        "a work unit can depend only on other work units of the same Task")
      _ <- _require_c(_order(units).nonEmpty, "the dependencies of the work units form a cycle")
      _ <- _require_c(related.forall(entry => _text(entry.repositoryIdentity) && _text(entry.requestIdentity) &&
        entry.repositoryIdentity != input.repositoryIdentity) && related.distinct == related,
        "a related repository needs its own repository identity and the identity of its delivery request")
      _ <- _require_c(related.map(_.requestIdentity).distinct.size == related.size,
        "every related repository needs a different delivery request identity")
    } yield ()
  }

  /** The declared order, changed only where a dependency requires it. */
  def ordered(input: S.Input): Vector[WorkUnit] = _order(_units(input)).getOrElse(Vector.empty)

  /** The unit that the retained state is working on. None after the last unit. */
  def active(state: S.State): Option[WorkUnit] = ordered(state.input).drop(_finished(state).size).headOption

  def valid(state: S.State): Boolean = {
    val names = _finished(state).map(_.identity)
    state.finishedUnits.forall(_.nonEmpty) && ordered(state.input).map(_.identity).startsWith(names)
  }

  /** The conditions that must hold now. None when the Task has no units. */
  def due(state: S.State): Option[Vector[String]] = Option.when(_units(state.input).nonEmpty) {
    val reached = ordered(state.input).take(_finished(state).size + 1).flatMap(_.conditions)
    state.input.conditions.filter(reached.contains)
  }

  /** Every selected check has passed. Retain the unit and select the next one. */
  def passedC(state: S.State): Consequence[S.State] = active(state) match {
    case None => Consequence.success(state)
    case Some(unit) => (state.semanticReference, state.candidate) match {
      case (Some(result), Some(candidate)) =>
        val next = state.copy(finishedUnits = Some(_finished(state) :+
          Finished(unit.identity, result, candidate.head, candidate.tree, state.automaticCount)))
        Consequence.success(active(next).fold(next)(following => next.copy(stage = "Implement", findings = Vector.empty,
          message = s"Work unit ${unit.identity} passed its checks; work unit ${following.identity} is next in the same Task")))
      case _ => _refuse_c("a finished work unit needs its implementation result and candidate")
    }
  }

  /** Questions of an earlier unit stay open until the integrated review. */
  def questions(state: S.State, reported: Vector[String]): Vector[String] =
    if (_units(state.input).isEmpty) reported else (state.unresolvedQuestions ++ reported).distinct

  def instruction(state: S.State): Option[String] = due(state).map { conditions =>
    val units = ordered(state.input)
    val total = units.size
    active(state).fold(s"All $total work units of this Task passed their checks. Judge the whole Task and every condition together. ") { unit =>
      s"This Task has $total ordered work units. Work only on unit ${_finished(state).size + 1}, ${unit.identity}: ${unit.objective}. " +
        s"Its paths are ${unit.ownedPaths.mkString(", ")}. Report these conditions as satisfied when they hold: ${conditions.mkString(", ")}. " +
        "Report the conditions of later units as unsatisfied. "
    }
  }

  /** The addition to a provider request. A Task without units stays as it was. */
  def packet(state: S.State): Option[(String, Json)] = instruction(state).map(text => text -> Json.obj(
    "units" -> ordered(state.input).asJson, "finished" -> _finished(state).map(_.identity).asJson,
    "active" -> active(state).map(_.identity).asJson, "dueConditions" -> due(state).asJson))

  private def _units(input: S.Input): Vector[WorkUnit] = input.composition.toVector.flatMap(_.units)
  private def _finished(state: S.State): Vector[Finished] = state.finishedUnits.getOrElse(Vector.empty)
  private def _order(units: Vector[WorkUnit]): Option[Vector[WorkUnit]] = {
    @annotation.tailrec
    def _select_(rest: Vector[WorkUnit], done: Vector[WorkUnit]): Option[Vector[WorkUnit]] =
      if (rest.isEmpty) Some(done)
      else rest.find(unit => unit.dependencies.forall(name => done.exists(_.identity == name))) match {
        case Some(unit) => _select_(rest.filterNot(_.identity == unit.identity), done :+ unit)
        case None => None
      }
    _select_(units, Vector.empty)
  }
  private def _text(value: String): Boolean = value.trim.nonEmpty && !value.exists(_.isControl)
  private def _refuse_c[A](message: String): Consequence[A] = Consequence.stateConflict("Task composition: " + message)
  private def _require_c(condition: Boolean, message: String): Consequence[Unit] =
    if (condition) Consequence.unit else _refuse_c(message)
}
