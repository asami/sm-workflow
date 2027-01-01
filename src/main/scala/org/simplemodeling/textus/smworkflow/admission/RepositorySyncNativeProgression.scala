package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{DefinitionBinding, Lifecycle}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedFetch as Fetch
import RepositorySyncNativeProgressStore.*

/** Public owning advance's deterministic connection. Configuration, not the
  * caller, selects this installed route. A nonterminal result is not convergence.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 30, 2026
  * @version Dec. 22, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncNativeProgression {
  def advanceC(identity: String, declaration: Fetch.Declaration, definition: DefinitionBinding,
    core: ActionCall.Core, fetchAcknowledgement: () => Consequence[Unit],
    acknowledgement: String => Consequence[Unit],
    conflicts: Option[RepositorySyncNativeConflictContinuation.Port] = None,
    validationPolicy: Option[RepositorySyncNativeMergeValidation.Policy] = None,
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port] = None,
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort] = None,
    repair: Option[RepositorySyncNativeMergeRepairContinuation.Port] = None): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] =
    _advanceC(identity, declaration, definition, core, fetchAcknowledgement, acknowledgement, conflicts,
      validationPolicy.map(p => p.copy(dependencyInputs = RepositorySyncConsumedInputs.subject(core))), review, convergence, repair)

  private def _advanceC(identity: String, configured: Fetch.Declaration, definition: DefinitionBinding,
    core: ActionCall.Core, fetchAcknowledgement: () => Consequence[Unit],
    acknowledgement: String => Consequence[Unit],
    conflicts: Option[RepositorySyncNativeConflictContinuation.Port] = None,
    configuredvalidation: Option[RepositorySyncNativeMergeValidation.Policy] = None,
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port] = None,
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort] = None,
    repair: Option[RepositorySyncNativeMergeRepairContinuation.Port] = None): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    session <- Fetch.sessionC(identity, configured, definition, core)
    policy <- ManagedDevelopmentRuntime.resolvedPolicyC(core)
    root = session.started.receipt.payload.value.repositoryRoot
    claimant = "repository-sync:" + identity
    output <- if (session.started.current.lifecycle == Lifecycle.Completed)
      _advance_session_c(identity, session, configured, definition, core, fetchAcknowledgement, acknowledgement,
        conflicts, configuredvalidation, review, convergence, repair)
    else for {
      _ <- ManagedDevelopmentRuntime.claimRegisteredWorktreeC(core, policy, root, claimant)
      result <- ManagedDevelopmentRuntime.useRegisteredWorktreeC(core, policy, root, claimant) { bound =>
        _advance_session_c(identity, session, configured, definition, bound, fetchAcknowledgement, acknowledgement,
          conflicts, configuredvalidation, review, convergence, repair)
      }(result => Set("Terminal", "Request", "Human").contains(result.kind) ||
        (result.kind == "Wait" && result.condition.exists(Set("MergeAdmitted", "MergeValidated",
          "ValidationPreparationRejected", "ValidationSetupRequired", RepositorySyncNativeConvergence.externalGapCondition))) ||
        (result.kind == "Progress" && result.condition.contains("PendingMergePrepared")))
    } yield result
    result <- if (policy.isEmpty || !RepositorySyncNativeConvergence.fulfilled(output.kind, output.outcome))
      Consequence.success(output)
    else output.convergence match {
      case None => Consequence.success(output)
      case Some(completed) =>
        (for {
          retained <- Fetch.sessionC(identity, configured, definition, core)
          current = retained.started.current
          _ <- if (current.lifecycle == Lifecycle.Completed && current.identity.value == identity &&
            current.suspension.isEmpty && current.currentProgression.isEmpty && completed.repositoryRoot == root)
            Consequence.unit else invalid("retirement follows only the exact completed RepositorySync")
          _ <- ManagedDevelopmentRuntime.releaseRegisteredWorktreeC(core, policy, root, claimant,
            identity + "@" + current.revision.value.toString + ":" + current.causation.value)
          sync = RepositorySyncNativeConvergence.Result(identity, completed.repositoryRoot, completed.localBranch,
            completed.remote, completed.remoteBranch, completed.tip, completed.tree)
          // Retirement removes a temporary checkout. An external closure only releases the Session claim.
          retirement <- if (output.outcome.contains(RepositorySyncNativeConvergence.externalOutcome))
            Consequence.success(Option.empty[String])
            else ManagedDevelopmentRuntime.retireAfterConvergenceC(core, sync)
        } yield retirement.fold(output)(reason => output.copy(message = output.message + " " + reason)))
          .recoverWith(error => Consequence.success(output.copy(message = output.message + " Retirement protected: " + error.show)))
    }
  } yield result

  private def _advance_session_c(identity: String, session: Fetch.Session, configured: Fetch.Declaration,
    definition: DefinitionBinding, core: ActionCall.Core, fetchAcknowledgement: () => Consequence[Unit],
    acknowledgement: String => Consequence[Unit], conflicts: Option[RepositorySyncNativeConflictContinuation.Port],
    configuredvalidation: Option[RepositorySyncNativeMergeValidation.Policy], review: Option[RepositorySyncNativeMergeReviewContinuation.Port],
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort],
    repair: Option[RepositorySyncNativeMergeRepairContinuation.Port]): Consequence[V.RepositorySyncAdvanceResult] = for {
    _ <- if (session.started.receipt.payload.value.dependencyBinding == RepositorySyncConsumedInputs.binding(core))
      Consequence.unit else invalid("RepositorySync Advance omitted the original dependency subject")
    suppressed = session.started.receipt.payload.value.fixCheckSuppressed.contains(true)
    validationPolicy <- if (suppressed) configuredvalidation.fold(
      Consequence.success(Option.empty[RepositorySyncNativeMergeValidation.Policy]))(p =>
      RepositorySyncNativeMergeValidation.withoutFixCheckC(p).map(Some(_)))
      else Consequence.success(configuredvalidation)
    declaration = if (suppressed) configured.copy(
      purposePolicy = configured.purposePolicy.map(RepositorySyncPurpose.withoutFixCheck), purposeValidation = validationPolicy)
      else configured
    remoteGate <- RepositorySyncLocalMain.remoteReadyC(session, declaration, core)
    policyGate <- if (remoteGate.isEmpty) RepositorySyncPolicyDecision.gateC(session, declaration, core)
      else Consequence.success(None)
    continuationstore <- bindC(session, declaration, core, acknowledgement)
    pushcontinuation <- RepositorySyncPushContinuation.selectedC(continuationstore, session.started.current)
    continuation <- RepositorySyncValidationContinuation.selectedC(continuationstore, session.started.current)
    external <- if (policyGate.isEmpty && remoteGate.isEmpty) RepositorySyncNativeConvergence.externalC(continuationstore,
      session.started.current, () => _terminal_store_c(continuationstore, session.started.current))
      else Consequence.success(Option.empty[V.RepositorySyncAdvanceResult])
    revisedpush <- if (external.isEmpty && policyGate.isEmpty && remoteGate.isEmpty && pushcontinuation.nonEmpty &&
        session.started.current.suspension.isEmpty && session.started.current.currentProgression.exists(p =>
          Set("sync.MergeValidated", "sync.MergeAdmitted", "sync.ReviewAccepted",
            "sync.NativeCommitPreparing", "sync.NativeCommitObserved")(p.value))) for {
      candidate <- continuationstore.currentMergeCandidateC(session.started.current)
      revised <- RepositorySyncReviewInputContinuation.latestValidatedC(continuationstore, session.started.current, candidate)
    } yield revised.nonEmpty else Consequence.success(false)
    reconstruction <- if (policyGate.isEmpty && remoteGate.isEmpty && session.started.current.currentProgression.contains(
        WorkflowInstancePersistence.ProgressionReference("sync.PurposeRepairRequired")))
      validationPolicy.fold(Consequence.success(Option.empty[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult]))(
        RepositorySyncFormalFailureContinuation.reconstructionWaitC(continuationstore, session.started.current, _))
      else Consequence.success(None)
    technical <- if (external.isEmpty && policyGate.isEmpty && remoteGate.isEmpty && session.started.current.suspension.isEmpty &&
        session.started.current.currentProgression.contains(WorkflowInstancePersistence.ProgressionReference("sync.ReviewDecisionRequired")) &&
        !RepositorySyncPurposeRuntime.selected(session.started.current)) (validationPolicy, review) match {
      case (Some(policy), Some(port)) =>
        if (pushcontinuation.forall(value =>
            RepositorySyncPushContinuation.reviewInputPolicyMatches(value.direction.target.validationPolicy, policy)))
          RepositorySyncReviewInputContinuation.continueSemanticC(identity, declaration, definition, core, policy, acknowledgement, port)
        else invalid("retained push review changes its fixed validation bindings")
      case _ => Consequence.success(None)
    } else Consequence.success(None)
    output <- if (external.nonEmpty) Consequence.success(external.get)
      else if (technical.nonEmpty) Consequence.success(technical.get)
      else if (policyGate.nonEmpty) Consequence.success(policyGate.get)
      else if (remoteGate.nonEmpty) Consequence.success(remoteGate.get)
      else if (reconstruction.nonEmpty) Consequence.success(reconstruction.get)
      else if (session.started.current.lifecycle == Lifecycle.Completed)
      _retained_terminal_c(session, declaration, core, acknowledgement)
      else session.started.current.suspension match {
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.MergeCheckContinuationAdmitted")) => for {
        policy <- validationPolicy.map(Consequence.success).getOrElse(invalid("merge check continuation requires current fixed validation bindings"))
        prepared <- RepositorySyncMergeCheckContinuation.advanceC(continuationstore, session.started.current, policy)
        output <- pendingMergeC(continuationstore, prepared, validationPolicy, review, convergence,
          RepositorySyncMergeCheckContinuation.namespace(prepared.payload.mergeCheckContinuation.get.target), repair)
      } yield output
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.FormalFailureContinuationAdmitted")) && pushcontinuation.nonEmpty => for {
        policy <- validationPolicy.map(Consequence.success).getOrElse(invalid("formal continuation requires current fixed validation bindings"))
        prepared <- RepositorySyncFormalFailureContinuation.advanceC(continuationstore, session.started.current, policy)
        output <- pendingMergeC(continuationstore, prepared, validationPolicy, review, convergence,
          RepositorySyncFormalFailureContinuation.namespace(prepared.payload.formalFailure.get.target), repair)
      } yield output
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.ReviewInputContinuationAdmitted")) => validationPolicy match {
        case Some(policy) if pushcontinuation.forall(value =>
            RepositorySyncPushContinuation.reviewInputPolicyMatches(value.direction.target.validationPolicy, policy)) =>
          RepositorySyncReviewInputContinuation.advanceC(continuationstore, session.started.current, policy, review)
        case _ => invalid("adopted review-input continuation requires its current fixed validation bindings")
      }
      case None if pushcontinuation.nonEmpty && !revisedpush => RepositorySyncPushContinuation.advanceC(continuationstore,
        pushcontinuation.get, session.started.current, conflicts, validationPolicy, review, convergence, repair)
      case None if session.started.current.currentProgression.exists(p =>
          Set("sync.NativePushRefreshRequired", "sync.NativePushFailed", "sync.NativePushUncertain")(p.value)) =>
        RepositorySyncPushContinuation.waitC(continuationstore,
          session.started.current.currentProgression.get.value.stripPrefix("sync."))
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.RepairBudgetContinuationAdmitted")) =>
        repair.map(_.advanceC(identity, core)).getOrElse(invalid("adopted repair budget requires its installed native repair Port"))
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.PurposeContentContinuationAdmitted")) => for {
        inventory <- RepositorySyncPurposeContentContinuation.advanceC(continuationstore, session.started.current)
        output <- RepositorySyncPurposeRuntime.advanceC(continuationstore, inventory.record, inventory.payload.before,
          validationPolicy, convergence, review,
          (stage, observed) => progressC(continuationstore, stage.record, observed, conflicts, validationPolicy, review, convergence, repair))
      } yield output
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.FormalFailureContinuationAdmitted")) => for {
        policy <- validationPolicy.map(Consequence.success).getOrElse(invalid("formal continuation requires current fixed validation bindings"))
        prepared <- RepositorySyncFormalFailureContinuation.advanceC(continuationstore, session.started.current, policy)
        output <- if (prepared.payload.purposes.nonEmpty)
          RepositorySyncPurposeRuntime.advanceC(continuationstore, prepared.record, prepared.payload.before,
            validationPolicy, convergence, review,
            (stage, observed) => progressC(continuationstore, stage.record, observed, conflicts, validationPolicy, review, convergence, repair))
          else pendingMergeC(continuationstore, prepared, validationPolicy, review, convergence,
            RepositorySyncFormalFailureContinuation.namespace(prepared.payload.formalFailure.get.target), repair)
      } yield output
      case Some(boundary) if boundary.completion.value == "repository-purpose-completion-v1" =>
        continuationstore.currentPurposeInventoryC(session.started.current).flatMap {
          case Some(inventory) => RepositorySyncPurposeRuntime.advanceC(continuationstore, session.started.current,
            inventory.payload.before, validationPolicy, convergence, review,
            (stage, observed) => progressC(continuationstore, stage.record, observed, conflicts, validationPolicy, review, convergence, repair))
          case None => invalid("retained purpose continuation has no actual inventory")
        }
      case Some(boundary) => _pending_c(session, boundary, core, review, repair)
      case None if session.started.current.currentProgression.exists(p =>
          Set("sync.MergeConflicted", "sync.MergeResolutionAdmitted", "sync.ConflictDecisionRequired")(p.value)) =>
        conflicts.map(_.advanceC(identity, core)).getOrElse(Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
          "Actual merge conflict retained; owning semantic/Human completion is still required. No automatic conflict choice.",
          session.started.current.currentProgression.get.value.stripPrefix("sync."))))
      case None if session.started.current.currentProgression.exists(p =>
          Set("sync.PurposeRepairRequired", "sync.ReviewRepairRequired", "sync.RepairProposalAdmitted", "sync.RepairDecisionRequired")(p.value)) &&
          RepositorySyncLocalMain.phaseHistory(session.started.current).exists(_.currentProgression.exists(_.value.startsWith("sync.Purpose"))) =>
        repair.map(_.advanceC(identity, core)).getOrElse(Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
          "Actual purpose repair requires its installed native FIX policy/owner; failed checks and findings remain unresolved", "purpose-repair-unavailable")))
      case None if RepositorySyncPurposeRuntime.selected(session.started.current) =>
        continuationstore.currentPurposeInventoryC(session.started.current).flatMap {
          case Some(inventory) => RepositorySyncPurposeRuntime.advanceC(continuationstore, session.started.current,
            inventory.payload.before, validationPolicy, convergence, review,
            (stage, observed) => progressC(continuationstore, stage.record, observed, conflicts, validationPolicy, review, convergence, repair))
          case None => invalid("retained purpose continuation has no actual inventory")
        }
      case None if session.started.current.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.RequiredLintContinuationAdmitted")) => validationPolicy match {
        case Some(policy) => RepositorySyncRequiredLintContinuation.advanceC(continuationstore, session.started.current,
          policy, review, convergence, repair)
        case None => invalid("adopted required-lint continuation requires its current fixed validation policy")
      }
      case None if continuation.nonEmpty => validationPolicy match {
        case Some(policy) => RepositorySyncValidationContinuation.advanceC(continuationstore, continuation.get,
          session.started.current, policy, convergence)
        case None => invalid("adopted validation continuation requires the current selected validation policy")
      }
      case None if session.started.current.currentProgression.contains(WorkflowInstancePersistence.ProgressionReference("sync.RepairDecisionRequired")) =>
        Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
          "Actual Human handling is required for the retained repair decision; no effects or consent are inferred.", "RepairDecisionRequired"))
      case None if session.started.current.currentProgression.exists(p =>
          Set("sync.ReviewRepairRequired", "sync.ValidationRepairRequired", "sync.RepairProposalAdmitted", "sync.MaterializingRepair")(p.value)) =>
        repair.map(_.advanceC(identity, core)).getOrElse(Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
          "The current native repair requires its installed fixed policy and paired continuation.", "native-repair-unavailable")))
      case None if RepositorySyncLocalMain.phaseHistory(session.started.current).exists(_.currentProgression.contains(
          WorkflowInstancePersistence.ProgressionReference("sync.PendingMergePrepared"))) => for {
        store <- bindC(session, declaration, core, acknowledgement)
        candidate <- store.currentMergeCandidateC(session.started.current)
        revised <- RepositorySyncReviewInputContinuation.latestValidatedC(store, session.started.current, candidate)
        _ <- if (!revisedpush || validationPolicy.exists(policy => pushcontinuation.exists(value =>
            RepositorySyncPushContinuation.reviewInputPolicyMatches(value.direction.target.validationPolicy, policy)))) Consequence.unit
          else invalid("retained push review changes its fixed validation bindings")
        _ <- revised match {
          case Some(source) if session.started.current.currentProgression.exists(p =>
              Set("sync.MergeValidated", "sync.MergeAdmitted", "sync.ReviewDecisionRequired", "sync.ReviewAccepted")(p.value)) =>
            validationPolicy.map { policy =>
              if (source.payload.reviewInputs.nonEmpty)
                RepositorySyncReviewInputContinuation.qualifyCurrentC(store, session.started.current, source, policy)
              else RepositorySyncReviewDiffRefresh.qualifyOrdinaryC(store, candidate, source, policy)
            }.getOrElse(invalid("revised validation requires current selected validation bindings"))
          case _ => Consequence.unit
        }
        examined <- (revised, validationPolicy, review) match {
          case (Some(source), Some(policy), Some(_)) if source.payload.reviewInputs.nonEmpty && session.started.current.currentProgression.exists(p =>
              Set("sync.MergeValidated", "sync.MergeAdmitted")(p.value)) =>
            RepositorySyncReviewInputContinuation.admitExaminedC(store, session.started.current, source, policy)
          case (Some(source), policy, _) if source.payload.reviewInputs.nonEmpty && session.started.current.currentProgression.exists(p =>
              Set("sync.NativeCommitPreparing", "sync.NativeCommitObserved")(p.value)) =>
            if (policy.isEmpty) invalid("retained merge commit requires current selected validation bindings")
            else RepositorySyncNativeConvergence.retainedExaminedCommitC(store, session.started.current, candidate, source)
              .map(Some(_))
          case _ => Consequence.success(Option.empty[Stage])
        }
        accepted <- examined match {
          case some @ Some(_) => Consequence.success(some)
          case None => review.fold(Consequence.success(Option.empty[Stage]))(_.acceptedC(identity, core, validationPolicy))
        }
        output <- (accepted, convergence) match {
          case (Some(value), Some(authority)) => for {
            journal <- DevelopmentJournalMergeAssessment.recordC(store, value.payload, value.record)
            result <- RepositorySyncNativeConvergence.advanceC(store, value, authority, validationPolicy)
          } yield result.copy(journalRecording = journal)
          case (Some(value), None) => Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
            "Actual merge admission is retained; current host convergence authority is required.", value.payload.stage))
          case _ if revised.nonEmpty => review.map(_.advanceC(identity, core)).getOrElse(invalid("revised validation requires installed independent review"))
          case _ => pendingMergeC(store, candidate.pending, validationPolicy, review, convergence, candidate.namespace, repair)
        }
      } yield output
      case None => _advance_session_c(session, declaration, definition, core, fetchAcknowledgement, acknowledgement,
        conflicts, validationPolicy, review, convergence, repair)
    }
  } yield RepositorySyncLocalMain.report(output, declaration)

  /** The store whose scope owns the saved closure of this Session. */
  private def _terminal_store_c(base: Store, current: WorkflowInstancePersistence.InstanceRecord): Consequence[Store] = for {
    selected <- RepositorySyncValidationContinuation.selectedC(base, current)
    validationstore = selected.fold(base)(value => base.scoped(value.namespace, Some(value.direction)))
    store <- RepositorySyncPushContinuation.activeStoreC(validationstore, current)
  } yield store

  /** Read the exact saved convergence. Retirement is owned by the ordinary
    * caller after any synchronization invocation claim has ended. */
  private def _retained_terminal_c(session: Fetch.Session, declaration: Fetch.Declaration,
    core: ActionCall.Core, acknowledgement: String => Consequence[Unit]): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    base <- bindC(session, declaration, core, acknowledgement)
    current = session.started.current
    store <- _terminal_store_c(base, current)
    _ <- if (current.lifecycle == Lifecycle.Completed && current.suspension.isEmpty &&
        current.currentProgression.isEmpty && current.identity.value == store.identity &&
        current.causation.value == "native-repository-completed:" + store.identity) Consequence.unit
      else invalid("retained terminal has no actual native completion")
    saved <- store.loadC("converged").flatMap {
      case Some(value) if value.payload.stage == "Converged" => Consequence.success(value)
      case _ => invalid("retained terminal has no saved convergence")
    }
    _ <- if (!RepositorySyncConsumedInputs.related(core) || saved.payload.validation.exists { state =>
      val merge = saved.payload.mergeHead.nonEmpty
      state.dependencyInputs == RepositorySyncConsumedInputs.subject(core) &&
        state.receipts.size == state.selected.size + (if (merge) 2 else 1) &&
        RepositorySyncNativeMergeValidation.successful(state.receipts, merge, state.selected)
    }) Consequence.unit else invalid("retained convergence has no validation for its exact dependency subject")
    _ <- if (current.identity == saved.record.identity && current.revision == saved.record.revision.next &&
        current.history.dropRight(1) == saved.record.history) Consequence.unit
      else invalid("retained terminal does not immediately follow its saved convergence")
    tip <- saved.payload.finalTip.map(Consequence.success).getOrElse(invalid("saved convergence has no final tip"))
    tree <- saved.payload.indexTree.map(Consequence.success).getOrElse(invalid("saved convergence has no index tree"))
    _ <- GitObjectId.parseC(tip)
    _ <- GitObjectId.parseC(tree)
    after <- saved.payload.after.map(Consequence.success).getOrElse(invalid("saved convergence has no final observation"))
    _ <- if (after.head == tip && after.tree == tree && after.dirty.isEmpty &&
        after.counts.contains(RepositorySyncManagedGitObservation.Counts(0, 0)) &&
        after.trackingTip.contains(tip) && after.mergeBase.contains(tip)) Consequence.unit
      else invalid("saved convergence contradicts its final tip, tree or clean equal observation")
    journal <- if (saved.payload.external.nonEmpty) Consequence.success(None)
      else DevelopmentJournalMergeAssessment.recordC(store, saved.payload, saved.record)
    result = RepositorySyncNativeConvergence.Result(current.identity.value, saved.payload.root,
      session.context.localBranch, session.context.trackingRemote, session.context.trackingBranch, tip, tree)
    output <- saved.payload.external match {
      case Some(evidence) => Consequence.success(RepositorySyncNativeConvergence.externalComplete(result, evidence))
      case None => RepositorySyncNativeConvergence.completedC(store, saved, result).map(_.copy(journalRecording = journal))
    }
  } yield output

  /** The native suspension is the already selected assignment. Fetch and
    * completed-stage discovery do not run merely to display pending work.
    * The installed owner resumes an already selected private provider result. */
  private def _pending_c(session: Fetch.Session, boundary: WorkflowInstancePersistence.SuspensionBoundary,
    core: ActionCall.Core, reviewport: Option[RepositorySyncNativeMergeReviewContinuation.Port],
    repairport: Option[RepositorySyncNativeMergeRepairContinuation.Port]):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    human <- RepositorySyncDefinitionBinding.humanConflictOperationC
    review <- RepositorySyncDefinitionBinding.nativeReviewOperationC
    repair <- RepositorySyncDefinitionBinding.nativeRepairOperationC
    conflict <- RepositorySyncDefinitionBinding.conflictOperationC
    identity = ContinuationIdentity(boundary.continuationIdentity.value)
    output <- if (boundary.completion.value == human.metadata.completionContract.identity) for {
      reader <- session.storage.bindDecisionC(RepositorySyncHumanConflict.completionOperation, RepositorySyncHumanConflict.inputCodec)
      question <- reader.loadC(identity)(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(invalid("pending repository Human question is absent")))
      output <- NativeWorkflowOperationOutput.repositoryHumanC(question, core)
    } yield output else if (boundary.completion.value == review.metadata.completionContract.identity) for {
      reader <- session.storage.bindIssuedC(RepositorySyncNativeMergeReviewContinuation.completionOperation,
        RepositorySyncNativeMergeReview.inputCodec)
      work <- reader.loadC(identity)(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(invalid("pending repository review is absent")))
      output <- reviewport.filter(_ => RepositorySyncNativeMergeReviewContinuation.providerSelected(work))
        .fold(NativeWorkflowOperationOutput.repositoryReviewRequestC(work, core))(_.advanceC(session.started.current.identity.value, core))
    } yield output else if (boundary.completion.value == repair.metadata.completionContract.identity) for {
      reader <- session.storage.bindIssuedC(RepositorySyncNativeMergeRepairContinuation.completionOperation,
        RepositorySyncNativeMergeRepair.inputCodec)
      work <- reader.loadC(identity)(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(invalid("pending repository repair is absent")))
      output <- repairport.filter(_ => RepositorySyncNativeMergeRepairContinuation.providerSelected(work))
        .fold(for {
          input <- NativeWorkflowOperationOutput.workInputC(work)
          value <- NativeWorkflowOperationOutput.repositoryRepairRequestC(work)
        } yield WorkflowRetainedSnapshot.withIssuedRepositoryValidation(session.started.current, input.review, core, value))(
          _.advanceC(session.started.current.identity.value, core))
    } yield output else if (boundary.completion.value == conflict.metadata.completionContract.identity) for {
      reader <- session.storage.bindIssuedC(RepositorySyncNativeConflictContinuation.completionOperation,
        RepositorySyncConflictSemantic.inputCodec)
      work <- reader.loadC(identity)(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(invalid("pending repository conflict work is absent")))
      output <- NativeWorkflowOperationOutput.repositoryConflictRequestC(work)
    } yield output else invalid("pending repository suspension has an unknown completion contract")
  } yield output

  private def _advance_session_c(session: Fetch.Session, declaration: Fetch.Declaration, definition: DefinitionBinding,
    core: ActionCall.Core, fetchacknowledgement: () => Consequence[Unit], acknowledgement: String => Consequence[Unit],
    conflicts: Option[RepositorySyncNativeConflictContinuation.Port],
    validationpolicy: Option[RepositorySyncNativeMergeValidation.Policy],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port],
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort],
    repair: Option[RepositorySyncNativeMergeRepairContinuation.Port]): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    fetched <- Fetch.fetchC(session, declaration, core, fetchacknowledgement)
    identity = session.started.current.identity.value
    store <- bindC(session, declaration, core, acknowledgement)
    continued <- if (convergence.nonEmpty) for {
      integrated <- store.loadC("integration-validated")
      accepted <- integrated match {
        case Some(value) => for {
          original <- store.loadC("integrated").flatMap {
            case Some(source) => Consequence.success(source)
            case None => invalid("retained integration validation has no actual source")
          }
          source <- RepositorySyncNativeMergeValidation.integrationSourceC(original)
          policy <- validationpolicy.map(Consequence.success).getOrElse(invalid("validation bindings are not installed"))
          _ <- RepositorySyncNativeMergeValidation.completedIntegratedC(store, value, source,
            integrationPolicy(declaration, policy, core))
          _ <- if (value.payload.stage == "IntegrationValidated" && value.payload.mergeHead.isEmpty &&
              session.started.current.suspension.isEmpty) Consequence.unit
            else invalid("retained integration validation crosses its genuine source or current host policy")
        } yield Some(value)
        case None => review.fold(Consequence.success(Option.empty[Stage]))(_.acceptedC(identity, core))
      }
      wire <- accepted match {
        case Some(value) => RepositorySyncNativeConvergence.advanceC(store, value, convergence.get, validationpolicy).map(Some(_))
        case None => Consequence.success(None)
      }
    } yield wire else Consequence.success(None)
    wire <- continued match {
      case Some(value) => Consequence.success(value)
      case None => progressC(store, fetched._1, fetched._2.after.get,
        conflicts, validationpolicy, review, convergence, repair)
    }
  } yield wire

  private[admission] def progressC(store: Store, fetched: WorkflowInstancePersistence.InstanceRecord,
    observed: RepositorySyncManagedGitObservation.Observed,
    conflicts: Option[RepositorySyncNativeConflictContinuation.Port],
    validationPolicy: Option[RepositorySyncNativeMergeValidation.Policy],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port],
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort],
    repair: Option[RepositorySyncNativeMergeRepairContinuation.Port]): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] =
    if (store.declaration.runtimeCleanSync && observed.dirty.nonEmpty)
      RepositorySyncPurposeRuntime.advanceC(store, fetched, observed, validationPolicy, convergence, review,
        (stage, clean) => progressC(store, stage.record, clean, conflicts, validationPolicy, review, convergence, repair))
    else if (store.declaration.hop.exists(_.cursor.phase == "source")) RepositorySyncLocalMain.sourceReadyC(store, fetched, observed)
    else for {
    preserved <- RepositorySyncNativePreservation.preserveC(store, fetched, observed)
    integrated <- RepositorySyncNativeIntegration.integrateC(store, preserved)
    detail = if (integrated.payload.stage == "MergeConflicted")
      "Actual merge conflict retained; owning semantic/Human completion is still required. No automatic conflict choice."
      else if (integrated.payload.stage == "PendingMergePrepared")
        "Actual uncommitted merge retained; validation and required review must precede merge commit and final convergence."
      else "Actual local integration retained; selected validation and non-force final convergence are not complete. No semantic merge review is needed."
    wire <- if (conflicts.nonEmpty && integrated.payload.stage == "MergeConflicted")
      conflicts.get.advanceC(store.identity, store.core)
      else if (integrated.payload.stage == "PendingMergePrepared") for {
        refreshed <- if (store.declaration.runtimeCleanSync) _project_declarations_changed_c(store, integrated)
          else Consequence.success(false)
        result <- if (refreshed) Consequence.success(NativeWorkflowOperationOutput.repositoryWait(store.identity,
          "Pending merge updates project declarations. Advance selects validation from the updated build.", integrated.payload.stage)
          .copy(kind = "Progress"))
          else pendingMergeC(store.scoped(""), integrated, validationPolicy, review, convergence, store.namespace, repair)
      } yield result
      else if (integrated.payload.stage == "Integrated" && validationPolicy.nonEmpty) for {
        policy <- Consequence.success(integrationPolicy(store.declaration, validationPolicy.get, store.core))
        setup <- RepositorySyncNativeMergeValidation.integratedSetupReasonC(store, integrated, policy)
        checked <- if (setup.nonEmpty) Consequence.success(integrated)
          else RepositorySyncNativeMergeValidation.advanceIntegratedC(store, integrated, policy)
        refusal = setup.orElse(RepositorySyncNativeMergeValidation.pythonAdmissionSetup(checked.payload))
          .orElse(checked.payload.validation.toVector.flatMap(_.groups.values.flatMap(_.refusal)).headOption)
        wire <- if (refusal.nonEmpty) Consequence.success(NativeWorkflowOperationOutput.repositoryWait(store.identity,
          refusal.get, "ValidationSetupRequired"))
          else if (checked.payload.stage == "IntegrationValidated" && convergence.nonEmpty)
          RepositorySyncNativeConvergence.advanceC(store, checked, convergence.get)
          else Consequence.success(NativeWorkflowOperationOutput.repositoryWait(checked.record.identity.value,
                if (checked.payload.stage == "IntegrationValidated") "Selected checks passed; current host convergence authority is required."
                else "Failed or indeterminate selected validation is retained. No check replay, merge review, push or Terminal.",
              checked.payload.stage))
      } yield WorkflowRetainedSnapshot.withRepositoryValidation(store, checked, wire)
      else Consequence.success(NativeWorkflowOperationOutput.repositoryWait(integrated.record.identity.value, detail, integrated.payload.stage))
  } yield wire

  private def _project_declarations_changed_c(store: Store, pending: Stage): Consequence[Boolean] = for {
    before <- GitObjectId.parseC(pending.payload.before.head)
    after <- pending.payload.indexTree.map(GitObjectId.parseC)
      .getOrElse(invalid("Pending merge has no index tree for project declaration selection"))
    changed <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
  } yield changed.exists(change => Set("build.sbt", "project.yaml")(change.path.value))

  private[admission] def integrationPolicy(declaration: Fetch.Declaration,
    mergePolicy: RepositorySyncNativeMergeValidation.Policy, core: ActionCall.Core = null): RepositorySyncNativeMergeValidation.Policy =
    if (declaration.runtimeCleanSync && !RepositorySyncConsumedInputs.related(core)) RepositorySyncNativeMergeValidation.Policy(
      "clean-repository-sync", 1, "explicit-no-product-tests",
      "Equal, local-ahead and fast-forward create no program merge candidate; retain structural Git checks only.", Vector.empty)
    else mergePolicy

  private[admission] def pendingMergeC(store: Store, pending: Stage,
    validation: Option[RepositorySyncNativeMergeValidation.Policy],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port],
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort], namespace: String,
    repair: Option[RepositorySyncNativeMergeRepairContinuation.Port] = None):
      Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = if (pending.payload.hygiene.exists(h =>
        Set("diagnostic", "remaining-findings")(h.outcome))) Consequence.success(NativeWorkflowOperationOutput.repositoryWait(store.identity,
      pending.payload.hygiene.map(h => "Commit hygiene mode=" + h.mode + ": " + h.diagnostic + "; " + h.findings.mkString("; ")).get,
      pending.payload.stage)) else validation match {
    case Some(policy) if policy.assessment.nonEmpty => for {
      formatted <- RepositorySyncNativeMergeValidation.formatPendingC(store, pending, namespace)
      observation <- if (formatted.payload.stage == "PendingMergePrepared")
        RepositorySyncNativeMergeValidation.advanceWithSetupC(store, formatted, policy, namespace)
      else Consequence.success(formatted -> Option.empty[String])
      (checked, pendingSetup) = observation
      setup = RepositorySyncNativeMergeValidation.pythonAdmissionSetup(checked.payload).orElse(
        checked.payload.validation.toVector.flatMap(_.groups.values.flatMap(_.refusal)).headOption.map(
          "ValidationSetupRequired: " + _)).orElse(pendingSetup)
      assessed <- if (checked.payload.stage == "MergeValidated")
        RepositorySyncMergeAssessment.admitC(store, checked, policy, namespace)
        else Consequence.success(checked)
      wire <- if (RepositorySyncNativeMergeValidation.knownFailure(assessed, policy) && repair.nonEmpty) for {
        _ <- RepositorySyncNativeMergeValidation.prepareFailureC(store, assessed, policy, namespace)
        work <- repair.get.advanceC(store.identity, store.core)
      } yield work
      else if (assessed.payload.stage == "MergeAdmitted" && convergence.nonEmpty) for {
        journal <- DevelopmentJournalMergeAssessment.recordC(store, assessed.payload, assessed.record)
        result <- RepositorySyncNativeConvergence.advanceC(store, assessed, convergence.get, Some(policy))
      } yield result.copy(journalRecording = journal)
        else if (assessed.payload.stage == "MergeValidated" && review.nonEmpty)
          review.get.advanceC(store.identity, store.core)
        else Consequence.success(NativeWorkflowOperationOutput.repositoryWait(store.identity,
          if (assessed.payload.stage == "MergeAdmitted") "Actual merge admitted; current host convergence authority is required."
          else if (assessed.payload.stage == "MergeValidated") "Actual merge uncertainty or selected required review needs the installed independent semantic route."
          else if (setup.nonEmpty) setup.get
          else if (assessed.payload.stage == "ValidationPreparationRejected")
            RepositorySyncMergeCheckContinuation.preparationMessage(assessed.payload.validationPreparation)
          else if (assessed.payload.stage == "MergeFormattingIntent" || assessed.payload.stage == "MergeFormattingStageIntent")
            "Formatter or staging effect has no retained result; observe the original effect before any retry."
          else if (assessed.payload.stage == "MergeFormatting")
            "Formatter reported an uncertain or partial effect; retain its evidence and inspect before continuing."
          else "Failed, missing or indeterminate selected checks remain retained; no check replay or merge admission.",
          if (setup.nonEmpty) "ValidationSetupRequired" else assessed.payload.stage))
    } yield WorkflowRetainedSnapshot.withRepositoryValidation(store, assessed, wire)
    case _ => RepositorySyncNativeMergeValidation.waitC(store, pending, validation, review, namespace)
  }
}
