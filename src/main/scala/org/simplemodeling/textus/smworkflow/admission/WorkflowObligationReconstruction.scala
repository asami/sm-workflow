package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.cncf.workflow.ContextReference

/** Decides which obligations retained facts satisfy. Owners authenticate their
  * facts first and keep admission, persistence and effects. This decision reads
  * nothing, writes nothing and grants no authority.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
private[smworkflow] object WorkflowObligationReconstruction {
  /** Closure completes a whole work unit. A commit alone does not prove it. */
  enum Proof { case Check, Review, Commit, Closure }
  /** Missing evidence has no fact. A failed result is a fact of its own. Lost is a
    * damaged record whose work has no effect outside the Session, so it can be repeated. */
  enum FactState { case Verified, Failed, Unreadable, CrossedWork, ChangedPurpose, Uncertain, Lost }
  enum Status { case Satisfied, Outstanding, Contradicted, Unresolved }
  enum Reason {
    case RecordedWithoutProof, ProvenButUnrecorded, MissingProof, FailedProof,
      UnreadableEvidence, CrossedWork, ChangedPurpose, UncertainEffect, LostRecord
  }

  /** The least work that closes an obligation. It is advice for the owner, which
    * keeps selection, persistence and effects. */
  enum Response {
    case Continue, AssignWork, RunChecks, ReviewOnly, Repair, Close, ObserveEffect, StopForChangedPurpose
  }
  /** What the owner knows about the work result of a scope. */
  enum Work { case NoResult, Candidate, Repairing }

  /** recorded is a progress claim. It never supplies a required proof. */
  final case class Obligation(identity: String, scope: String, prerequisites: Vector[String],
    required: Vector[Proof], recorded: Option[Boolean])
  final case class Fact(scope: String, proof: Proof, state: FactState, reference: ContextReference)
  final case class Finding(reason: Reason, references: Vector[ContextReference])
  /** needsWork is false once a repair answered the finding and only a review can close it. */
  final case class OpenFinding(identity: String, scope: String, needsWork: Boolean)
  final case class Item(obligation: Obligation, status: Status, evidence: Vector[ContextReference],
    uncovered: Vector[Proof], findings: Vector[Finding]) {
    def commits: Vector[ContextReference] = evidence.filter(_.identity.startsWith(commitPrefix))
  }
  final case class Assessment(items: Vector[Item], unrelated: Vector[Fact], notes: Vector[String],
    open: Vector[OpenFinding] = Vector.empty, works: Map[String, Work] = Map.empty) {
    /** An uncertain effect is observed before anything repeats it. A failed proof
      * or an unanswered finding needs a repair. Checks come before the review. */
    def response(item: Item): Response = {
      val scope = item.obligation.scope
      val reasons = item.findings.map(_.reason).toSet
      val work = works.getOrElse(scope, if (item.evidence.nonEmpty ||
        item.obligation.required.contains(Proof.Closure)) Work.Candidate else Work.NoResult)
      if (item.status == Status.Satisfied) Response.Continue
      else if (item.status == Status.Contradicted) Response.StopForChangedPurpose
      else if (item.status == Status.Unresolved) Response.ObserveEffect
      else if (reasons(Reason.FailedProof) || work == Work.Repairing ||
          open.exists(finding => finding.scope == scope && finding.needsWork)) Response.Repair
      else if (item.uncovered.contains(Proof.Check))
        if (work == Work.NoResult) Response.AssignWork else Response.RunChecks
      else if (item.uncovered.contains(Proof.Review)) Response.ReviewOnly
      else Response.Close
    }
    /** The first unsatisfied obligation whose prerequisites are all satisfied. */
    def earliest: Option[Item] = items.find(item => item.status != Status.Satisfied &&
      items.filter(other => item.obligation.prerequisites.contains(other.obligation.scope))
        .forall(_.status == Status.Satisfied))
    /** Effects that must not be repeated. */
    def completedEffects: Vector[ContextReference] = items.flatMap(_.commits).distinct
    def reasons: Vector[Reason] = items.flatMap(_.findings.map(_.reason)).distinct
    def management: WorkflowManagementReconstruction.Assessment = {
      def _texts_(reasons: Set[Reason]): Vector[String] = items.flatMap(item =>
        item.findings.filter(f => reasons(f.reason)).map(f => item.obligation.identity + ": " + f.reason))
      WorkflowManagementReconstruction.Assessment(_texts_(Set(Reason.ChangedPurpose)), Vector.empty,
        _texts_(Set(Reason.UncertainEffect, Reason.UnreadableEvidence)), false,
        items.exists(_.evidence.nonEmpty))
    }
  }

  val commitPrefix = "git-commit:"
  def commitReference(identity: String): ContextReference = ContextReference(commitPrefix + identity, "1")

  /** Fact order never changes the result. Facts of another scope prove nothing. */
  def assess(obligations: Vector[Obligation], facts: Vector[Fact], notes: Vector[String] = Vector.empty,
    open: Vector[OpenFinding] = Vector.empty, works: Map[String, Work] = Map.empty): Assessment = {
    val scopes = obligations.map(_.scope).toSet
    val ordered = facts.distinct.sortBy(f => (f.proof.ordinal, f.state.ordinal, f.reference.identity, f.reference.revision))
    val (related, unrelated) = ordered.partition(fact => scopes(fact.scope))
    Assessment(obligations.map(o => _item(o, related.filter(_.scope == o.scope))), unrelated, notes, open, works)
  }

  /** A compact report for an owner's refusal. It names no private content. */
  def summary(assessment: Assessment): String = {
    val states = assessment.items.map { item =>
      val gaps = if (item.uncovered.isEmpty) "" else " without " + item.uncovered.mkString("/")
      val reasons = if (item.findings.isEmpty) "" else " (" + item.findings.map(_.reason).distinct.mkString(", ") + ")"
      item.obligation.identity + "=" + item.status + gaps + reasons
    }
    (Vector("Earliest unmet obligation: " + assessment.earliest.map(_.obligation.identity).getOrElse("none"),
      "Next response: " + assessment.earliest.map(assessment.response).getOrElse(Response.Continue),
      "Obligations: " + states.mkString("; "),
      "Completed effects to keep: " + assessment.completedEffects.map(_.identity).mkString(", ")) ++
      Option.when(assessment.open.nonEmpty)("Open findings to keep: " + assessment.open.map(finding =>
        finding.identity + " of " + finding.scope).mkString(", ")) ++ assessment.notes)
      .mkString(". ")
  }

  private def _item(obligation: Obligation, facts: Vector[Fact]): Item = {
    def _proves_(proof: Proof): Boolean = facts.exists(f => f.proof == proof && f.state == FactState.Verified)
    val uncovered = obligation.required.distinct.filterNot(_proves_)
    def _finding_(reason: Reason, state: FactState, open: Boolean): Option[Finding] =
      Some(facts.filter(f => f.state == state && (!open || uncovered.contains(f.proof))).map(_.reference))
        .filter(_.nonEmpty).map(Finding(reason, _))
    val changed = _finding_(Reason.ChangedPurpose, FactState.ChangedPurpose, open = false)
    val unreadable = _finding_(Reason.UnreadableEvidence, FactState.Unreadable, open = true)
    val uncertain = _finding_(Reason.UncertainEffect, FactState.Uncertain, open = true)
    val failed = _finding_(Reason.FailedProof, FactState.Failed, open = true)
    val lost = _finding_(Reason.LostRecord, FactState.Lost, open = true)
    val crossed = _finding_(Reason.CrossedWork, FactState.CrossedWork, open = false)
    val explained = facts.filter(_.state != FactState.CrossedWork).map(_.proof).toSet
    val missing = Option.when(uncovered.exists(proof => !explained(proof)))(Finding(Reason.MissingProof, Vector.empty))
    val status = if (changed.nonEmpty) Status.Contradicted
      else if (unreadable.nonEmpty || uncertain.nonEmpty) Status.Unresolved
      else if (uncovered.nonEmpty) Status.Outstanding else Status.Satisfied
    val progress = obligation.recorded match {
      case Some(true) if status != Status.Satisfied => Some(Finding(Reason.RecordedWithoutProof, Vector.empty))
      case Some(false) if status == Status.Satisfied || _proves_(Proof.Commit) =>
        Some(Finding(Reason.ProvenButUnrecorded, Vector.empty))
      case _ => None
    }
    Item(obligation, status, facts.filter(_.state == FactState.Verified).map(_.reference).distinct, uncovered,
      Vector(changed, crossed, unreadable, uncertain, failed, lost, missing, progress).flatten)
  }
}
