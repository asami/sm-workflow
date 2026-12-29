package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import WorkflowValidation.given
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workspace.{FileTarget, WorkspaceId, WorkspaceFilePath}
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as C
import RepositorySyncPurpose as P
import RepositorySyncObservedPurposeMaterialization as O
import WorkflowManagedProcessExecution as E

/** Native ordered purpose effects use the existing mechanical intent/results.
  * Missing results are never replayed. Original worktree content is never staged,
  * reset, stashed or used as the candidate's product-check workspace.
  * @since   Oct. 28, 2026
  *  version Nov. 26, 2026
  * @version Dec.  5, 2026
  */
private[smworkflow] object RepositorySyncPurposeRuntime {
  type Finish = (N.Stage, G.Observed) => Consequence[V.RepositorySyncAdvanceResult]
  def selected(current: InstanceRecord): Boolean = current.currentProgression.exists { value =>
    value.value.startsWith("sync.Purpose") || (Set("sync.ReviewAccepted", "sync.ReviewRepairRequired", "sync.ReviewDecisionRequired",
      "sync.ReviewRejected", "sync.RepairProposalAdmitted", "sync.RepairDecisionRequired", "sync.RepairBudgetContinuationAdmitted")(value.value) &&
      current.history.reverse.find(entry => entry.currentProgression.exists(p =>
        Set("sync.PurposeChecked", "sync.PurposeRepairRequired", "sync.PendingMergePrepared")(p.value))).exists(_.currentProgression.exists(p =>
          Set("sync.PurposeChecked", "sync.PurposeRepairRequired")(p.value))))
  }

  def advanceC(store: N.Store, current: InstanceRecord, observed: G.Observed,
    policy: Option[C.Policy], authority: Option[RepositorySyncNativeConvergence.AuthorityPort],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port], finish: Finish): Consequence[V.RepositorySyncAdvanceResult] = for {
    source <- if (!selected(current)) for {
      input <- P.captureC(store, observed)
      batch = Option.when(P.slots(store.declaration.purposePolicy, store.context.repositoryIdentity).isEmpty)(P.BatchAdmission())
      inventory <- store.saveC("purpose-inventory", "purpose-inventory", current,
        store.payload("PurposeInventory", observed).copy(purposes = Some(P.Progress(input, batchAdmission = batch))))
    } yield inventory else if (current.currentProgression.contains(ProgressionReference("sync.PurposeInventory")) ||
        (current.currentProgression.contains(ProgressionReference("sync.PurposeGrouped")) &&
          !current.causation.value.startsWith("native-repository:")))
      store.currentPurposeInventoryC(current).flatMap(_.map(Consequence.success).getOrElse(N.invalid("purpose inventory is absent")))
      else {
        val prefix = "native-repository:" + store.identity + ":"
        if (!current.causation.value.startsWith(prefix)) store.currentPurposeC(current).flatMap(
          _.map(Consequence.success).getOrElse(N.invalid("purpose continuation has no actual native candidate receipt")))
        else store.loadC(current.causation.value.substring(prefix.length)).flatMap(
          _.map(Consequence.success).getOrElse(N.invalid("current purpose receipt is absent")))
      }
    recorded = Option.when(source.payload.stage == "PurposeInventory" && current.suspension.isEmpty &&
      (!selected(current) || current == source.record))(
      RepositorySyncRecordedPurpose.resolve(source.payload.purposes.get.request)).flatten
    output <- if (recorded.nonEmpty) for {
      grouped <- store.saveC("purpose-recorded-grouped", "purpose-progress", source.record,
        source.payload.copy(stage = "PurposeGrouped", purposes = source.payload.purposes.map(progress =>
          progress.copy(plan = recorded))))
      output <- _drive_c(store, grouped, policy, authority, review, finish)
    } yield output else if (source.payload.stage == "PurposeInventory") for {
      definition <- RepositorySyncDefinitionBinding.bindC
      port <- RepositorySyncPurposeContinuation.bindC(store.declaration, definition)
      semantic <- port.advanceC(store.identity, store.core)
      output <- semantic match {
        case Left(value) => Consequence.success(value)
        case Right(grouped) => _drive_c(store, grouped, policy, authority, review, finish)
      }
    } yield output else _drive_c(store, source, policy, authority, review, finish)
  } yield output

  private def _with_validation(store: N.Store, stage: N.Stage, result: V.RepositorySyncAdvanceResult): V.RepositorySyncAdvanceResult =
    WorkflowRetainedSnapshot.withRepositoryValidation(store, stage, result)

  private def _drive_c(store: N.Store, source: N.Stage, policy: Option[C.Policy],
    authority: Option[RepositorySyncNativeConvergence.AuthorityPort], review: Option[RepositorySyncNativeMergeReviewContinuation.Port], finish: Finish): Consequence[V.RepositorySyncAdvanceResult] =
    if (Set("PurposeMaterialized", "PurposeChecked", "PurposeRepairRequired")(source.payload.stage) ||
        (source.payload.stage == "PurposeChecking" && source.payload.purposes.exists(p => p.sbtIntent.nonEmpty ||
          p.ordinaryGroups.values.exists(_.sbtIntent.nonEmpty)))) {
      val progress = source.payload.purposes.get
      progress.sessionWorkspace match {
        case None => RepositorySyncPurposeWorkspace.scopedStoreC(store, progress)
          .flatMap(selected => _execute_c(selected, source, policy, authority, review, finish))
        case Some(_) => RepositorySyncSessionWorkspace.requireCurrentBindingC(store, progress).flatMap { bound =>
          val selected = source.copy(payload = source.payload.copy(purposes = Some(progress.copy(sessionWorkspace = Some(bound)))))
          _execute_c(store, selected, policy, authority, review, finish)
        }
      }
    }
    else _execute_c(store, source, policy, authority, review, finish)

  private def _execute_c(store: N.Store, source: N.Stage, policy: Option[C.Policy],
    authority: Option[RepositorySyncNativeConvergence.AuthorityPort], review: Option[RepositorySyncNativeMergeReviewContinuation.Port], finish: Finish): Consequence[V.RepositorySyncAdvanceResult] = {
    val progress = source.payload.purposes.get
    val groups = progress.plan.get.groups
    val prefix = attemptPrefix(progress)
    def _save_(key: String, stage: String, from: N.Stage, value: P.Progress): Consequence[N.Stage] =
      store.saveC(prefix + "-" + key, "purpose-progress", from.record,
        from.payload.copy(stage = stage, purposes = Some(value),
          purposeAdditionalTestOnly = from.payload.purposeAdditionalTestOnly.filter(direction =>
            attemptPrefix(value) == direction.target.attempt && value.candidate.exists(_.commit == direction.target.commit)),
          purposePreparation = if (value.preparationNamespace.nonEmpty) from.payload.purposePreparation else None,
          purposePreparationIntent = if (value.preparationNamespace.nonEmpty) from.payload.purposePreparationIntent else None,
          purposeMaterialization = if (stage == "PurposePreparing") None else from.payload.purposeMaterialization.filter(direction =>
            RepositorySyncPurposeMaterializationContinuation.progress(direction.target).exists(original =>
              original.cursor == value.cursor && original.attempt == value.attempt && original.slotCursor == value.slotCursor &&
                original.candidate == value.candidate))))
    def _wait_(reason: String, condition: String = "purpose-unfinished"): Consequence[V.RepositorySyncAdvanceResult] =
      Consequence.success(_with_validation(store, source,
        NativeWorkflowOperationOutput.repositoryWait(store.identity, reason, condition)))
    if (progress.cursor >= groups.size) return for {
      observed <- G.observeC(store.core)
      _ <- store.scopeC(observed)
      output <- if (observed.dirty.nonEmpty) _wait_("Accepted purpose commits are retained; excluded/ongoing work remains: " +
        RepositorySyncDirtyInventory.fromStatus(observed.dirty).description)
        else _batch_admission_c(store, source, observed).flatMap {
          case Left(wait) => Consequence.success(wait)
          case Right(accepted) => for {
            clean <- _save_("complete", "FetchAdmitted", accepted, accepted.payload.purposes.get)
            output <- finish(clean, observed)
          } yield output
        }
    } yield output
    val group = RepositorySyncPurposeOwnership.effectiveGroup(progress, groups(progress.cursor))
    val slot = RepositorySyncPurpose.slot(store.declaration.purposePolicy, store.context.repositoryIdentity, progress)
    source.payload.stage match {
      case "PurposeGrouped" | "PurposeInstalled" => for {
        _ <- RepositorySyncPurposePreparationContinuation.authenticateC(store, source)
        observed <- G.observeC(store.core)
        _ <- store.scopeC(observed)
        index <- G.indexTreeC(store.core)
        parent <- GitObjectId.parseC(observed.head)
        tree <- GitObjectId.parseC(index)
        projection <- RepositorySyncPurposeOwnership.worktreeProjectionC(progress, group)
        changes <- group.content.foldLeft(Consequence.success(Vector.empty[GitPurposeChange])) { (prior, content) => for {
          values <- prior; path <- GitPath.parseC(content.path)
          expected <- RepositorySyncPurposeOwnership.expected(progress, content.path).map(Consequence.success)
            .getOrElse(N.invalid("purpose content crosses the actual issued inventory"))
        } yield values :+ GitPurposeChange(path, expected.text, content.text,
          projection.find(_.path == content.path).map(value => GitPurposeWorktreeProjection(value.text))) }
        selection <- _selection_c(group)
        baseline <- progress.baselineTree.fold(Consequence.success(Option.empty[GitObjectId]))(value => GitObjectId.parseC(value).map(Some(_)))
        prior <- RepositorySyncPurposeCandidateLineage.priorC(store, source, progress)
        request <- P.requestC(GitPurposeRequest(parent, tree, changes, baseline), prior, group.message)
        intent <- _save_("prepare-intent", "PurposePreparing", source, progress)
        result <- E.executePurposeC(store.core, GitOperation.PreparePurposeCandidate(selection.identity, request), selection) match {
          case success @ Consequence.Success(_) => success
          case Consequence.Failure(conclusion) =>
            // Retain only the actual boundary diagnostic. There is no process
            // receipt and no assertion that an uncertain effect never started.
            store.saveC(prefix + "-prepare-result", "purpose-progress", intent.record,
              intent.payload.copy(stage = "PurposeUnfinished", purposes = Some(progress.copy(effects = progress.effects :+
                RepositorySyncPurposePreparationIntentContinuation.admissionRejection(conclusion.show)))))
              .flatMap(_ => Consequence.Failure(conclusion))
        }
        output <- result.value match {
          case Some(candidate) if result.outcome == GitExecutionOutcome.Succeeded => for {
            _ <- if (candidate.request == request && candidate.message == group.message) Consequence.unit
              else N.uncertain("Purpose preparation returned a candidate for a different typed request")
            prepared <- _save_("prepared", "PurposePrepared", intent, progress.copy(candidate = Some(P.Candidate(
              candidate.request.parent.value, candidate.request.index.value, candidate.commit.value, candidate.tree.value,
              candidate.projectedIndex.value, group.content,
              changes.map(change => P.Content(change.path.value, change.expectedWorktree)), candidate.message,
              candidate.request.baselineTree.map(_.value), candidate.worktreeBefore.map(_.value), candidate.worktreeAfter.map(_.value),
              Option.when(projection.nonEmpty)(projection), prior)),
              effects = progress.effects :+ _effect_json(result)))
            output <- _drive_c(store, prepared, policy, authority, review, finish)
          } yield output
          case _ => _failed_c(store, intent, prefix + "-prepare-result", result, "Purpose candidate preparation did not succeed")
        }
      } yield output
      case "PurposePrepared" => slot match {
        case None => RepositorySyncSessionWorkspace.resolveC(store, progress, policy) match {
          case Consequence.Failure(conclusion) => _wait_("Session candidate setup is unavailable before allocation: " +
            conclusion.show + "; the prepared candidate remains in this Session", "purpose-materialization-preflight")
          case Consequence.Success(resolved) => for {
            sourceId <- WorkspaceId.parseC(resolved.source)
            parentId <- WorkspaceId.parseC(resolved.parent)
            aliasId <- WorkspaceId.parseC(resolved.alias)
            intent <- _save_("allocate-intent", "PurposeAllocating", source, progress)
            prepared <- E.prepareSessionCandidateC(store.core, sourceId, parentId, aliasId, resolved.session, resolved.candidate) match {
              case Consequence.Success(actual) if actual.reference.record == RepositorySyncSessionWorkspace.record(resolved) =>
                _save_("allocated", "PurposeAllocated", intent, progress.copy(sessionWorkspace = Some(resolved)))
              case Consequence.Success(_) => N.uncertain("Session candidate allocation returned a crossed reference; retained intent is not replayed")
              case Consequence.Failure(conclusion) => for {
                _ <- _save_("allocate-result", "PurposeUnfinished", intent, progress.copy(effects = progress.effects :+
                  io.circe.Json.obj("allocationFailure" -> io.circe.Json.fromString(conclusion.show))))
                failed <- N.uncertain("Session candidate allocation did not return an attributable result; " +
                  "retained intent is not replayed: " + conclusion.show)
              } yield failed
            }
            output <- _drive_c(store, prepared, policy, authority, review, finish)
          } yield output
        }
        case Some(selected) => (for {
          _ <- RepositorySyncPurposeMaterializationContinuation.authenticateC(store, source)
          host <- RepositorySyncPurposeMaterializationContinuation.preflightC(store, progress)
        } yield host) match {
          case Consequence.Failure(conclusion) => _wait_("Purpose materialization preflight refused before an effect intent: " +
            conclusion.show, "purpose-materialization-preflight")
          case Consequence.Success(_) => for {
          candidate <- P.producerC(progress.candidate.get)
          selection <- _selection_c(group)
          workspace <- WorkspaceId.parseC(selected.workspace)
          materializationprefix = RepositorySyncPurposeMaterializationContinuation.materializationPrefix(progress, source.payload.purposeMaterialization)
          intent <- store.saveC(materializationprefix + "-materialize-intent", "purpose-progress", source.record,
            source.payload.copy(stage = "PurposeMaterializing"))
          result <- E.executePurposeC(store.core, GitOperation.MaterializePurposeCandidate(selection.identity, candidate, workspace), selection)
          output <- if (result.outcome != GitExecutionOutcome.Succeeded)
            _failed_c(store, intent, materializationprefix + "-materialize-result", result, "Purpose candidate materialization did not succeed; occupied or uncertain workspace is preserved")
            else for {
              materialized <- store.saveC(materializationprefix + "-materialized", "purpose-progress", intent.record,
                intent.payload.copy(stage = "PurposeMaterialized", purposes = Some(progress.copy(effects = progress.effects :+ _effect_json(result)))))
              output <- _drive_c(store, materialized, policy, authority, review, finish)
            } yield output
          } yield output
        }
      }
      case "PurposeAllocated" => for {
        selected <- progress.sessionWorkspace.map(Consequence.success).getOrElse(N.invalid("Retained Session candidate allocation is absent"))
        scoped <- RepositorySyncSessionWorkspace.emptyCoreC(store.core, selected)
        candidate <- P.producerC(progress.candidate.get)
        selection <- _selection_c(group)
        workspace <- WorkspaceId.parseC(selected.alias)
        intent <- _save_("materialize-intent", "PurposeMaterializing", source, progress)
        result <- E.executePurposeC(scoped, GitOperation.MaterializePurposeCandidate(selection.identity, candidate, workspace), selection)
        output <- if (result.outcome != GitExecutionOutcome.Succeeded)
          _failed_c(store, intent, prefix + "-materialize-result", result, "Session candidate materialization failed or is unknown")
        else for {
          receipt <- RepositorySyncSessionWorkspaceReceipt.materializationC(progress.candidate.get, result)
          materialized <- _save_("materialized", "PurposeMaterialized", intent,
            progress.copy(sessionWorkspace = Some(selected.copy(materialization = Some(receipt), materialCandidate = progress.candidate)), effects = progress.effects :+ _effect_json(result)))
          next <- _drive_c(store, materialized, policy, authority, review, finish)
        } yield next
      } yield output
      case "PurposeMaterializing" if progress.sessionWorkspace.nonEmpty =>
        O.recoverC(store, source, progress) match {
          case Consequence.Success(observed) => _drive_c(store, observed, policy, authority, review, finish)
          case Consequence.Failure(conclusion) =>
            _wait_("Purpose Git result remains UNKNOWN. Existing candidate observation did not admit continuation: " +
              conclusion.show, "purpose-materialization-observation-required")
        }
      case "PurposeMaterialized" if progress.sessionWorkspace.exists(w => w.root.isEmpty && w.observedMaterialization.isEmpty) => for {
        selected <- progress.sessionWorkspace.map(Consequence.success).getOrElse(N.invalid("Session workspace is absent"))
        _ <- if (selected.materialization.nonEmpty) Consequence.unit else N.invalid("Actual materialization receipt is absent")
        scoped <- RepositorySyncSessionWorkspace.observationCoreC(store.core, selected)
        root <- E.executeGitC(scoped, GitOperation.Root, selected.alias)
        head <- E.executeGitC(scoped, GitOperation.Head, selected.alias)
        rootReceipt <- RepositorySyncSessionWorkspaceReceipt.rootC(root)
        headReceipt <- RepositorySyncSessionWorkspaceReceipt.headC(head)
        nextWorkspace = selected.copy(root = Some(rootReceipt), head = Some(headReceipt))
        _ <- RepositorySyncSessionWorkspace.materializedCoreC(store.core, nextWorkspace, progress.candidate.get)
        observed <- _save_("workspace-observed", "PurposeMaterialized", source, progress.copy(sessionWorkspace = Some(nextWorkspace)))
        output <- _drive_c(store, observed, policy, authority, review, finish)
      } yield output
      case "PurposeChecking" if progress.sbtIntent.nonEmpty || progress.ordinaryGroups.values.exists(_.sbtIntent.nonEmpty) =>
        slot.map(selected => _checks_c(store, source, selected, progress.reusable.map(value => value.identity -> value).toMap,
          policy, authority, review, finish)).getOrElse(N.invalid("Managed purpose check has no configured workspace slot"))
      case "PurposeMaterialized" if progress.selection.nonEmpty && progress.receipts.nonEmpty =>
        slot.map(selected => _checks_c(store, source, selected, progress.reusable.map(value => value.identity -> value).toMap,
          policy, authority, review, finish)).getOrElse(N.invalid("retained purpose checks have no configured workspace slot"))
      case "PurposeMaterialized" => for {
        selected <- slot.map(Consequence.success).getOrElse(N.invalid("purpose slot mapping is absent"))
        candidate = progress.candidate.get
        scoped <- _checked_workspace_c(store, selected, progress)
        parent <- GitObjectId.parseC(candidate.parent)
        tree <- GitObjectId.parseC(candidate.tree)
        delta <- E.executeGitC(store.core, GitOperation.TreeChanges(parent, tree)).flatMap(_.valueC)
        changed = delta.map(_.path.value)
        document = store.declaration.documentInputs.exists(p => changed.forall(path =>
          RepositorySyncProgramImpact.covers(p.documentPaths, path) && !RepositorySyncProgramImpact.covers(p.consumedPaths, path)))
        consumed = changed.filter(path => store.declaration.documentInputs.exists(p => RepositorySyncProgramImpact.covers(p.consumedPaths, path)))
        unknown = changed.filterNot(path => store.declaration.documentInputs.exists(p =>
          RepositorySyncProgramImpact.covers(p.documentPaths, path) || RepositorySyncProgramImpact.covers(p.consumedPaths, path)))
        assessment = RepositorySyncDocumentInputs.Assessment(changed,
          consumed, unknown, Vector.empty,
          if (document) "Actual candidate paths are declared non-consumed documents" else "Actual candidate consumed inputs require covered product validation")
        setup = policy.flatMap(C.setupReason(_, assessment))
        ordinary = policy.flatMap(C.ordinarySelection(_, assessment))
        output <- setup match {
          case Some(reason) => _wait_(reason, "ValidationSetupRequired")
          case None => for {
            choice <- if (document) Consequence.success((RepositorySyncProgramImpact.Selection("DOCUMENT", assessment.reason,
              Vector.empty, Vector.empty), Map.empty[String, C.Receipt], progress.batchAdmission))
              else if (ordinary.exists(_.skippedAll))
                Consequence.success((ordinary.get, Map.empty[String, C.Receipt], progress.batchAdmission))
              else policy.flatMap(_.impact).zip(ordinary).map { (impact, selection) =>
                val available = C.applicableProgram(policy.get, assessment).program.toVector.flatMap(_.checks)
                for {
                  deferred <- selectPurposeBatchC(selection, selected, available, progress.batchAdmission,
                    registeredOnly = policy.exists(_.skipUnregistered))
                  chosen <- RepositorySyncProgramImpact.reuseForTreeC(store, candidate.tree, impact, deferred._1)
                } yield (chosen._1, chosen._2, deferred._2)
              }.getOrElse(N.invalid("purpose program impact has no declared coverage; no FULL or acceptance is inferred"))
            original = choice._1
            _ <- if (original.checks.forall(check => selected.checks.exists(actual => actual.identity == check.identity && actual.sbtKind == check.sbtKind &&
              actual.effectiveTestScope == check.effectiveTestScope && actual.testOnlySuites == check.testOnlySuites &&
              ((check.native, actual.native) match {
                case (None, None) => true
                case (Some(from), Some(to)) => from.copy(workspace = to.workspace, fixedBinding = to.fixedBinding) == to &&
                  from.fixedBinding.exists(source => to.fixedBinding.exists(destination =>
                    source.mapObject(_.remove("target")) == destination.mapObject(_.remove("target"))))
                case _ => false
              }))) &&
              selected.actionPolicy.kind == (if (document) "documentation" else "code")) Consequence.unit
              else N.invalid("purpose candidate checks or assessment kind differ from the fixed slot contract")
            nativeIds = original.checks.filter(_.native.nonEmpty).map(_.identity).toSet
            chosen = original.copy(checks = original.checks.map(check => selected.checks.find(_.identity == check.identity).get),
              reused = original.reused.filterNot(reuse => nativeIds(reuse.check)))
            reusable = choice._2.filterNot((identity, _) => nativeIds(identity))
            prepared = progress.copy(selection = Some(chosen), batchAdmission = choice._3)
            intent <- _save_("structural-intent", "PurposeChecking", source, prepared)
            result <- E.executeGitC(scoped, GitOperation.CheckPendingIndex(parent), selected.workspace)
            receipt <- C.receiptC("index-local", result.processResult)
            next <- if (result.outcome != GitExecutionOutcome.Succeeded || receipt.exitCode != Some(0))
              _failed_c(store, intent, prefix + "-structural-result", result, "Actual purpose structural check failed or is unknown")
              else for {
                checked <- _save_("structural", "PurposeMaterialized", intent,
                  prepared.copy(receipts = Vector(receipt), reusable = reusable.values.toVector))
                output <- _checks_c(store, checked, selected, reusable, policy, authority, review, finish)
              } yield output
          } yield next
        }
      } yield output
      case "PurposeChecked" =>
        if (!progress.assessment.exists(_.branch == "admit") && progress.review.isEmpty) review match {
          case None => _wait_("Selected independent purpose review has no installed native review owner; no review or commit acceptance is inferred", "purpose-review-unavailable")
          case Some(port) => for {
            actual <- port.savedReviewC(store.identity, store.core)
            output <- actual match {
              case Some(saved) if saved.result.result.value.decision == "accept" && saved.validated.record == source.record => for {
                accepted <- _save_("review-admitted", "PurposeChecked", N.Stage(saved.next, source.payload),
                  progress.copy(review = Some(saved.result.resultReference)))
                result <- _drive_c(store, accepted, policy, authority, review, finish)
              } yield result
              case Some(saved) => _wait_("Actual purpose review requires " + saved.result.result.value.decision + "; its findings remain owned by native repair/decision handling", "purpose-review-" + saved.result.result.value.decision)
              case None => port.advanceC(store.identity, store.core)
            }
          } yield output
        }
        else for {
          selected <- slot.map(Consequence.success).getOrElse(N.invalid("purpose validation slot is absent"))
          _ <- candidateWorkspaceC(store, selected, progress)
          granted <- authority.map(Consequence.success).getOrElse(N.invalid("purpose commit has no current host authority"))
          _ <- granted.admitC(store.core, store.context, store.declaration.target, RepositorySyncNativeConvergence.Effect.PurposeCommit)
          candidate <- P.producerC(progress.candidate.get)
          selection <- _selection_c(group)
          intent <- _save_("commit-intent", "PurposeInstalling", source, progress)
          result <- E.executePurposeC(store.core, GitOperation.CommitPurposeCandidate(selection.identity, candidate), selection)
          output <- if (result.outcome != GitExecutionOutcome.Succeeded)
            _failed_c(store, intent, prefix + "-commit-result", result, "Purpose installation failed or is unknown; actual candidate commit is retained and never blindly replayed")
            else for {
              observed <- G.observeC(store.core)
              index <- G.indexTreeC(store.core)
              _ <- if (observed.head == candidate.commit.value && index == candidate.projectedIndex.value) Consequence.unit
                else N.uncertain("purpose commit receipt contradicts actual HEAD/index; collect effects before any continuation")
              projected <- if (progress.ownership.nonEmpty) _installed_worktree_c(store, progress, group)
                else Consequence.success(Vector.empty[P.Content])
              installed <- _save_("installed", "PurposeInstalled", intent, progress.copy(cursor = progress.cursor + 1, slotCursor = progress.slotCursor + 1, attempt = 0, baselineTree = None, preparationNamespace = None,
                candidate = None, sessionWorkspace = None, managedWorkspace = None, ordinaryGroups = Map.empty, receipts = Vector.empty, assessment = None, selection = None, review = None, reusable = Vector.empty, commits = progress.commits :+ candidate.commit.value, effects = progress.effects :+ _effect_json(result),
                projectedWorktree = if (progress.ownership.nonEmpty)
                  Some(RepositorySyncPurposeOwnership.project(progress, projected)) else progress.projectedWorktree))
              output <- _drive_c(store, installed, policy, authority, review, finish)
            } yield output
        } yield output
      case "PurposeUnfinished" =>
        val diagnostic = progress.effects.lastOption.flatMap(_.hcursor.get[String]("allocationFailure").toOption)
        _wait_("Retained purpose effect failed or is unknown; collect its actual result through the owning recovery route before new effects. Source work and candidate are preserved." +
          diagnostic.fold("")(message => " Candidate allocation: " + message))
      case _ => _wait_("Retained resultless purpose intent is not replayed; native effect collection is required.", "purpose-effect-unknown")
    }
  }

  private[admission] def batchChecksC(selection: RepositorySyncProgramImpact.Selection, slot: P.Slot,
    available: Vector[C.Check], batch: P.BatchAdmission): Consequence[(RepositorySyncProgramImpact.Selection, P.BatchAdmission)] = {
    val compile = (selection.checks ++ slot.checks).find(_.sbtKind.contains(WorkflowSbtValidation.Kind.Compile))
    val lint = selection.checks.filter(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
    val test = batch.check.orElse(available.find(_batch_test)
      .map(_.copy(testScope = Some("admission"))))
    if (compile.isEmpty)
      Consequence.configurationInvalid("Purpose commits require a declared Compile before installation")
    else if (test.isEmpty)
      Consequence.configurationInvalid("Purpose commits require a registered Test for the final ADMISSION check")
    else Consequence.success(selection.copy(depth = "FOCUSED", checks = compile.toVector ++ lint,
      reason = "Compile before the Purpose commit. ADMISSION follows the batch. " + selection.reason) ->
      batch.copy(check = test))
  }

  private def _batch_test(check: C.Check): Boolean =
    check.sbtKind.contains(WorkflowSbtValidation.Kind.Test) && check.setupRequired.isEmpty &&
      check.metadata.isEmpty && check.invocation.isEmpty && !check.ordinaryDiscovery

  private def _all_checks_fit_batch(selected: Vector[C.Check], available: Vector[C.Check], batch: P.BatchAdmission): Boolean = {
    val tests = selected.filter(_batch_test)
    selected.count(_.sbtKind.contains(WorkflowSbtValidation.Kind.Compile)) == 1 &&
      tests.size == 1 && tests.forall(test => available.contains(test) &&
        batch.check.forall(_ == test.copy(testScope = Some("admission")))) &&
      selected.forall(check => _batch_test(check) || check.sbtKind.exists(kind =>
        kind == WorkflowSbtValidation.Kind.Compile || kind == WorkflowSbtValidation.Kind.FixCheck))
  }

  /** A mixed/native candidate must complete its actual declared checks before
    * installation; the SBT-only shared admission batch cannot represent it. */
  private[admission] def selectPurposeBatchC(selection: RepositorySyncProgramImpact.Selection, slot: P.Slot,
    available: Vector[C.Check], batch: Option[P.BatchAdmission],
    registeredOnly: Boolean = false): Consequence[(RepositorySyncProgramImpact.Selection, Option[P.BatchAdmission])] =
    batch match {
      case None => Consequence.success(selection -> None)
      case Some(_) if selection.checks.exists(c => c.native.nonEmpty || c.testOnlySuites.nonEmpty) || !selection.checks.exists(check =>
          check.setupRequired.isEmpty && check.sbtKind.nonEmpty) => Consequence.success(selection -> batch)
      case Some(value) if registeredOnly && !_all_checks_fit_batch(selection.checks, available, value) =>
        Consequence.success(selection -> batch)
      case Some(value) => batchChecksC(selection, slot, if (registeredOnly) selection.checks else available, value)
        .map { case (checks, admission) => checks -> Some(admission) }
    }

  private def _batch_admission_c(store: N.Store, source: N.Stage, observed: G.Observed):
      Consequence[Either[V.RepositorySyncAdvanceResult, N.Stage]] = {
    val progress = source.payload.purposes.get
    def _wait_(message: String, condition: String) = Consequence.success(Left(_with_validation(store, source,
      NativeWorkflowOperationOutput.repositoryWait(store.identity, message, condition))))
    progress.batchAdmission.flatMap(_.check) match {
      case None => Consequence.success(Right(source))
      case Some(_) if !progress.commits.lastOption.contains(observed.head) =>
        _wait_("The local tip changed after the Purpose commits. ADMISSION cannot validate that batch.", "purpose-admission-source-changed")
      case Some(check) => source.payload.stage match {
        case "PurposeAdmissionChecking" if progress.sbtIntent.nonEmpty => for {
          intent <- progress.sbtIntent.map(Consequence.success).getOrElse(N.invalid("Missing final ADMISSION intent"))
          context <- _batch_context_c(source, observed, check, source.record.revision.value - 1)
          _ <- if (source.payload.before.head == observed.head && source.payload.before.tree == observed.tree &&
              intent.ownerContext == context && intent.operation == E.validationOperation(check.kind) &&
              intent.target.workspace.value == check.workspaceIdentity && intent.target.testScope == check.effectiveTestScope)
            Consequence.unit else N.invalid("Final ADMISSION intent crosses its original successful Purpose commits")
          actual <- E.readSbtCompletionC(store.core, intent)
          collected <- _collect_batch_admission_c(store, source, observed, check, intent, actual)
        } yield collected
        case "PurposeAdmissionChecking" =>
          _wait_("The final ADMISSION result is unknown. The local commits are retained.", "purpose-admission-unknown")
        case "PurposeAdmissionChecked" =>
          progress.batchAdmission.flatMap(_.rejection) match {
            case Some(reason) => _wait_("The final ADMISSION could not start: " + reason, "purpose-admission-setup-required")
            case None if source.payload.before.tree == observed.tree && progress.batchAdmission.flatMap(_.receipt).exists(receipt =>
                C.productSuccessful(receipt, check) || C.emptyAdmission(receipt)) => Consequence.success(Right(source))
            case None => _wait_("The final ADMISSION check did not pass. The local commits are retained.", "purpose-admission-failed")
          }
        case "PurposeInstalled" => for {
          context <- _batch_context_c(source, observed, check, source.record.revision.value)
          target <- E.managedValidationTargetC(store.core, check.ordinal, check.kind, Some(check.workspaceIdentity),
            testScope = check.effectiveTestScope)
          intent <- WorkflowSbtCompletion.Intent.freshC(store.core, context, target, E.validationOperation(check.kind))
          prepared <- store.saveC("purpose-admission-intent", "purpose-progress", source.record,
            source.payload.copy(stage = "PurposeAdmissionChecking", before = observed,
              purposes = Some(progress.copy(sbtIntent = Some(intent)))))
          actual <- E.launchSbtCompletionC(store.core, intent, Some(java.nio.file.Path.of(progress.request.root)))
          selected <- actual match {
            case SbtDurableExecutionAttempt.Observed(state) => for {
              _ <- store.acknowledgeC("purpose-admission-executed:" + check.identity)
              completion <- WorkflowSbtCompletion.observedC(intent, state)
              result <- _collect_batch_admission_c(store, prepared, observed, check, intent, completion)
            } yield result
            case SbtDurableExecutionAttempt.PreLaunchRejected(cause) =>
              val rejected = progress.copy(batchAdmission = progress.batchAdmission.map(_.copy(rejection = Some(cause.show))))
              store.saveC("purpose-admission-checked", "purpose-progress", prepared.record,
                prepared.payload.copy(stage = "PurposeAdmissionChecked", purposes = Some(rejected))).flatMap(_ =>
                  _wait_("The final ADMISSION could not start: " + cause.show, "purpose-admission-setup-required"))
            case SbtDurableExecutionAttempt.Uncertain(_, cause) =>
              _wait_("The final ADMISSION did not establish a result: " + cause.show, "purpose-admission-unknown")
          }
        } yield selected
        case _ => N.invalid("Purpose ADMISSION has no completed local commit batch")
      }
    }
  }

  private def _batch_context_c(source: N.Stage, observed: G.Observed, check: C.Check,
    revision: Long): Consequence[WorkflowSbtCompletion.Context] =
    WorkflowSbtCompletion.Context.createC(source.record.identity, None, revision.toString,
      GoalPhaseOrderedProgression.Snapshot(observed.head, observed.tree), check.identity, 0)

  private def _collect_batch_admission_c(store: N.Store, prepared: N.Stage, observed: G.Observed,
    check: C.Check, intent: WorkflowSbtCompletion.Intent, completion: Option[WorkflowSbtCompletion.Observed]):
    Consequence[Either[V.RepositorySyncAdvanceResult, N.Stage]] = completion match {
    case None => Consequence.success(Left(NativeWorkflowOperationOutput.repositoryWait(store.identity,
      "The retained final ADMISSION has no attributable terminal result.", "purpose-admission-unknown")))
    case Some(value) => for {
      receipt <- WorkflowSbtCompletion.receiptC(store.core, check.kind, intent, value)
      _ <- if (C.receiptMatches(receipt, check)) Consequence.unit else N.invalid("Final ADMISSION result crosses its selected check")
      current <- G.observeC(store.core)
      _ <- if (current.dirty.isEmpty && current.branch == observed.branch && current.head == observed.head &&
          current.tree == observed.tree) Consequence.unit else N.invalid("The checkout changed during final ADMISSION")
      progress = prepared.payload.purposes.get
      retained = progress.copy(sbtIntent = None, batchAdmission = progress.batchAdmission.map(_.copy(receipt = Some(receipt))))
      checked <- store.saveC("purpose-admission-checked", "purpose-progress", prepared.record,
        prepared.payload.copy(stage = "PurposeAdmissionChecked", purposes = Some(retained)))
      selected <- _batch_admission_c(store, checked, current)
    } yield selected
  }

  private def _purpose_validation_error_c[A](store: N.Store, intent: N.Stage, prefix: String, index: Int,
    retry: String, check: C.Check, kind: String, cause: org.goldenport.Conclusion,
    observation: Option[WorkflowValidation.NativeObservation] = None): Consequence[A] = {
    val saved = for {
      raw <- org.goldenport.cncf.observability.ConclusionDiagnostics.classify(cause).toRecord.toJsonStringC
      json <- io.circe.parser.parse(raw).fold(error => N.invalid(error.message), Consequence.success)
      _ <- if (json.isObject) Consequence.unit else N.invalid("Purpose validation error has no structured conclusion")
      intentKey = prefix + "-check-" + index + "-intent" + retry
      error = N.ValidationExecutionError(check.identity, store.reference(intentKey).identity, kind, json, observation.map(_.asJson))
      _ <- if (N.validExecutionError(error, check.native)) Consequence.unit else N.invalid("Purpose error evidence crosses its selected check")
      _ <- store.saveC(prefix + "-check-" + index + "-error" + retry, "purpose-progress", intent.record,
        intent.payload.copy(stage = "PurposeMaterialized", validationExecutionError = Some(error)))
    } yield ()
    saved match {
      case Consequence.Success(_) => Consequence.Failure(cause)
      case Consequence.Failure(storageCause) => Consequence.Failure(storageCause ++ cause)
    }
  }

  private[admission] def returnedCheckIntentKey(actual: String, expected: String): Boolean =
    actual == expected || actual.matches(java.util.regex.Pattern.quote(expected + "-retry-") + "[1-9][0-9]*")

  private[admission] def checkResultStage(receipt: C.Receipt): String =
    if (receipt.native.fold(receipt.termination == "exited" && receipt.exitCode.exists(_ != 0))(
        _.attempt.verdict == WorkflowValidation.Verdict.Failed)) "PurposeRepairRequired" else "PurposeMaterialized"

  private def _checks_c(store: N.Store, source: N.Stage, slot: P.Slot, reused: Map[String, C.Receipt],
    policy: Option[C.Policy], authority: Option[RepositorySyncNativeConvergence.AuthorityPort], review: Option[RepositorySyncNativeMergeReviewContinuation.Port], finish: Finish): Consequence[V.RepositorySyncAdvanceResult] = {
    val progress = source.payload.purposes.get
    val selected = progress.selection.get.checks
    val done = progress.receipts.size - 1
    val prefix = attemptPrefix(progress)
    def _save_(key: String, stage: String, from: N.Stage, value: P.Progress, evidencerequirement: Option[String] = None) =
      store.saveC(prefix + "-" + key, "purpose-progress", from.record,
        from.payload.copy(stage = stage, purposes = Some(value), purposeTestEvidenceRequirement = evidencerequirement,
          validationExecutionError = None))
    val unresolved = progress.receipts.drop(1).zip(selected).find((receipt, check) => !C.productSuccessful(receipt, check))
    if (unresolved.nonEmpty) {
      val prerequisite = unresolved.get._1.native.exists(_.attempt.evidence.toolFacts.hcursor
        .get[String]("unavailablePrerequisite").isRight)
      return Consequence.success(_with_validation(store, source, NativeWorkflowOperationOutput.repositoryWait(store.identity,
        if (prerequisite) "Python validation prerequisite unavailable or unverified; the original execution receipt is retained and no source repair is inferred."
        else "The retained purpose check did not pass; use its actual failure or unavailable-prerequisite disposition. No replay or success is inferred",
        if (prerequisite) "purpose-validation-prerequisite-unavailable" else "purpose-check-failed")))
    }
    if (done < selected.size) {
      val check = selected(done)
      val forceFresh = source.payload.purposeAdditionalTestOnly.exists(_.target.check == check) ||
        progress.hostContinuation.exists(direction => direction.target.proposedChecks.exists(_.contains(check)) &&
          !direction.target.selectedChecks.contains(check))
      if (check.ordinaryDiscovery && (!reused.contains(check.identity) || forceFresh))
        return _ordinary_c(store, source, slot, check, done, reused, policy, authority, review, finish)
      val reusable = reused.get(check.identity).filterNot(_ => forceFresh)
      if (progress.sbtIntent.nonEmpty || (reusable.isEmpty && check.native.isEmpty && check.invocation.isEmpty &&
          check.kind != WorkflowSbtValidation.Kind.FixCheck &&
          !source.payload.purposeAdditionalTestOnly.exists(_.target.check == check)))
        return _managed_purpose_check_c(store, source, slot, check, done, reused, policy, authority, review, finish)
      for {
        _ <- source.payload.validationExecutionError match {
          case None => Consequence.unit
          case Some(error) => for {
            key <- Option.when(error.intent.startsWith(store.identity + ":native-"))(
              error.intent.stripPrefix(store.identity + ":native-")).map(Consequence.success)
              .getOrElse(N.invalid("returned Purpose error has a foreign intent"))
            original <- store.loadC(key.stripPrefix(store.key(""))).flatMap(_.map(Consequence.success)
              .getOrElse(N.invalid("returned Purpose error lacks its intent")))
            _ <- if (error.check == check.identity && check.native.nonEmpty && reusable.isEmpty &&
                N.validExecutionError(error, check.native) &&
                returnedCheckIntentKey(key, store.key(prefix + "-check-" + done + "-intent")) &&
                original.record.causation.value == "native-repository:" + store.identity + ":" + key &&
                source.record.revision == original.record.revision.next && source.record.history.dropRight(1) == original.record.history &&
                original.payload.stage == "PurposeChecking" && original.payload.purposes.contains(progress) &&
                source.payload.copy(stage = "PurposeChecking", validationExecutionError = None) == original.payload)
              Consequence.unit else N.invalid("returned Purpose error crosses its exact candidate, check or prefix")
          } yield ()
        }
        _ <- RepositorySyncPurposeTestOnlyContinuation.authenticateC(store, source)
        _ <- RepositorySyncFormalFailureContinuation.authenticatePurposeAttemptC(store, source, policy)
        scoped <- _checked_workspace_c(store, slot, progress)
        _ <- slot.checkWorkspaces.get(check.identity).fold(Consequence.unit)(workspace => for {
          actual <- E.executeGitC(scoped, GitOperation.Root, workspace).flatMap(_.valueC)
          expected <- E.executeGitC(scoped, GitOperation.Root, slot.workspace).flatMap(_.valueC)
          _ <- if (actual == expected) Consequence.unit else N.invalid("purpose check workspace does not consume the actual materialized candidate root")
        } yield ())
        retry = source.payload.validationExecutionError.fold("")(_ => "-retry-" + source.record.revision.value)
        intent <- _save_("check-" + done + "-intent" + retry, "PurposeChecking", source, progress,
          Option.when(reusable.isEmpty && RepositorySyncPurposeTestInterruption.direct(check))(N.strictPurposeTestEvidence))
        // Selection-correction additions require a real new typed invocation;
        // historical reuse cannot stand in for the missing TestOnly evidence.
        receipt <- reusable match {
          case Some(value) => Consequence.success(value)
          case None if check.native.nonEmpty => for {
            workspace <- WorkspaceId.parseC(slot.checkWorkspaces.getOrElse(check.identity, slot.workspace))
            _ <- if (workspace.value == check.native.get.workspace) Consequence.unit
              else N.invalid("native purpose check workspace differs from its fixed selection")
            result <- E.commonValidationAttemptC(scoped, check.native.get,
              Some(cause => _purpose_validation_error_c(store, intent, prefix, done, retry, check, "returned-error", cause)))
            observed <- result match {
              case E.CommonValidationAttempt.Observed(observed) =>
                WorkflowValidation.prerequisiteConclusion(observed) match {
                  case Some(cause) => _purpose_validation_error_c(store, intent, prefix, done, retry, check,
                    "prerequisite-unavailable", cause, Some(observed))
                  case None => Consequence.success(observed)
                }
              case E.CommonValidationAttempt.AdmissionRejected(cause) =>
                _purpose_validation_error_c(store, intent, prefix, done, retry, check, "admission-rejected", cause)
              case E.CommonValidationAttempt.Uncertain(cause) =>
                _purpose_validation_error_c(store, intent, prefix, done, retry, check, "uncertain", cause)
            }
          } yield C.nativeReceipt(check.identity, observed)
          case None => E.repositoryValidationAttemptC(scoped, check.ordinal, check.kind,
            Some(slot.checkWorkspaces.getOrElse(check.identity, slot.workspace)),
            lintBase = progress.candidate.map(_.parent), lintCandidateWorkspace = Some(slot.workspace),
            testScope = check.effectiveTestScope, testOnlySuites = check.testOnlySuites).flatMap {
            case SbtExecutionAttempt.Observed(value) => C.sbtReceiptC(check.identity, check.kind, value)
            case _ => N.uncertain("purpose check admission/execution is unavailable or unknown; no PASS, review acceptance or replay")
          }
        }
        checked <- _save_("check-" + done + "-result" + retry, checkResultStage(receipt), intent,
          progress.copy(receipts = progress.receipts :+ receipt))
        output <- if (!C.productSuccessful(receipt, check)) Consequence.success(_with_validation(store, checked,
          NativeWorkflowOperationOutput.repositoryWait(store.identity,
          if (receipt.native.exists(_.attempt.evidence.toolFacts.hcursor.get[String]("unavailablePrerequisite").isRight))
            "Python validation prerequisite unavailable or unverified; the original execution receipt is retained and no source repair is inferred."
          else "Actual purpose product check failed or is unknown; existing FIX/semantic handling remains required and no commit is admitted",
          if (receipt.native.exists(_.attempt.evidence.toolFacts.hcursor.get[String]("unavailablePrerequisite").isRight))
            "purpose-validation-prerequisite-unavailable" else "purpose-check-failed")))
          else _checks_c(store, checked, slot, reused, policy, authority, review, finish)
      } yield output
    } else for {
      _ <- RepositorySyncPurposeTestOnlyContinuation.authenticateC(store, source)
      _ <- RepositorySyncFormalFailureContinuation.authenticatePurposeAttemptC(store, source, policy)
      _ <- candidateWorkspaceC(store, slot, progress)
      _ <- if (selected.zip(progress.receipts.drop(1)).forall((check, receipt) => C.productSuccessful(receipt, check))) Consequence.unit
        else N.invalid("retained failed/unknown purpose check cannot become success")
      // A foreign-tree group needs the current native input-equivalence owner,
      // including its exact retained reuse reference; a retained map alone is not authority.
      currentReuse <- if (progress.receipts.drop(1).exists(_.group.exists(_.sourceTree != progress.candidate.get.tree)))
        policy.flatMap(_.impact).map(p => RepositorySyncProgramImpact.reuseForTreeC(store,
          progress.candidate.get.tree, p, progress.selection.get.copy(reused = Vector.empty), progress.selection.get.reused))
          .getOrElse(N.invalid("purpose grouped receipt has no current native reuse policy"))
        else Consequence.success(progress.selection.get.copy(reused = Vector.empty) -> Map.empty[String, C.Receipt])
      _ <- if (progress.receipts.drop(1).forall(groupReceiptBound(_, progress.candidate.get.tree, progress.selection.get, currentReuse)))
        Consequence.unit else N.invalid("purpose grouped receipt crosses its candidate without exact current qualified reuse")
      assessment <- GoalPhaseStepAssessment.assessPurposeC(slot.actionPolicy,
        GoalPhaseOrderedProgression.Snapshot(progress.candidate.get.parent, progress.candidate.get.tree),
        store.reference(prefix + "-assessment").identity, progress.receipts.head,
        selected.map(check => GoalPhaseNativeValidation.Check(check.identity, check.ordinal, check.kind, testScope = check.testScope,
          managedWorkspace = check.workspace, native = check.native)), progress.receipts.drop(1),
        ordinaryFull = progress.sessionWorkspace.nonEmpty && progress.selection.exists(_.depth == "FULL"),
        batchCompile = progress.batchAdmission.exists(_.check.nonEmpty) &&
          selected.exists(_.sbtKind.contains(WorkflowSbtValidation.Kind.Compile)) &&
          (!policy.exists(_.skipUnregistered) || !selected.exists(check =>
            check.sbtKind.exists(kind => kind == WorkflowSbtValidation.Kind.Test || kind == WorkflowSbtValidation.Kind.TestOnly))) &&
          !selected.exists(_.native.nonEmpty),
        unregisteredInputs = progress.selection.toVector.flatMap(_.skippedInputs.toVector.flatten),
        unregisteredOnly = progress.selection.exists(_.skippedAll),
        registeredOnly = policy.exists(_.skipUnregistered))
      priorReview <- if (assessment.branch == "admit") Consequence.success(Option.empty[org.goldenport.cncf.workflow.ContextReference])
        else policy.flatMap(_.impact).map(p => RepositorySyncProgramImpact.reusableReviewC(store, progress.candidate.get.tree, p))
          .getOrElse(Consequence.success(Option.empty[org.goldenport.cncf.workflow.ContextReference]))
      admitted <- _save_("assessment", "PurposeChecked", source, progress.copy(assessment = Some(assessment), review = priorReview))
      output <- _drive_c(store, admitted, policy, authority, review, finish)
    } yield output
  }

  private def _managed_purpose_check_c(store: N.Store, source: N.Stage, slot: P.Slot,
    check: C.Check, index: Int, reused: Map[String, C.Receipt], policy: Option[C.Policy],
    authority: Option[RepositorySyncNativeConvergence.AuthorityPort],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port], finish: Finish): Consequence[V.RepositorySyncAdvanceResult] = {
    val progress = source.payload.purposes.get
    val prefix = attemptPrefix(progress) + "-check-" + index
    val workspace = slot.checkWorkspaces.getOrElse(check.identity, slot.workspace)
    def save(suffix: String, stage: String, from: N.Stage, next: P.Progress): Consequence[N.Stage] =
      store.saveC(prefix + suffix, "purpose-progress", from.record,
        from.payload.copy(stage = stage, purposes = Some(next), purposeTestEvidenceRequirement = None))
    def waitResult(message: String): Consequence[V.RepositorySyncAdvanceResult] =
      Consequence.success(NativeWorkflowOperationOutput.repositoryWait(store.identity, message, "purpose-check-failed"))
    def collectC(scoped: org.goldenport.cncf.action.ActionCall.Core, prepared: N.Stage, intent: WorkflowSbtCompletion.Intent,
      observed: Option[WorkflowSbtCompletion.Observed]): Consequence[V.RepositorySyncAdvanceResult] = observed match {
      case None => waitResult("Managed Purpose check has no attributable terminal result for " + intent.executionId.value)
      case Some(actual) => for {
        _ <- _checked_workspace_c(store, slot, progress)
        receipt <- WorkflowSbtCompletion.receiptC(scoped, check.kind, intent, actual)
        _ <- if (C.receiptMatches(receipt, check)) Consequence.unit else N.invalid("Managed Purpose observation crosses its check")
        checked <- save("-result", checkResultStage(receipt), prepared,
          progress.copy(receipts = progress.receipts :+ receipt, sbtIntent = None))
        result <- if (C.productSuccessful(receipt, check)) _checks_c(store, checked, slot, reused, policy, authority, review, finish)
          else waitResult("Actual Purpose check did not pass; its retained result applies to this candidate")
            .map(_with_validation(store, checked, _))
      } yield result
    }
    for {
      candidate <- progress.candidate.map(Consequence.success).getOrElse(N.invalid("Managed Purpose candidate is absent"))
      scoped <- _checked_workspace_c(store, slot, progress)
      _ <- if (workspace == slot.workspace) Consequence.unit else for {
        root <- E.executeGitC(scoped, GitOperation.Root, workspace).flatMap(_.valueC)
        expected <- E.executeGitC(scoped, GitOperation.Root, slot.workspace).flatMap(_.valueC)
        _ <- if (root == expected) Consequence.unit
          else N.invalid("Managed Purpose check workspace differs from the selected candidate")
      } yield ()
      context <- WorkflowSbtCompletion.Context.createC(source.record.identity, None,
        (if (progress.sbtIntent.nonEmpty) source.record.revision.value - 1 else source.record.revision.value).toString,
        GoalPhaseOrderedProgression.Snapshot(candidate.commit, candidate.tree), check.identity, progress.attempt)
      result <- progress.sbtIntent match {
        case Some(intent) if intent.ownerContext == context && intent.target.workspace.value == workspace &&
            intent.operation == E.validationOperation(check.kind) && intent.target.testScope == check.effectiveTestScope &&
            intent.target.testOnlySuites == check.testOnlySuites =>
          E.readSbtCompletionC(scoped, intent).flatMap(collectC(scoped, source, intent, _))
        case Some(_) => N.invalid("Managed Purpose intent crosses its candidate or check")
        case None => for {
          _ <- RepositorySyncPurposeTestOnlyContinuation.authenticateC(store, source)
          _ <- RepositorySyncFormalFailureContinuation.authenticatePurposeAttemptC(store, source, policy)
          target <- E.managedValidationTargetC(scoped, check.ordinal, check.kind, Some(workspace),
            testScope = check.effectiveTestScope, testOnlySuites = check.testOnlySuites)
          intent <- WorkflowSbtCompletion.Intent.freshC(scoped, context, target, E.validationOperation(check.kind))
          suffix = if (source.record.causation.value.contains(prefix + "-preparation-rejected-"))
            "-intent-retry-" + source.record.revision.value else "-intent"
          prepared <- save(suffix, "PurposeChecking", source, progress.copy(sbtIntent = Some(intent)))
          _ <- store.acknowledgeC("purpose-check-prepared:" + check.identity)
          returned <- E.launchSbtCompletionC(scoped, intent, None)
          collected <- returned match {
            case SbtDurableExecutionAttempt.PreLaunchRejected(cause) =>
              save("-preparation-rejected-" + prepared.record.revision.value, "PurposeMaterialized", prepared,
                progress.copy(sbtIntent = None)).flatMap(_ =>
                waitResult("Purpose check did not start. Correct its registered configuration and Advance: " + cause.show))
            case SbtDurableExecutionAttempt.Uncertain(_, cause) =>
              waitResult("Managed Purpose check effect remains unconfirmed: " + cause.show)
            case SbtDurableExecutionAttempt.Observed(actual) => for {
              _ <- store.acknowledgeC("purpose-check-executed:" + check.identity)
              observed <- WorkflowSbtCompletion.observedC(intent, actual)
              next <- collectC(scoped, prepared, intent, observed)
            } yield next
          }
        } yield collected
      }
    } yield result
  }

  /** Receipt binding at this owner's acceptance boundary. The actual current
    * reuse selection/map comes only from ProgramImpact.reuseForTreeC above.
    */
  private[admission] def groupReceiptBound(receipt: C.Receipt, candidateTree: String,
    retained: RepositorySyncProgramImpact.Selection,
    current: (RepositorySyncProgramImpact.Selection, Map[String, C.Receipt])): Boolean =
    receipt.group.forall(group => group.sourceTree == candidateTree ||
      (current._2.get(receipt.identity).contains(receipt) && retained.reused.exists(reference =>
        reference.check == receipt.identity && current._1.reused.contains(reference))))

  /** Each discovery build and test batch has its own native intent/result.
    * A resultless intent remains at PurposeChecking and is never replayed. */
  private def _ordinary_c(store: N.Store, source: N.Stage, slot: P.Slot, check: C.Check, ordinal: Int,
    reused: Map[String, C.Receipt], policy: Option[C.Policy], authority: Option[RepositorySyncNativeConvergence.AuthorityPort],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port], finish: Finish): Consequence[V.RepositorySyncAdvanceResult] = {
    val progress = source.payload.purposes.get
    val key = attemptPrefix(progress) + "-ordinary-" + ordinal
    val candidate = progress.candidate.get
    val group = progress.ordinaryGroups.getOrElse(check.identity, RepositorySyncProgramImpact.Group(candidate.tree, slot.workspace))
    def save(suffix: String, stage: String, from: N.Stage, next: RepositorySyncProgramImpact.Group): Consequence[N.Stage] =
      store.saveC(key + "-" + suffix, "purpose-progress", from.record,
        from.payload.copy(stage = stage, purposes = Some(from.payload.purposes.get.copy(
          ordinaryGroups = from.payload.purposes.get.ordinaryGroups.updated(check.identity, next)))))
    def drive(next: N.Stage): Consequence[V.RepositorySyncAdvanceResult] =
      _checks_c(store, next, slot, reused, policy, authority, review, finish)
    def occurrenceC(scoped: org.goldenport.cncf.action.ActionCall.Core, occurrence: String,
      cases: Vector[SbtValidationMode.Case]): Consequence[N.Stage] = for {
      prepared <- group.sbtIntent match {
        case Some(_) => Consequence.success(source)
        case None if group.pending.nonEmpty => N.uncertain("Ordinary Purpose has a retained legacy intent without a result")
        case None => for {
          intent <- RepositorySyncProgramImpact.groupIntentC(scoped, group, source.record.identity,
            source.record.revision.value, candidate.commit, check.identity, occurrence, progress.attempt, cases)
          saved <- save(occurrence + "-intent", "PurposeChecking", source,
            group.copy(pending = Some(occurrence), sbtIntent = Some(intent)))
        } yield saved
      }
      pending = prepared.payload.purposes.get.ordinaryGroups(check.identity)
      intent <- pending.sbtIntent.map(Consequence.success).getOrElse(N.invalid("Managed Purpose occurrence has no intent"))
      _ <- if (pending.pending.contains(occurrence) && intent.ownerContext.session == source.record.identity &&
          intent.ownerContext.sourceRevision.value == prepared.record.revision.value - 1 &&
          intent.ownerContext.step.contains(occurrence) && intent.ownerContext.check == check.identity &&
          intent.ownerContext.attempt == progress.attempt && intent.ownerContext.candidateHead.value == candidate.commit &&
          intent.ownerContext.candidateTree.value == candidate.tree && intent.target.workspace.value == slot.workspace &&
          intent.target.discovery == (occurrence == "build") && intent.target.batch == cases)
        Consequence.unit else N.invalid("Managed Purpose occurrence crosses its original candidate or selection")
      observed <- RepositorySyncProgramImpact.groupObservationC(scoped, pending, intent, launch = group.sbtIntent.isEmpty)
      updated <- observed.map(Consequence.success).getOrElse(N.uncertain("Managed Purpose occurrence has no confirmed result"))
      _ <- _checked_workspace_c(store, slot, progress)
      _ <- store.acknowledgeC("ordinary-purpose-" + occurrence + "-executed:" + check.identity)
      next <- updated.batches.lastOption.flatMap(batch => batch.managed.map(batch.facts -> _)) match {
        case Some((facts, reference)) if facts.outcome == WorkflowSbtValidation.Outcome.Failed &&
            reference.exitCode.exists(_ != 0) =>
          val receipt = C.managedSbtReceipt(check.identity, facts, reference)
          store.saveC(key + "-" + occurrence + "-result", "purpose-progress", prepared.record,
            prepared.payload.copy(stage = "PurposeRepairRequired", purposes = Some(progress.copy(
              ordinaryGroups = progress.ordinaryGroups.updated(check.identity, updated), receipts = progress.receipts :+ receipt))))
        case _ => save(occurrence + "-result", "PurposeMaterialized", prepared, updated)
      }
    } yield next
    if (group.refusal.nonEmpty || group.knownFailure || group.batches.exists(_.facts.outcome != WorkflowSbtValidation.Outcome.Succeeded))
      return Consequence.success(_with_validation(store, source, NativeWorkflowOperationOutput.repositoryWait(store.identity,
        "Ordinary purpose validation failed or was refused; actual retained observations require their owning disposition", "purpose-check-failed")))
    for {
      _ <- RepositorySyncFormalFailureContinuation.authenticatePurposeAttemptC(store, source, policy)
      scoped <- _checked_workspace_c(store, slot, progress)
      result <- if (group.build.isEmpty)
        occurrenceC(scoped, "build", Vector.empty).flatMap(drive)
      else if (group.inventory.isEmpty && group.build.exists(_.available.nonEmpty)) for {
        selected <- RepositorySyncProgramImpact.selectBuiltC(check.copy(workspace = Some(slot.workspace)), candidate.tree, group.build.get)
        workspace <- WorkspaceId.parseC(slot.workspace)
        planned <- org.goldenport.cncf.processexecution.SbtValidationMode.groupCasesC(scoped.executionContext, workspace, selected._2)
        saved <- save("selection", "PurposeMaterialized", source,
          group.copy(inventory = Some(selected._1), cases = selected._2, planned = planned))
        next <- drive(saved)
      } yield next else if (group.inventory.isEmpty) Consequence.success(_with_validation(store, source,
        NativeWorkflowOperationOutput.repositoryWait(store.identity,
          "Ordinary candidate build did not yield usable discovery; its actual result is retained", "purpose-check-failed")))
      else if (group.batches.size < group.planned.size) {
        val index = group.batches.size
        occurrenceC(scoped, "batch-" + index, group.planned(index)).flatMap { saved =>
          if (saved.payload.stage == "PurposeRepairRequired")
            Consequence.success(_with_validation(store, saved, NativeWorkflowOperationOutput.repositoryWait(store.identity,
              "Actual ordinary Purpose test batch failed; its native repair receipt is retained", "purpose-check-failed")))
          else drive(saved)
        }
      } else if (!group.successful) Consequence.success(_with_validation(store, source, NativeWorkflowOperationOutput.repositoryWait(
        store.identity, "Ordinary candidate validation is incomplete; no passing receipt is inferred", "purpose-check-failed")))
      else {
        val receipt = RepositorySyncProgramImpact.groupReceipt(check.identity, group)
        for {
        completed <- store.saveC(key + "-complete", "purpose-progress", source.record,
          source.payload.copy(stage = "PurposeMaterialized", purposes = Some(progress.copy(
            receipts = progress.receipts :+ receipt, ordinaryGroups = progress.ordinaryGroups - check.identity))))
        next <- drive(completed)
        } yield next
      }
    } yield result
  }

  def candidateCoreC(store: N.Store, progress: P.Progress): Consequence[org.goldenport.cncf.action.ActionCall.Core] =
    progress.sessionWorkspace.fold(RepositorySyncPurposeWorkspace.scopedStoreC(store, progress).map(_.core)) { _ =>
      for {
        workspace <- RepositorySyncSessionWorkspace.requireCurrentBindingC(store, progress)
        candidate <- progress.candidate.map(Consequence.success).getOrElse(N.invalid("Session candidate is absent"))
        selected <- if (workspace.observedMaterialization.nonEmpty) O.reacquireC(store, progress, workspace, candidate)
          else RepositorySyncSessionWorkspace.materializedCoreC(store.core, workspace, candidate)
      } yield selected
    }

  private def _checked_workspace_c(store: N.Store, slot: P.Slot, progress: P.Progress):
      Consequence[org.goldenport.cncf.action.ActionCall.Core] =
    if (progress.sessionWorkspace.exists(_.observedMaterialization.nonEmpty))
      if (progress.sessionWorkspace.exists(_.slot == slot)) candidateCoreC(store, progress)
      else N.invalid("Observed Purpose validation crosses its retained slot")
    else _known_workspace_c(store, slot, progress.candidate.get, progress.sessionWorkspace).flatMap(_ =>
      candidateCoreC(store, progress))

  def candidateWorkspaceC(store: N.Store, slot: P.Slot, progress: P.Progress): Consequence[Unit] =
    if (progress.sessionWorkspace.exists(_.observedMaterialization.nonEmpty))
      _checked_workspace_c(store, slot, progress).map(_ => ())
    else _known_workspace_c(store, slot, progress.candidate.get, progress.sessionWorkspace)

  private def _known_workspace_c(store: N.Store, slot: P.Slot, candidate: P.Candidate,
    session: Option[P.SessionWorkspace]): Consequence[Unit] = for {
    _ <- if (session.forall(value => value.session == store.identity && value.slot == slot &&
      value.source == RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository"))) Consequence.unit
      else N.invalid("Retained candidate workspace crosses its Session or source")
    core <- session.fold(Consequence.success(store.core))(value =>
      RepositorySyncSessionWorkspace.materializedCoreC(store.core, value, candidate))
    head <- E.executeGitC(core, GitOperation.Head, slot.workspace).flatMap(_.valueC)
    index <- E.executeGitC(core, GitOperation.IndexTree, slot.workspace).flatMap(_.valueC)
    dirty <- E.executeGitC(core, GitOperation.Status, slot.workspace).flatMap(_.valueC)
    _ <- if (head.value == candidate.commit && index.value == candidate.tree && dirty.isEmpty) Consequence.unit
      else N.invalid("purpose validation workspace no longer contains the exact clean candidate; no check/evidence reuse or commit")
  } yield ()

  private[admission] def allocationIdentity(progress: P.Progress): String =
    "purpose-" + (progress.cursor + 1) + (if (progress.attempt == 0) "" else "-repair-" + progress.attempt) +
      progress.preparationNamespace.map("-" + _).getOrElse("")

  private[admission] def attemptPrefix(progress: P.Progress): String =
    "purpose-" + (progress.cursor + 1) + (if (progress.attempt == 0) "" else "-repair-" + progress.attempt) +
      progress.hostContinuation.filter(d => d.target.purpose.exists(p => p.cursor == progress.cursor &&
        p.attempt == progress.attempt && p.slotCursor == progress.slotCursor))
        .map(d => "-host-" + d.target.frontierRevision).getOrElse("") +
      progress.preparationNamespace.map("-" + _).getOrElse("")

  private[admission] def validRepairSnapshot(value: P.RepairSnapshot): Boolean = _valid_snapshot(value, false)
  private[admission] def validBudgetSnapshot(value: P.RepairSnapshot): Boolean = _valid_snapshot(value, true)
  private def _valid_snapshot(value: P.RepairSnapshot, review: Boolean): Boolean = {
    def _oid_(value: String) = value != null && value.matches("[0-9a-f]{40}|[0-9a-f]{64}")
    value != null && value.progress != null && value.actual != null && value.actual.observed != null &&
      value.actual.mergeHead != null && value.actual.mergeHead.isEmpty && _oid_(value.indexTree) && {
        val p = value.progress
        p.request != null && p.request.files != null && p.request.records != null &&
          p.request.files.forall(file => file != null && RepositorySyncNativeConflictInput.relative(file.path) &&
            file.worktree != null) && p.request.files.map(_.path).distinct.size == p.request.files.size &&
          p.plan != null && p.plan.exists(plan => plan != null && plan.decision == "resolved" && plan.groups != null &&
            p.cursor >= 0 && p.cursor < plan.groups.size && plan.groups.forall(group => group != null &&
              group.content != null && group.content.forall(content => content != null &&
                RepositorySyncNativeConflictInput.relative(content.path) && content.text != null &&
                RepositorySyncPurposeOwnership.expected(p, content.path).nonEmpty))) && p.attempt >= 0 && p.slotCursor >= 0 &&
          p.candidate != null && p.candidate.exists(candidate => candidate != null &&
            Vector(candidate.parent, candidate.index, candidate.commit, candidate.tree, candidate.projectedIndex).forall(_oid_) &&
            candidate.index == value.indexTree && candidate.changes == RepositorySyncPurposeOwnership.effectiveGroup(p, p.plan.get.groups(p.cursor)).content &&
            candidate.expected != null && candidate.expected.map(_.path) == candidate.changes.map(_.path) &&
            candidate.expected.forall(content => RepositorySyncPurposeOwnership.expected(p, content.path).contains(content)) && value.actual.observed.head == candidate.parent) &&
          value.actual.observed.branch == p.request.branch && value.actual.observed.dirty != null &&
          !value.actual.observed.dirty.exists(_.unmerged) && p.receipts != null && p.selection != null &&
          p.selection.exists(selection => selection != null && selection.checks != null && p.receipts.size >= 2 &&
            p.receipts.drop(1).zip(selection.checks).forall((receipt, check) => receipt != null && receipt.identity == check.identity) &&
            p.receipts.size - 1 <= selection.checks.size &&
            (p.interruption match {
              case Some(direction) => !review && RepositorySyncPurposeTestInterruption.matchesProgress(p, direction)
              case None => (p.receipts.last.termination == "exited" && p.receipts.last.exitCode.exists(_ != 0)) ||
              (review && p.receipts.size == selection.checks.size + 1 && p.receipts.head.termination == "exited" &&
                p.receipts.head.exitCode.contains(0) && selection.checks.zip(p.receipts.drop(1)).forall((check, receipt) =>
                  C.productSuccessful(receipt, check)))
            })) && p.commits != null && p.effects != null &&
          p.reusable != null && p.hostContinuation != null && RepositorySyncPurposeOwnership.validProgress(p)
      }
  }

  private[admission] def laterRepairOverlap(progress: P.Progress, paths: Vector[String]): Option[(String, String)] =
    progress.plan.toVector.flatMap(_.groups.drop(progress.cursor + 1)).flatMap(group =>
      group.content.filter(content => paths.contains(content.path) &&
        !progress.plan.get.groups(progress.cursor).content.exists(_.path == content.path))
        .map(content => content.path -> group.identity)).headOption
  private[admission] def noLaterRepairOverlapC(progress: P.Progress, paths: Vector[String]): Consequence[Unit] =
    laterRepairOverlap(progress, paths) match {
      case Some((path, group)) => N.invalid("Purpose repair scope conflict: path " + path + " is owned by later planned Purpose " + group + "; original work is preserved")
      case None => Consequence.unit
    }

  /** Read only: authenticate the actual retained failed receipt and selected
    * slot, then compare the original repository and every captured worktree
    * file. This branch deliberately has no pending-merge preconditions. */
  private[admission] def repairSnapshotC(store: N.Store, failed: N.Stage): Consequence[P.RepairSnapshot] =
    _snapshot_c(store, failed, false)
  private[admission] def budgetSnapshotC(store: N.Store, source: N.Stage): Consequence[P.RepairSnapshot] =
    _snapshot_c(store, source, true)
  private def _snapshot_c(store: N.Store, failed: N.Stage, review: Boolean): Consequence[P.RepairSnapshot] =
    failed.payload.purposes.map(progress => RepositorySyncPurposeWorkspace.scopedStoreC(store, progress)
      .flatMap(selected => _snapshot_in_c(selected, failed, review)))
      .getOrElse(N.invalid("Purpose scope correction has no native progress"))
  private def _snapshot_in_c(store: N.Store, failed: N.Stage, review: Boolean): Consequence[P.RepairSnapshot] = for {
    _ <- if ((failed.payload.stage == "PurposeRepairRequired" || (review && failed.payload.stage == "PurposeChecked")) &&
        failed.payload.purposes.nonEmpty)
      Consequence.unit else N.invalid("Purpose scope correction requires the actual failed Purpose stage")
    prefix = "native-repository:" + store.identity + ":"
    _ <- if (failed.record.causation.value.startsWith(prefix)) Consequence.unit else N.invalid("Purpose failure has no native receipt")
    retained <- store.loadC(failed.record.causation.value.stripPrefix(prefix)).flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("Actual failed Purpose receipt is absent")))
    _ <- if (retained == failed) Consequence.unit else N.invalid("Purpose failure crosses the actual retained progress")
    progress = failed.payload.purposes.get
    candidate <- progress.candidate.map(Consequence.success).getOrElse(N.invalid("Failed Purpose candidate is absent"))
    slot <- RepositorySyncPurpose.slot(store.declaration.purposePolicy, store.context.repositoryIdentity, progress).map(Consequence.success)
      .getOrElse(N.invalid("Failed Purpose validation slot is absent"))
    _ <- candidateWorkspaceC(store, slot, progress)
    actual <- G.inspectC(store.core)
    _ <- store.scopeC(actual.observed)
    index <- G.indexTreeC(store.core)
    snapshot = P.RepairSnapshot(progress, actual, index)
    _ <- if (if (review) validBudgetSnapshot(snapshot) else validRepairSnapshot(snapshot)) Consequence.unit
      else N.invalid("Failed Purpose original HEAD branch index or candidate relationships have drifted")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository"))
    expected = (progress.request.files.map(_.path) ++ progress.projectedWorktree.toVector.flatten.map(_.path)).distinct
      .flatMap(path => RepositorySyncPurposeOwnership.expected(progress, path))
    _ <- expected.foldLeft(Consequence.unit) { (prior, file) => for {
      _ <- prior
      path <- WorkspaceFilePath.parseC(file.path)
      actual <- WorkflowFileExecution.readTextC(store.core, FileTarget(workspace), path)
      _ <- if (file.text == actual.text) Consequence.unit
        else N.invalid("Purpose original inventory worktree content drifted: " + file.path)
    } yield () }
    after <- G.inspectC(store.core)
    afterIndex <- G.indexTreeC(store.core)
    _ <- candidateWorkspaceC(store, slot, progress)
    _ <- if (after == actual && afterIndex == index) Consequence.unit else N.invalid("Purpose original repository drifted during observation")
  } yield snapshot

  /** Pure qualified transition. It preserves the original request records and
    * all other groups; no general grouping re-admission or effects occur here. */
  private[admission] def repairedProgressC(progress: P.Progress,
    input: RepositorySyncNativeMergeRepair.Request, result: RepositorySyncNativeMergeRepair.Result,
    policy: RepositorySyncNativeConflictInput.Policy): Consequence[P.Progress] = for {
    _ <- RepositorySyncNativeMergeRepair.admitC(input, result, policy)
    _ <- if (result.decision == "repaired") Consequence.unit else N.invalid("purpose decision-needed supplies no repair effect")
    candidate <- progress.candidate.map(Consequence.success).getOrElse(N.invalid("purpose repair candidate is absent"))
    _ <- if (input.review.interruption == progress.interruption.map(RepositorySyncPurposeTestInterruption.proof))
      Consequence.unit else N.invalid("Purpose repair crosses its interruption evidence")
    _ <- if (input.admittedInventory.forall(_.purpose.exists(_.snapshot.progress == progress))) Consequence.unit
      else N.invalid("Purpose repair input crosses its retained complete progress snapshot")
    _ <- if (RepositorySyncPurposeOwnership.assigned(progress, input.files.map(_.path)).isEmpty ||
        input.admittedInventory.exists(_.inventoryPolicy == RepositorySyncRepairInventory.ownershipPolicy)) Consequence.unit
      else N.invalid("Purpose repair still has future owner/path obligations; prepareRepositorySyncRepairScopeCorrection must qualify the exact ownership inventory before applying another repair")
    group = RepositorySyncPurposeOwnership.effectiveGroup(progress, progress.plan.get.groups(progress.cursor))
    replacements = result.replacements.map(value => value.path -> value.text).toMap
    extras = result.replacements.filterNot(value => group.content.exists(_.path == value.path))
    _ <- if (extras.isEmpty || input.admittedInventory.exists(scope => extras.forall(value => scope.paths.contains(value.path))))
      Consequence.unit else N.invalid("Purpose repair extra paths require the exact admitted inventory")
    content = group.content.map(value => replacements.get(value.path).fold(value)(text => P.Content(value.path, Some(text)))) ++
      extras.map(value => P.Content(value.path, Some(value.text)))
    plan = progress.plan.get.copy(groups = progress.plan.get.groups.updated(progress.cursor, group.copy(content = content)))
    baselines = input.admittedInventory.toVector.flatMap(_.purpose.toVector.flatMap(_.baselines))
    baselineexpectations <- RepositorySyncPurposeOwnership.baselineRootExpectationsC(progress, baselines)
    _ <- if (baselines.forall(file => !progress.request.files.exists(_.path == file.path)) &&
        extras.forall(value => progress.request.files.exists(_.path == value.path) || baselines.exists(_.path == value.path)))
      Consequence.unit else N.invalid("Purpose repair additions lack actual original worktree baselines")
    ownership = RepositorySyncPurposeOwnership.repaired(progress, group.copy(content = content), result.purposeContinuation)
    overlap = input.admittedInventory.exists(_.inventoryPolicy == RepositorySyncRepairInventory.ownershipPolicy)
    projected = if (overlap && baselines.nonEmpty) Some(RepositorySyncPurposeOwnership.project(progress,
      baselineexpectations)) else progress.projectedWorktree
  } yield progress.copy(preparationNamespace = None, request = if (overlap) progress.request else progress.request.copy(files = progress.request.files ++ baselines),
    plan = Some(plan), attempt = progress.attempt + 1, slotCursor = progress.slotCursor + 1,
    baselineTree = Some(candidate.tree), candidate = None, sessionWorkspace = None, managedWorkspace = None, ordinaryGroups = Map.empty, receipts = Vector.empty, selection = None,
    assessment = None, review = None, reusable = Vector.empty, ownership = ownership, projectedWorktree = projected, interruption = None)

  def repairC(store: N.Store, basis: RepositorySyncNativeMergeRepair.Basis,
    input: RepositorySyncNativeMergeRepair.Request, result: RepositorySyncNativeMergeRepair.Result,
    proposal: InstanceRecord, policy: RepositorySyncNativeConflictInput.Policy): Consequence[N.Stage] = for {
    progress <- basis.validated.payload.purposes.map(Consequence.success).getOrElse(N.invalid("purpose repair has no native candidate"))
    _ <- input.admittedInventory match {
      case None => Consequence.unit
      case Some(scope) => for {
        snapshot <- repairSnapshotC(store, basis.validated)
        _ <- if (scope.purpose.exists(_.snapshot == snapshot)) Consequence.unit else N.invalid("Purpose repair snapshot drifted before retaining the next attempt")
        baselineexpectations <- RepositorySyncPurposeOwnership.baselineRootExpectationsC(progress, scope.purpose.get.baselines)
        workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository"))
        _ <- baselineexpectations.foldLeft(Consequence.unit) { (prior, file) => for {
          _ <- prior
          path <- WorkspaceFilePath.parseC(file.path)
          actual <- WorkflowFileExecution.readTextC(store.core, FileTarget(workspace), path)
          _ <- if (actual.text == file.text) Consequence.unit
            else N.invalid("Purpose added baseline drifted before retaining repair: " + file.path)
        } yield () }
      } yield ()
    }
    repaired <- repairedProgressC(progress, input, result, policy)
    next <- store.saveC("purpose-" + (progress.cursor + 1) + "-repair-" + (progress.attempt + 1) + "-admitted",
      "purpose-progress", proposal, basis.validated.payload.copy(stage = "PurposeGrouped", purposes = Some(repaired),
        purposePreparation = None, purposePreparationIntent = None, purposeMaterialization = None))
  } yield next

  /** Native Git owns the ordinary three-way projection. Authenticate its exact
    * post-install tree against typed root File reads before retaining expected
    * content for the next purpose. A conflict never reaches this success path.
    */
  private def _installed_worktree_c(store: N.Store, progress: P.Progress, group: P.Group): Consequence[Vector[P.Content]] = for {
    after <- progress.candidate.flatMap(_.worktreeAfter).map(Consequence.success)
      .getOrElse(N.uncertain("installed Purpose has no actual typed worktreeAfter tree; collect the native effect"))
    tree <- GitObjectId.parseC(after)
    selection <- _selection_c(group)
    rows <- E.executePurposeC(store.core, GitOperation.TreeEntries(tree, selection.identity), selection).flatMap(_.valueC)
    _ <- if (rows.map(_.path.value) == group.content.map(_.path)) Consequence.unit
      else N.uncertain("installed Purpose worktree projection crossed its exact selected paths")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository"))
    projected <- rows.foldLeft(Consequence.success(Vector.empty[P.Content])) { (prior, row) => for {
      values <- prior
      text <- row.entry match {
        case None => Consequence.success(Option.empty[String])
        case Some(entry) if Set("100644", "100755")(entry.mode) => for {
          blob <- E.executeGitC(store.core, GitOperation.BlobContent(entry.blob)).flatMap(_.valueC)
          text <- blob.text.filter(value => RepositorySyncPurposeOwnership.ordinary(value) &&
            value.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector == blob.bytes)
            .map(value => Consequence.success(Option(value))).getOrElse(N.uncertain("installed Purpose projection lacks ordinary UTF-8 blob text"))
        } yield text
        case _ => N.uncertain("installed Purpose projection requires an ordinary regular file")
      }
      path <- WorkspaceFilePath.parseC(row.path.value)
      actual <- WorkflowFileExecution.readTextC(store.core, FileTarget(workspace), path)
      _ <- if (actual.text == text) Consequence.unit
        else N.uncertain("installed Purpose root differs from actual worktreeAfter projection: " + row.path.value)
    } yield values :+ P.Content(row.path.value, text) }
  } yield projected

  private def _selection_c(group: P.Group): Consequence[GitSelectionParameters] = for {
    id <- GitSelectionId.parseC(group.identity)
    paths <- group.content.foldLeft(Consequence.success(Vector.empty[GitPath]))((prior, content) => for {
      values <- prior; path <- GitPath.parseC(content.path)
    } yield values :+ path)
  } yield GitSelectionParameters(id, paths, Some(group.message))

  private def _effect_json[A](result: GitExecutionResult[A]): io.circe.Json = io.circe.Json.obj(
    "outcome" -> io.circe.Json.fromString(result.outcome.toString),
    "process" -> WorkflowSbtCapture.encode(result.processResult))

  private def _failed_c[A](store: N.Store, intent: N.Stage, key: String,
    result: GitExecutionResult[A], reason: String): Consequence[V.RepositorySyncAdvanceResult] = for {
    saved <- store.saveC(key, "purpose-progress", intent.record, intent.payload.copy(stage = "PurposeUnfinished",
      purposes = intent.payload.purposes.map(value => value.copy(effects = value.effects :+ _effect_json(result)))))
  } yield NativeWorkflowOperationOutput.repositoryWait(store.identity, reason + "; " + result.outcome.toString, "purpose-effect-unfinished")
}
