package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitTreeChange}
import GoalPhaseNativeCandidateBoundary as B
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeCandidate as C
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E

/** History boundaries for retained diagnostics and accepted Steps.
  * @since   Dec. 14, 2026
  * @version Dec. 30, 2026
  */
private[smworkflow] object GoalPhaseRepairPlanningContinuation {
  final case class Proof(candidate: O.Snapshot, parent: O.CandidateContinuation, paths: Vector[String])
    derives io.circe.Codec.AsObject
  final case class AcceptedPredecessor(commit: O.Commit, continuation: O.CandidateContinuation,
    protectedPaths: Vector[String], candidateRevision: Option[Long], partialCompletion: Option[O.StepCommitChain] = None)
  final case class ProtectedSourceChange(closing: O.Commit, parent: O.Snapshot, commit: O.HistoryCommit,
    files: Vector[GitTreeChange])
  final case class AdoptedDocumentRevision(previous: O.Plan, revised: O.Plan,
    documents: GoalPhaseDocumentSource.Bound, adoptedAt: Long)

  def retainedDocumentRevision(previous: O.Plan, revised: O.Plan,
    previousDocuments: Option[GoalPhaseDocumentSource.Bound], revisedDocuments: Option[GoalPhaseDocumentSource.Bound],
    adoptedAt: Long): Option[AdoptedDocumentRevision] =
    previousDocuments.filter(revisedDocuments.contains).filter(_ =>
      revised.identity == previous.identity && revised.phase == previous.phase &&
        revised.repository == previous.repository && revised.revision != previous.revision
    ).map(AdoptedDocumentRevision(previous, revised, _, adoptedAt))

  def captureC(d: F.Declaration, core: ActionCall.Core, candidate: GoalPhaseNativeCandidate.Saved,
    validation: GoalPhaseNativeValidation.Saved, step: O.Step,
    protectedPaths: Vector[String]): Consequence[Option[Proof]] = for {
    head <- E.executeGitC(core, GitOperation.Head).flatMap(_.valueC)
    original = validation.payload.candidate
    proof <- if (head.value == original.head) Consequence.success(Option.empty[Proof]) else for {
      _ <- if (candidate.payload.candidate.contains(original) &&
          candidate.payload.continuation.isEmpty && candidate.payload.committedWork.isEmpty &&
          candidate.payload.selectedPaths == candidate.payload.stagedPaths &&
          B.pathsOwned(candidate.payload.changedPaths, step.ownedPaths) &&
          validation.payload.selected.forall(c => c.native.isEmpty && !c.carLint &&
            c.dependency.isEmpty && c.metadata.forall(_.source.isEmpty)) &&
          validation.payload.dependency.isEmpty && validation.payload.dependencySource.isEmpty &&
          validation.payload.sourceConsumption.isEmpty) Consequence.unit
        else F.invalid("Planning continuation requires its retained ordinary Step candidate and checks")
      root <- G.rootC(core)
      observed <- G.observeC(core)
      index <- G.indexTreeC(core)
      _ <- if (root == d.target.root.toString && observed.branch == d.target.localBranch &&
          observed.head == head.value && _clean_staged(observed.dirty, candidate.payload.changedPaths))
        Consequence.unit else F.invalid("Planning continuation crosses the repository, branch or staged Step")
      base <- G.commitC(core, original.head)
      lineage <- B.continuationC(core, O.Snapshot(base.identity, base.tree), observed).flatMap(
        _.map(Consequence.success).getOrElse(F.invalid("Planning continuation has no descendant HEAD")))
      protectedInputs = (step.ownedPaths ++ protectedPaths ++ candidate.payload.changedPaths).distinct
      paths <- _planning_paths_c(core, lineage, protectedInputs)
      committed <- _changes_c(core, base.tree, observed.tree)
      indexed <- _changes_c(core, original.tree, index)
      _ <- if (committed.sortBy(_.path.value) == indexed.sortBy(_.path.value)) Consequence.unit
        else F.invalid("The current index does not preserve the retained staged Step bytes")
      value = Proof(O.Snapshot(observed.head, index), lineage, paths)
      _ <- currentC(d, core, value, candidate.payload.changedPaths, step.ownedPaths, beforeIssue = true)
    } yield Some(value)
  } yield proof

  /** The native replay supplies the candidate that was actually checked and closed. */
  def acceptedPredecessorsC(state: O.State, candidates: Vector[C.Payload]): Consequence[Vector[AcceptedPredecessor]] = for {
    prefix <- O.acceptedPrefixC(state)
    gaps = prefix.zipWithIndex.filter { (accepted, _) =>
      accepted.closed.qualifiedCheckpoint.isEmpty && accepted.admittedParent != accepted.effectiveAnchor
    }
    _ <- if (gaps.isEmpty || candidates.map(_.step) == prefix.map(_.closed.step)) Consequence.unit
      else F.invalid("Step strategy has no ordered retained predecessor candidates")
    predecessors <- gaps.foldLeft(Consequence.success(Vector.empty[AcceptedPredecessor])) {
      case (previous, (accepted, index)) => for {
        retained <- previous
        candidate = candidates(index)
        proof <- candidate.continuation.filter(_ => C.acceptedCandidateValid(candidate, accepted))
          .map(Consequence.success).getOrElse(F.invalid("Step strategy predecessor lacks its exact accepted candidate continuation"))
        protectedpaths = (state.plan.steps.take(index + 1).flatMap(_.ownedPaths) ++
          candidates.take(index + 1).flatMap(_.changedPaths)).distinct
      } yield if (candidate.qualifiedStepBase.nonEmpty) retained
        else retained :+ AcceptedPredecessor(accepted.closed.commit, proof, protectedpaths, candidate.sourceRevision.toLongOption,
          accepted.closed.partialCompletion)
    }
  } yield predecessors

  def requireQualifiedC(outstanding: Vector[ProtectedSourceChange]): Consequence[Unit] =
    outstanding match {
      case Vector() => Consequence.unit
      case changes =>
        val first = changes.head
        val commits = changes.map(_.commit.identity).distinct
        val paths = changes.flatMap(_.files.map(_.path.value)).distinct
        F.invalid(s"Intervening commit changes a protected Step or document path: ${first.files.head.path.value}. " +
          s"Found ${paths.size} affected paths across ${commits.size} intervening commits; " +
          s"first affected commit ${first.commit.identity}, accepted closing commit ${first.closing.identity}. " +
          "Describe the exact outstanding scope with describeGoalPhaseProtectedHistoryReview.")
    }

  /** Observe all protected commit effects before deciding which current evidence is needed.
    * Each observation retains the actual first-parent delta for an exact accepted successor.
    */
  private[admission] def assessAcceptedPredecessorsC(core: ActionCall.Core, predecessors: Vector[AcceptedPredecessor],
    protectedPaths: Vector[String], adoptedRevisions: Vector[AdoptedDocumentRevision]): Consequence[Vector[ProtectedSourceChange]] =
    if (predecessors.isEmpty) Consequence.success(Vector.empty)
    else for {
      replacements <- E.executeGitC(core, GitOperation.Replacements).flatMap(_.valueC)
      _ <- if (replacements.isEmpty) Consequence.unit
        else F.invalid("Step strategy cannot verify accepted ancestry through Git replacements")
      impacts <- predecessors.foldLeft(Consequence.success(Vector.empty[ProtectedSourceChange]))((previous, value) =>
        previous.flatMap(found => _assess_predecessor_c(core, value, protectedPaths, adoptedRevisions).map(found ++ _)))
    } yield impacts

  /** A protected-history review may check a newer clean tree when the entire
    * intervening sequence leaves the accepted and current Step scopes intact.
    */
  def protectedReviewCandidateC(core: ActionCall.Core, anchor: O.Snapshot, actual: G.Observed,
    protectedPaths: Vector[String]): Consequence[O.Snapshot] = for {
    proof <- B.continuationC(core, anchor, actual)
    _ <- proof.fold(Consequence.unit) { observed =>
      if (!_linear(observed)) F.invalid("Protected history review requires a linear continuation from the accepted base")
      else observed.lineage.zip(observed.lineage.drop(1)).foldLeft(Consequence.unit) {
        case (prior, (next, parent)) => for {
          _ <- prior
          files <- _changes_c(core, parent.tree, next.tree)
          _ <- if (files.isEmpty == (parent.tree == next.tree)) Consequence.unit
            else F.invalid("Protected history review has a contradictory Git tree delta")
          changes <- protectedSourceChangesC(files, protectedPaths)
          _ <- changes.headOption.fold(Consequence.unit)(change =>
            F.invalid("Protected history review continuation changes a protected path: " + change.path.value))
        } yield ()
      }
    }
  } yield O.Snapshot(actual.head, actual.tree)

  private def _assess_predecessor_c(core: ActionCall.Core, value: AcceptedPredecessor,
    protectedpaths: Vector[String], adoptedrevisions: Vector[AdoptedDocumentRevision]): Consequence[Vector[ProtectedSourceChange]] = for {
    _ <- value.continuation.lineage.foldLeft(Consequence.unit)((checked, commit) => checked.flatMap(_ =>
      G.commitC(core, commit.identity).flatMap(actual =>
        if (actual.tree == commit.tree && actual.parents == commit.parents) Consequence.unit
        else F.invalid("Step strategy history differs from the retained Git lineage"))))
    _ <- _accepted_commit_c(core, value)
    lineage <- _first_parent_lineage_c(core, value.continuation)
    // The closed successor already qualified its exact candidate on this
    // parent. The gap must preserve previously accepted work and the selected
    // requirements. The newly issued Step uses the closed successor as its base.
    protectedinputs = (value.protectedPaths ++ protectedpaths).distinct
    // A merge is checked against its first parent so its entire applied delta
    // is included. Consume each adopted transition at most once in Git order.
    edges = lineage.zip(lineage.drop(1)).reverse
    assessed <- edges.foldLeft(Consequence.success((Set.empty[Long], Vector.empty[ProtectedSourceChange]))) {
      case (previous, (next, parent)) => for {
        state <- previous
        (used, impacts) = state
        files <- _changes_c(core, parent.tree, next.tree)
        _ <- if (files.isEmpty == (parent.tree == next.tree)) Consequence.unit
          else F.invalid("Step strategy history has a contradictory Git tree delta")
        protectedfiles <- protectedPredecessorChangesC(files, protectedinputs)
        applicable = adoptedrevisions.filter(revision =>
          value.candidateRevision.exists(revision.adoptedAt <= _) && !used(revision.adoptedAt))
        adopted <- _adopted_source_change_c(core, files, protectedinputs, applicable)
        (revision, narrative) = adopted
        nextimpacts = if (revision.nonEmpty || narrative || protectedfiles.isEmpty) impacts
          else impacts :+ ProtectedSourceChange(value.commit, O.Snapshot(parent.identity, parent.tree), next, protectedfiles)
      } yield (used ++ revision, nextimpacts)
    }
  } yield assessed._2

  private def _accepted_commit_c(core: ActionCall.Core, value: AcceptedPredecessor): Consequence[Unit] = for {
    _ <- value.partialCompletion match {
      case None if value.commit.parent == value.continuation.parent.head => Consequence.unit
      case Some(chain) if O.validStepCommitChain(chain) && chain.originalParent == value.continuation.parent &&
          chain.completion == value.commit =>
        G.commitC(core, chain.partial.identity).flatMap(actual =>
          if (actual.parents == Vector(chain.partial.parent) && actual.tree == chain.partial.tree) Consequence.unit
          else F.invalid("Step strategy predecessor differs from its accepted partial Git commit"))
      case _ => F.invalid("Step strategy predecessor differs from its admitted parent or partial completion")
    }
    actual <- G.commitC(core, value.commit.identity)
    _ <- if (actual.parents == Vector(value.commit.parent) && actual.tree == value.commit.tree) Consequence.unit
      else F.invalid("Step strategy predecessor differs from its accepted Git commit")
  } yield ()

  private def _first_parent_lineage_c(core: ActionCall.Core,
    proof: O.CandidateContinuation): Consequence[Vector[O.HistoryCommit]] = {
    val anchor = proof.lineage.last
    val retained = proof.lineage.map(commit => commit.identity -> commit).toMap
    def _follow_(identity: String, lineage: Vector[O.HistoryCommit]):
      Consequence[Vector[O.HistoryCommit]] =
      if (lineage.size >= 256 || lineage.exists(_.identity == identity))
        F.invalid("Step strategy first-parent ancestry exceeded its bound or contains a cycle")
      else {
        val observed = retained.get(identity).map(Consequence.success).getOrElse(
          G.commitC(core, identity).map(commit => O.HistoryCommit(commit.identity, commit.tree, commit.parents)))
        observed.flatMap { commit =>
          val nextlineage = lineage :+ commit
          if (commit.identity == anchor.identity) {
            val firstparent = O.CandidateContinuation(proof.parent, nextlineage)
            if (O.continuationValid(O.Snapshot(anchor.identity, anchor.tree), firstparent))
              Consequence.success(nextlineage)
            else F.invalid("Step strategy first-parent ancestry differs from its retained endpoints")
          } else commit.parents.headOption match {
            case Some(parent) => _follow_(parent, nextlineage)
            case None => F.invalid("Step strategy first-parent ancestry does not reach the preceding accepted commit")
          }
        }
      }
    _follow_(proof.parent.head, Vector.empty)
  }

  private def _adopted_source_change_c(core: ActionCall.Core, files: Vector[GitTreeChange], protectedpaths: Vector[String],
    revisions: Vector[AdoptedDocumentRevision]): Consequence[(Option[Long], Boolean)] =
    files match {
      case Vector(change) if change.status == "M" && _regular_source_change(change) &&
          !_disjoint(change.path.value, protectedpaths) =>
        val selected = revisions.filter(_.documents.source.phasePath == change.path.value)
        if (selected.isEmpty && !_phase_document(change.path.value)) Consequence.success(Option.empty[Long] -> false)
        else for {
          before <- _blob_text_c(core, change.oldBlob.get)
          after <- _blob_text_c(core, change.newBlob.get)
          matched <- adoptedDocumentChangeC(files, selected, before, after)
        } yield matched -> (matched.isEmpty && phaseNarrativeChange(files, before, after))
      case _ => Consequence.success(Option.empty[Long] -> false)
    }

  /** The Session retains its own Plan, so the prose of a Phase document can be
    * updated between Steps. The checklist and the Plan block stay protected. */
  private[admission] def phaseNarrativeChange(files: Vector[GitTreeChange], before: String, after: String): Boolean =
    files match {
      case Vector(change) => change.status == "M" && _regular_source_change(change) &&
        _phase_document(change.path.value) && GoalPhaseDocumentPlan.selectedPlanUnchanged(before, after)
      case _ => false
    }

  private def _phase_document(path: String): Boolean =
    path != "docs/phase/README.md" && _planning_path(path) && !path.endsWith("-checklist.md")

  private[admission] def adoptedDocumentChangeC(files: Vector[GitTreeChange], revisions: Vector[AdoptedDocumentRevision],
    before: String, after: String): Consequence[Option[Long]] =
    files match {
      case Vector(change) if change.status == "M" && _regular_source_change(change) =>
        revisions.filter(_.documents.source.phasePath == change.path.value).foldLeft(
          Consequence.success(Vector.empty[Long])) { (prior, revision) => for {
            found <- prior
            matches <- GoalPhaseDocumentPlan.matchesRevisionC(before, after, revision.previous, revision.revised,
              revision.documents.bindings)
          } yield if (matches) found :+ revision.adoptedAt else found
        }.map {
          case Vector(revision) => Some(revision)
          case _ => None
        }
      case _ => Consequence.success(None)
    }

  private def _blob_text_c(core: ActionCall.Core, identity: GitObjectId): Consequence[String] = for {
    blob <- E.executeGitC(core, GitOperation.BlobContent(identity)).flatMap(_.valueC)
    text <- blob.text.filter(value => !value.contains('\u0000') &&
      value.getBytes(StandardCharsets.UTF_8).toVector == blob.bytes).map(Consequence.success)
      .getOrElse(F.invalid("Adopted Phase document requires complete UTF-8 Git text"))
  } yield text

  private[admission] def protectedPredecessorChangesC(files: Vector[GitTreeChange],
    protectedPaths: Vector[String]): Consequence[Vector[GitTreeChange]] = {
    val remaining = files.filterNot(change =>
      change.status == "M" && change.oldMode == change.newMode &&
        (change.newMode == "160000" || change.newMode == "100755") &&
        change.oldBlob.nonEmpty && change.newBlob.nonEmpty && change.oldBlob != change.newBlob &&
        _disjoint(change.path.value, protectedPaths))
    protectedSourceChangesC(remaining, protectedPaths)
  }

  private[admission] def protectedSourceChangesC(files: Vector[GitTreeChange],
    protectedPaths: Vector[String]): Consequence[Vector[GitTreeChange]] =
    files.find(change => !_regular_source_change(change)) match {
      case Some(change) => F.invalid("Intervening commit has an unsupported source change: " + change.path.value)
      case None => Consequence.success(files.filterNot(change => _disjoint(change.path.value, protectedPaths)))
    }

  private[admission] def acceptedSourceChangesC(files: Vector[GitTreeChange],
    protectedPaths: Vector[String]): Consequence[Unit] =
    files.find(change => !_disjoint(change.path.value, protectedPaths)) match {
      case Some(change) => F.invalid("Intervening commit changes a protected Step or document path: " + change.path.value)
      case None => files.find(change => !_regular_source_change(change)) match {
        case Some(change) => F.invalid("Intervening commit has an unsupported source change: " + change.path.value)
        case None => Consequence.unit
      }
    }

  private def _regular_source_change(change: GitTreeChange): Boolean = {
    val regularold = change.oldMode == "100644" && change.oldBlob.nonEmpty
    val regularnew = change.newMode == "100644" && change.newBlob.nonEmpty
    val absentold = change.oldMode == "000000" && change.oldBlob.isEmpty
    val absentnew = change.newMode == "000000" && change.newBlob.isEmpty
    change.status match {
      case "A" => absentold && regularnew
      case "M" => regularold && regularnew && change.oldBlob != change.newBlob
      case "D" => regularold && absentnew
      case _ => false
    }
  }

  private def _disjoint(path: String, protectedpaths: Vector[String]): Boolean =
    !protectedpaths.exists(owned => B.covers(owned, path) || B.covers(path, owned))

  def valid(proof: Proof, original: O.Snapshot): Boolean =
    proof != null && proof.candidate != null && proof.parent != null && _linear(proof.parent) &&
      proof.parent.lineage.size > 1 && proof.parent.lineage.last.identity == original.head &&
      O.continuationValid(O.Snapshot(original.head, proof.parent.lineage.last.tree), proof.parent) &&
      proof.candidate.head == proof.parent.parent.head && GitObjectId.parseC(proof.candidate.tree).isSuccess &&
      proof.paths != null && proof.paths.nonEmpty && proof.paths == proof.paths.distinct.sorted &&
      proof.paths.forall(_planning_path)

  def currentC(d: F.Declaration, core: ActionCall.Core, proof: Proof, staged: Vector[String],
    owned: Vector[String], beforeIssue: Boolean): Consequence[Unit] = for {
    root <- G.rootC(core)
    current <- G.observeC(core)
    index <- G.indexTreeC(core)
    _ <- if (root == d.target.root.toString && current.branch == d.target.localBranch &&
        current.head == proof.candidate.head && current.tree == proof.parent.parent.tree &&
        index == proof.candidate.tree && (if (beforeIssue) _clean_staged(current.dirty, staged)
          else _repair_worktree(current.dirty, staged, owned)))
      Consequence.unit else F.invalid("The workspace no longer matches the issued planning continuation")
    _ <- if (beforeIssue)
      GoalPhaseNativeCandidate.verifyIndexedBytesC(core, proof.parent.parent, index, staged)
      else Consequence.unit
    _ <- if (!beforeIssue) Consequence.unit else for {
      same <- G.observeC(core)
      sameIndex <- G.indexTreeC(core)
      sameRoot <- G.rootC(core)
      _ <- if (same == current && sameIndex == index && sameRoot == root) Consequence.unit
        else F.invalid("The workspace changed while confirming the staged repair files")
    } yield ()
  } yield ()

  private def _linear(value: O.CandidateContinuation): Boolean =
    value.lineage.zip(value.lineage.drop(1)).forall((next, previous) => next.parents == Vector(previous.identity))

  private def _planning_paths_c(core: ActionCall.Core, lineage: O.CandidateContinuation,
    protectedpaths: Vector[String], allowPlanningJournalAdditions: Boolean = false): Consequence[Vector[String]] =
    if (!_linear(lineage)) F.invalid("Planning continuation requires linear commits")
    else lineage.lineage.zip(lineage.lineage.drop(1)).foldLeft(Consequence.success(Vector.empty[String])) {
      case (previous, (next, parent)) => for {
        retained <- previous
        files <- _changes_c(core, parent.tree, next.tree)
        _ <- if (planningChangesAllowed(files, protectedpaths, allowPlanningJournalAdditions)) Consequence.unit
          else F.invalid("Intervening commit changes protected inputs or files outside Phase planning documents")
      } yield (retained ++ files.map(_.path.value)).distinct.sorted
    }

  private def _planning_path(path: String): Boolean =
    path == "docs/phase/README.md" || path.matches("docs/phase/phase-[A-Za-z0-9][A-Za-z0-9.-]*\\.md")

  private val _planning_journal_path =
    """docs/journal/([0-9]{4})/(0[1-9]|1[0-2])/\1-\2-(0[1-9]|[12][0-9]|3[01])-[a-z0-9]+(?:-[a-z0-9]+)*\.md"""

  private[admission] def planningChangesAllowed(files: Vector[GitTreeChange], protectedPaths: Vector[String],
    allowPlanningJournalAdditions: Boolean): Boolean =
    files.exists(change => _planning_path(change.path.value)) && files.forall { change =>
      val path = change.path.value
      val regular = change.newMode == "100644" && change.newBlob.nonEmpty
      val added = change.status == "A" && change.oldMode == "000000" && change.oldBlob.isEmpty
      val modified = change.status == "M" && change.oldMode == "100644" && change.oldBlob.nonEmpty
      val unprotected = _disjoint(path, protectedPaths)
      regular && unprotected && (
        (_planning_path(path) && (added || modified)) ||
          (allowPlanningJournalAdditions && added && path.matches(_planning_journal_path)))
    }

  private def _clean_staged(dirty: Vector[G.DirtyPath], staged: Vector[String]): Boolean =
    dirty.filterNot(_.index == '!').map(_.path).sorted == staged.sorted &&
      B.scopedDirty(dirty, staged, true)

  private def _repair_worktree(dirty: Vector[G.DirtyPath], staged: Vector[String], owned: Vector[String]): Boolean =
    dirty.filter(row => "MADT".contains(row.index)).map(_.path).sorted == staged.sorted &&
      B.scopedDirty(dirty, owned, false) &&
      dirty.forall(row => row.index == '!' || owned.exists(B.covers(_, row.path)) && row.renamedFrom.isEmpty)

  private def _changes_c(core: ActionCall.Core, before: String, after: String): Consequence[Vector[GitTreeChange]] = for {
    left <- GitObjectId.parseC(before)
    right <- GitObjectId.parseC(after)
    result <- E.executeGitC(core, GitOperation.TreeChanges(left, right)).flatMap(_.valueC)
  } yield result
}
