package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.{ContextReference, ContinuationIdentity, WorkflowMechanicalReceiptLimits, WorkflowComponentStorage, WorkflowMechanicalTransition, WorkflowResultJsonV1}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.observation.Taxonomy
import org.goldenport.cncf.workspace.{FileTarget, WorkspaceFilePath, WorkspaceId}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as S
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedGitObservation as G
import WorkflowObligationReconstruction as R

/** Collects GoalPhase facts for the shared obligation decision. Collection reads
  * the selected Phase pair, Git and retained history, and changes none of them.
  * A selected recovery is saved as one history entry of the same Session.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
private[smworkflow] object GoalPhaseObligationReconstruction {
  final case class Documents(phasePath: String, checklistPath: String, phaseText: String, checklistText: String)
  final case class DocumentItem(identity: String, step: String, checked: Boolean)
  /** Order, dependencies and purposes come from the selected Plan block when it
    * exists. A prose Phase gives only its written order, so each Step then
    * depends on the one before it and no purpose is compared. */
  final case class Outline(phase: String, steps: Vector[(String, Vector[String])], items: Vector[DocumentItem],
    purposes: Map[String, String], claims: Vector[GoalPhaseDocumentProgress.Step])
  /** outside names readable commits that are not in the history of HEAD. */
  final case class Repository(head: String, commits: Map[String, O.Commit], unreadable: Set[String], dirty: Vector[String],
    outside: Set[String] = Set.empty)
  /** Kind of a later history entry. The entry is known even when its saved record is damaged. */
  final case class Later(progression: String, causation: String)
  /** Replay up to the last verifiable revision, with the later entries kept as they are. */
  final case class Retained(identity: String, controller: O.State, frontier: GoalPhaseNativeHistory.Frontier,
    issues: Vector[GoalPhaseFixIssues.Issue] = Vector.empty, followed: Vector[Later] = Vector.empty)

  /** One selected recovery. verified is the last readable revision, and kept names
    * the later revisions that stay without verification. */
  final case class Recovery(verified: ContextReference, kept: Vector[String], scope: String, generation: Long,
    response: String, stage: String, commit: Option[O.Commit], effort: R.Effort)
  final case class SavedRecovery(record: InstanceRecord, controller: O.State, recovery: Recovery)

  private final case class Scan(section: Option[String], items: Vector[DocumentItem], unnamed: Boolean)

  private val _phase_heading = "#\\s+Phase\\s+([0-9]+(?:\\.[0-9]+)*)\\b.*".r
  private val _section = "#{2,4}\\s+([A-Z][A-Z0-9]*-[0-9]+(?:-[0-9]+)*)\\b.*".r
  private val _box = "- \\[([ xX])\\] (.*)".r
  private val _named = "([A-Z][A-Z0-9]*(?:-[A-Za-z0-9]+)+)(?: \\(.*|:.*)".r
  private val _required = Vector(R.Proof.Check, R.Proof.Review, R.Proof.Commit)
  private val _phase_required = Vector(R.Proof.Check, R.Proof.Review, R.Proof.Closure)
  private val _history_limit = 256
  private val _open_statuses = Set("OPEN", "REOPENED")
  private val _failed_checks = "Selected native checks failed: "
  private val _accepted_stages: Set[O.Stage] = Set(O.Stage.Closing, O.Stage.PhaseClosing, O.Stage.Closed)
  private val _repeatable_stages: Set[O.Stage] = Set(O.Stage.Validation, O.Stage.PhaseValidation, O.Stage.Review, O.Stage.PhaseReview)
  private val _review_progressions = Set(O.Stage.Review, O.Stage.PhaseReview).map("phase." + _)
  private val _settled_progressions =
    Set(O.Stage.Repair, O.Stage.Triage, O.Stage.Closing, O.Stage.PhaseClosing).map("phase." + _)
  private val _checked_stages: Set[O.Stage] = _accepted_stages ++ Set(O.Stage.Triage, O.Stage.Review, O.Stage.PhaseReview)

  def outlineC(documents: Documents): Consequence[Outline] = for {
    phase <- _pair_c(documents)
    outline <- _items_c(phase, documents)
    claims <- _claims_c(phase, documents)
  } yield outline.copy(claims = claims)

  private def _items_c(phase: String, documents: Documents): Consequence[Outline] = for {
    selected <- GoalPhaseDocumentPlan.selectedPlanPresentC(documents.phaseText)
    outline <- if (selected) GoalPhaseDocumentPlan.decodeC(documents.phaseText, documents.checklistText).map { value =>
        Outline(phase, value.plan.steps.map(s => s.identity -> s.dependencies), value.bindings.flatMap(binding =>
          binding.items.flatMap(id => value.items.find(_.identity == id).map(i => DocumentItem(id, binding.step, i.checked)))),
          value.plan.steps.map(s => s.identity -> s.purpose).toMap, Vector.empty)
      } else _prose_c(phase, documents)
  } yield outline

  private def _claims_c(phase: String, documents: Documents): Consequence[Vector[GoalPhaseDocumentProgress.Step]] = for {
    recorded <- GoalPhaseDocumentProgress.recordedC(documents.checklistText)
    _ <- _check(recorded.forall(value => _phase_number(value.phase).contains(phase)),
      "the recorded progress belongs to another Phase")
  } yield recorded.toVector.flatMap(_.steps)

  /** Collect only what the listed commits need. An unreadable commit stays a fact. */
  def repositoryC(core: ActionCall.Core, commits: Vector[String]): Consequence[Repository] =
    G.observeC(core).map { observed =>
      val read = (observed.head +: commits).distinct.map(id => id -> G.commitC(core, id).toOption
        .map(value => O.Commit(value.identity, value.parents.headOption.getOrElse(""), value.tree)))
      val known = read.collect { case (id, Some(value)) => id -> value }.toMap
      Repository(observed.head, known, read.collect { case (id, None) => id }.toSet, observed.dirty.map(_.path),
        _outside(core, observed.head, known.keySet - observed.head))
    }

  /** Commits that a bounded walk from HEAD does not reach. They are not proven. */
  private def _outside(core: ActionCall.Core, head: String, wanted: Set[String]): Set[String] = {
    @scala.annotation.tailrec
    def _walk_(pending: Vector[String], seen: Set[String], open: Set[String]): Set[String] =
      if (open.isEmpty || pending.isEmpty || seen.size >= _history_limit) open
      else {
        val parents = G.commitC(core, pending.head).toOption.toVector.flatMap(_.parents).distinct.filterNot(seen)
        _walk_(pending.tail ++ parents, seen ++ parents, open -- parents)
      }
    _walk_(Vector(head), Set(head), wanted)
  }

  /** The first commit after base on the first-parent line of HEAD. A merge is refused,
    * because its other parent would add history that nobody accepted. */
  def nextCommitC(core: ActionCall.Core, base: String): Consequence[O.Commit] = {
    @scala.annotation.tailrec
    def _walk_(identity: String, count: Int): Consequence[O.Commit] =
      if (identity == base || count >= _history_limit) _invalid("no commit follows the accepted base in the current history")
      else G.commitC(core, identity) match {
        case Consequence.Success(value) => value.parents.headOption match {
          case Some(parent) if parent == base && value.parents.size > 1 => _invalid("the commit after the accepted base is a merge")
          case Some(parent) if parent == base => Consequence.success(O.Commit(value.identity, parent, value.tree))
          case Some(parent) => _walk_(parent, count + 1)
          case None => _invalid("the current history does not contain the accepted base")
        }
        case Consequence.Failure(conclusion) => Consequence.Failure(conclusion)
      }
    G.observeC(core).flatMap(observed => _walk_(observed.head, 0))
  }

  def documentsC(core: ActionCall.Core, phasePath: String, checklistPath: String): Consequence[Documents] = {
    def _read_(path: String): Consequence[String] = for {
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      selected <- WorkspaceFilePath.parseC(path)
      file <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), selected)
      text <- file.text.fold(_invalid[String]("document is missing: " + path))(Consequence.success(_))
    } yield text
    for { phase <- _read_(phasePath); checklist <- _read_(checklistPath) }
      yield Documents(phasePath, checklistPath, phase, checklist)
  }

  /** The whole Phase is the last obligation: its own checks, review and closure
    * remain after every Step. evidence holds checks and reviews that their owner
    * authenticated outside a Session. It counts only while no Session is retained,
    * and a commit is always compared with Git instead. */
  def assess(documents: Documents, outline: Outline, repository: Option[Repository],
    retained: Option[Retained], evidence: Vector[R.Fact] = Vector.empty): R.Assessment = {
    val plan = retained.map(_.controller.plan)
    val steps = plan.fold(outline.steps)(_.steps.map(step => step.identity -> step.dependencies))
    val listed = outline.items.map(_.step).toSet
    val whole = plan.fold("phase-" + outline.phase)(_.phase)
    val items = steps.flatMap { (step, dependencies) =>
      val selected = outline.items.filter(_.step == step)
      if (selected.isEmpty) Vector(R.Obligation(step, step, dependencies, _required, None))
      else selected.map(item => R.Obligation(item.identity, step, dependencies, _required, Some(item.checked)))
    } :+ R.Obligation(whole, whole, steps.map(_._1), _phase_required, None)
    val changed = plan.toVector.flatMap(_.steps).filter(step => outline.purposes.get(step.identity).exists(_ != step.purpose))
      .map(step => R.Fact(step.identity, R.Proof.Check, R.FactState.ChangedPurpose, ContextReference(documents.phasePath, "1")))
    val facts = changed ++ _claim_facts(outline.claims, retained, repository) ++
      retained.fold(evidence.filter(fact => fact.proof == R.Proof.Check || fact.proof == R.Proof.Review))(
        value => _retained_facts(value, repository))
    val planned = steps.map(_._1).toSet
    val notes = Vector(
      Option.when((retained.nonEmpty || evidence.nonEmpty) && repository.isEmpty)("Git facts are unavailable"),
      Option.when(listed.exists(!planned(_)))("Checklist items outside the retained Plan: " +
        listed.filterNot(planned).toVector.sorted.mkString(", ")),
      repository.map(_.dirty.filter(path => path == documents.phasePath || path == documents.checklistPath))
        .filter(_.nonEmpty).map("Unadopted document edits: " + _.mkString(", ")),
      repository.map(_.dirty.filterNot(path => path == documents.phasePath || path == documents.checklistPath))
        .filter(_.nonEmpty).map("Local work in progress is preserved: " + _.sorted.mkString(", ")),
      retained.map(_.frontier).filter(_.later.nonEmpty).map(frontier => "Last verifiable revision: " +
        frontier.verified.revision + "; later records kept without verification: " +
        frontier.later.map(_.revision).mkString(", "))).flatten
    R.assess(items, facts, notes ++ repository.map(_.unreadable.toVector.sorted).filter(_.nonEmpty)
      .map("Commits that Git cannot read: " + _.mkString(", ")),
      retained.toVector.flatMap(value => _open_findings(value.issues)), retained.map(value => _work(value.controller)).toMap)
  }

  /** A fixed finding stays open until a review resolves it. */
  private def _open_findings(issues: Vector[GoalPhaseFixIssues.Issue]): Vector[R.OpenFinding] =
    issues.filter(issue => _open_statuses(issue.status)).map(issue =>
      R.OpenFinding(issue.identity, issue.step, !issue.latestDisposition.contains("FIXED")))

  private def _work(controller: O.State): (String, R.Work) =
    controller.plan.steps.lift(controller.cursor).fold(controller.plan.phase)(_.identity) -> (controller.stage match {
      case O.Stage.Implementation => R.Work.NoResult
      case O.Stage.Repair => R.Work.Repairing
      case _ => R.Work.Candidate
    })

  /** Owner entry for a Session whose retained history cannot be replayed further.
    * Items that cannot be identified leave the retained Steps as obligations,
    * and unavailable Git facts leave every commit unproven. */
  def retainedC(core: ActionCall.Core, retained: Retained, phasePath: String, checklistPath: String): Consequence[R.Assessment] = for {
    documents <- documentsC(core, phasePath, checklistPath)
    phase <- _pair_c(documents)
    _ <- _check(_phase_number(retained.controller.plan.phase).contains(phase),
      "the selected Phase differs from the Session's Phase")
    outline = _items_c(phase, documents).toOption
    claims = _claims_c(phase, documents).toOption
    selected = outline.getOrElse(Outline(phase, Vector.empty, Vector.empty, Map.empty, Vector.empty))
      .copy(claims = claims.getOrElse(Vector.empty))
    commits = retained.controller.completed.map(_.commit) ++ retained.controller.releaseCommit ++ selected.claims.map(_.commit)
    repository = repositoryC(core, commits.map(_.identity)).toOption
    assessment = assess(documents, selected, repository, Some(retained))
  } yield assessment.copy(notes = assessment.notes ++ Option.when(outline.isEmpty)(
    "The document items cannot be identified, so each retained Step is one obligation") ++
    Option.when(claims.isEmpty)("The recorded progress block cannot be used"))

  /** Owner entry when no Session record exists. The documents and Git remain, and
    * evidence is empty unless its owner supplies authenticated checks or reviews. */
  def absentC(core: ActionCall.Core, phase: String, phasePath: String, checklistPath: String,
    evidence: Vector[R.Fact] = Vector.empty): Consequence[R.Assessment] = for {
    documents <- documentsC(core, phasePath, checklistPath)
    outline <- outlineC(documents)
    _ <- _check(_phase_number(phase).contains(outline.phase), "the selected Phase differs from the host's Phase")
    repository <- repositoryC(core, outline.claims.map(_.commit.identity))
  } yield assess(documents, outline, Some(repository), None, evidence)

  /** The recovery error for an absent Session. The lost record cannot name its
    * Phase, so the report names the Phase that the host selects. */
  def absentSummary(session: String, phase: String, assessment: R.Assessment): String =
    Vector("Session reconstruction assessment: no record of Session " + session + " exists in this store",
      "The host selects " + phase + ", and only its documents and Git were assessed", R.summary(assessment),
      "Recovery stopped: AbsentSession",
      "Missing: the Session record and every check or review that only this Session held",
      "Owner: the storage owner, who restores the record or corrects the Session id, or the user, who can restart explicitly",
      "Explicit restart: only after the owners confirm that no work or effect of this Session is still active",
      "No Session was created, and the records and the source are unchanged").mkString(". ")

  /** Whether the later records hold only checks, reviews and the one result that
    * ended them. Then a damaged record loses a receipt, and no commit, publication or
    * other external effect can follow it. The last entry must show that they settled:
    * a saved check or provider result may also be an unconfirmed termination, and a
    * decision may hold one. */
  private[admission] def lostRecord(stage: O.Stage, followed: Vector[Later]): Boolean = {
    val rest = followed.dropWhile(entry => _review_progressions(entry.progression) ||
      entry.causation.startsWith("ordered-validation:"))
    _repeatable_stages(stage) && rest.size <= 1 && followed.lastOption.exists(entry =>
      _settled_progressions(entry.progression) || (_review_progressions(entry.progression) &&
        (entry.causation == "ordered-validation:validation" || entry.causation.startsWith("ordered-review-issued:"))))
  }

  val recoveryCause = "ordered-obligation-recovery:"
  private val _closure_cause = "ordered-step-closure:"
  private val _checking_stages: Set[O.Stage] = Set(O.Stage.Validation, O.Stage.PhaseValidation)
  private val _reviewing_stages: Set[O.Stage] = Set(O.Stage.Review, O.Stage.PhaseReview)

  /** Only the entry that was saved for exactly this verified revision applies. */
  def recoveryEntry(current: InstanceRecord, verified: InstanceRecord): Option[HistoryEntry] =
    current.history.find(entry => entry.revision.value > verified.revision.value &&
      entry.causation.value == recoveryCause + verified.revision.value)
  def isRecovery(record: InstanceRecord): Boolean = record.causation.value.startsWith(recoveryCause)
  /** The entries of one Step closure that directly follow the accepted work. */
  def closureEntries(current: InstanceRecord, verified: InstanceRecord): Vector[HistoryEntry] =
    current.history.filter(_.revision.value > verified.revision.value).takeWhile(_.causation.value.startsWith(_closure_cause))

  /** The later saved check, review or commit records of this stage that storage
    * returns but that cannot be decoded. Each one is read again with the largest
    * receipt capacity and without the check settings, the candidate or the meaning
    * of its content. A readable record that is refused for such a cause, and a read
    * that fails, are therefore not damage. */
  def damagedC(session: F.Session, d: F.Declaration, definition: DefinitionBinding, core: ActionCall.Core,
    verified: InstanceRecord, stage: O.Stage): Consequence[Vector[String]] =
    core.component.flatMap(_.subsystem).map(subsystem => WorkflowComponentStorage.bindC(
      ComponentCreate(subsystem, ComponentOrigin.Builtin), SmWorkflowComponent.componentId,
      d.configuration.copy(mechanicalReceiptMaxBytes = Some(WorkflowMechanicalReceiptLimits.maximumBytes)),
      Vector(definition), d.instances, d.continuations))
      .getOrElse(_invalid[WorkflowComponentStorage]("the damage check requires its owning call"))
      .flatMap(_damaged_c(_, session, core, verified, stage))

  private def _damaged_c(storage: WorkflowComponentStorage, session: F.Session, core: ActionCall.Core,
    verified: InstanceRecord, stage: O.Stage): Consequence[Vector[String]] = {
    val identity = session.current.identity.value
    val later = session.current.history.filter(_.revision.value > verified.revision.value)
    def _mechanical_(cause: String, material: String): Consequence[Vector[String]] = for {
      adapter <- storage.bindMechanicalC(F.advanceOperation, _raw_codec(material))
    } yield later.filter(entry => entry.causation.value.startsWith(cause) && undecodable(adapter.loadRetainedC(
      WorkflowMechanicalTransition.Reference(identity + ":" + cause + verified.revision.value + ":" +
        entry.causation.value.stripPrefix(cause), "1"))(using core.executionContext))).map(_name)
    def _review_ : Consequence[Vector[String]] = for {
      completion <- storage.bindCompletionC(F.completionOperation, _raw_codec(S.inputCodec.typeIdentity),
        _raw_codec(S.resultCodec.typeIdentity), GoalPhaseNativeWorkContinuation.closingType, (_, _) => Consequence.success(Vector.empty))
    } yield later.find(_.causation.value.startsWith("ordered-review-issued:")).filter(entry => undecodable(
      completion.loadRetainedC(ContinuationIdentity(identity + ":ordered-review:" + (entry.revision.value - 1)))(
        using core.executionContext))).map(_name).toVector
    if (_checking_stages(stage)) _mechanical_("ordered-validation:", GoalPhaseNativeValidation.codec.typeIdentity)
    else if (_reviewing_stages(stage)) _review_
    else if (stage == O.Stage.Closing) _mechanical_(_closure_cause, GoalPhaseNativeClosure.codec.typeIdentity)
    else Consequence.success(Vector.empty)
  }
  private def _name(entry: HistoryEntry): String = "record " + entry.revision.value + " (" + entry.causation.value.takeWhile(_ != ':') + ")"
  /** Decoding refuses with a state conflict. A failed read has another category. */
  private[admission] def undecodable(value: Consequence[?]): Boolean = value match {
    case Consequence.Failure(conclusion) => conclusion.observation.taxonomy == Taxonomy.stateConflict
    case _ => false
  }
  private def _raw_codec(material: String) = new WorkflowResultJsonV1.PayloadCodec[Json] {
    val typeIdentity = material
    def encode(value: Json): Json = value
    def decode(value: Json): Either[String, Json] = Right(value)
  }

  /** Both efforts count only the work that differs. The later Steps remain in either case. */
  def conditions(retained: Retained, damaged: Vector[String], earlier: Vector[Recovery], commit: Option[O.Commit], edits: Vector[String],
    assigned: Boolean, repeated: Boolean, supported: Boolean): R.Conditions = {
    val controller = retained.controller
    val step = controller.plan.steps.lift(controller.cursor)
    val scope = step.fold(controller.plan.phase)(_.identity)
    val checks = step.fold(controller.plan.phaseChecks)(_.checks).size
    R.Conditions(scope, if (commit.nonEmpty) R.Effort(0, 0, 0)
      else R.Effort(0, if (_checking_stages(controller.stage)) checks else 0, 1),
      R.Effort(step.size, checks, 1), damaged, earlier.filter(value => value.scope == scope &&
        value.generation == controller.generation).map(_.effort), edits, assigned, repeated, commit.nonEmpty, supported)
  }

  def recoveryC(retained: Retained, response: R.Response, commit: Option[O.Commit],
    conditions: R.Conditions): Consequence[Recovery] = {
    val selected = Recovery(retained.frontier.verified, retained.frontier.later.map(_.revision), conditions.scope,
      retained.controller.generation, response.toString, retained.controller.stage.toString, commit, conditions.recovery)
    _recovered_state_c(retained.controller, selected).map(state => selected.copy(stage = state.stage.toString))
  }

  /** Close the accepted Step with a commit that Git already proves. */
  def closedStateC(controller: O.State, commit: O.Commit, verified: String): Consequence[O.State] = for {
    candidate <- controller.candidate.map(Consequence.success).getOrElse(_invalid[O.Snapshot]("the accepted Step has no candidate"))
    entered <- controller.acceptC(O.ClosureIntentSaved(candidate, recoveryCause + verified))
    closed <- entered.acceptC(O.StepCommitObserved(recoveryCause + verified, commit))
  } yield closed

  private def _recovered_state_c(controller: O.State, recovery: Recovery): Consequence[O.State] = for {
    _ <- _check(recovery.scope == controller.plan.steps.lift(controller.cursor).fold(controller.plan.phase)(_.identity) &&
      recovery.generation == controller.generation, "the recovery belongs to other work")
    state <- recovery.commit match {
      case Some(commit) if recovery.response == R.Response.Continue.toString && controller.stage == O.Stage.Closing =>
        closedStateC(controller, commit, recovery.verified.revision)
      case None if (recovery.response == R.Response.RunChecks.toString && _checking_stages(controller.stage)) ||
          (recovery.response == R.Response.ReviewOnly.toString && _reviewing_stages(controller.stage)) =>
        Consequence.success(controller)
      case _ => _invalid[O.State]("the recovery does not match the retained stage")
    }
  } yield state

  private def _event(controller: O.State, next: O.State): String =
    if (next.cursor == controller.cursor) "development-reconstructed-" + next.stage
    else if (next.cursor == next.plan.steps.size) "last-step-closed" else "step-next-closed"

  private val _recovery_schema = "sm-workflow.goal-phase-obligation-recovery.v1"
  private[admission] val recoveryCodec = new WorkflowResultJsonV1.PayloadCodec[Recovery] {
    val typeIdentity = "GoalPhaseObligationRecoveryRecord"
    def encode(value: Recovery): Json = Json.obj("schemaVersion" -> _recovery_schema.asJson, "payload" -> value.asJson)
    def decode(value: Json): Either[String, Recovery] = for {
      wire <- Option(value).toRight("obligation recovery is absent")
      payload <- wire.hcursor.get[Recovery]("payload").left.map(_.message)
      _ <- Either.cond(encode(payload) == wire, (), "obligation recovery is malformed or has unknown fields")
    } yield payload
  }
  private def _recovery_reference(verified: ContextReference): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(verified.identity + ":" + recoveryCause + verified.revision, "1")

  /** Append the recovery and its next stage together. The observed revision and the
    * reference admit one entry for a verified revision, whoever saves it. */
  def saveRecoveryC(session: F.Session, d: F.Declaration, core: ActionCall.Core, controller: O.State,
    recovery: Recovery): Consequence[SavedRecovery] = for {
    state <- _recovered_state_c(controller, recovery)
    _ <- _check(session.current.suspension.isEmpty && session.current.lifecycle == Lifecycle.Active &&
      recovery.verified.identity == session.current.identity.value && recovery.stage == state.stage.toString &&
      domain.statemachine.GoalPhaseRunLifecycle.permits(controller.stage.toString, _event(controller, state), state.stage.toString),
      "the recovery has no permitted successor")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, recoveryCodec)
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _recovery_reference(recovery.verified),
      session.current, session.current.revision, F.history(session.current, "phase." + state.stage,
        recoveryCause + recovery.verified.revision), TypedValue(recoveryCodec.typeIdentity, recovery)),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield SavedRecovery(saved.receipt.next, state, saved.receipt.payload.value)

  /** Replay the saved entry. Current files, Git and host settings do not change it. */
  def retainedRecoveryC(session: F.Session, core: ActionCall.Core, verified: InstanceRecord,
    controller: O.State): Consequence[SavedRecovery] = for {
    entry <- recoveryEntry(session.current, verified).map(Consequence.success)
      .getOrElse(_invalid[HistoryEntry]("no recovery follows the verified revision"))
    selected = ContextReference(verified.identity.value, verified.revision.value.toString)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, recoveryCodec)
    receipt <- adapter.loadRetainedC(_recovery_reference(selected))(using core.executionContext)
      .flatMap(_.map(value => Consequence.success(value.receipt)).getOrElse(_invalid("the saved recovery is missing")))
    recovery = receipt.payload.value
    state <- _recovered_state_c(controller, recovery)
    actual <- GoalPhaseNativeHistory.prefixC(session.current, entry.revision)
    _ <- _check(receipt.next == actual && recovery.verified == selected && recovery.stage == state.stage.toString &&
      actual.currentProgression.contains(ProgressionReference("phase." + state.stage)) &&
      recovery.kept == actual.history.filter(value => value.revision.value > verified.revision.value &&
        value.revision.value < entry.revision.value).map(_.revision.value.toString),
      "the saved recovery is not its actual successor")
  } yield SavedRecovery(actual, state, recovery)

  /** A closed Step passed its checks and its review or admission before its commit. */
  private def _retained_facts(retained: Retained, repository: Option[Repository]): Vector[R.Fact] = {
    val controller = retained.controller
    val closed = controller.completed.flatMap { step =>
      val accepted = step.review.orElse(step.admission.map(_ => retained.identity + ":admission:" + step.step))
      Vector(R.Fact(step.step, R.Proof.Check, R.FactState.Verified, _reference(retained.identity + ":closed-checks:" + step.step)),
        _commit_fact(step.step, step.commit, repository)) ++
        accepted.map(value => R.Fact(step.step, R.Proof.Review, R.FactState.Verified, _reference(value)))
    }
    // After the last Step the remaining work is the whole Phase.
    val step = controller.plan.steps.lift(controller.cursor)
    val scope = step.fold(controller.plan.phase)(_.identity)
    val last = if (step.isEmpty) R.Proof.Closure else R.Proof.Commit
    val known = _check_fact(retained, scope).toVector ++ _review_fact(retained, scope)
    def _verified_(proof: R.Proof): Boolean = known.exists(fact => fact.proof == proof && fact.state == R.FactState.Verified)
    val unread = Vector(R.Proof.Check, R.Proof.Review).find(!_verified_(_)).getOrElse(last)
    closed ++ known ++ controller.releaseCommit.map(_commit_fact(scope, _, repository)) ++
      _later_commit(retained, scope, last, repository) ++
      Option.when(controller.stage == O.Stage.Closed)(
        R.Fact(scope, last, R.FactState.Verified, _reference(retained.identity + ":closed"))) ++
      retained.frontier.later.headOption.map(R.Fact(scope, unread,
        if (lostRecord(controller.stage, retained.followed)) R.FactState.Lost else R.FactState.Unreadable, _))
  }

  /** The stage tells whether the retained receipt is a passed or a failed check. */
  private def _check_fact(retained: Retained, scope: String): Option[R.Fact] = {
    val controller = retained.controller
    def _fact_(state: R.FactState, value: String): R.Fact = R.Fact(scope, R.Proof.Check, state, _reference(value))
    if (_settled_stage(controller).exists(_checked_stages)) controller.checksReceipt.map(_fact_(R.FactState.Verified, _))
    else if (controller.stage != O.Stage.Decision) None
    else controller.checksReceipt.map(value => _fact_(
      if (controller.pendingRepair.nonEmpty || controller.decision.exists(_.contains(value))) R.FactState.Failed
      else R.FactState.Uncertain, value))
      .orElse(controller.decision.filter(_.startsWith(_failed_checks)).map(value =>
        _fact_(R.FactState.Failed, value.stripPrefix(_failed_checks))))
  }

  /** A review reference proves acceptance only once the work waits for closure. */
  private def _review_fact(retained: Retained, scope: String): Option[R.Fact] = {
    val controller = retained.controller
    def _fact_(state: R.FactState, value: String): R.Fact = R.Fact(scope, R.Proof.Review, state, _reference(value))
    if (_settled_stage(controller).exists(_accepted_stages))
      controller.reviewEvidence.orElse(controller.stepAdmission.map(_ => retained.identity + ":admission:" + scope))
        .map(_fact_(R.FactState.Verified, _))
    else if (controller.stage == O.Stage.Decision && controller.pendingRepair.nonEmpty &&
        controller.decisionSource.exists(Set(O.Stage.Review, O.Stage.PhaseReview)))
      controller.reviewEvidence.map(_fact_(R.FactState.Failed, _))
    else None
  }

  /** A decision keeps the facts of the stage that raised it. */
  private def _settled_stage(controller: O.State): Option[O.Stage] =
    if (controller.stage == O.Stage.Decision) controller.decisionSource else Some(controller.stage)

  /** Only a commit of the exact accepted candidate on its known parent proves the
    * current commit. Any other movement of HEAD leaves the last proof uncertain. */
  private def _later_commit(retained: Retained, scope: String, last: R.Proof, repository: Option[Repository]): Option[R.Fact] = {
    val controller = retained.controller
    val parent = controller.candidateBase.head
    repository.filter(_.head != parent).map { value =>
      val exact = controller.releaseCommit.isEmpty && _settled_stage(controller).exists(_accepted_stages) && value.commits.get(value.head).exists(commit =>
        commit.parent == parent && controller.candidate.exists(_.tree == commit.tree))
      if (exact) R.Fact(scope, R.Proof.Commit, R.FactState.Verified, R.commitReference(value.head))
      else R.Fact(scope, last, R.FactState.Uncertain, R.commitReference(value.head))
    }
  }

  /** Recorded progress adds a claimed commit only while no Session owns the Step.
    * A retained closure is the authority, so another claimed commit is crossed work. */
  private def _claim_facts(claims: Vector[GoalPhaseDocumentProgress.Step], retained: Option[Retained],
    repository: Option[Repository]): Vector[R.Fact] = retained match {
    case None => claims.map(claim => _commit_fact(claim.step, claim.commit, repository))
    case Some(value) => claims.filter(claim => value.controller.completed.exists(closed =>
        closed.step == claim.step && closed.commit != claim.commit))
      .map(claim => R.Fact(claim.step, R.Proof.Commit, R.FactState.CrossedWork, R.commitReference(claim.commit.identity)))
  }

  private def _reference(value: String): ContextReference = ContextReference(value, "1")

  private def _commit_fact(step: String, commit: O.Commit, repository: Option[Repository]): R.Fact = {
    val state = repository.flatMap(value => value.commits.get(commit.identity)
      .map(actual => if (actual != commit) R.FactState.CrossedWork
        else if (value.outside(commit.identity)) R.FactState.Uncertain else R.FactState.Verified)
      .orElse(Option.when(value.unreadable(commit.identity))(R.FactState.Unreadable))).getOrElse(R.FactState.Uncertain)
    R.Fact(step, R.Proof.Commit, state, R.commitReference(commit.identity))
  }

  private def _pair_c(documents: Documents): Consequence[String] = for {
    _ <- _check(documents != null && _text(documents.phaseText) && _text(documents.checklistText),
      "the selected Phase or checklist is missing or empty")
    phase <- _phase_c(documents.phaseText, "Phase")
    checklist <- _phase_c(documents.checklistText, "checklist")
    _ <- _check(phase == checklist, "the Phase " + phase + " and the checklist of Phase " + checklist + " are not a pair")
  } yield phase

  private def _prose_c(phase: String, documents: Documents): Consequence[Outline] = {
    val order = _lines(documents.phaseText).collect { case _section(id) => id }.distinct
    val scan = _lines(documents.checklistText).foldLeft(Scan(None, Vector.empty, false)) { (state, line) => line match {
      case _section(id) => state.copy(section = Some(id))
      case _box(mark, _named(id)) => state.copy(items = state.items :+ DocumentItem(id,
        order.filter(step => id == step || id.startsWith(step + "-")).maxByOption(_.length)
          .orElse(state.section).getOrElse(id), mark != " "))
      case _box(mark, _) => state.section match {
        case Some(step) =>
          val ordinal = state.items.count(_.step == step) + 1
          state.copy(items = state.items :+ DocumentItem(f"$step-AC-$ordinal%02d", step, mark != " "))
        case None => state.copy(unnamed = true)
      }
      case _ => state
    } }
    val steps = if (order.nonEmpty) order else scan.items.map(_.step).distinct
    for {
      _ <- _check(scan.items.nonEmpty && !scan.unnamed, "a checklist item has no Step or item identity")
      _ <- _check(scan.items.map(_.identity).distinct.size == scan.items.size, "the checklist repeats an item identity")
      _ <- _check(scan.items.forall(item => steps.contains(item.step)), "the checklist names a Step that its Phase does not define")
    } yield Outline(phase, steps.zipWithIndex.map((step, index) => step -> steps.slice(index - 1, index)), scan.items, Map.empty, Vector.empty)
  }

  /** Text inside a fenced block is an example, not a heading or an item. */
  private def _lines(text: String): Vector[String] = text.split("\\r?\\n", -1).toVector
    .foldLeft((Vector.empty[String], false)) { case ((lines, fenced), line) =>
      if (line.trim.startsWith("```")) lines -> !fenced else if (fenced) lines -> fenced else (lines :+ line) -> fenced
    }._1
  private def _phase_c(text: String, label: String): Consequence[String] = _lines(text)
    .collectFirst { case _phase_heading(number) => number }.map(Consequence.success)
    .getOrElse(_invalid("the selected " + label + " names no Phase"))
  private def _phase_number(phase: String): Option[String] = Option(phase).filter(_.startsWith("phase-")).map(_.drop(6))
  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty
  private def _check(valid: Boolean, reason: String): Consequence[Unit] = if (valid) Consequence.unit else _invalid(reason)
  private def _invalid[A](reason: String): Consequence[A] =
    Consequence.stateConflict("GoalPhase obligation reconstruction: " + reason)
}
