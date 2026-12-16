package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Json, Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitBranchName, GitExecutionOutcome, GitObjectId, GitOperation, ProcessExecutionTermination}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target
import RepositorySyncNativeProgressStore as N
import RepositorySyncManagedGitObservation as G
import RepositorySyncLegacyCommitFailure as K
import WorkflowManagedProcessExecution as E

/** Managed effects after actual formal merge admission or paired review acceptance. Native intent is
  * recorded as normal progression. Re-entry collects retained effect intents and
  * actual repository facts. Push remains non-forcing; convergence is observed.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  * @version Nov. 17, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncNativeConvergence {
  enum Effect { case CommitPending, Push, FinalFetch, PurposeCommit }
  trait AuthorityPort {
    // Trusted host reads its current human-selected scope/grants. Review text
    // and a successful Start are not grants for these additional effects.
    def admitC(core: ActionCall.Core, context: RepositorySyncManagedFetch.StartContext, target: Target, effect: Effect): Consequence[Unit]
  }
  final case class Result(instanceIdentity: String, repositoryRoot: String, localBranch: String,
    remote: String, remoteBranch: String, tip: String, tree: String)
  private given Encoder[Result] = deriveEncoder
  private given Decoder[Result] = deriveDecoder
  val resultCodec: WorkflowResultJsonV1.PayloadCodec[Result] = new WorkflowResultJsonV1.PayloadCodec[Result] {
    val typeIdentity = "RepositorySyncNativeConvergenceResult"
    def encode(value: Result): Json = value.asJson
    def decode(value: Json): Either[String, Result] =
      Option(value).toRight("Native convergence result is missing").flatMap(_.as[Result].left.map(_.message))
  }

  /** Recover the merge admission that owns the current commit intent, without
    * re-entering the revised validation or its independent review frontier. */
  def retainedExaminedCommitC(store: N.Store, current: InstanceRecord, candidate: N.Candidate,
    revised: N.Stage): Consequence[N.Stage] = for {
    scoped <- RepositorySyncPushContinuation.activeStoreC(store, current)
    intent <- scoped.loadC("commit-intent").flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("current merge commit has no retained intent")))
    attempt <- _pending_commit_c(scoped, intent)
    admitted <- store.loadC(N.candidateKey(candidate.namespace, "merge-admitted")).flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("current merge commit has no retained examined-coverage admission")))
    observed <- scoped.loadC("commit-observed")
    owned = attempt.frontier.record == current || observed.exists { value =>
      value.record == current && follows(value.record, attempt.frontier.record) &&
        value.payload.finalTip.nonEmpty && value.payload.after.exists(after =>
          value.payload.finalTip.contains(after.head) && intent.payload.indexTree.contains(after.tree) && after.dirty.isEmpty) &&
        value.payload == intent.payload.copy(stage = "NativeCommitObserved", finalTip = value.payload.finalTip, after = value.payload.after)
    }
    _ <- if (owned && matchesExaminedCommit(intent.record, revised, admitted, intent)) Consequence.unit
      else N.invalid("current merge commit crosses its retained examined-coverage admission or reviewed candidate")
  } yield admitted

  private[admission] def matchesExaminedCommit(current: InstanceRecord, revised: N.Stage,
    admitted: N.Stage, intent: N.Stage): Boolean =
    intent.record == current && intent.payload.stage == "NativeCommitPreparing" &&
      admitted.payload.stage == "MergeAdmitted" && admitted.payload.assessment.exists(_.branch == "admit") &&
      revised.payload.stage == "MergeValidated" && revised.payload.reviewInputs.nonEmpty &&
      revised.payload.copy(stage = "MergeAdmitted", assessment = admitted.payload.assessment) == admitted.payload &&
      follows(admitted.record, revised.record) && follows(intent.record, admitted.record) &&
      intent.payload == admitted.payload.copy(stage = "NativeCommitPreparing")

  private def follows(next: InstanceRecord, previous: InstanceRecord): Boolean =
    next.identity == previous.identity && next.revision == previous.revision.next &&
      next.history.dropRight(1) == previous.history

  private[admission] def failedCommitCapture(value: Json): Boolean = WorkflowSbtCapture.decode(value).exists { p =>
    p.termination match {
      case ProcessExecutionTermination.Exited(code) => code != 0 && WorkflowSbtCapture.encode(p) == value
      case _ => false
    }
  }

  private[admission] def validCommitFailure(value: Json): Boolean =
    failedCommitCapture(value) || K.fromJson(value).isRight

  private final case class PendingCommit(frontier: N.Stage, firstFailure: Option[N.Stage], retry: Option[N.Stage])

  private def _pending_commit_c(store: N.Store, intent: N.Stage): Consequence[PendingCommit] = for {
    failed <- store.loadC("commit-failure")
    retry <- store.loadC("commit-retry-intent")
    retryfailure <- store.loadC("commit-retry-failure")
    _ <- failed.flatMap(_.payload.commitFailure).flatMap(K.fromJson(_).toOption) match {
      case None => Consequence.unit
      case Some(observed) => K.scopeC(store, intent).flatMap { scope =>
        if (observed.scope == scope) Consequence.unit
        else N.invalid("Retained legacy Git exit crosses the original pending merge")
      }
    }
    _ <- if (failed.forall(value => _failure_follows(value, intent)) &&
        retry.forall(value => failed.exists(parent => follows(value.record, parent.record)) && value.payload == intent.payload) &&
        retryfailure.forall(value => value.payload.commitFailure.exists(failedCommitCapture) &&
          retry.exists(parent => _failure_follows(value, parent)))) Consequence.unit
      else N.invalid("pending Git commit result crosses its actual attempt")
  } yield PendingCommit(retryfailure.orElse(retry).orElse(failed).getOrElse(intent), failed, retry)

  private def _failure_follows(failure: N.Stage, intent: N.Stage): Boolean =
    follows(failure.record, intent.record) && failure.payload.commitFailure.exists(validCommitFailure) &&
      failure.payload.copy(commitFailure = None) == intent.payload

  private def _retained_commit_attempt_c(store: N.Store, intent: N.Stage): Consequence[PendingCommit] = for {
    pending <- _pending_commit_c(store, intent)
    selected <- if (pending.firstFailure.nonEmpty || intent.payload.mergeHead.isEmpty) Consequence.success(pending)
      else for {
        scope <- K.scopeC(store, intent)
        observed <- NativeExternalEvidence.legacyCommitFailureC(store.core, scope)
        result <- observed match {
          case None => Consequence.success(pending)
          case Some(failure) => for {
            _ <- RepositorySyncNativeMergeValidation.preconditionsC(store, intent)
            saved <- store.saveC("commit-failure", "native-commit-failure-observed", intent.record,
              intent.payload.copy(commitFailure = Some(failure.asJson)))
          } yield PendingCommit(saved, Some(saved), None)
        }
      } yield result
  } yield selected

  private type ObservedMerge = (G.Native, G.Commit)

  private def _committed_merge_c(store: N.Store, accepted: N.Stage): Consequence[Option[ObservedMerge]] =
    store.loadC("commit-intent").flatMap {
      case Some(intent) if accepted.payload.mergeHead.nonEmpty && follows(intent.record, accepted.record) &&
          intent.payload == accepted.payload.copy(stage = "NativeCommitPreparing") => for {
        native <- G.inspectC(store.core)
        _ <- store.scopeC(native.observed)
        observed <- if (native.mergeHead.isEmpty && native.observed.dirty.isEmpty &&
            intent.payload.indexTree.contains(native.observed.tree)) G.commitC(store.core, native.observed.head).map { actual =>
          Option.when(actual.parents == Vector(accepted.payload.before.head, accepted.payload.mergeHead.get) &&
            intent.payload.indexTree.contains(actual.tree))(native -> actual)
        } else Consequence.success(Option.empty[ObservedMerge])
      } yield observed
      case _ => Consequence.success(None)
    }

  def advanceC(store: N.Store, accepted: N.Stage, authority: AuthorityPort,
    validation: Option[RepositorySyncNativeMergeValidation.Policy] = None): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] =
    RepositorySyncPushContinuation.convergenceStoreC(store, accepted).flatMap(actual =>
      _advance_scoped_c(actual, accepted, authority, validation))

  private def _advance_scoped_c(store: N.Store, accepted: N.Stage, authority: AuthorityPort,
    validation: Option[RepositorySyncNativeMergeValidation.Policy]): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    _ <- if (authority != null && (accepted.payload.stage == "ReviewAccepted" ||
        accepted.payload.stage == "MergeAdmitted" ||
        (accepted.payload.stage == "IntegrationValidated" && accepted.payload.mergeHead.isEmpty &&
          accepted.payload.after.nonEmpty))) Consequence.unit
      else N.invalid("convergence requires actual paired merge acceptance or clean integration validation and host authority")
    observed <- if (accepted.payload.stage != "MergeAdmitted") Consequence.success(Option.empty[ObservedMerge]) else for {
      policy <- validation.map(Consequence.success).getOrElse(N.invalid("merge admission requires selected validation bindings"))
      candidate <- store.scoped("").currentMergeCandidateC(accepted.record)
      checked <- store.scoped("").loadC(N.candidateKey(candidate.namespace, "merge-validated")).flatMap(
        _.map(Consequence.success).getOrElse(N.invalid("merge admission has no saved native validation")))
      _ <- RepositorySyncNativeMergeValidation.completedC(checked, candidate.pending, policy, merge = true)
      actual <- _committed_merge_c(store, accepted)
      _ <- if (actual.nonEmpty) store.scoped("").loadC(N.candidateKey(candidate.namespace, "merge-admitted")).flatMap {
        case Some(saved) if saved == accepted => Consequence.unit
        case _ => N.invalid("observed commit crosses its actual saved merge admission")
      } else RepositorySyncMergeAssessment.admitC(store.scoped(""), checked, policy, candidate.namespace).flatMap { saved =>
        if (saved == accepted) Consequence.unit else N.invalid("convergence crosses its actual saved merge admission")
      }
    } yield actual
    publicationBase <- RepositorySyncPublication.retainedBaseC(store)
    committed <- if (publicationBase.nonEmpty) Consequence.success(publicationBase.get)
      else if (accepted.payload.stage == "IntegrationValidated" &&
        CompletionRecords.selected(store.declaration.completionRecords, "repository-sync", store.context.repositoryIdentity).isEmpty)
      Consequence.success(accepted.copy(payload = accepted.payload.copy(finalTip = Some(accepted.payload.after.get.head))))
      else commitC(store, accepted, authority, observed)
    publication <- if (store.declaration.hop.exists(_.cursor.phase == "local")) Consequence.success(Right(committed))
      else RepositorySyncPublication.advanceC(store, committed, authority)
    result <- publication match {
      case Left(waiting) => Consequence.success(waiting)
      case Right(value) if store.declaration.hop.exists(_.cursor.phase == "local") => RepositorySyncLocalMain.locallyIntegratedC(store, value)
      case Right(value) => finishC(store, accepted, value, authority)
    }
  } yield result

  private def finishC(store: N.Store, accepted: N.Stage, committed: N.Stage, authority: AuthorityPort):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    // Equal and fast-forward already have the advertised remote tip. Observe
    // actual convergence without creating a push or another fetch intent.
    observedOnly <- Consequence.success(store.declaration.runtimeCleanSync && accepted.payload.mergeHead.isEmpty &&
      accepted.payload.method.exists(Set("equal", "fast-forward")) &&
      committed.payload.finalTip.contains(acceptedHead(accepted)))
    pushed <- pushC(store, accepted, committed, authority)
    result <- if (pushed.payload.stage == "NativePushRefreshRequired")
      RepositorySyncPushContinuation.waitC(store, pushed.payload.stage)
      else for {
        fetched <- if (observedOnly) Consequence.success(pushed) else finalFetchC(store, accepted, pushed, authority)
        actual <- convergedC(store, fetched)
        finalstage <- store.saveC("converged", "native-convergence-observed", fetched.record,
          fetched.payload.copy(stage = "Converged", after = Some(actual)))
        _ <- store.acknowledgeC("convergence-observed")
        completed <- store.closeC(finalstage)
        _ <- store.acknowledgeC("converged")
        value = Result(store.identity, finalstage.payload.root, store.declaration.target.localBranch,
          store.declaration.target.remote, store.declaration.target.remoteBranch,
          finalstage.payload.finalTip.get, finalstage.payload.indexTree.get)
      } yield NativeWorkflowOperationOutput.repositoryComplete(completed.identity.value, value, finalstage.payload.mergeCheckContinuation)
  } yield result

  private def recordsC(store: N.Store, accepted: N.Stage, authority: AuthorityPort): Consequence[N.Stage] = for {
    retained <- store.loadC("completion-records-applied")
    prepared <- store.loadC("completion-records-plan")
    result <- retained match {
      case Some(value) => Consequence.success(value)
      case None => for {
        plan <- prepared match {
          case Some(value) => Consequence.success(value)
          case None => for {
            _ <- RepositorySyncNativeMergeValidation.preconditionsC(store, accepted)
            paths = CompletionRecords.selected(store.declaration.completionRecords, "repository-sync", store.context.repositoryIdentity)
            result <- if (paths.isEmpty) Consequence.success(accepted) else for {
              _ <- authorizeC(store, authority, Effect.CommitPending)
              // Keep the existing selected closure registration independent of
              // the separately narrowed record read. Refuse a missing closure
              // selection before the managed record application can write.
              selection <- org.goldenport.cncf.processexecution.GitSelectionId.parseC("repository-completion-records")
              parent <- GitObjectId.parseC(acceptedHead(accepted))
              checked <- E.executeGitC(store.core, GitOperation.CheckSelectedIndex(selection, parent)).flatMap(_.valueC)
              _ <- if (checked.findingKeys.isEmpty) Consequence.unit else N.invalid("Selected completion record hygiene is unfinished")
              projected <- CompletionRecords.captureC(store.core, store.identity, "repository-sync", store.context.repositoryIdentity,
                accepted.payload.indexTree.get, Vector(accepted.record.causation.value + "@" + accepted.record.revision.value),
                paths, store.declaration.hygieneStagingPaths, store.declaration.hygieneStagingPaths)
              saved <- store.saveC("completion-records-plan", "completion-records-prepared", accepted.record,
                accepted.payload.copy(records = Some(projected)))
            } yield saved
          } yield result
        }
        result <- plan.payload.records match {
          case None => Consequence.success(plan)
          case Some(projected) => for {
            _ <- if (projected.session == store.identity && projected.family == "repository-sync" &&
              projected.scope == store.context.repositoryIdentity && projected.acceptedTree == accepted.payload.indexTree.get &&
              projected.files.map(_.path) == CompletionRecords.selected(store.declaration.completionRecords, "repository-sync", store.context.repositoryIdentity))
              Consequence.unit else N.invalid("Pending merge completion plan crosses its accepted source or scope")
            native <- G.inspectC(store.core)
            _ <- store.scopeC(native.observed)
            _ <- if (native.mergeHead == accepted.payload.mergeHead && native.observed.head == acceptedHead(accepted))
              Consequence.unit else N.invalid("Pending merge parents changed before record application")
            _ <- CompletionRecords.applyC(store.core, projected)
            tree <- G.indexTreeC(store.core)
            changes <- CompletionRecords.deltaC(store.core, projected, tree)
            _ <- CompletionRecords.admitActualC(store.core, projected, changes)
            parent <- GitObjectId.parseC(acceptedHead(accepted))
            checked <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(parent)).flatMap(_.valueC)
            _ <- if (checked.findingKeys.isEmpty) Consequence.unit else N.invalid("Completion record hygiene remains unfinished")
            saved <- store.saveC("completion-records-applied", "completion-records-applied", plan.record,
              plan.payload.copy(indexTree = Some(tree)))
          } yield saved
        }
      } yield result
    }
  } yield result

  private def commitC(store: N.Store, accepted: N.Stage, authority: AuthorityPort, alreadyCommitted: Option[ObservedMerge]): Consequence[N.Stage] = for {
    observed <- store.loadC("commit-observed")
    intent <- store.loadC("commit-intent")
    result <- observed match {
      case Some(value) => localC(store, value).map(_ => value)
      case None => for {
        records <- if (intent.nonEmpty) Consequence.success(intent.get) else recordsC(store, accepted, authority)
        result <- if (accepted.payload.mergeHead.isEmpty && records.payload.indexTree == accepted.payload.indexTree)
          Consequence.success(records.copy(payload = records.payload.copy(finalTip = Some(acceptedHead(accepted)))))
        else commitPreparedC(store, accepted, records, intent, authority, alreadyCommitted)
      } yield result
    }
  } yield result

  private def commitPreparedC(store: N.Store, accepted: N.Stage, records: N.Stage,
    retained: Option[N.Stage], authority: AuthorityPort, alreadyCommitted: Option[ObservedMerge]): Consequence[N.Stage] = for {
    prepared <- retained match {
      case Some(value) => for {
        actual <- if (alreadyCommitted.nonEmpty) _pending_commit_c(store, value) else _retained_commit_attempt_c(store, value)
        next <- if (accepted.payload.mergeHead.nonEmpty && actual.firstFailure.nonEmpty && actual.retry.isEmpty && alreadyCommitted.isEmpty) for {
          // A known failed command need not be replayed until the ordinary
          // caller advances. Bind this one successor to the exact pending merge.
          _ <- RepositorySyncNativeMergeValidation.preconditionsC(store, value)
          _ <- authorizeC(store, authority, Effect.CommitPending)
          retry <- store.saveC("commit-retry-intent", "native-commit-retried", actual.frontier.record, value.payload)
          _ <- _commit_pending_c(store, retry, "commit-retry-failure")
        } yield retry else Consequence.success(actual.frontier)
      } yield next
      case None => for {
        _ <- authorizeC(store, authority, Effect.CommitPending)
        saved <- store.saveC("commit-intent", "native-commit-prepared", records.record,
          records.payload.copy(stage = "NativeCommitPreparing"))
        _ <- if (accepted.payload.mergeHead.nonEmpty) _commit_pending_c(store, saved, "commit-failure")
          else for {
            selection <- org.goldenport.cncf.processexecution.GitSelectionId.parseC("repository-completion-records")
            parent <- GitObjectId.parseC(acceptedHead(accepted))
            changes <- E.executeGitC(store.core, GitOperation.SelectedIndexChanges(selection, parent)).flatMap(_.valueC)
            _ <- records.payload.records.map(p => CompletionRecords.admitActualC(store.core, p, changes).map(_ => ()))
              .getOrElse(N.invalid("Clean integration record commit requires its exact retained projection"))
            _ <- E.executeGitC(store.core, GitOperation.CommitSelected(selection)).flatMap(_.valueC)
          } yield ()
      } yield saved
    }
    observed <- alreadyCommitted.map(Consequence.success).getOrElse(for {
      native <- G.inspectC(store.core)
      _ <- store.scopeC(native.observed)
      actual <- G.commitC(store.core, native.observed.head)
    } yield native -> actual)
    (native, actual) = observed
    _ <- if (native.mergeHead.isEmpty && native.observed.dirty.isEmpty &&
      actual.parents == (if (accepted.payload.mergeHead.nonEmpty) Vector(accepted.payload.before.head, accepted.payload.mergeHead.get)
        else Vector(acceptedHead(accepted))) && prepared.payload.indexTree.contains(actual.tree)) Consequence.unit
      else if (prepared.payload.commitFailure.nonEmpty)
        N.invalid("Git commit failed at retained result " + prepared.record.causation.value + "@" + prepared.record.revision.value)
      else N.uncertain("No completed commit with the selected parents and index tree was observed for retained intent " +
        prepared.record.causation.value + "@" + prepared.record.revision.value + "; no commit was replayed")
    saved <- store.saveC("commit-observed", "native-commit-observed", prepared.record,
      prepared.payload.copy(stage = "NativeCommitObserved", finalTip = Some(actual.identity), after = Some(native.observed), commitFailure = None))
  } yield saved

  private def _commit_pending_c(store: N.Store, intent: N.Stage, failureKey: String): Consequence[Unit] = for {
    executed <- E.executeGitC(store.core, GitOperation.CommitPending)
    _ <- executed.outcome match {
      case GitExecutionOutcome.Failed(code) if code != 0 && executed.value.isEmpty &&
          executed.processResult.termination == ProcessExecutionTermination.Exited(code) =>
        val capture = WorkflowSbtCapture.encode(executed.processResult)
        if (failedCommitCapture(capture)) store.saveC(failureKey, "native-commit-failure-observed", intent.record,
          intent.payload.copy(commitFailure = Some(capture))).map(_ => ())
        else N.invalid("Git commit failure capture cannot be retained for " + intent.record.causation.value)
      case _ => Consequence.unit
    }
    result <- executed.valueC
  } yield result

  private def pushC(store: N.Store, accepted: N.Stage, committed: N.Stage, authority: AuthorityPort): Consequence[N.Stage] = for {
    retained <- store.loadC("push-observed")
    pending <- store.loadC("push-intent")
    outcome <- store.loadC("push-result")
    refresh <- store.loadC("push-refresh-required")
    result <- retained match {
      case Some(value) => localC(store, value).map(_ => value)
      case None if refresh.nonEmpty => Consequence.success(refresh.get)
      case None if outcome.exists(_.payload.stage != "NativePushObserved") =>
        N.uncertain("actual push outcome remains retained; use " + RepositorySyncPushContinuation.describeOperation + " for an independent finite direction")
      case None if pending.nonEmpty => for {
        remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
        _ <- if (committed.payload.finalTip.contains(remote)) Consequence.unit else N.uncertain("Push intent remains unresolved; observe without replay")
        saved <- store.saveC("push-observed", "native-push-observed", pending.get.record,
          committed.payload.copy(stage = "NativePushObserved"))
      } yield saved
      case None => for {
        actual <- localC(store, committed)
        remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
        saved <- if (committed.payload.finalTip.contains(remote))
          store.saveC("push-observed", "native-push-already-present", committed.record,
            committed.payload.copy(stage = "NativePushObserved"))
          else if (!accepted.payload.after.flatMap(_.trackingTip).orElse(accepted.payload.before.trackingTip).contains(remote))
            store.saveC("push-refresh-required", "native-push-refresh-required", committed.record,
              committed.payload.copy(stage = "NativePushRefreshRequired", after = Some(actual)))
          else for {
            _ <- authorizeC(store, authority, Effect.Push)
            intent <- store.saveC("push-intent", "native-push-prepared", committed.record,
              committed.payload.copy(stage = "NativePushPreparing"))
            tip <- GitObjectId.parseC(committed.payload.finalTip.get)
            branch <- GitBranchName.parseC(store.declaration.target.remoteBranch)
            executed <- E.executeGitC(store.core, GitOperation.Push(tip, branch))
            observed <- RepositorySyncPushContinuation.observationC(executed)
            stage = if (RepositorySyncPushContinuation.successful(observed)) "NativePushObserved"
              else if (RepositorySyncPushContinuation.failed(observed)) "NativePushFailed" else "NativePushUncertain"
            event = if (stage == "NativePushObserved") "native-push-observed"
              else if (stage == "NativePushFailed") "native-push-failed" else "native-push-uncertain"
            // Persist the actual returned outcome and capture before valueC can fail.
            result <- store.saveC(if (stage == "NativePushObserved") "push-observed" else "push-result", event, intent.record,
              committed.payload.copy(stage = stage, pushObservation = Some(observed)))
            _ <- executed.valueC
          } yield result
      } yield saved
    }
  } yield result

  private def finalFetchC(store: N.Store, accepted: N.Stage, pushed: N.Stage,
    authority: AuthorityPort): Consequence[N.Stage] = for {
    retained <- store.loadC("final-fetch-intent")
    intent <- retained match {
      case Some(value) => Consequence.success(value)
      case None => for {
        _ <- localC(store, pushed)
        _ <- authorizeC(store, authority, Effect.FinalFetch)
        prepared <- store.saveC("final-fetch-intent", "native-final-fetch-prepared", pushed.record,
          pushed.payload.copy(stage = "NativeFinalFetching"))
        _ <- E.executeGitC(store.core, GitOperation.Fetch).flatMap(_.valueC)
      } yield prepared
    }
    // A missing result cannot authorize a second fetch. The retained intent is
    // sufficient only when ordinary actual tracking/remote facts now converge.
    _ <- convergedC(store, intent)
  } yield intent

  private def acceptedHead(accepted: N.Stage): String =
    if (accepted.payload.mergeHead.nonEmpty) accepted.payload.before.head else accepted.payload.after.get.head

  private def localC(store: N.Store, stage: N.Stage): Consequence[G.Observed] = for {
    native <- G.inspectC(store.core)
    _ <- store.scopeC(native.observed)
    _ <- if (native.mergeHead.isEmpty && native.observed.dirty.isEmpty &&
        stage.payload.finalTip.contains(native.observed.head) && stage.payload.indexTree.contains(native.observed.tree)) Consequence.unit
      else N.invalid("actual selected committed repository changed before convergence")
  } yield native.observed

  private def convergedC(store: N.Store, stage: N.Stage): Consequence[G.Observed] = for {
    actual <- localC(store, stage)
    remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
    _ <- if (stage.payload.finalTip.contains(remote) && actual.trackingTip.contains(remote) &&
        actual.counts.contains(G.Counts(0, 0)) && actual.mergeBase.contains(remote)) Consequence.unit
      else N.uncertain("actual local/tracking/remote tips did not converge")
  } yield actual

  private def authorizeC(store: N.Store, authority: AuthorityPort, effect: Effect) =
    authority.admitC(store.core, store.context, store.declaration.target, effect)
}
