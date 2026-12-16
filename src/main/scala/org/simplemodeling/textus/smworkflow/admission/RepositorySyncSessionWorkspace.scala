package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.*
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as V
import RepositorySyncPurpose as P

/** Resolves only the existing host's unique admitted candidate policy.
  * @since   Nov. 17, 2026
  * @version Dec.  2, 2026
  */
private[smworkflow] object RepositorySyncSessionWorkspace {
  private final case class ResolvedWorkspace(current: P.SessionWorkspace, legacySlot: Option[P.Slot])

  def resolveC(store: N.Store, progress: P.Progress, policy: Option[V.Policy]): Consequence[P.SessionWorkspace] =
    _resolve_c(store, progress, policy).map(_.current)

  private[admission] def slots(base: P.Slot, fallback: Vector[V.Check], nativeBatch: Boolean):
      (P.Slot, Option[P.Slot]) = {
    val extended = base.copy(checks = base.checks ++ fallback)
    if (nativeBatch) (base, Option.when(fallback.nonEmpty)(extended)) else (extended, None)
  }

  private def _resolve_c(store: N.Store, progress: P.Progress, policy: Option[V.Policy]): Consequence[ResolvedWorkspace] = for {
    plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(store.core)
    rows <- plan.hcursor.get[Option[Vector[io.circe.Json]]]("sessionCandidateWorkspaces")
      .fold(e => N.invalid(e.message), values => Consequence.success(values.getOrElse(Vector.empty)))
    component <- store.core.component.map(c => Consequence.success(c.componentId.name))
      .getOrElse(N.invalid("Candidate host component is unavailable"))
    selected = rows.filter(_.hcursor.get[String]("componentId").contains(component))
    row <- if (selected.size == 1) Consequence.success(selected.head)
      else N.invalid("Configure one admitted Session candidate workspace policy for this component")
    parent <- row.hcursor.get[String]("parent").fold(e => N.invalid(e.message), Consequence.success)
    alias <- row.hcursor.get[String]("alias").fold(e => N.invalid(e.message), Consequence.success)
    source = RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository")
    _ <- WorkspaceId.parseC(source); _ <- WorkspaceId.parseC(parent); _ <- WorkspaceId.parseC(alias)
    workspaces <- plan.hcursor.get[Vector[io.circe.Json]]("workspaces").fold(e => N.invalid(e.message), Consequence.success)
    grants <- plan.hcursor.get[Vector[io.circe.Json]]("workspaceGrants").fold(e => N.invalid(e.message), Consequence.success)
    _ <- Vector(source, parent, alias).foldLeft(Consequence.unit) { (prior, name) => prior.flatMap { _ =>
      val bindings = workspaces.count(_.hcursor.get[String]("identity").contains(name))
      val permissions = grants.count(g => g.hcursor.get[String]("componentId").contains(component) &&
        g.hcursor.get[String]("workspaceId").contains(name) && g.hcursor.get[String]("access").contains("manage"))
      if (bindings == 1 && permissions == 1) Consequence.unit
      else N.invalid("Session candidate setup requires one workspace binding and manage grant for " + name)
    } }
    candidate <- progress.candidate.map(Consequence.success).getOrElse(N.invalid("Purpose candidate is absent"))
    before <- GitObjectId.parseC(candidate.parent); after <- GitObjectId.parseC(candidate.tree)
    changed <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
    document = store.declaration.documentInputs.exists(p => changed.forall(row =>
      RepositorySyncProgramImpact.covers(p.documentPaths, row.path.value) &&
        !RepositorySyncProgramImpact.covers(p.consumedPaths, row.path.value)))
    selectedPolicy <- policy.map(Consequence.success).getOrElse(N.invalid("Ordinary repository validation is unavailable"))
    _ <- selectedPolicy.validateC
    paths = changed.map(_.path.value)
    inputs = RepositorySyncDocumentInputs.Assessment(paths,
      paths.filter(path => store.declaration.documentInputs.exists(p =>
        RepositorySyncProgramImpact.covers(p.consumedPaths, path))),
      paths.filterNot(path => store.declaration.documentInputs.exists(p =>
        RepositorySyncProgramImpact.covers(p.documentPaths, path) ||
          RepositorySyncProgramImpact.covers(p.consumedPaths, path))), Vector.empty,
      "Actual prepared Purpose tree changes before Session candidate allocation")
    // The merge owner already distinguishes declared document exemptions from
    // missing program coverage. Use that same rule before allocating a slot:
    // supplying the ordinary prerequisite can then resume PurposePrepared.
    reason = if (progress.sessionWorkspace.nonEmpty && progress.batchAdmission.nonEmpty && !document)
      selectedPolicy.setupRequired.orElse(Option.when(selectedPolicy.impact.isEmpty)("Ordinary project coverage is unavailable"))
      else V.setupReason(selectedPolicy, inputs)
    _ <- reason.fold(Consequence.unit)(N.invalid[Unit])
    assessment <- selectedPolicy.assessment.map(Consequence.success)
      .getOrElse(N.invalid("Ordinary repository assessment policy is unavailable"))
    action = GoalPhaseStepAssessment.Policy("repository-sync-purpose", if (document) "documentation" else "code",
      assessment.detailedReview, if (assessment.scalaLint == "required") "required" else "off", "off", Vector.empty)
    _ <- GoalPhaseStepAssessment.validatePurposePolicyC(action)
    checks = selectedPolicy.checks
    nativebatch = !document && selectedPolicy.impact.exists(impact =>
      RepositorySyncProgramImpact.select(impact, inputs).checks.exists(_.native.nonEmpty))
    hadbatch = progress.batchAdmission.nonEmpty || progress.selection.exists(_.checks.exists(_.native.nonEmpty))
    sbtbatch = progress.sessionWorkspace.nonEmpty || selectedPolicy.impact.exists(impact =>
      RepositorySyncProgramImpact.select(impact, inputs).checks.exists(check => check.setupRequired.isEmpty && check.sbtKind.nonEmpty))
    compile = if (hadbatch && sbtbatch && !document && !checks.exists(_.sbtKind.contains(WorkflowSbtValidation.Kind.Compile)))
      plan.hcursor.get[Vector[io.circe.Json]]("sbtPrograms").toOption.toVector.flatten.filter(row =>
        row.hcursor.get[String]("target").contains(alias) && row.hcursor.get[String]("operation").contains("compile")) match {
        case Vector(_) => Vector(V.Check("purpose-compile", 1, WorkflowSbtValidation.Kind.Compile, Some(alias)))
        case _ => Vector.empty
      }
      else Vector.empty
    // Older native candidates retained an unused SBT fallback in their slot.
    // Reconstruct that exact slot from the current policy without selecting the fallback.
    slotspec = slots(P.Slot(alias, checks, action), compile, nativebatch)
    (slot, legacyslot) = slotspec
    result = P.SessionWorkspace(component, source, parent, alias, store.identity,
      allocationIdentity(store.phase, progress), slot)
    _ <- SessionCandidateWorkspaceReference.fromRecordC(record(result))
  } yield ResolvedWorkspace(result, legacyslot)

  def record(value: P.SessionWorkspace): SessionCandidateWorkspaceRecord =
    SessionCandidateWorkspaceRecord(value.component, value.source, value.parent, value.alias, value.session, value.candidate)

  def allocationIdentity(phase: Option[String], progress: P.Progress): String =
    N.phaseKey(phase, "", RepositorySyncPurposeRuntime.allocationIdentity(progress))

  /** Reopening keeps the current ordinary validation contract, as the historic
    * managed-candidate owner did. A saved slot cannot waive a new requirement. */
  def requireCurrentBindingC(store: N.Store, progress: P.Progress): Consequence[P.SessionWorkspace] = for {
    retained <- progress.sessionWorkspace.map(Consequence.success)
      .getOrElse(N.invalid("Retained Session candidate binding is absent"))
    resolved <- _resolve_c(store, progress, store.declaration.purposeValidation)
    selected = resolved.current
    // Older Sessions already allocated their unprefixed directory. Its source,
    // Session and slot must still match before reopening it.
    legacy = selected.copy(candidate = RepositorySyncPurposeRuntime.allocationIdentity(progress))
    _ <- if (record(selected) == record(retained) || record(legacy) == record(retained)) Consequence.unit
      else N.invalid("Retained Session candidate differs from current ordinary validation or host policy")
    bound <- if (selected.slot == retained.slot || resolved.legacySlot.contains(retained.slot)) Consequence.success(retained)
      else if (unselectedNativeReplacement(progress, retained.slot, selected.slot))
        Consequence.success(retained.copy(slot = selected.slot))
      else N.invalid("Retained Session candidate differs from current ordinary validation or host policy")
  } yield bound

  /** A legacy slot containing only unavailable checks and the SBT batching
    * fallback never selected validation. Keep its workspace allocation and
    * allow an eligible native selection before the first check intent. */
  private[admission] def unselectedNativeReplacement(progress: P.Progress, before: P.Slot, after: P.Slot): Boolean =
    progress.selection.isEmpty && progress.receipts.isEmpty && progress.assessment.isEmpty &&
      progress.ordinaryGroups.isEmpty && progress.reusable.isEmpty && progress.review.isEmpty &&
      before.workspace == after.workspace && before.actionPolicy == after.actionPolicy &&
      before.checks.exists(_.setupRequired.nonEmpty) &&
      before.checks.forall(check => check.setupRequired.nonEmpty ||
        (check.identity == "purpose-compile" && check.sbtKind.contains(WorkflowSbtValidation.Kind.Compile))) &&
      after.checks.nonEmpty && after.checks.forall(check => check.setupRequired.isEmpty &&
        check.native.exists(_.workspace == after.workspace))

  def emptyCoreC(core: ActionCall.Core, value: P.SessionWorkspace): Consequence[ActionCall.Core] = for {
    reference <- SessionCandidateWorkspaceReference.fromRecordC(record(value))
    selected <- SessionCandidateWorkspace.reacquireC(core.executionContext, reference, record(value), SessionCandidateWorkspaceState.Empty)
  } yield core.copy(executionContext = selected.context)

  def observationCoreC(core: ActionCall.Core, value: P.SessionWorkspace): Consequence[ActionCall.Core] = for {
    reference <- SessionCandidateWorkspaceReference.fromRecordC(record(value))
    context <- SessionCandidateWorkspace.observationContextC(core.executionContext, reference, record(value))
  } yield core.copy(executionContext = context)

  def observeMaterializationC(core: ActionCall.Core, value: P.SessionWorkspace, candidate: P.Candidate,
    attemptKey: String, intentRevision: Long, outputRoots: Vector[String]):
      Consequence[RepositorySyncSessionWorkspaceReceipt.Observation] = for {
    expected <- SessionCandidateWorkspaceReference.fromRecordC(record(value))
    commit <- GitObjectId.parseC(candidate.commit)
    tree <- GitObjectId.parseC(candidate.tree)
    observed <- SessionCandidateWorkspace.observeMaterializedC(core.executionContext, expected, record(value), commit, tree)
    _ <- if (observed.record == expected.record && observed.commit == commit && observed.tree == tree) Consequence.unit
      else N.invalid("Candidate materialization observation crosses its retained allocation or candidate")
  } yield RepositorySyncSessionWorkspaceReceipt.Observation(attemptKey, intentRevision, commit.value, tree.value, outputRoots)

  def observedCoreC(core: ActionCall.Core, value: P.SessionWorkspace, candidate: P.Candidate,
    validationOutputs: Vector[String]):
      Consequence[ActionCall.Core] = for {
    observation <- value.observedMaterialization.map(Consequence.success)
      .getOrElse(N.invalid("Actual candidate workspace observation is absent"))
    _ <- if (observation.commit == candidate.commit && observation.tree == candidate.tree) Consequence.unit
      else N.invalid("Observed materialization candidate changed")
    expected <- SessionCandidateWorkspaceReference.fromRecordC(record(value))
    commit <- GitObjectId.parseC(observation.commit)
    tree <- GitObjectId.parseC(observation.tree)
    selected <- if (validationOutputs.isEmpty)
      SessionCandidateWorkspace.reacquireObservedC(core.executionContext, expected, record(value), commit, tree)
    else for {
      outputs <- validationOutputs.foldLeft(Consequence.success(Vector.empty[WorkspaceRelativePath])) {
        (prior, text) => for {
          paths <- prior
          path <- WorkspaceRelativePath.parseC(text)
        } yield paths :+ path
      }
      acquired <- SessionCandidateWorkspace.reacquireObservedAfterValidationC(core.executionContext, expected,
        record(value), commit, tree, outputs)
    } yield acquired
    _ <- if (selected.reference.record == expected.record && selected.alias.value == value.alias) Consequence.unit
      else N.invalid("Reacquired observation crosses the retained candidate workspace")
  } yield core.copy(executionContext = selected.context)

  def materializedCoreC(core: ActionCall.Core, value: P.SessionWorkspace, candidate: P.Candidate): Consequence[ActionCall.Core] = for {
    _ <- if (value.materialCandidate.contains(candidate)) Consequence.unit else N.invalid("Retained materialization candidate changed")
    material <- value.materialization.map(Consequence.success).getOrElse(N.invalid("Actual materialization receipt is absent"))
    root <- value.root.map(Consequence.success).getOrElse(N.invalid("Actual Root receipt is absent"))
    head <- value.head.map(Consequence.success).getOrElse(N.invalid("Actual Head receipt is absent"))
    restored <- RepositorySyncSessionWorkspaceReceipt.restoreC(
      RepositorySyncSessionWorkspaceReceipt.Materialized(candidate, material, root, head), value.alias)
    reference <- SessionCandidateWorkspaceReference.fromRecordC(record(value))
    selected <- SessionCandidateWorkspace.reacquireC(core.executionContext, reference, record(value),
      SessionCandidateWorkspaceState.Materialized(restored._1, restored._2, restored._3))
  } yield core.copy(executionContext = selected.context)
}
