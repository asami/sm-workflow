package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import java.util.regex.Pattern
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitTreeChange}
import org.goldenport.cncf.workspace.{FileTarget, WorkspaceFilePath, WorkspaceId}
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E
import GoalPhaseNativeCandidateBoundary as B
import GoalPhaseNativeCandidate as C

/** Binds a new Step candidate to the same indexed product changes after later planning edits.
  * @since   Nov. 29, 2026
  * @version Dec. 30, 2026
  */
private[smworkflow] object GoalPhaseAdmissionResumeCandidate {
  final case class Document(path: String, previousBlob: String, currentBlob: String)
  object Document {
    given Encoder[Document] = deriveEncoder
    given Decoder[Document] = deriveDecoder
  }
  final case class Proof(snapshot: O.Snapshot, continuation: O.CandidateContinuation, documents: Vector[Document],
    phasePath: String, checklistPath: String)
  object Proof {
    given Encoder[Proof] = deriveEncoder
    given Decoder[Proof] = deriveDecoder
  }

  private final case class Observation(root: String, git: G.Observed, snapshot: O.Snapshot)
  private final case class Planning(phase: String, checklist: String, stepids: Vector[String], cursor: Int,
    protectedids: Set[String], owned: Vector[String])
  private final case class Section(heading: String, stepid: Option[String], lines: Vector[String])
  private val _heading = "^(#{1,6})[ \\t]+(.+?)[ \\t]*$".r
  private val _fence = "^ {0,3}(`{3,}|~{3,})(.*)$".r
  private val _nested_fence = "^\\s*(?:(?:>|[-+*]|[0-9]+[.)])[ \\t]*)+(?:`{3,}|~{3,})".r
  private val _check = "^- \\[([ xX])\\] ([A-Za-z0-9][A-Za-z0-9_.-]{0,127}):[ \\t]*.*$".r
  private val _global_markdown = "^\\s*(?:\\[[^]]+\\]:|<[/!?A-Za-z]).*$".r
  private val _ownership = "## Ownership and boundaries"
  private val _component_token = "[a-z][a-z0-9]*(?:[-.][a-z0-9]+)*"
  private val _component = "(?:" + _component_token + "|`" + _component_token + "`)"
  private val _later_producer = ("(?<!`)`(" + _component_token + ")` owns\\b").r
  private val _owner_sentence = ("(?:- )?(?:(" + _component_token + ")|`(" + _component_token + ")`) owns (.+)\\.").r
  private val _consumer_sentence = ("Phase [A-Za-z0-9][A-Za-z0-9.-]* " + _component +
    " is a consumer of that new functionality\\.").r
  private val _obligation = ("\\bADMISSION\\b|(?i:\\b(?:must|shall|should|required|requires|prohibit\\w*|never|always|" +
    "cannot|does not|do not|may only|acceptance|accepted|compile|fixcheck|review|tests?|testonly|checks?|validation|" +
    "conditions?|approve\\w*|approval|authority|authoriz\\w*|permission|purpose|obligations?|gates?|" +
    "push\\w*|synchroni[sz]\\w*|commit\\w*|publish\\w*|deploy\\w*|merg\\w*|replay\\w*)\\b|" +
    "^\\s*(?:[-*]\\s*)?(?:reuse|keep|preserve|use|require|ensure|admit|reject)\\b)").r
  private val _common_words = Set("a", "an", "and", "for", "in", "its", "of", "on", "or", "that", "the", "this", "to", "with")

  def captureC(d: F.Declaration, core: ActionCall.Core, candidate: GoalPhaseNativeCandidate.Saved,
    controller: O.State, documents: Option[GoalPhaseDocumentSource.Bound]): Consequence[Option[Proof]] = for {
    original <- candidate.payload.candidate.map(Consequence.success).getOrElse(_invalid("the original candidate is absent"))
    observed <- _observe_c(d, core)
    _ <- C.requireQualifiedFixturesC(candidate.payload, observed.git.dirty)
    proof <- if (original == observed.snapshot) Consequence.success(Option.empty[Proof])
      else for {
        planning <- _planning_c(candidate.payload, controller, documents.map(_.source))
        originalcommit <- G.commitC(core, original.head)
        originalparent = O.Snapshot(original.head, originalcommit.tree)
        lineage <- _continuation_c(core, originalparent, observed.git)
        continuation <- _continuation_c(core, controller.tipSnapshot, observed.git)
        _ <- _check_c(_linear_to(lineage, original.head), "planning history between the two candidates is not linear")
        _ <- lineage.lineage.sliding(2).foldLeft(Consequence.unit) { (prior, pair) => for {
          _ <- prior
          changes <- _tree_changes_c(core, pair.last.tree, pair.head.tree)
          _ <- _check_c(candidate.payload.qualifiedStepBase.forall(_.disjointPaths(changes.map(_.path.value))),
            "intervening planning history touches a qualified fixture path")
          changed <- _documents_c(changes, planning)
          _ <- _check_c(changed.forall(doc => !candidate.payload.changedPaths.contains(doc.path)),
            "intervening planning history touches the original staged Step delta")
          _ <- _compare_documents_c(core, planning, changed)
        } yield () }
        committed <- _tree_changes_c(core, originalparent.tree, observed.git.tree)
        indexed <- _tree_changes_c(core, original.tree, observed.snapshot.tree)
        _ <- _check_c(committed.nonEmpty && committed.sortBy(_.path.value) == indexed.sortBy(_.path.value),
          "current index does not preserve the exact original Step delta")
        changed <- _documents_c(committed, planning)
        value = Proof(observed.snapshot, continuation, changed, planning.phase, planning.checklist)
        _ <- _check_c(valid(value, controller.tipSnapshot, original), "planning proof does not contain the exact original ancestry")
        _ <- _compare_documents_c(core, planning, changed)
        _ <- _current_c(d, core, candidate.payload, observed, planning, value, original)
      } yield Some(value)
  } yield proof

  def currentC(d: F.Declaration, core: ActionCall.Core, candidate: GoalPhaseNativeCandidate.Saved,
    controller: O.State, proof: Proof, originalCandidate: O.Snapshot): Consequence[Unit] = for {
    planning <- _retained_planning_c(candidate, controller, proof)
    observed <- _retained_observation_c(d, core, proof, proof.snapshot.tree)
    _ <- _compare_documents_c(core, planning, proof.documents)
    _ <- _current_c(d, core, candidate.payload, observed, planning, proof, originalCandidate)
  } yield ()

  /** The ordinary closure owner has already authenticated the exact reviewed-to-admitted index delta. */
  def closureC(d: F.Declaration, core: ActionCall.Core, candidate: GoalPhaseNativeCandidate.Saved,
    controller: O.State, proof: Proof, originalCandidate: O.Snapshot,
    admittedIndex: String, admittedClosurePaths: Vector[String]): Consequence[Unit] =
    if (proof != null && proof.snapshot != null && admittedIndex == proof.snapshot.tree && admittedClosurePaths == Vector.empty)
      currentC(d, core, candidate, controller, proof, originalCandidate)
    else for {
      planning <- _retained_planning_c(candidate, controller, proof)
      _ <- _check_c(_oid(admittedIndex) && admittedIndex != proof.snapshot.tree && admittedClosurePaths != null &&
        admittedClosurePaths.nonEmpty && admittedClosurePaths.distinct == admittedClosurePaths &&
        admittedClosurePaths.forall(path => WorkspaceFilePath.parseC(path).toOption.exists(_.value == path)),
        "closure index and paths do not describe an admitted change")
      observed <- _retained_observation_c(d, core, proof, admittedIndex)
      _ <- C.requireQualifiedFixturesC(candidate.payload, observed.git.dirty)
      oid <- GitObjectId.parseC(observed.snapshot.head)
      pending <- E.executeGitC(core, GitOperation.PendingPaths(oid)).flatMap(_.valueC)
      paths = pending.map(_.value)
      originalpaths <- candidate.payload.qualifiedStepBase match {
        case None => Consequence.success(candidate.payload.changedPaths)
        case Some(qualified) => _original_physical_delta_c(core, candidate.payload, proof, originalCandidate, qualified)
          .map(_.map(_.path.value))
      }
      _ <- _check_c(paths.sorted == (originalpaths ++ admittedClosurePaths).distinct.sorted,
        "staged paths differ from the reviewed Step and its admitted closure changes")
      _ <- _compare_documents_c(core, planning, proof.documents)
      _ <- _working_c(d, core, observed, planning, proof, paths)
    } yield ()

  def valid(proof: Proof, anchor: O.Snapshot, original: O.Snapshot): Boolean =
    _proof_shape(proof, anchor) && original != null && _oid(original.head) && _oid(original.tree) &&
      original.tree != proof.snapshot.tree && _linear_to(proof.continuation, original.head)

  private def _proof_shape(proof: Proof, anchor: O.Snapshot): Boolean =
    proof != null && proof.snapshot != null && O.continuationValid(anchor, proof.continuation) &&
      proof.snapshot.head == proof.continuation.parent.head && _oid(proof.snapshot.tree) &&
      GoalPhaseDocumentSource.validateC(GoalPhaseDocumentSource.Source(proof.phasePath, proof.checklistPath)).isSuccess &&
      proof.documents != null && proof.documents.nonEmpty && proof.documents.size <= 2 &&
      proof.documents.forall(doc => doc != null && (doc.path == proof.phasePath || doc.path == proof.checklistPath) &&
        _oid(doc.previousBlob) && _oid(doc.currentBlob) && doc.previousBlob != doc.currentBlob) &&
      proof.documents.map(_.path).distinct == proof.documents.map(_.path).sorted

  private def _retained_planning_c(candidate: GoalPhaseNativeCandidate.Saved, controller: O.State,
    proof: Proof): Consequence[Planning] = for {
    _ <- _check_c(_proof_shape(proof, controller.tipSnapshot) && candidate.payload.candidate.contains(proof.snapshot) &&
      candidate.payload.continuation.contains(proof.continuation), "current candidate differs from the saved planning proof")
    planning <- _planning_c(candidate.payload, controller, Some(GoalPhaseDocumentSource.Source(proof.phasePath, proof.checklistPath)))
  } yield planning

  private def _retained_observation_c(d: F.Declaration, core: ActionCall.Core, proof: Proof,
    index: String): Consequence[Observation] = for {
    observed <- _observe_c(d, core)
    _ <- _check_c(observed.snapshot == O.Snapshot(proof.snapshot.head, index) &&
      observed.git.tree == proof.continuation.parent.tree, "current repository differs from the saved planning proof")
  } yield observed

  private def _linear_to(continuation: O.CandidateContinuation, original: String): Boolean = {
    val index = continuation.lineage.indexWhere(_.identity == original)
    index > 0 && continuation.lineage.take(index + 1).sliding(2)
      .forall(pair => pair.head.parents == Vector(pair.last.identity))
  }

  private def _observe_c(d: F.Declaration, core: ActionCall.Core): Consequence[Observation] = for {
    root <- G.rootC(core)
    actual <- G.observeC(core)
    index <- G.indexTreeC(core)
    _ <- _check_c(root == d.target.root.toString && actual.branch == d.target.localBranch,
      "repository root or branch differs from the selected Step")
  } yield Observation(root, actual, O.Snapshot(actual.head, index))

  private def _continuation_c(core: ActionCall.Core, anchor: O.Snapshot, actual: G.Observed):
      Consequence[O.CandidateContinuation] = B.continuationC(core, anchor, actual).flatMap(
    _.map(Consequence.success).getOrElse(_invalid("the current HEAD has not advanced from its retained anchor")))

  private def _tree_changes_c(core: ActionCall.Core, before: String, after: String): Consequence[Vector[GitTreeChange]] = for {
    left <- GitObjectId.parseC(before)
    right <- GitObjectId.parseC(after)
    changes <- E.executeGitC(core, GitOperation.TreeChanges(left, right)).flatMap(_.valueC)
  } yield changes

  private def _planning_c(payload: GoalPhaseNativeCandidate.Payload, controller: O.State,
    source: Option[GoalPhaseDocumentSource.Source]): Consequence[Planning] = for {
    step <- controller.plan.steps.lift(controller.cursor).map(Consequence.success)
      .getOrElse(_invalid("a current Step is required"))
    selected <- GoalPhaseDocumentSource.validateC(source.getOrElse(_conventional_source(controller)))
    _ <- _check_c(payload.step == step.identity && payload.stepEvidence.isEmpty && payload.committedWork.isEmpty &&
      payload.dependencyAdmission.isEmpty && payload.dependency.isEmpty && payload.dependencySourceCapture.isEmpty &&
      B.pathsOwned(payload.changedPaths, step.ownedPaths), "candidate does not describe ordinary work in this Step")
    ids = controller.plan.effectiveAcceptance.toVector.flatMap(_.conditions)
      .filter(c => c.scope == "step" || c.scope == "all").map(_.identity).toSet + step.identity
  } yield Planning(selected.phasePath, selected.checklistPath, controller.plan.steps.map(_.identity),
    controller.cursor, ids, step.ownedPaths)

  private def _conventional_source(controller: O.State): GoalPhaseDocumentSource.Source = {
    val base = "docs/phase/phase-" + controller.plan.phase
    GoalPhaseDocumentSource.Source(base + ".md", base + "-checklist.md")
  }

  private def _documents_c(changes: Vector[GitTreeChange], planning: Planning): Consequence[Vector[Document]] = {
    val paths = changes.map(_.path.value)
    if (paths.distinct != paths || !changes.forall(c =>
        (c.path.value == planning.phase || c.path.value == planning.checklist) && planning.owned.contains(c.path.value) &&
        c.status == "M" && c.oldMode == "100644" && c.newMode == "100644" && c.oldBlob.nonEmpty &&
        c.newBlob.nonEmpty && c.oldBlob != c.newBlob))
      _invalid("intervening history changes files outside the owned planning documents")
    else Consequence.success(changes.map(c => Document(c.path.value, c.oldBlob.get.value, c.newBlob.get.value)).sortBy(_.path))
  }

  private def _compare_documents_c(core: ActionCall.Core, planning: Planning, documents: Vector[Document]): Consequence[Unit] =
    documents.foldLeft(Consequence.unit) { (prior, doc) => for {
      _ <- prior
      oldtext <- _blob_c(core, doc.previousBlob)
      current <- _blob_c(core, doc.currentBlob)
      _ <- _document_c(planning, doc.path, oldtext, current)
    } yield () }

  private def _blob_c(core: ActionCall.Core, value: String): Consequence[String] = for {
    oid <- GitObjectId.parseC(value)
    blob <- E.executeGitC(core, GitOperation.BlobContent(oid)).flatMap(_.valueC)
    result <- blob.text.map(Consequence.success).getOrElse(_invalid("planning blob is not complete text"))
  } yield result

  private def _current_c(d: F.Declaration, core: ActionCall.Core, payload: GoalPhaseNativeCandidate.Payload,
    observed: Observation, planning: Planning, proof: Proof, original: O.Snapshot): Consequence[Unit] = for {
    _ <- C.requireQualifiedFixturesC(payload, observed.git.dirty)
    oid <- GitObjectId.parseC(observed.snapshot.head)
    pending <- E.executeGitC(core, GitOperation.PendingPaths(oid)).flatMap(_.valueC)
    diff <- E.executeGitC(core, GitOperation.PendingDiff(oid)).flatMap(_.valueC)
    paths = pending.map(_.value)
    _ <- _check_c(!diff.isBinary && !proof.documents.exists(doc => paths.contains(doc.path)),
      "staged Step paths or textual delta differ from the original candidate")
    _ <- payload.qualifiedStepBase match {
      case None => _check_c(paths == payload.changedPaths && payload.diff.contains(diff.text),
        "staged Step paths or textual delta differ from the original candidate")
      case Some(qualified) => for {
        originaldelta <- _original_physical_delta_c(core, payload, proof, original, qualified)
        currentdelta <- _tree_changes_c(core, observed.git.tree, observed.snapshot.tree)
        _ <- _check_c(paths.sorted == currentdelta.map(_.path.value).sorted &&
          originaldelta.sortBy(_.path.value) == currentdelta.sortBy(_.path.value),
          "the current index does not preserve the original pending Step delta")
      } yield ()
    }
    _ <- _working_c(d, core, observed, planning, proof, paths)
  } yield ()

  private def _original_physical_delta_c(core: ActionCall.Core, payload: GoalPhaseNativeCandidate.Payload,
    proof: Proof, original: O.Snapshot, qualified: GoalPhaseProtectedHistoryReview.QualifiedStepBase):
      Consequence[Vector[GitTreeChange]] = for {
    _ <- _check_c(valid(proof, qualified.snapshot, original), "the exact original checked candidate is absent from the planning proof")
    parent <- proof.continuation.lineage.find(_.identity == original.head).map(Consequence.success)
      .getOrElse(_invalid("the original checkpoint tree is absent from the planning proof"))
    delta <- _tree_changes_c(core, parent.tree, original.tree)
    paths = delta.map(_.path.value)
    _ <- _check_c(paths.nonEmpty && B.pathsOwned(paths, payload.selectedPaths) && qualified.disjointPaths(paths),
      "the original pending delta crosses selected Step or qualified fixture paths")
  } yield delta

  private def _working_c(d: F.Declaration, core: ActionCall.Core, observed: Observation, planning: Planning,
    proof: Proof, paths: Vector[String]): Consequence[Unit] = {
    val bypath = proof.documents.map(doc => doc.path -> doc).toMap
    for {
      _ <- observed.git.dirty.foldLeft(Consequence.unit) { (prior, entry) => prior.flatMap { _ =>
        if (entry.unmerged || entry.renamedFrom.nonEmpty) _invalid("candidate has renamed or unmerged work")
        else if (entry.worktree == ' ' && "MAD".contains(entry.index) && paths.contains(entry.path)) Consequence.unit
        else if (entry.index == ' ' && entry.worktree == 'M' && bypath.contains(entry.path)) for {
          previous <- _blob_c(core, bypath(entry.path).previousBlob)
          current <- _blob_c(core, bypath(entry.path).currentBlob)
          actual <- _worktree_text_c(core, entry.path)
          _ <- _document_c(planning, entry.path, current, actual)
          _ <- _document_c(planning, entry.path, previous, actual)
        } yield ()
        else if (entry.index == '?' && entry.worktree == '?' && entry.path.startsWith("docs/journal/") &&
            entry.path.endsWith(".md") && !B.touches(entry, planning.owned))
          _worktree_text_c(core, entry.path).map(_ => ())
        else _invalid("dirty work crosses the retained Step and its planning documents")
      } }
      after <- _observe_c(d, core)
      _ <- _check_c(after == observed, "repository observations changed during planning proof acquisition")
    } yield ()
  }

  private def _worktree_text_c(core: ActionCall.Core, value: String): Consequence[String] = for {
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    path <- WorkspaceFilePath.parseC(value)
    file <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path)
    result <- file.text.map(Consequence.success).getOrElse(_invalid("planning worktree file is absent"))
  } yield result

  private def _document_c(planning: Planning, path: String, before: String, after: String): Consequence[Unit] =
    _check_c(planning.owned.contains(path) && (if (path == planning.phase)
      phaseCompatible(before, after, planning.stepids, planning.cursor, planning.protectedids)
      else path == planning.checklist && checklistCompatible(before, after, planning.stepids, planning.cursor, planning.protectedids)),
      "planning document changes current Step or global requirements: " + path)

  private[admission] def phaseCompatible(before: String, after: String, steps: Vector[String], cursor: Int,
    protectedIds: Set[String]): Boolean = {
    val later = steps.drop(cursor + 1).toSet
    val compatible = for {
      selected <- steps.lift(cursor)
      left <- _sections(before, steps)
      right <- _sections(after, steps)
      producers = right.filter(_.stepid.exists(later)).flatMap { section =>
        val prose = _unfenced_prose(section.lines)
        val words = _words(prose)
        _later_producer.findAllMatchIn(prose).map(m => m.group(1) -> words).toVector
      }.groupMap(_._1)(_._2)
    } yield left.map(_.heading) == right.map(_.heading) && left.flatMap(_.stepid).contains(selected) &&
      left.zip(right).forall { (original, current) =>
        if (original.lines == current.lines) true
        else if (original.heading == _ownership && original.stepid.isEmpty)
          _ownership_compatible(original.lines, current.lines, protectedIds, producers) &&
            _protected_blocks(original.lines, protectedIds) == _protected_blocks(current.lines, protectedIds)
        else original.stepid.exists(later) &&
          _protected_blocks(original.lines, protectedIds) == _protected_blocks(current.lines, protectedIds)
      }
    compatible.contains(true)
  }

  private def _sections(value: String, steps: Vector[String]): Option[Vector[Section]] = {
    if (_plan_marker(value) || _has_nested_fence(value)) return None
    val sections = Vector.newBuilder[Section]
    var current = Section("", None, Vector.empty)
    var fence = Option.empty[String]
    for (line <- value.split("\\r?\\n", -1)) {
      val next = (fence, line) match {
        case (Some(open), _fence(run, rest)) if run.head == open.head && run.size >= open.size && rest.isBlank =>
          fence = None
          None
        case (None, _fence(run, _)) =>
          fence = Some(run)
          None
        case (None, _heading(level, title)) if level.length <= 3 =>
          val step = if (level.length >= 2) steps.find(id => title == id || title.startsWith(id + " ") ||
            title.startsWith(id + ":")) else None
          Some(Section(line, step, Vector.empty))
        case _ => None
      }
      next match {
        case Some(section) =>
          sections += current
          current = section
        case None => current = current.copy(lines = current.lines :+ line)
      }
    }
    sections += current
    val result = sections.result()
    val found = result.flatMap(_.stepid)
    Option.when(fence.isEmpty && found == steps.filter(found.contains))(result)
  }

  private[admission] def checklistCompatible(before: String, after: String, steps: Vector[String], cursor: Int,
    protectedIds: Set[String]): Boolean =
    steps.isDefinedAt(cursor) && !_plan_marker(before) && !_plan_marker(after) &&
      !_has_nested_fence(before) && !_has_nested_fence(after) &&
      _checklist_projection(before, steps.drop(cursor + 1).toSet, protectedIds) ==
        _checklist_projection(after, steps.drop(cursor + 1).toSet, protectedIds)

  private def _has_nested_fence(value: String): Boolean =
    value.linesIterator.exists(_nested_fence.findPrefixOf(_).nonEmpty)

  private def _checklist_projection(value: String, later: Set[String], ids: Set[String]): Vector[Vector[String]] = {
    val retained = Vector.newBuilder[Vector[String]]
    var item = Vector.empty[String]
    var mutable = false
    var fence = Option.empty[String]
    def _retain_(): Unit = {
      if (item.nonEmpty && (!mutable || _protected(item, ids))) retained += item
      item = Vector.empty
      mutable = false
    }
    for (line <- value.linesIterator if !line.isBlank) (fence, line) match {
      case (Some(open), _fence(run, rest)) if run.head == open.head && run.size >= open.size && rest.isBlank =>
        retained += Vector(line)
        fence = None
      case (Some(_), _) => retained += Vector(line)
      case (None, _fence(run, _)) =>
        _retain_()
        retained += Vector(line)
        fence = Some(run)
      case (None, _check(_, id)) =>
        _retain_()
        item = Vector(line)
        mutable = later(id)
      case _ if item.nonEmpty && line.head.isWhitespace => item :+= line
      case _ =>
        _retain_()
        retained += Vector(line)
    }
    _retain_()
    retained.result()
  }

  private def _protected_blocks(lines: Vector[String], ids: Set[String]): Vector[Vector[String]] =
    lines.foldLeft(Vector(Vector.empty[String])) { (blocks, line) =>
      if (line.isBlank) blocks :+ Vector.empty else blocks.init :+ (blocks.last :+ line)
    }.filter(_protected(_, ids))

  private def _ownership_compatible(before: Vector[String], after: Vector[String], ids: Set[String],
    producers: Map[String, Vector[Set[String]]]): Boolean = {
    val previous = _sentences(before)
    val current = _sentences(after)
    def _consumer_at_(sentences: Vector[String], index: Int): Option[String] = sentences.lift(index)
      .filter(sentence => _consumer_sentence.matches(sentence) && !_ownership_protected(sentence, ids))
    @scala.annotation.tailrec
    def _pairs_(left: Int, right: Int): Boolean = (previous.lift(left), current.lift(right)) match {
      case (None, None) => true
      case (Some(old), Some(now)) if _paired_owner(old, now, ids, producers) =>
        val oldconsumer = _consumer_at_(previous, left + 1)
        val newconsumer = _consumer_at_(current, right + 1)
        if (oldconsumer.nonEmpty && newconsumer.nonEmpty && oldconsumer != newconsumer) false
        else _pairs_(left + 1 + oldconsumer.size, right + 1 + newconsumer.size)
      case (Some(old), Some(now)) if old == now => _pairs_(left + 1, right + 1)
      case _ => false
    }
    previous.headOption == current.headOption && _pairs_(1, 1)
  }

  private def _paired_owner(before: String, after: String, ids: Set[String],
    producers: Map[String, Vector[Set[String]]]): Boolean = (before, after) match {
    case (_owner_sentence(oldplain, oldmarked, oldbody), _owner_sentence(newplain, newmarked, newbody))
        if !_ownership_protected(before, ids) && !_ownership_protected(after, ids) =>
      val oldowner = Option(oldplain).getOrElse(oldmarked)
      val newowner = Option(newplain).getOrElse(newmarked)
      val previous = oldbody.split(", including ", 2)
      val current = newbody.split(", including ", 2)
      val retained = _words(previous.lift(1).getOrElse(""))
      val suffix = _words(current.lift(1).getOrElse(""))
      (newowner == oldowner || newowner.startsWith(oldowner + "-")) && previous.head == current.head &&
        retained.subsetOf(suffix) && (current.length == 1 || suffix.nonEmpty) &&
        producers.get(newowner).exists(_.exists(suffix.subsetOf))
    case _ => false
  }

  private def _ownership_protected(sentence: String, ids: Set[String]): Boolean =
    _obligation.findFirstIn(sentence).nonEmpty || _protected(Vector(sentence), ids)

  private def _sentences(lines: Vector[String]): Vector[String] =
    lines.mkString(" ").trim.replaceAll("\\s+", " ")
      .split("(?<=[.!?])(?<![eE]\\.[gG]\\.)(?<![iI]\\.[eE]\\.)\\s+(?=[\\p{L}`*-])")
      .toVector.filter(_.nonEmpty)

  private def _words(text: String): Set[String] =
    text.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+").iterator.filter(_.nonEmpty).toSet -- _common_words

  private def _unfenced_prose(lines: Vector[String]): String = {
    var fence = Option.empty[String]
    lines.filter { line =>
      (fence, line) match {
        case (Some(open), _fence(run, rest)) if run.head == open.head && run.size >= open.size && rest.isBlank =>
          fence = None
          false
        case (Some(_), _) => false
        case (None, _fence(run, _)) =>
          fence = Some(run)
          false
        case _ => !line.startsWith("    ") && !line.startsWith("\t") && !line.stripLeading().startsWith(">")
      }
    }.mkString(" ")
  }

  private def _protected(lines: Vector[String], ids: Set[String]): Boolean =
    lines.exists(line => _global_markdown.matches(line) || ids.exists(id =>
      Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(id) + "(?![A-Za-z0-9_-])").matcher(line).find()))

  private def _plan_marker(value: String): Boolean = value == null || value.contains("sm-workflow-plan")
  private def _oid(value: String): Boolean = value != null && GitObjectId.parseC(value).isSuccess
  private def _check_c(condition: Boolean, reason: String): Consequence[Unit] =
    if (condition) Consequence.unit else _invalid(reason)
  private def _invalid[A](reason: String): Consequence[A] = F.invalid("ADMISSION resume candidate: " + reason)
}
