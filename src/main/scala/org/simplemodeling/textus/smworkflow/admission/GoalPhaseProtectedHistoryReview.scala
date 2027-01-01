package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeCandidateBoundary as B
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeMergeValidation as R
import StandaloneFixExecution as S
import WorkflowManagedProcessExecution as E
import WorkflowSbtValidation.{Kind, Outcome}
import StandaloneFixExecution.given

/** Qualification of an immutable protected history gap by an independent native
  * review of the actual committed source. Earlier Step receipts remain unchanged.
  * @since   Dec. 27, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseProtectedHistoryReview {
  val describeOperation = "describeGoalPhaseProtectedHistoryReview"
  val adoptionOperation = "adoptGoalPhaseProtectedHistoryReview"
  val cause = "protected-history-review-adopted"
  private val _checks = Vector("compile", "test-only")
  private val _conditions = Vector(
    "Review the exact protected first-parent effects against the previously accepted Step contracts and retained results.",
    "Check the selected Phase documents for changes in obligations and distinguish progress text from accepted requirements.",
    "Verify the reviewed paths and checks belong to the exact committed candidate. Report missing evidence or concrete integration regressions.")

  final case class Compatibility(priorReviewSession: String, priorReviewRevision: Long,
    candidate: O.Snapshot, paths: Vector[String]) derives Codec.AsObject {
    def testOnly: Boolean = paths.forall(_.startsWith("src/test/"))
  }

  final case class PriorChecks(checks: Vector[GoalPhaseNativeValidation.Check], programs: Vector[Option[String]])

  def compatibilityC(input: V.GoalPhaseProtectedHistoryCompatibilityInput): Consequence[Compatibility] = for {
    revision <- input.priorReviewRevision.toLongOption.filter(value => value > 0 && value.toString == input.priorReviewRevision)
      .map(Consequence.success).getOrElse(F.invalid("Compatibility requires the exact positive prior review revision"))
    value = Compatibility(input.priorReviewSessionId, revision, O.Snapshot(input.successorHead, input.successorTree),
      input.paths.toVector)
    _ <- if (_valid_compatibility(value)) Consequence.unit
      else F.invalid("Compatibility requires a prior review Session, canonical successor IDs and 1 to 32 distinct literal relative paths")
  } yield value

  final case class Target(session: String, revision: Long, participant: String, root: String, branch: String,
    plan: O.Plan, step: String, candidate: O.Snapshot, paths: Vector[String], effects: Vector[Json],
    compatibility: Option[Compatibility] = None) {
    def reference: ContextReference = ContextReference(s"$session:protected-history:$revision", "1")
    def successorReference: Option[ContextReference] = compatibility.map { value =>
      ContextReference(s"${reference.identity}:compatibility:${value.priorReviewSession}:${value.priorReviewRevision}:" +
        s"${value.candidate.head}:${value.candidate.tree}", "1")
    }
    def reviewReference: ContextReference = successorReference.getOrElse(reference)
    def reviewRequestIdentity: String = successorReference.fold(s"${reference.identity}:${candidate.head}")(_.identity)
    def reviewSourceReferences: Vector[ContextReference] = Vector(reference) ++ successorReference.toVector
    def reviewCandidate: O.Snapshot = compatibility.fold(candidate)(_.candidate)
    def reviewPaths: Vector[String] = paths ++ compatibility.toVector.flatMap(_.paths)
    def reviewChecks: Vector[String] = if (compatibility.exists(_.testOnly)) Vector("test-only") else _checks
    def reviewKind: String = if (compatibility.nonEmpty) S.compatibilityReviewKind else "code"
    def reviewConditions: Vector[String] = _conditions ++ compatibility.map(_ =>
      "Assess the exact compatibility delta separately on the reviewed successor. Confirm whether it changes the applicability of the original protected effects or their evidence. Report any changed applicability or integration regression.")
    def launchBinding(prior: Option[PriorChecks]): Option[S.CompatibilityReview] = for {
      value <- compatibility
      proof <- prior
    } yield S.CompatibilityReview(value.candidate.head, value.candidate.tree, proof.checks.zip(proof.programs)
      .collect { case (check, program) if reviewChecks.contains(check.identity) =>
        S.CompatibilityCheck(check.identity, check.workspaceIdentity, program, check.testOnlySuites.toVector.flatMap(_.classes))
      })

    def objective: String =
      s"Independently review protected Git history for GoalPhase $session, Step $step, on immutable source ${candidate.head}." +
        compatibility.fold("") { value =>
          s" The original candidate is ${candidate.head}/${candidate.tree}. Review its actual protected first-parent effects: " +
            effects.asJson.noSpaces + s". On the separate compatibility successor ${value.candidate.head}/${value.candidate.tree}, " +
            s"review only the named compatibility delta ${value.paths.asJson.noSpaces} and determine its applicability to that original evidence."
        }
    def input(prior: Option[PriorChecks]): Json = {
      val base = Json.obj(
        "repositoryIdentity" -> plan.repository.asJson,
        "requestIdentity" -> reviewRequestIdentity.asJson,
        "objective" -> objective.asJson,
        "ownedPaths" -> reviewPaths.asJson,
        "checks" -> reviewChecks.asJson,
        "conditions" -> reviewConditions.asJson,
        "sourceReferences" -> reviewSourceReferences.map(value => Json.obj(
          "identity" -> value.identity.asJson, "revision" -> value.revision.asJson)).asJson,
        "reviewRequired" -> true.asJson,
        "kind" -> reviewKind.asJson,
        "scalaLint" -> "off".asJson,
        "repairLimit" -> 1.asJson)
      launchBinding(prior).fold(base)(binding => base.mapObject(_.add("compatibilityReview", binding.asJson)))
    }
  }
  object Target {
    given Encoder.AsObject[Target] = deriveEncoder[Target].mapJsonObject(fields =>
      if (fields("compatibility").contains(Json.Null)) fields.remove("compatibility") else fields)
    given Decoder[Target] = deriveDecoder
  }

  final case class Qualification(target: Target, reviewSession: String, reviewRevision: Long,
    resultIdentity: String, resultRevision: String) derives Codec.AsObject

  private[admission] val codec = new WorkflowResultJsonV1.PayloadCodec[Qualification] {
    val typeIdentity = "GoalPhaseProtectedHistoryReviewQualification"
    def encode(value: Qualification): Json = value.asJson
    def decode(value: Json): Either[String, Qualification] =
      value.as[Qualification].left.map(_.message).flatMap { decoded =>
        // A legacy resultDigest is an unused field. Read the admitted native references.
        Either.cond(decoded.target.effects.nonEmpty && decoded.target.paths.nonEmpty &&
          decoded.target.compatibility.forall(value => _valid_compatibility(value) &&
            value.priorReviewSession != decoded.target.session && value.priorReviewSession != decoded.reviewSession &&
            value.candidate.head != decoded.target.candidate.head && value.candidate.tree != decoded.target.candidate.tree) &&
          _text(decoded.reviewSession) && decoded.reviewRevision > 0 && _text(decoded.resultIdentity) &&
          _text(decoded.resultRevision), decoded,
          "Invalid protected history review qualification")
      }
  }

  private def _text(value: String): Boolean =
    value != null && value.nonEmpty && value == value.trim && !value.exists(_.isControl)

  private def _valid_compatibility(value: Compatibility): Boolean =
    _text(value.priorReviewSession) && value.priorReviewRevision > 0 &&
      GitObjectId.parseC(value.candidate.head).toOption.exists(_.value == value.candidate.head) &&
      GitObjectId.parseC(value.candidate.tree).toOption.exists(_.value == value.candidate.tree) &&
      _valid_fixture_paths(value.paths)

  private def _valid_fixture_paths(paths: Vector[String]): Boolean =
    paths != null && paths.nonEmpty && paths.size <= 32 && paths.distinct == paths &&
      paths.forall(path => _text(path) && GoalPhasePurposeRepair.path(path))

  def effect(value: GoalPhaseRepairPlanningContinuation.ProtectedSourceChange): Json = Json.obj(
    "closing" -> value.closing.asJson, "parent" -> value.parent.asJson,
    "commit" -> Json.obj("identity" -> value.commit.identity.asJson, "tree" -> value.commit.tree.asJson,
      "parents" -> value.commit.parents.asJson),
    "files" -> value.files.sortBy(_.path.value).map(file => Json.obj("path" -> file.path.value.asJson,
      "status" -> file.status.asJson, "oldMode" -> file.oldMode.asJson, "newMode" -> file.newMode.asJson,
      "oldBlob" -> file.oldBlob.map(_.value).asJson, "newBlob" -> file.newBlob.map(_.value).asJson)).asJson)

  def outstanding(effects: Vector[GoalPhaseRepairPlanningContinuation.ProtectedSourceChange], plan: O.Plan,
    qualifications: Vector[Qualification]): Vector[GoalPhaseRepairPlanningContinuation.ProtectedSourceChange] = {
    val reviewed = qualifications.filter(proof => appliesToPlan(proof.target, plan)).flatMap(_.target.effects).toSet
    effects.filterNot(change => reviewed(effect(change)))
  }

  private[admission] def appliesToPlan(target: Target, plan: O.Plan): Boolean =
    target.plan == plan || O.currentInventoryPathsC(target.plan, plan, target.step).isSuccess

  final case class QualifiedStepBase(snapshot: O.Snapshot, fixturePaths: Vector[String]) derives Codec.AsObject {
    def valid: Boolean = O.validSnapshot(snapshot) && _valid_fixture_paths(fixturePaths)
    def disjointPaths(paths: Vector[String]): Boolean = paths.forall(_outside_fixtures)
    def fixturesUnchanged(dirty: Vector[G.DirtyPath]): Boolean = !dirty.exists(row =>
      !_outside_fixtures(row.path) || row.renamedFrom.exists(path => !_outside_fixtures(path)))
    private def _outside_fixtures(path: String): Boolean =
      !fixturePaths.exists(fixture => B.covers(fixture, path) || B.covers(path, fixture))
  }

  /** Constructed only from the compatibility target recovered by the native owner. */
  final class StepSource private[GoalPhaseProtectedHistoryReview] (val qualified: QualifiedStepBase,
    val root: String, val branch: String, val ownedPaths: Vector[String], val registeredPaths: Vector[String]) {
    def pathsAllowed(paths: Vector[String]): Boolean =
      B.pathsOwned(paths, ownedPaths) && B.pathsOwned(paths, registeredPaths) && qualified.disjointPaths(paths)

    def continuationC(core: ActionCall.Core, actual: G.Observed): Consequence[Option[O.CandidateContinuation]] = for {
      _ <- if (actual.branch == branch && qualified.fixturesUnchanged(actual.dirty)) Consequence.unit
        else F.invalid("Protected history compatibility requires its qualified branch and unchanged fixture paths")
      proof <- B.continuationC(core, qualified.snapshot, actual)
      _ <- proof.fold(Consequence.unit) { selected => for {
        _ <- if (O.protectedStepContinuationValid(qualified.snapshot, selected)) Consequence.unit
          else F.invalid("Protected history compatibility requires a linear Step checkpoint after the qualified successor commit")
        _ <- if (actual.dirty.exists(row => row.index != '!' && B.touches(row, ownedPaths)) &&
            B.stepChangesWithinSelection(actual.dirty, ownedPaths, registeredPaths)) Consequence.unit
          else F.invalid("Protected history compatibility requires pending Step work within the registered paths after its qualified successor commit")
        _ <- selected.lineage.zip(selected.lineage.drop(1)).foldLeft(Consequence.unit) {
          case (prior, (next, previous)) => for {
            _ <- prior
            before <- GitObjectId.parseC(previous.tree)
            after <- GitObjectId.parseC(next.tree)
            changes <- E.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
            paths = changes.map(_.path.value)
            _ <- if (paths.nonEmpty && pathsAllowed(paths)) Consequence.unit
              else F.invalid("Protected history compatibility checkpoint has empty, unowned or qualified fixture changes after the qualified successor commit")
          } yield ()
        }
      } yield () }
    } yield proof

  }

  def stepSourceC(target: Target, session: F.Session, controller: O.State, d: F.Declaration): Consequence[StepSource] =
    (target.compatibility, controller.plan.steps.lift(controller.cursor)) match {
      case (Some(compatibility), Some(step)) if target.session == session.current.identity.value &&
          target.participant == session.participantIdentity && target.step == step.identity &&
          target.root == d.target.root.toString && target.branch == d.target.localBranch &&
          appliesToPlan(target, controller.plan) =>
        Consequence.success(new StepSource(QualifiedStepBase(compatibility.candidate, compatibility.paths),
          target.root, target.branch, step.ownedPaths, d.candidatePaths))
      case _ => F.invalid("Protected history compatibility no longer binds the active Step Plan, repository or participant")
    }

  def describe(target: Target, prior: Option[PriorChecks]): V.GoalPhaseProtectedHistoryReviewDescriptionResult =
    V.GoalPhaseProtectedHistoryReviewDescriptionResult(target.session,
      GoalPhaseNativeMetadata.record(target.asJson), target.input(prior).noSpaces)

  /** Load the actual completed StandaloneFix result from the component's
    * native storage. A caller-supplied result, exit code, or report is insufficient.
    */
  def evidenceC(d: F.Declaration, target: Target, reviewSession: String,
    core: ActionCall.Core, priorChecks: Option[PriorChecks] = None): Consequence[Qualification] = for {
    _ <- if (_text(reviewSession) && reviewSession != target.session &&
        target.compatibility.forall(_.priorReviewSession != reviewSession)) Consequence.unit
      else F.invalid("Protected history review requires a distinct native StandaloneFix Session")
    definition <- StandaloneFixRuntimeCatalog.loadC()
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(reviewSession))
    selected = core.copy(executionContext = context)
    native = StandaloneFixNativeRun
    storage <- native.storageC(native.host(d), definition, selected)
    instances <- storage.bindInstancesC()(using context)
    record <- instances.loadC(InstanceIdentity(reviewSession))(using context).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("Protected history review Session does not exist")))
    _ <- if (record.definition == definition && record.lifecycle == Lifecycle.Completed &&
        record.currentProgression.isEmpty && record.suspension.isEmpty &&
        record.causation.value == s"standalone-state:${record.revision.value}") Consequence.unit
      else F.invalid("Protected history review must be the actual completed native review")
    payload <- native.loadPayloadC(storage, reviewSession, record.revision.value, selected)
    result <- qualifyC(target, reviewSession, record.revision.value, payload, priorChecks)
  } yield result

  def priorEvidenceC(d: F.Declaration, target: Target, choice: Compatibility, core: ActionCall.Core):
    Consequence[PriorChecks] = for {
    _ <- if (choice.priorReviewSession != target.session) Consequence.unit
      else F.invalid("Compatibility requires a distinct prior review Session")
    definition <- StandaloneFixRuntimeCatalog.loadC()
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(choice.priorReviewSession))
    selected = core.copy(executionContext = context)
    native = StandaloneFixNativeRun
    storage <- native.storageC(native.host(d), definition, selected)
    instances <- storage.bindInstancesC()(using context)
    record <- instances.loadC(InstanceIdentity(choice.priorReviewSession))(using context).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("Compatibility prior review Session does not exist")))
    _ <- if (record.definition == definition && record.revision.value == choice.priorReviewRevision &&
        record.lifecycle == Lifecycle.Active && record.suspension.isEmpty &&
        record.currentProgression.contains(ProgressionReference("fix.Running")) &&
        record.causation.value == s"standalone-state:${record.revision.value}") Consequence.unit
      else F.invalid("Compatibility requires the exact current unsuspended prior StandaloneFix Human frontier")
    checkpoint <- native.loadCheckpointC(storage, choice.priorReviewSession, choice.priorReviewRevision, selected)
    _ <- _prior_scope_c(target, checkpoint)
    payload <- if (checkpoint.state.receipts.exists(receipt =>
        receipt.externalCapture.nonEmpty && receipt.processObservation.isEmpty))
      native.loadPayloadC(storage, choice.priorReviewSession, choice.priorReviewRevision, selected)
      else Consequence.success(checkpoint)
    result <- priorQualificationC(target, choice.priorReviewSession, choice.priorReviewRevision, payload)
  } yield result

  private def _prior_scope_c(target: Target, payload: BoundedWorkRuntime.Payload): Consequence[Unit] = {
    val state = payload.state
    if (state.stage == "Human" && _compatibility_scope(target.copy(compatibility = None), payload) &&
        _selected_checks(state, _checks) && state.receipts.map(_.identity) == _checks)
      Consequence.unit
    else F.invalid("Compatibility prior review crosses the historical clean candidate, participant, source scope or selected checks")
  }

  private[admission] def priorQualificationC(target: Target, reviewSession: String, reviewRevision: Long,
    payload: BoundedWorkRuntime.Payload): Consequence[PriorChecks] = for {
    _ <- _prior_scope_c(target, payload)
    state = payload.state
    compile = state.receipts(0)
    test = state.receipts(1)
    _ <- if (state.selected(1).testOnlySuites.nonEmpty) Consequence.unit
      else F.invalid("Compatibility requires the exact TestOnly suite selection from the historical review")
    _ <- if (state.selected.zip(state.receipts).forall { (check, receipt) =>
          _bound_receipt(target.candidate, reviewSession, reviewRevision, check, receipt)
        } && R.productSuccessful(compile, state.selected(0).repositoryCheck) &&
        _terminal_test_failure(test, state.selected(1))) Consequence.unit
      else F.invalid("Compatibility requires a successful Compile and complete unsuccessful TestOnly on the historical candidate")
  } yield PriorChecks(state.selected, state.receipts.map(_.sbtProgram))

  private[admission] def qualifyC(target: Target, reviewSession: String, reviewRevision: Long,
    payload: BoundedWorkRuntime.Payload, priorChecks: Option[PriorChecks] = None): Consequence[Qualification] = {
    val state = payload.state
    val selected = state.input
    for {
      _ <- if (target.compatibility.isEmpty && payload.root == target.root && payload.branch == target.branch &&
          state.participant == target.participant && state.stage == "Accepted" &&
          selected.repositoryIdentity == target.plan.repository && selected.ownedPaths.toSet == target.paths.toSet &&
          selected.sourceReferences.contains(target.reference) && state.selected.map(_.identity).toSet == _checks.toSet)
        Consequence.unit
      else if (target.compatibility.nonEmpty && state.stage == "Accepted" &&
          _compatibility_scope(target, payload) && _selected_checks(state, target.reviewChecks) &&
          target.launchBinding(priorChecks).exists(selected.compatibilityReview.contains) &&
          state.priorReviewCandidate.exists(_clean_candidate(_, target.reviewCandidate)) &&
          _compatible_checks(target, reviewSession, reviewRevision, state, priorChecks)) Consequence.unit
      else F.invalid("Standalone review does not bind the protected history scope, checks and participant")
      _ <- if (state.priorReviewCandidate.exists(candidate => candidate.head == target.reviewCandidate.head &&
          candidate.tree == target.reviewCandidate.tree) && state.priorReview.exists(review =>
          review.outcome == "accept" && review.findings.isEmpty && review.unresolvedQuestions.isEmpty &&
          target.reviewConditions.toSet.subsetOf(review.conditions.filter(_.satisfied).map(_.identity).toSet))) Consequence.unit
        else F.invalid("Protected history review must accept the required conditions on the selected committed candidate")
      _ <- WorkflowRepairAssessment.checksC(target.reviewKind, state.effectiveScalaLint, state.selected, state.receipts)
      reference <- state.reviewReference.map(Consequence.success)
        .getOrElse(F.invalid("Protected history review has no admitted semantic result reference"))
    } yield Qualification(target, reviewSession, reviewRevision, reference.identity, reference.revision)
  }

  private def _compatibility_scope(target: Target, payload: BoundedWorkRuntime.Payload): Boolean = {
    val state = payload.state
    val input = state.input
    payload.root == target.root && payload.branch == target.branch && payload.baseHead == target.reviewCandidate.head &&
      state.participant == target.participant && input.repositoryIdentity == target.plan.repository &&
      (input.requestIdentity == target.reviewRequestIdentity ||
        (target.compatibility.isEmpty && input.requestIdentity == target.reference.identity)) &&
      input.sourceReferences == target.reviewSourceReferences &&
      target.compatibility.forall(_ => input.objective == target.objective) &&
      (target.compatibility.nonEmpty || input.compatibilityReview.isEmpty) &&
      input.ownedPaths == target.reviewPaths && input.checks == target.reviewChecks && input.conditions == target.reviewConditions &&
      input.reviewRequired && input.kind == target.reviewKind && input.scalaLint == "off" && input.task.isEmpty &&
      input.delegation.isEmpty && input.reviewOrigin.isEmpty && input.commitSelection.isEmpty && input.requirementAdoption.isEmpty &&
      state.pendingCheck.isEmpty && state.validationExecutionError.isEmpty && state.fixCheckSuppressedChecks.isEmpty &&
      payload.validationSbtIntent.isEmpty && payload.validationCaptureReservation.isEmpty &&
      payload.unrelated.forall(_.isEmpty) && state.candidate.exists(_clean_candidate(_, target.reviewCandidate))
  }

  private def _clean_candidate(candidate: S.Candidate, expected: O.Snapshot): Boolean =
    candidate.head == expected.head && candidate.tree == expected.tree && candidate.paths.isEmpty && candidate.diff.isEmpty

  private def _selected_checks(state: S.State, names: Vector[String]): Boolean =
    state.selected.map(_.identity) == names && state.selected.forall(check =>
      check.scopeValid && check.sbtKind.contains(if (check.identity == "compile") Kind.Compile else Kind.TestOnly))

  private def _compatible_checks(target: Target, session: String, revision: Long, state: S.State,
    prior: Option[PriorChecks]): Boolean = prior.exists { proof =>
    state.receipts.map(_.identity) == target.reviewChecks && state.selected.zip(state.receipts).forall { (check, receipt) =>
      proof.checks.zip(proof.programs).exists { (old, program) =>
        check.identity == old.identity && check.sameExecutionAs(old) && program.forall(receipt.sbtProgram.contains)
      } && R.receiptMatches(receipt, check.repositoryCheck) &&
        _bound_receipt(target.reviewCandidate, session, revision, check, receipt)
    }
  }

  private def _bound_receipt(candidate: O.Snapshot, session: String, revision: Long,
    check: GoalPhaseNativeValidation.Check, receipt: R.Receipt): Boolean =
    receipt.managedSbt.forall { reference =>
      val intent = reference.intent
      val owner = intent.ownerContext
      owner.session.value == session && owner.step.isEmpty && owner.sourceRevision.value < revision &&
        owner.candidateHead.value == candidate.head && owner.candidateTree.value == candidate.tree &&
        owner.check == check.identity && intent.target.workspace.value == check.workspaceIdentity &&
        intent.target.testOnlySuites == check.testOnlySuites
    }

  private def _terminal_test_failure(receipt: R.Receipt, check: GoalPhaseNativeValidation.Check): Boolean =
    receipt.termination == "exited" &&
      (receipt.managedSbt.exists(reference => reference.stdoutComplete && reference.stderrComplete) ||
        receipt.processObservation.exists(process =>
          WorkflowSbtCapture.text(process.stdout).textStatus == "complete" &&
          WorkflowSbtCapture.text(process.stderr).textStatus == "complete")) &&
      R.receiptMatches(receipt, check.repositoryCheck) && R.storedProductOutputValid(receipt) && receipt.sbt.exists { facts =>
        facts.outcome match {
          case Outcome.Failed => receipt.exitCode.exists(_ != 0) ||
            receipt.exitCode.contains(0) && WorkflowSbtValidation.formalTestFailure(facts.reason)
          case Outcome.Unverified => receipt.exitCode.contains(0)
          case _ => false
        }
      }

  def saveC(session: F.Session, d: F.Declaration, value: Qualification, core: ActionCall.Core): Consequence[InstanceRecord] = for {
    from <- Consequence.success(session.current)
    _ <- if (from.revision.value == value.target.revision && from.currentProgression.contains(ProgressionReference("phase.Implementation")) &&
        domain.statemachine.GoalPhaseRunLifecycle.permits("Implementation", cause, "Implementation")) Consequence.unit
      else F.invalid("Protected history review crosses the active implementation frontier")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(from), from,
      from.revision, F.history(from, "phase.Implementation", cause), TypedValue(codec.typeIdentity, value)),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield saved.receipt.next

  def retainedC(session: F.Session, from: InstanceRecord,
    core: ActionCall.Core): Consequence[(InstanceRecord, Qualification)] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    saved <- adapter.loadRetainedC(_reference(from))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Protected history review is absent from native history")))
    next = saved.receipt.next
    value = saved.receipt.payload.value
    actual <- GoalPhaseNativeHistory.prefixC(session.current, next.revision)
    _ <- if (actual == next && saved.receipt.current == from && value.target.session == from.identity.value &&
        value.target.revision == from.revision.value &&
        value.target.participant == session.participantIdentity) Consequence.unit
      else F.invalid("Retained protected history review crosses its native frontier")
  } yield (next, value)

  private def _reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(s"${from.identity.value}:$cause:${from.revision.value}", "1")

  def operations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new Operation(false, port), new Operation(true, port))

  private final class Operation(adopt: Boolean, port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (adopt)
      SmWorkflowComponent.GoalPhaseServiceService.AdoptGoalPhaseProtectedHistoryReviewOperation
      else SmWorkflowComponent.GoalPhaseServiceService.DescribeGoalPhaseProtectedHistoryReviewOperation)

    def createOperationRequest(incoming: Request): Consequence[OperationRequest] =
      if (adopt) NativeWorkflowOperationInput.valueC[V.GoalPhaseProtectedHistoryReviewAdoptionInput](incoming, "input")
        .flatMap(input => _action_c(incoming, input.sessionId, Some(input.reviewSessionId), input.compatibility))
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseProtectedHistoryReviewDescriptionInput](incoming, "input")
        .flatMap(input => _action_c(incoming, input.sessionId, None, input.compatibility))

    private def _action_c(incoming: Request, session: String, review: Option[String],
      choice: Option[V.GoalPhaseProtectedHistoryCompatibilityInput]): Consequence[Action] =
      choice.fold(Consequence.success(Option.empty[Compatibility]))(compatibilityC(_).map(Some(_)))
        .map(selected => Action(incoming, port, session, review, selected))
  }

  private final case class Action(request: Request, port: GoalPhaseNativeWorkContinuation.Port,
    session: String, review: Option[String], compatibility: Option[Compatibility]) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
        selected = core.copy(executionContext = context)
        result <- review match {
          case None => port.describeProtectedHistoryReviewC(session, selected, compatibility)
            .map(NativeWorkflowOperationOutput.response(_))
          case Some(reviewSession) => port.adoptProtectedHistoryReviewC(session, reviewSession, selected, compatibility)
            .map(NativeWorkflowOperationOutput.response(_))
        }
      } yield result
    }
  }
}
