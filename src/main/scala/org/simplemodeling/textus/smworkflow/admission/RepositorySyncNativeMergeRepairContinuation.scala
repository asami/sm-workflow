package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as NativeIdentity, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.Request as ProtocolRequest
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import RepositorySyncFileEffect as P
import RepositorySyncManagedFetch as F
import RepositorySyncNativeConflictInput as I
import RepositorySyncNativeMergeRepair as M
import RepositorySyncNativeProgressStore as N
import RepositorySyncRepairBudgetContinuation as B

/** Genuine paired review -> assigned affected-file proposal. Submit owns only
  * proposal admission; explicit Advance owns fixed effects and fresh review.
  * @since   Oct. 15, 2026
  *  version Oct. 28, 2026
  * @version Nov. 29, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncNativeMergeRepairContinuation {
  val completionOperation = StateMachineOperationIdentity("RepositorySyncService", "submitNativeMergeRepair")
  val closingType = StateMachineResultTypeReference("RepositorySyncNativeMergeRepairSubmissionResult")
  private[admission] final case class Source(session: F.Session, store: N.Store,
    basis: M.Basis, correction: Option[RepositorySyncRepairScopeCorrection.Saved] = None)

  private[admission] def retainedPurposeOwnership(progress: RepositorySyncPurpose.Progress, paths: Vector[String]): Boolean =
    RepositorySyncPurposeOwnership.assigned(progress, paths).exists(group =>
      progress.ownership.toVector.flatMap(_.groups).exists(owner => owner.identity == group.identity &&
        group.content.exists(content => owner.content.exists(_.path == content.path))))

  /** The normal fresh capture and its completion authentication use this same
    * route. The supplied qualifier owns actual failed-stage and File/Git reads;
    * this helper never creates a scope or turns a failed qualification into work.
    */
  private[admission] def freshPurposeInventoryC(progress: RepositorySyncPurpose.Progress,
    paths: Vector[String], existing: Option[RepositorySyncRepairInventory.Scope], automatic: Boolean,
    qualify: (Vector[String], String) => Consequence[RepositorySyncRepairInventory.Scope]): Consequence[Option[RepositorySyncRepairInventory.Scope]] =
    if (existing.nonEmpty || !retainedPurposeOwnership(progress, paths)) Consequence.success(existing)
    else if (!automatic) N.invalid("Retained future Purpose ownership requires prepareRepositorySyncRepairScopeCorrection on the actual failed candidate before another repair can be issued")
    else qualify(paths, "The actual failed current Purpose still carries accepted future owner/path obligations; qualify the complete selected current candidate so this new repair refreshes every retained later projection") match {
      case Consequence.Success(scope) if scope.inventoryPolicy == RepositorySyncRepairInventory.ownershipPolicy &&
          scope.paths == paths && scope.purpose.exists(_.snapshot.progress == progress) => Consequence.success(Some(scope))
      case other => N.invalid("Fresh Purpose ownership qualification refused; use prepareRepositorySyncRepairScopeCorrection for the exact failed candidate. Actual qualification: " + other)
    }

  final class Port private[RepositorySyncNativeMergeRepairContinuation] (
    declaration: F.Declaration, definition: DefinitionBinding, policy: I.Policy,
    validation: RepositorySyncNativeMergeValidation.Policy,
    review: RepositorySyncNativeMergeReviewContinuation.Port, convergence: Option[RepositorySyncNativeConvergence.AuthorityPort], acknowledgement: String => Consequence[Unit]) {

    private def _validation_c(store: N.Store): Consequence[RepositorySyncNativeMergeValidation.Policy] =
      if (store.original.fixCheckSuppressed.contains(true)) RepositorySyncNativeMergeValidation.withoutFixCheckC(validation)
      else Consequence.success(validation)

    def advanceC(identity: String, core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
      raw <- sourceC(identity, core)
      correction <- RepositorySyncRepairScopeCorrection.selectedC(raw)
      source = raw.copy(correction = correction)
      budget <- budgetC(source)
      issued <- source.session.storage.bindIssuedC(completionOperation, M.inputCodec)
      existing <- issued.loadC(_continuation_id(source))(using core.executionContext)
      native <- _native_completion_c(source.session.storage)
      retained <- native.loadRetainedC(_continuation_id(source))(using core.executionContext)
      global <- WorkflowFixCheckPolicy.globalEnabledC(core)
      fixcheckdisabled = !global || RepositorySyncPolicies.owningPhaseFixCheckSuppressed(core) ||
        source.store.original.fixCheckSuppressed.contains(true)
      fixcheckfailure = source.basis.validationFailure.exists(id =>
        (source.basis.validated.payload.validation.toVector.flatMap(_.receipts) ++
          source.basis.validated.payload.purposes.toVector.flatMap(_.receipts)).exists(receipt =>
          receipt.identity == id && receipt.sbt.exists(fact =>
            fact.kind == WorkflowSbtValidation.Kind.FixCheck && fact.outcome == WorkflowSbtValidation.Outcome.Failed)))
      output <- retained match {
        case Some(value) => for {
          work <- existing.map(Consequence.success).getOrElse(N.invalid("repair completion has no actual paired issue"))
          input <- NativeWorkflowOperationOutput.workInputC(work)
          selectedpolicy <- _admitted_policy_c(source, input)
          result = value.completion.result
          next <- N.completionNextC(source.session.started.current, value.completion.instanceRevision,
            result.resultReference, if (result.result.value.decision == "repaired") "RepairProposalAdmitted" else "RepairDecisionRequired")
          output <- if (result.result.value.decision == "repaired" && source.basis.validated.payload.purposes.nonEmpty) for {
            adopted <- RepositorySyncPurposeRuntime.repairC(source.store, source.basis, input, result.result.value, next, selectedpolicy)
          } yield NativeWorkflowOperationOutput.repositoryWait(identity,
            "Actual native FIX proposal is admitted; the next owning Advance prepares and qualifies its new candidate in the next fixed slot",
            adopted.payload.stage)
            else if (result.result.value.decision == "repaired") for {
            selectedvalidation <- _validation_c(source.store)
            pending <- RepositorySyncNativeMergeRepairMaterialization.advanceC(source.store, source.basis,
              input, result.result.value, next, selectedpolicy)
            output <- RepositorySyncNativeProgression.pendingMergeC(source.store, pending, Some(selectedvalidation), Some(review),
              convergence, _namespace(source), Some(this))
          } yield output else Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
            RepositorySyncPurposeOwnership.decisionMessage(input, result.result.value.rationale), "RepairDecisionRequired"))
        } yield output
        case None => existing match {
          case Some(work) => NativeWorkflowOperationOutput.repositoryRepairRequestC(work)
          case None if fixcheckdisabled && fixcheckfailure => Consequence.success(
            NativeWorkflowOperationOutput.repositoryWait(identity,
              "The actual FixCheck failure remains recorded. The host setting disabled new FixCheck repair.", "fix-check-deferred"))
          case None if source.correction.isEmpty && budget.exists(_.exhausted) => Consequence.success(NativeWorkflowOperationOutput.repositoryWait(identity,
            "Selected merge repair budget is exhausted; actual Human handling is required. No new repair or counter reset.", "native-repair-limit"))
          case None => for {
            admitted <- B.admittedFrontierC(source)
            _ <- if (admitted || source.session.started.current.currentProgression.exists(p => Set("sync.ReviewRepairRequired", "sync.ValidationRepairRequired", "sync.PurposeRepairRequired")(p.value)) &&
                (source.session.started.current.revision == source.basis.next.revision ||
                  source.correction.exists(_.revision == source.session.started.current.revision))) Consequence.unit
              else N.invalid("repair issuance requires the actual current repair review completion")
            input <- captureC(source, source.correction.map(_.direction.paths))
            work <- _issue_c(source, input, issued)
            output <- NativeWorkflowOperationOutput.repositoryRepairRequestC(work)
          } yield output
        }
      }
    } yield output

    private[admission] def sourceC(identity: String, core: ActionCall.Core): Consequence[Source] = for {
      _ <- if (core != null && core.action != null && core.action.request != null &&
          core.action.request.service.contains(completionOperation.service) &&
          Set(F.advanceOperation.operation, completionOperation.operation,
            RepositorySyncRepairScopeCorrection.describeOperation, RepositorySyncRepairScopeCorrection.adoptionOperation,
            RepositorySyncRepairScopeCorrection.prepareOperation, B.describeOperation, B.adoptionOperation)(core.action.request.operation)) Consequence.unit
        else N.invalid("repair requires its actual owning Operation")
      session <- F.sessionC(identity, declaration, definition, core)
      // Public correction observes source facts without archiving another diff.
      selecteddeclaration = if (Set(RepositorySyncRepairScopeCorrection.describeOperation,
        RepositorySyncRepairScopeCorrection.adoptionOperation, RepositorySyncRepairScopeCorrection.prepareOperation,
        B.describeOperation, B.adoptionOperation)(core.action.request.operation))
        declaration.copy(evidencePolicy = None) else declaration
      store <- N.bindC(session, selecteddeclaration, core, acknowledgement)
      selectedvalidation <- _validation_c(store)
      purpose <- store.currentPurposeC(session.started.current)
      saved <- purpose match {
        case Some(source) if source.payload.stage == "PurposeRepairRequired" &&
            source.payload.purposes.exists(_.interruption.nonEmpty) => for {
          direction <- RepositorySyncPurposeTestInterruption.requireRepairC(store, session.started.current, source, selectedvalidation)
          context <- RepositorySyncNativeMergeReview.capturePurposeC(store, source,
            RepositorySyncNativeMergeReview.Policy("purpose-check-origin-repair", 1))
          _ <- if (context.interruption.contains(RepositorySyncPurposeTestInterruption.proof(direction))) Consequence.unit
            else N.invalid("Purpose Test interruption crosses its ordinary repair context")
        } yield M.Basis(source, context, Vector.empty, source.record, Some(direction.target.check.identity))
        // A failed product check is a FIX source, never a completed review.
        // Preserve the owning candidate capture and require a settled failure.
        case Some(purpose) if purpose.payload.stage == "PurposeRepairRequired" => for {
          failed <- purpose.payload.purposes.get.receipts.lastOption.filter(receipt =>
            receipt.termination == "exited" && receipt.exitCode.exists(_ != 0)).map(Consequence.success)
            .getOrElse(N.invalid("purpose FIX requires its actual failed check; unknown execution is not a failed check"))
          context <- RepositorySyncNativeMergeReview.capturePurposeC(store, purpose,
            RepositorySyncNativeMergeReview.Policy("purpose-check-origin-repair", 1))
        } yield M.Basis(purpose, context, Vector.empty, purpose.record, Some(failed.identity))
        case _ => review.savedReviewC(identity, core).flatMap {
          case Some(value) if value.result.result.value.decision == "repair" &&
              value.next.currentProgression.contains(ProgressionReference("sync.ReviewRepairRequired")) =>
            Consequence.success(M.basis(value))
          case _ => for {

          candidate <- store.currentMergeCandidateC(session.started.current)
          failure <- RepositorySyncNativeMergeValidation.retainedFailureC(store, candidate.pending, selectedvalidation, candidate.namespace)
            .flatMap(_.map(Consequence.success).getOrElse(N.invalid("repair has no actual retained failed check or repair review")))
          next <- store.loadC(N.candidateKey(candidate.namespace, "validation-repair-required"))
            .flatMap(_.filter(_.payload == failure.payload.copy(stage = "ValidationRepairRequired"))
              .map(Consequence.success).getOrElse(N.invalid("check-origin repair has no actual admitted source")))
          context <- RepositorySyncNativeMergeReview.captureCandidateC(store, failure,
            RepositorySyncNativeMergeReview.Policy("check-origin-repair", 1))
        } yield M.Basis(failure, context, Vector.empty, next.record,
          Some(failure.payload.validation.get.receipts.last.identity))
        }
      }
    } yield Source(session, store, saved)

    private[admission] def automaticInventory: Boolean = declaration.runtimeCleanSync

    def originalRepairLimit: Option[Int] = validation.assessment.map(_.repairLimit)
    private[admission] def budgetC(source: Source): Consequence[Option[B.Budget]] = originalRepairLimit match {
      case Some(limit) => B.budgetC(source, limit).map(Some(_))
      case None if source.session.started.current.history.exists(_.currentProgression.contains(
          ProgressionReference("sync.RepairBudgetContinuationAdmitted"))) => N.invalid("adopted repair budget lost its original selected finite allowance")
      case None => Consequence.success(None)
    }
    private[admission] def passiveC(identity: String, core: ActionCall.Core): Consequence[(F.Session, N.Store)] = for {
      session <- F.sessionC(identity, declaration, definition, core)
      store <- N.bindC(session, declaration.copy(evidencePolicy = None), core, acknowledgement)
    } yield (session, store)
    private[admission] def requireUnissuedC(source: Source): Consequence[Unit] = for {
      correction <- RepositorySyncRepairScopeCorrection.selectedC(source)
      selected = source.copy(correction = correction)
      issued <- source.session.storage.bindIssuedC(completionOperation, M.inputCodec)
      work <- issued.loadC(_continuation_id(selected))(using source.store.core.executionContext)
      native <- _native_completion_c(source.session.storage)
      retained <- native.loadRetainedC(_continuation_id(selected))(using source.store.core.executionContext)
      _ <- if (work.isEmpty && retained.isEmpty && correction.isEmpty &&
          !B.usedIdentities(source.session.started.current).contains(RepositorySyncRepairScopeCorrection.originalIdentity(source)))
        Consequence.unit else N.invalid("repair budget cannot replace or replay an actual issued, claimed or completed repair")
    } yield ()

    private def _current_policy(source: Source, inventory: Option[RepositorySyncRepairInventory.Scope] = None): I.Policy =
      if (declaration.runtimeCleanSync && source.session.context.syncMode == "FULL_STATE" &&
          source.basis.validationFailure.nonEmpty && (source.basis.validated.payload.purposes.isEmpty ||
            inventory.orElse(source.correction.flatMap(_.direction.target.inventory)).exists(_.purpose.nonEmpty)))
        policy.copy(semanticPaths = source.basis.input.changedPaths.toSet ++
          inventory.orElse(source.correction.flatMap(_.direction.target.inventory)).toVector.flatMap(_.paths))
      else policy

    private def _admitted_policy_c(source: Source, input: M.Request): Consequence[I.Policy] = for {
      expectedinventory <- if (source.basis.validated.payload.purposes.nonEmpty)
        _purpose_inventory_c(source, input.files.map(_.path), source.correction.flatMap(_.direction.target.inventory))
        else Consequence.success(source.correction.flatMap(_.direction.target.inventory))
      _ <- if (input.validationFailure == source.basis.validationFailure && input.review.copy(
          localDiff = source.basis.input.localDiff, remoteDiff = source.basis.input.remoteDiff,
          priorReview = source.basis.input.priorReview) == source.basis.input &&
          input.admittedInventory == expectedinventory &&
          input.admittedInventory.forall(scope => scope.sourceRevision == source.basis.next.revision.value.toString &&
            RepositorySyncRepairInventory.valid(scope, source.basis.input, source.basis.validationFailure) &&
            scope.purpose.map(_.snapshot.progress) == source.basis.validated.payload.purposes)) Consequence.unit
        else N.invalid("repair input inventory differs from its actual retained automatic qualification")
      _ <- input.admittedInventory.filter(_.purpose.nonEmpty) match {
        case Some(scope) => RepositorySyncRepairInventory.capturePurposeC(source, scope).map(_ => ())
        case None => Consequence.unit
      }
      selectedpolicy = _current_policy(source, input.admittedInventory)
      _ <- M.admitRequestC(input, selectedpolicy)
    } yield selectedpolicy

    private def _purpose_inventory_c(source: Source, paths: Vector[String],
      existing: Option[RepositorySyncRepairInventory.Scope]): Consequence[Option[RepositorySyncRepairInventory.Scope]] =
      freshPurposeInventoryC(source.basis.validated.payload.purposes.get, paths, existing, automaticInventory,
        (selectedpaths, rationale) => {
          val prefix = "native-repository:" + source.store.identity + ":"
          val failed = source.basis.validated.record
          if (!failed.causation.value.startsWith(prefix))
            N.invalid("Actual failed Purpose stage has no native retained reference")
          else RepositorySyncRepairInventory.qualifyC(source, selectedpaths, rationale,
            ContextReference(source.store.identity + ":native-" + failed.causation.value.stripPrefix(prefix), "1"))
        })

    /** Examine both accepted merge parents against the retained candidate tree.
      * Gitlinks, symbolic links and deletions belong to the candidate and its
      * review, but have no ordinary worktree text to hand to FIX.
      */
    private def _regular_merge_paths_c(source: Source, paths: Vector[String]): Consequence[Vector[String]] =
      if (paths.isEmpty) Consequence.success(paths)
      else for {
        local <- GitObjectId.parseC(source.basis.input.localTip)
        remote <- GitObjectId.parseC(source.basis.input.remoteTip)
        tree <- GitObjectId.parseC(source.basis.input.indexTree)
        core = source.store.core
        localdelta <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(local, tree)).flatMap(_.valueC)
        remotedelta <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(remote, tree)).flatMap(_.valueC)
        deltas = (localdelta ++ remotedelta).groupBy(_.path.value)
        selected <- paths.foldLeft(Consequence.success(Vector.empty[String])) { (previous, path) => for {
          values <- previous
          entries = deltas.getOrElse(path, Vector.empty).map(row => row.newMode -> row.newBlob).distinct
          next <- entries match {
            case Vector((mode, Some(_))) if mode == "100644" || mode == "100755" => Consequence.success(values :+ path)
            case Vector(("120000" | "160000", Some(_))) | Vector(("000000", None)) => Consequence.success(values)
            case _ => N.invalid("failed merge repair has missing or contradictory candidate entry: " + path)
          }
        } yield next }
      } yield selected

    /** Deleted and binary paths are outside the existing ordinary-text repair
      * capability. Read failures remain failures; they never become permission. */
    private[admission] def permittedPathsC(source: Source): Consequence[Vector[String]] = {
      import org.goldenport.cncf.workspace.*
      val selectedpolicy = _current_policy(source)
      for {
        _ <- selectedpolicy.validateC
        _ <- RepositorySyncNativeMergeValidation.preconditionsC(source.store, source.basis.validated)
        target <- RepositorySyncFileEffect.targetC(source.store.core)
        requested = source.basis.input.changedPaths.filter(selectedpolicy.semanticPaths).distinct.sorted
        eligible <- if (source.basis.validationFailure.nonEmpty && source.basis.validated.payload.purposes.isEmpty)
          _regular_merge_paths_c(source, requested) else Consequence.success(requested)
        paths <- eligible.foldLeft(Consequence.success(Vector.empty[String])) { (prior, name) => for {
            values <- prior
            path <- WorkspaceFilePath.parseC(name)
            value <- WorkflowFileExecution.readBytesC(source.store.core, target, path, FileRepresentation.Identity)
            _ <- if (value.bytes.nonEmpty || source.basis.validationFailure.isEmpty ||
                source.basis.validated.payload.purposes.nonEmpty) Consequence.unit
              else N.invalid("failed merge repair cannot read the regular candidate file: " + name)
            ordinary = value.bytes.exists { bytes => scala.util.Try {
              val decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
              !decoder.decode(java.nio.ByteBuffer.wrap(bytes.toArray)).toString.contains('\u0000')
            }.getOrElse(false) }
          } yield if (ordinary) values :+ name else values }
        _ <- RepositorySyncNativeMergeValidation.preconditionsC(source.store, source.basis.validated)
      } yield paths
    }

    private[admission] def captureC(source: Source, selected: Option[Vector[String]] = None,
      inventory: Option[RepositorySyncRepairInventory.Scope] = None): Consequence[M.Request] =
      if (source.basis.validated.payload.purposes.nonEmpty) for {
      _ <- policy.validateC
      progress = source.basis.validated.payload.purposes.get
      findings = source.basis.findings
      previous = inventory.orElse(source.correction.flatMap(_.direction.target.inventory))
      ordinarypolicy = _current_policy(source, previous)
      paths = selected.getOrElse(if (source.basis.validationFailure.isEmpty) findings.flatMap(_.affectedPaths).distinct.sorted
        else if (previous.isEmpty && retainedPurposeOwnership(progress, source.basis.input.changedPaths))
          source.basis.input.changedPaths.distinct.sorted
        else source.basis.input.changedPaths.filter(ordinarypolicy.semanticPaths).distinct.sorted)
      scope <- _purpose_inventory_c(source, paths, previous)
      _ <- if (scope.forall(value => automaticInventory && value.purpose.exists(_.snapshot.progress == progress) &&
          value.sourceRevision == source.basis.next.revision.value.toString &&
          RepositorySyncRepairInventory.valid(value, source.basis.input, source.basis.validationFailure))) Consequence.unit
        else N.invalid("Purpose capture requires the exact qualified failed progress snapshot")
      selectedpolicy = _current_policy(source, scope)
      _ <- M.admitRequestC(M.Request(source.basis.input, findings, paths.map(M.File(_, "")), source.basis.validationFailure, scope), selectedpolicy)
      files <- scope match {
        case Some(value) => RepositorySyncRepairInventory.capturePurposeC(source, value)
        case None => paths.foldLeft(Consequence.success(Vector.empty[M.File]))((prior, path) => for {
          values <- prior
          text <- progress.candidate.get.changes.find(_.path == path).flatMap(_.text).map(Consequence.success)
            .getOrElse(N.invalid("purpose repair requires actual selected text; deleted or unexamined content requires a semantic decision"))
        } yield values :+ M.File(path, text))
      }
      input = M.Request(source.basis.input, findings, files, source.basis.validationFailure, scope)
      _ <- M.admitRequestC(input, selectedpolicy)
    } yield input else for {
      _ <- policy.validateC
      findings = source.basis.findings
      _ <- RepositorySyncNativeMergeValidation.preconditionsC(source.store, source.basis.validated)
      scope = inventory.orElse(source.correction.flatMap(_.direction.target.inventory))
      _ <- if (scope.forall(value => automaticInventory &&
          value.sourceRevision == source.basis.next.revision.value.toString &&
          RepositorySyncRepairInventory.valid(value, source.basis.input, source.basis.validationFailure))) Consequence.unit
        else N.invalid("automatic capture requires the actual admitted failed-candidate inventory")
      selectedpolicy = _current_policy(source, scope)
      requested = selected.getOrElse(if (source.basis.validationFailure.isEmpty) findings.flatMap(_.affectedPaths).distinct.sorted
        else source.basis.input.changedPaths.filter(selectedpolicy.semanticPaths).distinct.sorted)
      paths <- if (source.basis.validationFailure.nonEmpty && selected.isEmpty && scope.isEmpty)
        _regular_merge_paths_c(source, requested) else Consequence.success(requested)
      _ <- M.admitRequestC(M.Request(source.basis.input, findings, paths.map(M.File(_, "")), source.basis.validationFailure, scope), selectedpolicy)
      request = P.Request(source.store.identity, source.basis.next.revision.value.toString,
        paths.map(path => P.File(path, None, "")))
      captured <- P.captureC(source.store.core, selectedpolicy, request).recoverWith { reason =>
        if (source.basis.validationFailure.nonEmpty) N.invalid("failed to read assigned merge repair text: " + reason.show)
        else Consequence.Failure(reason)
      }
      _ <- if (captured.instance == request.instance && captured.revision == request.revision &&
          captured.status == "captured" && captured.files.map(_.copy(expected = None)) == request.files &&
          captured.files.forall(_.expected.nonEmpty)) Consequence.unit
        else N.invalid("repair capture lacks the assigned application instance/revision/path/text facts")
      input = M.Request(source.basis.input, findings, captured.files.map(file => M.File(file.path, file.expected.get)), source.basis.validationFailure, scope)
      _ <- M.admitRequestC(input, selectedpolicy)
      _ <- RepositorySyncNativeMergeValidation.preconditionsC(source.store, source.basis.validated)
    } yield input

    private def _issue_c(source: Source, input: M.Request,
      issued: WorkflowManagedIssuedWork[M.Request]): Consequence[WorkflowInteraction[M.Request, Nothing]] = for {
      required <- RepositorySyncDefinitionBinding.nativeRepairOperationC
      from = source.session.started.current
      budget <- budgetC(source)
      _ <- if (budget.forall(value => value.usedRepairs < value.effectiveLimit ||
          (source.correction.nonEmpty && value.usedRepairs <= value.effectiveLimit))) Consequence.unit
        else N.invalid("selected merge repair budget is exhausted; no new repair issue or counter reset")
      bundle = ContextBundle((if (input.review.interruption.nonEmpty)
          "Repair only the assigned captured files for the selected interrupted Purpose Test whose original effects remain UNKNOWN. "
        else "Repair only the actual retained review findings or failed selected checks and assigned captured files. ") +
        (if (RepositorySyncPurposeOwnership.work(input).nonEmpty)
          "The issued purposeWork includes exact later-owner/path assignments, baseline candidate text, original worktree and complete later groups. Preserve later intent while integrating the current correction and return purposeContinuation for every exact pair. If both meanings cannot safely be combined, return decision-needed with precise owner/path rationale and no replacements or continuation; actual semantic/Human resolution is required."
        else "Preserve all other purpose content and provenance."),
        Vector(ContextReference((if (source.basis.validationFailure.nonEmpty) "native-repair-check:" else "native-repair-review:") + from.identity.value, source.basis.next.revision.value.toString)),
        Vector.empty, ContextSnapshot(from.definition.workflowRevision.value,
          evidenceRevision = Some(source.basis.next.revision.value.toString)))
      continuation = Continuation(StateMachineRunIdentity(from.identity.value), _continuation_id(source),
        StateMachineRevision(from.revision.next.value.toString), required, bundle)
      entry = HistoryEntry(HistorySequence(from.history.size.toLong + 1), from.revision.next, Lifecycle.Active,
        from.currentProgression, from.correlation, CausationReference("native-repair-issued:" + from.identity.value),
        from.derivedCompositeOccurrence, from.committedPredecessor,
        Some(SuspensionBoundary(NativeIdentity(continuation.continuationId.value), from.revision.next,
          ContextSnapshotReference(bundle.snapshot.workflowRevision), CompletionReference(required.metadata.completionContract.identity),
          EvidenceReference(required.metadata.evidenceContract.identity), from.correlation)))
      intent = WorkflowInstanceAtomicTransitionV1.SuspensionIntent(WorkflowInstanceAtomicTransitionV1.schemaVersion,
        declaration.configuration, from, from.revision, entry,
        ContinuationRuntimePersistence.Record(continuation, ContinuationRuntimePersistence.Status.Available))
      handle <- WorkflowHandle.fromRecordC(SmWorkflowComponent.componentId, from)
      work = WorkflowInteraction[M.Request, Nothing](handle, WorkflowContinuation.WorkOrder(
        ContinuationRequest(continuation.runId, continuation.continuationId, continuation.expectedRevision,
          required.identity, required.operation, Some(TypedValue(M.inputCodec.typeIdentity, input)), required.resultType,
          bundle, required.metadata.completionContract, required.metadata.evidenceContract, completionOperation),
        ExecutionRequirement(Vector(CapabilityRequirement(required.identity.capability)), RiskLevel("SOURCE_MERGE"),
          ReasoningLevel.Standard, false), MinimalPresentation("Native affected-file merge repair",
          "Return only the assigned repair proposal. Workflow owns file effects, fresh checks and independent review.")))
      selected <- RepositorySyncNativeExecution.bindIssuedC(work, RepositorySyncNativeExecution.Work.Repair,
        declaration.executionClassifications, declaration.executionProfiles, declaration.executionOrigin)
      _ <- issued.suspendC(intent, selected)(using source.store.core.executionContext)
    } yield selected

    private[RepositorySyncNativeMergeRepairContinuation] def _operation_c(core: Option[ActionCall.Core],
      native: WorkflowManagedCompletion[M.Result], result: Option[ContinuationResult[NativeWorkflowResultInput.Value]] = None):
        Consequence[spec.OperationDefinition] = {
      val provided = RepositorySyncDefinitionBinding.providedDefinition
      val operation = provided.providedOperations.find(o => o.service == completionOperation.service && o.name == completionOperation.operation)
      if (operation.isEmpty) return N.invalid("repair completion is absent from generated provided ABI")
      val instances = CallScopedWorkflowInstances.managed(declaration.configuration, definition, declaration.instances, declaration.continuations)
      val issued = new IssuedWorkOrderPersistence[M.Request] {
        def putIfAbsentC(work: WorkflowInteraction[M.Request, Nothing]) = N.invalid("repair completion cannot issue work")
        def loadC(identity: ContinuationIdentity) = core match {
          case None => N.invalid("repair issue lookup requires the owning call")
          case Some(call) => F.bindC(declaration, definition, call).flatMap(_.bindIssuedC(completionOperation, M.inputCodec))
            .flatMap(_.loadC(identity)(using call.executionContext))
        }
      }
      val codec = new WorkflowCompletionServiceOperation.Codec[M.Result] {
        val resultTypeIdentity = M.resultCodec.typeIdentity
        def decodeC(request: ProtocolRequest) = result.map(NativeWorkflowResultInput.typedC(_, M.resultCodec))
          .getOrElse(N.invalid("repair completion has no resolved semantic result"))
        def encodeC(resume: ContinuationRuntime.Resume) = N.invalid("repair acknowledgement requires actual native commit")
        override def encodeAfterCommitC(resume: ContinuationRuntime.Resume, submitted: ContinuationResult[M.Result],
          completed: Option[InstanceRecord]): Consequence[OperationResponse] =
          completed.map(record => Consequence.success(NativeWorkflowOperationOutput.response(NativeWorkflowOperationOutput.accepted(submitted, record))))
            .getOrElse(N.uncertain("repair completion has no native committed state"))
      }
      val closing = new WorkflowCompletionServiceOperation.ClosingProgram[M.Result] {
        def selectC(submitted: ContinuationResult[M.Result], current: InstanceRecord) = core match {
          case None => N.invalid("repair closing requires the owning call")
          case Some(call) => for {
            raw <- sourceC(current.identity.value, call)
            correction <- RepositorySyncRepairScopeCorrection.selectedC(raw)
            source = raw.copy(correction = correction)
            _ <- budgetC(source)
            admitted <- B.admittedFrontierC(source)
            _ <- if (submitted.continuationId == _continuation_id(source) &&
                (admitted || current.currentProgression.exists(p => Set("sync.ReviewRepairRequired", "sync.ValidationRepairRequired", "sync.PurposeRepairRequired")(p.value)))) Consequence.unit
              else N.invalid("repair result crosses the actual current review assignment")
            work <- issued.loadC(submitted.continuationId).flatMap(_.map(Consequence.success)
              .getOrElse(N.invalid("repair result has no actual issued WorkOrder")))
            input <- NativeWorkflowOperationOutput.workInputC(work)
            selectedpolicy <- _admitted_policy_c(source, input)
            _ <- M.admitC(input, submitted.result.value, selectedpolicy)
            stage = if (submitted.result.value.decision == "repaired") "RepairProposalAdmitted" else "RepairDecisionRequired"
            entry = HistoryEntry(HistorySequence(current.history.size.toLong + 1), current.revision.next, Lifecycle.Active,
              Some(ProgressionReference("sync." + stage)), current.correlation, CausationReference(submitted.resultReference.identity),
              current.derivedCompositeOccurrence, current.committedPredecessor, None)
            next <- current.appendC(current.revision, entry)
          } yield WorkflowCompletionServiceOperation.SelectedClosing(
            ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], ActionExecution](
              ActionExecution.Completed(StateMachineOperationResult(closingType, submitted.resultReference))), Some(next))
        }
      }
      val actualinstances = core.fold[WorkflowInstancePersistence](instances)(CallScopedWorkflowInstances.forCall(instances, _))
      val generated = SmWorkflowComponent.RepositorySyncServiceService.SubmitNativeMergeRepairOperation.specification
      WorkflowCompletionServiceOperation.bindC(provided, operation.get, generated.request, generated.response,
        codec, ContinuationRuntime.empty, issued, actualinstances, declaration.configuration,
        () => throw new IllegalStateException("Repair completion requires canonical managed UoW"), Some(closing), Some(native),
        descriptiveAttributes = generated.content.descriptiveAttributes)
    }
  }

  def bindC(declaration: F.Declaration, definition: DefinitionBinding, policy: I.Policy,
    validation: RepositorySyncNativeMergeValidation.Policy, review: RepositorySyncNativeMergeReviewContinuation.Port,
    acknowledgement: String => Consequence[Unit] = _ => Consequence.unit,
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort] = None): Consequence[Port] = for {
    _ <- F.validateDeclarationC(declaration)
    _ <- if (definition != null && policy != null && policy.semanticPaths.nonEmpty && validation != null &&
        review != null && acknowledgement != null) Consequence.unit else N.invalid("repair installation is incomplete")
    _ <- policy.validateC
    _ <- validation.validateC
  } yield new Port(declaration, definition, policy, validation, review, convergence, acknowledgement)

  def bindCompletionC(params: ComponentCreate, declaration: F.Declaration, definition: DefinitionBinding,
    policy: I.Policy, validation: RepositorySyncNativeMergeValidation.Policy,
    review: RepositorySyncNativeMergeReviewContinuation.Port): Consequence[spec.OperationDefinition] = for {
    port <- bindC(declaration, definition, policy, validation, review)
    storage <- WorkflowComponentStorage.bindC(params, SmWorkflowComponent.componentId, declaration.configuration,
      Vector(definition), declaration.instances, declaration.continuations)
    native <- _native_completion_c(storage)
    declared <- port._operation_c(None, native)
  } yield CallScopedOperationBinding.wrapResult(declared, (core, result) => F.bindC(declaration, definition, core)
    .flatMap(_native_completion_c).flatMap(actual => port._operation_c(Some(core), actual, Some(result))))

  private def _native_completion_c(storage: WorkflowComponentStorage) = storage.bindCompletionC(completionOperation,
    M.inputCodec, M.resultCodec, closingType, (_, _) => Consequence.success(Vector.empty))
  private def _continuation_id(source: Source): ContinuationIdentity =
    ContinuationIdentity(RepositorySyncRepairScopeCorrection.originalIdentity(source) +
      source.correction.fold("")(saved => ":scope:" + saved.revision.value))
  private def _namespace(source: Source): String = "repair-" + source.basis.next.revision.value
}
