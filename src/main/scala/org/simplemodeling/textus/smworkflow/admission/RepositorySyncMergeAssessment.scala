package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as V

/** Selected merge policy over actual managed validation and pending paths.
  * An admission is neither a semantic review verdict nor Git effect authority.
  * @since   Oct. 24, 2026
  *  version Oct. 28, 2026
  *  version Nov. 29, 2026
  * @version Dec.  3, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncMergeAssessment {
  val projectScalaLint = "required-for-scala"
  final case class Policy(detailedReview: String, scalaLint: String, carLint: String,
    lintReason: String, contractPaths: Vector[String], repairLimit: Int = 3) {
    def requiresLint(changedPaths: Vector[String]): Boolean = scalaLint == "required" ||
      (scalaLint == projectScalaLint && changedPaths.exists(_.endsWith(".scala")))
  }
  final case class Result(policy: Policy, sourceRevision: String, branch: String,
    reason: String, overlappingPaths: Vector[String], contractPaths: Vector[String],
    conflictResolution: Boolean, triageReference: Option[ContextReference] = None)
  given Encoder[ContextReference] = deriveEncoder
  given Decoder[ContextReference] = deriveDecoder
  given Encoder[Policy] = deriveEncoder
  private val policyDecoder: Decoder[Policy] = deriveDecoder
  given Decoder[Policy] = Decoder.instance(c => policyDecoder.decodeJson(
    if (c.downField("repairLimit").focus.isEmpty)
      c.value.mapObject(_.add("repairLimit", io.circe.Json.fromInt(3))) else c.value))
  given Encoder[Result] = deriveEncoder
  given Decoder[Result] = deriveDecoder

  def validateC(policy: Policy): Consequence[Unit] =
    if (policy != null && Set("required", "conditional")(policy.detailedReview) &&
        Set("required", projectScalaLint, "not-applicable")(policy.scalaLint) &&
        Set("off", "not-applicable")(policy.carLint) && policy.lintReason != null &&
        policy.lintReason.trim.nonEmpty &&
        policy.contractPaths != null && policy.contractPaths.size <= 128 &&
        policy.contractPaths.distinct == policy.contractPaths &&
        policy.contractPaths.forall(RepositorySyncNativeConflictInput.relative) &&
        policy.repairLimit >= 0 && policy.repairLimit <= 64) Consequence.unit
    else N.invalid("merge assessment policy is incomplete or contradictory")

  /** The pending-index paths relative to both parents identify actual overlap.
    * No baseline build or semantic-clean conclusion is inferred from them.
    */
  def captureC(store: N.Store, source: N.Stage, policy: Policy): Consequence[Result] =
    _capture_c(store, source, _effective_policy(store, policy))

  private def _effective_policy(store: N.Store, policy: Policy): Policy =
    if (policy != null && store.original.fixCheckSuppressed.contains(true)) V.withoutFixCheckAssessment(policy) else policy

  private def _capture_c(store: N.Store, source: N.Stage, policy: Policy): Consequence[Result] = for {
    _ <- validateC(policy)
    state <- source.payload.validation.map(Consequence.success)
      .getOrElse(N.invalid("merge assessment requires actual validation"))
    _ <- if (source.payload.stage == "MergeValidated" && source.payload.mergeHead.nonEmpty &&
        source.payload.indexTree.nonEmpty && state.receipts.size == state.selected.size + 2 &&
        V.successful(state.receipts, merge = true, selected = state.selected)) Consequence.unit
      else N.invalid("merge assessment requires complete successful merge checks")
    _ <- V.preconditionsC(store, source)
    deferred <- RepositorySyncMergeCheckContinuation.deferredCheck(source.payload.mergeCheckContinuation) match {
      case None => Consequence.success(Option.empty[V.Check])
      case Some(check) => for {
        candidate <- store.currentMergeCandidateC(source.record)
        _ <- if (candidate.pending.payload.mergeCheckContinuation == source.payload.mergeCheckContinuation &&
            source.payload.mergeCheckContinuation.exists(direction =>
              source.payload.indexTree.contains(direction.target.indexTree) &&
                state.selected == RepositorySyncMergeCheckContinuation.remainingChecks(direction))) Consequence.unit
          else N.invalid("Merge assessment crosses the admitted FixCheck deferral")
      } yield Some(check)
    }
    _ <- if (!store.declaration.runtimeCleanSync) Consequence.unit else for {
      actual <- {
        val hostpolicy = store.declaration.documentInputs
        val selectedpolicy = source.payload.reviewInputs.fold(hostpolicy)(_.assessmentPolicy(hostpolicy))
        RepositorySyncDocumentInputs.captureC(store, source, selectedpolicy)
      }
      _ <- if (state.inputs.exists(_.applicableTo(actual)) &&
          (actual.documentOnly || state.impact.exists(_.checks.filterNot(deferred.contains) == state.selected))) Consequence.unit
        else N.invalid("merge assessment has no applicable retained input/impact observation")
    } yield ()
    local <- GitObjectId.parseC(source.payload.before.head)
    remote <- GitObjectId.parseC(source.payload.mergeHead.get)
    localPaths <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.PendingPaths(local)).flatMap(_.valueC)
    remotePaths <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.PendingPaths(remote)).flatMap(_.valueC)
    _ <- V.preconditionsC(store, source)
    overlap = (localPaths.map(_.value).toSet intersect remotePaths.map(_.value).toSet).toVector.sorted
    changed = (localPaths ++ remotePaths).map(_.value).distinct.sorted
    _ <- if (!policy.requiresLint(changed) || deferred.nonEmpty || state.impact.exists(_.lintScope.contains(Vector.empty)) ||
        state.selected.exists(_.kind == WorkflowSbtValidation.Kind.FixCheck))
      Consequence.unit else N.invalid("required merge lint has no selected actual fix-check result")
    contracts = changed.filter(path => policy.contractPaths.exists(prefix => path == prefix || path.startsWith(prefix + "/")))
    resolved = source.record.history.exists(_.currentProgression.exists(p =>
      Set("sync.MergeConflicted", "sync.MaterializingConflict", "sync.MergeResolutionAdmitted")(p.value)))
    reviewRepair = source.payload.repairContext.nonEmpty
    submodules = state.inputs.exists(_.submoduleChanges)
    skipped = state.impact.flatMap(_.skippedInputs).getOrElse(Vector.empty)
    uncertain = state.inputs.exists(i => i.binaryPaths.nonEmpty || i.unknownPaths.exists(path =>
      !skipped.contains(path) || !i.ordinaryUnknownPaths.exists(_.contains(path))))
    commentParent = state.impact.filter(impact => impact.checks == state.selected &&
      RepositorySyncProgramImpact.retainedCommentChecks(impact)).flatMap(_.commentParent)
      .filter(proof => RepositorySyncProgramImpact.validCommentParent(proof) &&
        (proof.tip == source.payload.before.head || source.payload.mergeHead.contains(proof.tip)))
    branch = if (policy.detailedReview == "required" || reviewRepair || submodules) "detailed-review"
      else if (commentParent.nonEmpty) "admit"
      else if (resolved) "detailed-review"
      else if (overlap.nonEmpty || contracts.nonEmpty || uncertain) "semantic-uncertainty" else "admit"
    reason = if (policy.detailedReview == "required") "Selected policy requires independent detailed review"
      else if (branch == "admit" && commentParent.nonEmpty)
        "Successful structural checks; only ordinary Scala comments differ from the one verified parent " + commentParent.get.tip
      else if (resolved) "Conflict resolution retains independent detailed review"
      else if (reviewRepair) "Original review findings and the affected repair delta require independent detailed re-review"
      else if (submodules) "Changed submodule references or configuration require independent detailed review"
      else if (branch == "semantic-uncertainty") "Actual parent overlap, selected contract paths or binary document inputs require scoped semantic judgment"
      else if (state.impact.exists(_.skippedAll)) "Actual structural checks passed; no product check ran or passed for these inputs"
      else "Remaining selected checks passed without unresolved merge interaction; no semantic Action selected"
    applicability = state.impact.map(impact => "; " + impact.reason +
      "; reused native checks=" + impact.reused.map(r => r.check + " from " + r.validation).mkString(",") +
      "; applicable original review context=" + impact.reused.flatMap(_.review).distinct.mkString(",") +
      "; passing validation is not semantic review acceptance").getOrElse(state.inputs.map(inputs =>
      "; no changed declared consumed input invalidates prior applicable program evidence; no new program PASS is claimed. Document classification: " + inputs.reason).getOrElse(""))
  } yield Result(policy, source.record.revision.value.toString, branch,
    reason + applicability + RepositorySyncMergeCheckContinuation.deferredMessage(source.payload.mergeCheckContinuation),
    overlap, contracts, resolved)

  def admitC(store: N.Store, source: N.Stage, validation: V.Policy, namespace: String): Consequence[N.Stage] = for {
    configured <- validation.assessment.map(Consequence.success)
      .getOrElse(N.invalid("merge admission has no explicitly selected assessment policy"))
    policy = _effective_policy(store, configured)
    retained <- store.loadC(N.candidateKey(namespace, "merge-admitted"))
    admitted <- retained match {
      case Some(saved) if saved.payload.reviewInputs.nonEmpty => for {
        candidate <- store.currentMergeCandidateC(saved.record)
        _ <- if (candidate.namespace == namespace &&
            source.payload.indexTree == candidate.pending.payload.indexTree &&
            source.payload.mergeHead == candidate.pending.payload.mergeHead &&
            source.payload.before == candidate.pending.payload.before) Consequence.unit
          else N.invalid("retained examined review admission crosses the original candidate")
        revised <- RepositorySyncReviewInputContinuation.latestValidatedC(store, saved.record, candidate)
        checked <- revised.map(Consequence.success)
          .getOrElse(N.invalid("retained examined review admission has no revised validation"))
        actual <- RepositorySyncReviewInputContinuation.admitExaminedC(store, saved.record, checked, validation)
        _ <- if (actual.contains(saved)) Consequence.unit
          else N.invalid("retained examined review admission is no longer applicable")
      } yield saved
      case Some(saved) => for {
        assessment <- saved.payload.assessment.map(Consequence.success)
          .getOrElse(N.invalid("retained merge admission has no actual assessment"))
        _ <- if (saved.payload.stage == "MergeAdmitted" && assessment.branch == "admit" &&
            assessment.sourceRevision == source.record.revision.value.toString && assessment.policy == policy &&
            saved.payload.indexTree == source.payload.indexTree && saved.payload.mergeHead == source.payload.mergeHead &&
            saved.payload.before.head == source.payload.before.head && saved.payload.validation == source.payload.validation)
          Consequence.unit else N.invalid("retained merge admission crosses its selected source or policy")
        _ <- V.preconditionsC(store, saved)
      } yield saved
      case None => for {
        assessment <- captureC(store, source, policy)
        selected <- if (assessment.branch != "admit") Consequence.success(source.copy(payload =
          source.payload.copy(assessment = Some(assessment)))) else for {
          saved <- store.saveC(N.candidateKey(namespace, "merge-admitted"), "native-merge-admitted", source.record,
            source.payload.copy(stage = "MergeAdmitted", assessment = Some(assessment)))
          _ <- store.acknowledgeC("merge-admitted")
        } yield saved
      } yield selected
    }
  } yield admitted

  private[admission] def examinedUnregisteredApplicable(state: V.State, policy: V.Policy): Boolean =
    policy.skipUnregistered && policy.dependencyInputs.isEmpty && V.applies(state, policy) &&
      state.impact.exists(retained => state.inputs.exists { inputs =>
        val skipped = V.applicableProgram(policy, inputs).skipped
        val explicitlyRequired = policy.impact.flatMap(_.postReviewValidation)
          .exists(binding => binding.obligations.exists(inputs.unknownPaths.contains))
        !explicitlyRequired && skipped.nonEmpty && retained.skippedInputs.contains(skipped) &&
          inputs.binaryPaths.isEmpty && !inputs.submoduleChanges &&
          inputs.unknownPaths.forall(path => inputs.ordinaryUnknownPaths.exists(_.contains(path)) && skipped.contains(path)) &&
          V.setupReason(policy, inputs).isEmpty
      })

  private[admission] def admitExaminedUnregisteredC(store: N.Store, source: N.Stage,
    from: org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord,
    validation: V.Policy, namespace: String, reference: ContextReference): Consequence[N.Stage] = for {
    _ <- if (store.declaration.runtimeCleanSync) Consequence.unit
      else N.invalid("examined unregistered inputs require the native clean synchronization policy")
    policy <- validation.assessment.map(Consequence.success)
      .getOrElse(N.invalid("examined merge admission requires its selected assessment policy"))
    assessment <- captureC(store, source, policy)
    payload = source.payload.copy(stage = "MergeAdmitted", assessment = Some(assessment.copy(branch = "admit",
      reason = "Retained independent review examined every changed path and both parent diffs. " +
        (if (source.payload.validation.exists(_.selected.nonEmpty))
          "Applicable successful product checks are retained; unregistered inputs remain recorded as skipped."
        else "No registered product check was applicable; skipped inputs remain recorded."),
      triageReference = Some(reference))))
    saved <- store.saveC(N.candidateKey(namespace, "merge-admitted"), "native-merge-admitted", from, payload)
  } yield saved

  def admitTriagedC(store: N.Store, source: N.Stage, from: org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord,
    policy: Policy, namespace: String, reference: ContextReference): Consequence[N.Stage] = for {
    assessment <- captureC(store, source, policy)
    _ <- if (assessment.branch == "semantic-uncertainty" && reference != null && reference.identity.trim.nonEmpty && reference.revision.trim.nonEmpty &&
        from.currentProgression.exists(_.value == "sync.MergeTriageClean")) Consequence.unit
      else N.invalid("triage cannot waive required independent review or missing checks")
    retained <- store.loadC(N.candidateKey(namespace, "merge-admitted"))
    payload = source.payload.copy(stage = "MergeAdmitted", assessment = Some(assessment.copy(branch = "admit",
      reason = "Actual independent triage CLEAN resolved the selected merge uncertainty", triageReference = Some(reference))))
    saved <- retained match {
      case Some(value) if value.payload == payload => Consequence.success(value)
      case Some(_) => N.invalid("retained triaged admission crosses its source")
      case None => store.saveC(N.candidateKey(namespace, "merge-admitted"), "native-merge-admitted", from, payload)
    }
  } yield saved
}
