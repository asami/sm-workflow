package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.cncf.workspace.{FileTarget, WorkspaceFilePath, WorkspaceId}
import org.goldenport.configuration.ConfigurationValue
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeProgressStore as N
import RepositorySyncPurpose as P

/** Retains current Git observations independently of the original UNKNOWN effect.
  * @since   Dec.  2, 2026
  * @version Dec.  2, 2026
  */
private[smworkflow] object RepositorySyncObservedPurposeMaterialization {
  private val _event = "purpose-materialization-observed"

  val outputRoots: ComponentParameterKey[Vector[String]] = ComponentParameterKey.optional(
    "sm-workflow.repository-sync.observed-validation-output-roots", ComponentParameterDecoder {
      case ConfigurationValue.StringValue(text) => io.circe.parser.decode[Vector[String]](text)
        .fold(_ => N.invalid("Observed Purpose output roots require a JSON array"), _outputs_c)
      case ConfigurationValue.ListValue(values) =>
        val paths = values.collect { case ConfigurationValue.StringValue(text) => text }.toVector
        if (paths.size == values.size) _outputs_c(paths)
        else N.invalid("Observed Purpose output roots require relative target paths")
      case _ => N.invalid("Observed Purpose output roots require relative target paths")
    })

  private def _outputs_c(values: Vector[String]): Consequence[Vector[String]] =
    if (RepositorySyncSessionWorkspaceReceipt.validOutputRoots(values)) Consequence.success(values)
    else N.invalid("Observed Purpose output roots require distinct relative paths to target directories")

  private def _configured_outputs_c(store: N.Store): Consequence[Vector[String]] =
    store.core.component.map(_.initializationParameters.resolve(outputRoots).map(_.value.getOrElse(Vector.empty)))
      .getOrElse(N.invalid("Observed Purpose has no owning component for validation outputs"))

  def recoverC(store: N.Store, source: N.Stage, progress: P.Progress): Consequence[N.Stage] = {
    val prefix = RepositorySyncPurposeRuntime.attemptPrefix(progress)
    val attempt = store.key(prefix)
    for {
      retained <- _intent_c(store, progress, attempt)
      _ <- if (retained == source) Consequence.unit else N.invalid("Candidate observation crosses its current materialization intent")
      workspace <- RepositorySyncSessionWorkspace.requireCurrentBindingC(store, progress)
      candidate <- _candidate_c(progress)
      outputs <- _configured_outputs_c(store)
      before <- _source_c(store, progress, workspace, candidate)
      observation <- RepositorySyncSessionWorkspace.observeMaterializationC(store.core, workspace, candidate,
        attempt, source.record.revision.value, outputs)
      after <- _source_c(store, progress, workspace, candidate)
      _ <- if (before == after) Consequence.unit else N.invalid("Purpose source changed during candidate observation")
      saved <- store.saveC(prefix + "-materialization-observed", _event, source.record,
        _observed_payload(source, progress, workspace, observation))
    } yield saved
  }

  def reacquireC(store: N.Store, progress: P.Progress, workspace: P.SessionWorkspace,
    candidate: P.Candidate): Consequence[ActionCall.Core] = for {
    observation <- workspace.observedMaterialization.map(Consequence.success)
      .getOrElse(N.invalid("Purpose has no retained materialization observation"))
    intent <- _intent_c(store, progress, observation.attemptKey)
    retained <- _load_c(store.scoped(""), observation.attemptKey + "-materialization-observed")
    original <- intent.payload.purposes.map(Consequence.success).getOrElse(N.invalid("Actual materialization intent progress is absent"))
    originalWorkspace <- original.sessionWorkspace.map(Consequence.success).getOrElse(N.invalid("Original materialization allocation is absent"))
    _ <- if (observation.intentRevision == intent.record.revision.value &&
        retained.record.revision == intent.record.revision.next &&
        retained.record.history.dropRight(1) == intent.record.history &&
        original.candidate.contains(candidate) &&
        retained.payload == _observed_payload(intent, original, originalWorkspace, observation)) Consequence.unit
      else N.invalid("Purpose materialization observation does not retain its exact original intent")
    before <- _source_c(store, progress, workspace, candidate)
    outputs <- _configured_outputs_c(store)
    finished = _has_finished_validation(progress, workspace, candidate)
    _ <- if (outputs == observation.validationOutputs ||
        (finished && observation.validationOutputs.forall(outputs.contains))) Consequence.unit
      else N.invalid("Observed Purpose validation output roots changed without a retained validation or removed an original root")
    scoped <- RepositorySyncSessionWorkspace.observedCoreC(store.core, workspace, candidate,
      if (finished) outputs else Vector.empty)
    after <- _source_c(store, progress, workspace, candidate)
    _ <- if (before == after) Consequence.unit else N.invalid("Purpose source changed during candidate reacquisition")
  } yield scoped

  private def _exited(result: ProcessExecutionResult): Boolean = result.termination match {
    case ProcessExecutionTermination.Exited(_) => true
    case _ => false
  }

  private def _has_finished_validation(progress: P.Progress, workspace: P.SessionWorkspace, candidate: P.Candidate): Boolean =
    progress.receipts.exists(receipt => receipt.sbt.nonEmpty && receipt.processObservation.exists(_exited) &&
      !progress.reusable.contains(receipt) && progress.selection.exists(selection =>
        !selection.reused.exists(_.check == receipt.identity) && selection.checks.exists(check =>
          check.identity == receipt.identity && workspace.slot.checkWorkspaces.getOrElse(check.identity, workspace.alias) == workspace.alias))) ||
      progress.ordinaryGroups.valuesIterator.exists(group =>
        group.workspace == workspace.alias && group.sourceTree == candidate.tree && group.build.exists(b => _exited(b.process)))

  private def _intent_c(store: N.Store, progress: P.Progress, prefix: String): Consequence[N.Stage] = for {
    candidate <- _candidate_c(progress)
    intent <- RepositorySyncPurposeMaterializationContinuation.resultlessManagedIntentC(store, prefix)
    original <- intent.payload.purposes.map(Consequence.success).getOrElse(N.invalid("Purpose materialization intent has no retained progress"))
    workspace <- original.sessionWorkspace.map(Consequence.success).getOrElse(N.invalid("Purpose has no managed allocation"))
    _ <- if (original.candidate.contains(candidate) && original.request == progress.request && original.plan == progress.plan &&
        original.cursor == progress.cursor && original.slotCursor == progress.slotCursor &&
        original.attempt == progress.attempt && original.commits == progress.commits &&
        progress.sessionWorkspace.exists(current => RepositorySyncSessionWorkspace.record(current) ==
          RepositorySyncSessionWorkspace.record(workspace)) &&
        workspace.materialization.isEmpty && workspace.root.isEmpty && workspace.observedMaterialization.isEmpty) Consequence.unit
      else N.invalid("Purpose materialization intent crosses the adjacent managed allocation or prepared candidate")
  } yield intent

  private def _source_c(store: N.Store, progress: P.Progress, workspace: P.SessionWorkspace,
    candidate: P.Candidate): Consequence[G.Native] = for {
    actual <- G.inspectC(store.core)
    _ <- store.scopeC(actual.observed)
    root <- WorkspaceId.parseC(workspace.source)
    expected <- GitObjectId.parseC(candidate.index)
    pending <- WorkflowManagedProcessExecution.executeGitC(store.core,
      GitOperation.CandidateIndexChanges(expected), workspace.source).flatMap(_.valueC)
    paths = (progress.request.files.map(_.path) ++ progress.projectedWorktree.toVector.flatten.map(_.path)).toSet
    _ <- if (pending.isEmpty && actual.mergeHead.isEmpty && actual.observed.head == candidate.parent &&
        actual.observed.dirty.forall(p => !p.unmerged && paths(p.path) && p.renamedFrom.forall(paths))) Consequence.unit
      else N.invalid("Purpose source candidate inputs changed before observed-workspace continuation")
    matches <- RepositorySyncPurposePreparationContinuation.rootMatchesC(progress, name => for {
      path <- WorkspaceFilePath.parseC(name)
      value <- WorkflowFileExecution.readTextC(store.core, FileTarget(root), path)
    } yield value.text)
    _ <- if (matches) Consequence.unit else N.invalid("Purpose source worktree bytes changed before continuation")
  } yield actual

  private def _candidate_c(progress: P.Progress): Consequence[P.Candidate] =
    progress.candidate.map(Consequence.success).getOrElse(N.invalid("Purpose has no actual prepared candidate"))

  private def _observed_payload(intent: N.Stage, progress: P.Progress, workspace: P.SessionWorkspace,
    observation: RepositorySyncSessionWorkspaceReceipt.Observation): N.Payload =
    intent.payload.copy(stage = "PurposeMaterialized", purposes =
      Some(progress.copy(sessionWorkspace = Some(workspace.copy(observedMaterialization = Some(observation))))))

  private def _load_c(store: N.Store, key: String): Consequence[N.Stage] =
    store.loadC(key).flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("Purpose has no retained stage for " + key)))
}
