package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import GoalPhasePhaseMetrics.given
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction}
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.Property
import org.goldenport.record.RecordPresentable
import org.goldenport.convert.ValueReader
import org.simplemodeling.textus.smworkflow.value as V
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedFetch as Fetch
import RepositorySyncNativeConvergence as R
import RepositorySyncManagedGitObservation as G

/** Owning Phase calls the actually installed child Start/advance Operations.
  * Semantic work and Human questions keep the child's own completion routing.
  * Neither a pasted Terminal nor Phase review acceptance grants remote effects.
  * @since   Oct.  6, 2026
  *  version Oct. 29, 2026
  *  version Nov. 29, 2026
  * @version Dec.  2, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseNativeRepositoryClosure {
  final case class Input(instance: String, sourceRevision: String, plan: O.Plan,
    base: O.Snapshot, completed: Vector[O.ClosedStep], candidate: O.Snapshot,
    review: String, childInvocation: String, reviewedCandidate: Option[O.Snapshot] = None)
  object Input {
    given Encoder[Input] = deriveEncoder[Input].mapJson(_.mapObject(_.filter {
      case ("reviewedCandidate", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Input] = deriveDecoder
  }
  trait AuthorityPort {
    def isGrantedC(core: ActionCall.Core, input: Input): Consequence[Boolean]
  }
  final case class Installation(declaration: Fetch.Declaration, authority: AuthorityPort,
    validation: RepositorySyncNativeMergeValidation.Policy,
    convergence: R.AuthorityPort,
    conflicts: RepositorySyncNativeConflictInput.Policy = RepositorySyncNativeConflictInput.noSemanticPaths,
    review: Option[RepositorySyncNativeMergeReview.Installation] = None,
    humanConflict: Option[RepositorySyncHumanConflict.Installation] = None,
    repositoryContinuation: Option[RepositorySyncValidationContinuation.Installation] = None) {
    def validateC(d: F.Declaration): Consequence[Unit] = for {
      _ <- Fetch.validateDeclarationC(declaration)
      _ <- if (authority != null && convergence != null &&
          validation != null && conflicts != null && review != null && humanConflict != null &&
          declaration.configuration == d.configuration && declaration.target == d.target &&
          declaration.input.repositoryIdentity == d.input.repositoryIdentity &&
          declaration.instances == d.instances && declaration.continuations == d.continuations &&
          d.phaseValidationPolicy.nonEmpty) Consequence.unit
        else F.invalid("Phase repository closure host scope or paired storage is incomplete")
      _ <- validation.validateC
      _ <- conflicts.validateC
      _ <- review.fold(Consequence.unit)(_.validateC)
      _ <- humanConflict.fold(Consequence.unit)(_.validateC)
      _ <- if (repositoryContinuation != null) repositoryContinuation.fold(Consequence.unit)(_.validateC)
        else F.invalid("Repository continuation installation is absent")
    } yield ()
    def bindServiceC(params: ComponentCreate, acknowledge: String => Consequence[Unit]): Consequence[spec.ServiceDefinition] =
      RepositorySyncManagedServiceAssembly.bindC(params, declaration,
        nativeProgression = true, nativeAcknowledgement = acknowledge, conflictPolicy = conflicts,
        validationPolicy = Some(validation), nativeReview = review, convergence = Some(convergence), humanConflict = humanConflict,
        repositoryContinuation = repositoryContinuation)
  }
  final case class Payload(input: Input, childSessionId: String,
    result: Option[V.RepositorySyncNativeConvergenceResult], developmentOccurredAt: Option[String] = None,
    metrics: Option[GoalPhasePhaseMetrics.Summary] = None,
    temporarySources: Vector[DependencyDevelopmentDelivery.AcceptedTemporarySource] = Vector.empty)
  private[admission] val codec = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "GoalPhaseRepositoryClosureRecord"
    def encode(value: Payload): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.goal-phase-native-repository-closure.v3"),
      "payload" -> value.asJson.mapObject(fields => if (value.developmentOccurredAt.isEmpty)
        fields.remove("developmentOccurredAt") else fields).mapObject(fields =>
        if (value.metrics.isEmpty) fields.remove("metrics") else fields).mapObject(fields =>
        if (value.temporarySources.isEmpty) fields.remove("temporarySources") else fields))
    def decode(value: Json): Either[String, Payload] = for {
      wire <- Option(value).toRight("Phase repository closure is missing")
      schema <- wire.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(schema == "sm-workflow.goal-phase-native-repository-closure.v3", (), "Phase repository closure schema differs")
      raw <- wire.hcursor.get[Json]("payload").left.map(_.message)
      normalized = if (raw.hcursor.downField("temporarySources").succeeded) raw
        else raw.mapObject(_.add("temporarySources", Json.arr()))
      payload <- normalized.as[Payload].left.map(_.message)
      _ <- Either.cond(payload.developmentOccurredAt != null && payload.developmentOccurredAt.forall(at =>
        scala.util.Try(java.time.Instant.parse(at)).isSuccess), (), "Phase repository occurrence time is invalid")
    } yield payload
  }

  def inputC(from: InstanceRecord, controller: O.State): Consequence[Input] =
    if (controller.stage == O.Stage.PhaseClosing && controller.cursor == controller.plan.steps.size &&
        controller.completed.size == controller.plan.steps.size && controller.candidate.nonEmpty &&
        controller.reviewEvidence.nonEmpty && from.currentProgression.contains(ProgressionReference("phase.PhaseClosing")))
      Consequence.success(Input(from.identity.value, from.revision.value.toString, controller.plan, controller.base,
        controller.completed, controller.candidate.get, controller.reviewEvidence.get,
        from.identity.value + ":repository-closure:" + from.revision.value, controller.phaseReviewedCandidate))
    else F.invalid("repository closure requires actual whole-Phase checks and independent acceptance")

  def advanceC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, acknowledge: String => Consequence[Unit],
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    profiles: Vector[GoalPhaseOperatingProfiles.Capture] = Vector.empty,
    requests: Vector[GoalPhaseWorkComparison.NativeWork] = Vector.empty,
    retainedMetrics: Option[GoalPhasePhaseMetrics.Summary] = None,
    dependencyWorks: Vector[ManagedDevelopmentRuntime.CompletedDependencyWork] = Vector.empty): Consequence[V.GoalPhaseAdvanceResult] = for {
    installation <- d.repositoryClosure.map(Consequence.success).getOrElse(F.invalid("repository closure host is absent"))
    _ <- installation.validateC(d)
    input <- inputC(from, controller)
    _ <- GoalPhaseNativeFindingRecording.validatePathsC(recordingPaths, controller.plan, d.candidatePaths)
    management = (documentPolicy.toVector.flatMap(_.paths) ++ recordingPaths).distinct
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    store = new Store(adapter, session, d, core, from, input, acknowledge)
    complete <- store.loadC("closed")
    wire <- complete match {
      case Some(value) => store.terminalC(value)
      case None => for {
        prior <- store.loadC("intent")
        prepared <- prior match {
          case Some((record, payload)) => Consequence.success(Some((record, payload, false)))
          case None => for {
            authority <- installation.authority.isGrantedC(core, input)
            saved <- authority match {
              case false => Consequence.success(Option.empty[(InstanceRecord, Payload, Boolean)])
              case true => for {
                actual <- G.observeC(core)
                _ <- documentPolicy.fold(Consequence.unit)(_.validateC(controller.plan, d.candidatePaths))
                staged <- if (management.nonEmpty && input.candidate.tree != controller.candidateBase.tree) for {
                  tree <- G.indexTreeC(core)
                } yield actual.head == controller.candidateBase.head && actual.tree == controller.candidateBase.tree &&
                  tree == input.candidate.tree && actual.dirty.nonEmpty && actual.dirty.forall(p =>
                    !p.unmerged && p.worktree == ' ' && p.index != '?' && p.index != '!' &&
                    management.contains(p.path) && p.renamedFrom.forall(management.contains))
                else Consequence.success(actual.tree == input.candidate.tree && actual.dirty.isEmpty)
                _ <- if (actual.head == input.candidate.head && actual.branch == d.target.localBranch && staged) Consequence.unit
                  else F.invalid("accepted whole-Phase candidate changed before child Start")
                entered <- controller.acceptC(O.ClosureIntentSaved(input.candidate, store.intentIdentity))
                _ <- if (entered.stage == O.Stage.PhaseClosing && domain.statemachine.GoalPhaseRunLifecycle.permits(
                  "PhaseClosing", "phase-closure-intent-saved", "PhaseClosing")) Consequence.unit
                  else F.invalid("repository closure intent is absent from CML")
                identity = core.executionContext.idGeneration.opaqueId("sm-workflow-session")
                metrics = retainedMetrics.getOrElse(GoalPhasePhaseMetrics.withComparison(
                  GoalPhasePhaseMetrics.completed(session, d, core, input.candidate, profiles), input.plan, input.completed, requests))
                temporarysources <- ManagedDevelopmentRuntime.acceptedTemporarySourcesC(core, d.managedDevelopment,
                  from.identity.value, input.plan.phase, input.plan, input.completed, dependencyWorks)
                intent <- store.saveC("intent", from, Payload(input, identity, None, metrics = Some(metrics),
                  temporarySources = temporarysources), closed = false)
                _ <- store.ackC("goal-repository-prepared")
              } yield Some((intent._1, intent._2, true))
            }
          } yield saved
        }
        response <- prepared match {
          case None => for {
            context <- NativeAuthorityContext.phaseC(core, input)
            waiting <- F.waitC(from, "Whole-Phase repository closure awaits authority",
              "Review acceptance grants no RepositorySync Start or remote effects; the Phase remains open.")
          } yield waiting.copy(authorityContext = Some(context))
          case Some((intent, payload, fresh)) => for {
            _ <- if (fresh) invokeC[V.RepositorySyncStartResult](core, Fetch.startOperation.operation,
              List(Property("input", _child_start_input(installation), None),
                Property("sessionId", payload.childSessionId, None)) ++
                RepositorySyncPolicies.phaseProperties(d.phaseFixCheckAll)).map(_ => ())
              else Consequence.unit
            child <- invokeC[V.RepositorySyncAdvanceResult](core, Fetch.advanceOperation.operation,
              List(Property("sessionId", payload.childSessionId, None)) ++
                RepositorySyncPolicies.phaseProperties(d.phaseFixCheckAll))
            wire <- if (child.kind != "Terminal") Consequence.success(
              NativeWorkflowOperationOutput.goalChild(from.identity.value, child))
              else for {
                result <- child.convergence.map(Consequence.success).getOrElse(
                  F.invalid("child Terminal has no repository convergence result"))
                _ <- store.ackC("goal-repository-executed")
                selected = payload.input
                entered <- controller.acceptC(O.ClosureIntentSaved(selected.candidate, store.intentIdentity))
                closed <- entered.acceptC(O.PhaseRepositoryClosed(store.intentIdentity, selected.base.head,
                  selected.candidate.head, selected.completed.map(_.commit), child.sessionId + ":" + result.tip))
                _ <- if (closed.stage == O.Stage.Closed && domain.statemachine.GoalPhaseRunLifecycle.permits(
                  "PhaseClosing", "phase-repository-closed", "Closed")) Consequence.unit
                  else F.invalid("whole-Phase closure differs from its CML/controller")
                saved <- store.saveC("closed", intent, payload.copy(result = Some(result)), closed = true)
                _ <- store.ackC("goal-repository-recorded")
                wire <- store.terminalC(saved)
              } yield wire
          } yield wire
        }
      } yield response
    }
  } yield wire

  private def _child_start_input(installation: Installation): V.RepositorySyncStartInput =
    installation.declaration.input

  /** Admit only the selected native closure or its already committed completion. */
  private[admission] def completionEntryC(saved: InstanceRecord, current: InstanceRecord,
    childSessionId: String): Consequence[Option[HistoryEntry]] = for {
    _ <- WorkflowInstancePersistence.validateC(saved)
    _ <- WorkflowInstancePersistence.validateC(current)
    _ <- if (saved.lifecycle == Lifecycle.Active &&
        saved.currentProgression.contains(ProgressionReference("phase.Closed")) && saved.suspension.isEmpty &&
        Option(childSessionId).exists(_.trim.nonEmpty) && saved.identity == current.identity &&
        saved.definition.workflowIdentity == current.definition.workflowIdentity &&
        saved.definition.workflowRevision == current.definition.workflowRevision) Consequence.unit
      else F.invalid("whole-Phase completion does not own the current native closure")
    entry = F.history(saved, "phase.Closed", "ordered-phase-completed:" + childSessionId)
      .copy(lifecycle = Lifecycle.Completed, currentProgression = None)
    next <- saved.appendC(saved.revision, entry)
    admitted <- if (current.revision == saved.revision && current.lifecycle == Lifecycle.Active &&
        current.currentProgression.contains(ProgressionReference("phase.Closed")) && current.suspension.isEmpty &&
        current.history.lastOption == saved.history.lastOption) Consequence.success(Some(entry))
      else if (current.revision == next.revision && current.lifecycle == Lifecycle.Completed &&
        current.currentProgression.isEmpty && current.suspension.isEmpty &&
        current.history.lastOption.contains(entry)) Consequence.success(Option.empty[HistoryEntry])
      else F.invalid("whole-Phase completion differs from the selected committed native frontier")
  } yield admitted

  /** Read an actual strict native terminal; never advance or close the provider. */
  def acceptedDeliveryC(storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core): Consequence[Option[Payload]] = {
    val closed = current.history.reverseIterator.find(e => e.causation.value.startsWith("ordered-repository-closed:") &&
      e.currentProgression.contains(ProgressionReference("phase.Closed")))
    closed match {
      case None => Consequence.success(None)
      case Some(entry) => for {
        adapter <- storage.bindMechanicalC(F.advanceOperation, codec)
        // The terminal receipt retains exactly the same accepted closure payload.
        child = entry.causation.value.stripPrefix("ordered-repository-closed:")
        intent <- current.history.find(e => e.causation.value == "ordered-repository-intent:" + child && e.revision.value < entry.revision.value)
          .map(Consequence.success).getOrElse(F.invalid("Strict completion has no original closure intent"))
        source = (intent.revision.value - 1).toString
        retained <- adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(
          current.identity.value + ":ordered-repository-closure:" + source + ":closed", "1"))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Strict provider completion lacks its canonical closure receipt")))
        payload = retained.receipt.payload.value
        _ <- if (payload.result.nonEmpty) Consequence.unit else F.invalid("Provider strict completion has no accepted repository result")
        completion <- completionEntryC(retained.receipt.next, current, payload.childSessionId)
        _ <- if (completion.isEmpty && current.lifecycle == Lifecycle.Completed) Consequence.unit
          else F.invalid("Provider strict closure is not natively terminal")
      } yield Some(payload)
    }
  }

  /** Invoke the actually installed public Operation with named business
    * parameters. Its after-commit result is consumed directly; no native wire,
    * copied selector, JSON parsing or additional child status read. */
  private[admission] def invokeC[A <: RecordPresentable: ValueReader](core: ActionCall.Core, name: String,
    properties: List[Property]): Consequence[A] = for {
    service <- core.component.get.core.protocol.services.services.find(_.name == "RepositorySyncService")
      .map(Consequence.success).getOrElse(F.invalid("paired child RepositorySyncService is not installed"))
    operation <- service.operations.operations.toVector.find(_.name == name).map(Consequence.success)
      .getOrElse(F.invalid("paired child Operation is not installed: " + name))
    request = core.action.request.copy(service = Some("RepositorySyncService"), operation = name,
      arguments = Nil, switches = Nil, properties = properties)
    action <- operation.createOperationRequest(request).flatMap {
      case value: CommandAction => Consequence.success(value)
      case _ => F.invalid("paired child Operation is not a canonical CommandAction")
    }
    call = action.createCall(core.copy(action = action))
    _ <- call.authorize()(using core.executionContext)
    response <- call.execute().flatMap(call.afterCommitResponseC)
    value <- response match {
      case OperationResponse.RecordResponse(record) => summon[ValueReader[A]].readC(record)
      case _ => F.invalid("paired child Operation returned no declared business record")
    }
  } yield value

  private final class Store(adapter: WorkflowManagedMechanicalTransition[Payload], session: F.Session,
    d: F.Declaration, core: ActionCall.Core, from: InstanceRecord, input: Input,
    acknowledge: String => Consequence[Unit]) {
    val intentIdentity = input.instance + ":ordered-repository-closure:" + input.sourceRevision + ":intent"
    private def reference(key: String) = WorkflowMechanicalTransition.Reference(input.instance +
      ":ordered-repository-closure:" + input.sourceRevision + ":" + key, "1")
    def loadC(key: String): Consequence[Option[(InstanceRecord, Payload)]] = adapter.loadRetainedC(reference(key))(using core.executionContext).flatMap {
      case None => Consequence.success(None)
      case Some(value) =>
        Consequence.success(Some(value.receipt.next -> value.receipt.payload.value))
    }
    def saveC(key: String, current: InstanceRecord, payload: Payload, closed: Boolean): Consequence[(InstanceRecord, Payload)] = for {
      _ <- if (current.currentProgression.contains(ProgressionReference("phase.PhaseClosing"))) Consequence.unit
        else F.invalid("repository closure has no native PhaseClosing predecessor")
      entry = if (closed) F.history(current, "phase.Closed", "ordered-repository-closed:" + payload.childSessionId)
        else F.history(current, "phase.PhaseClosing", "ordered-repository-intent:" + payload.childSessionId)
      selected = if (closed && d.developmentObservation.nonEmpty)
        payload.copy(developmentOccurredAt = Some(core.executionContext.clock.instant().toString)) else payload
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
        reference(key), current, current.revision, entry, TypedValue(codec.typeIdentity, selected)),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
    } yield saved.receipt.next -> saved.receipt.payload.value
    /** Close the normal saved business result through the native instance API. */
    private def closeC(saved: (InstanceRecord, Payload)): Consequence[InstanceRecord] = for {
      _ <- if (saved._1.lifecycle == Lifecycle.Active &&
        saved._1.currentProgression.contains(ProgressionReference("phase.Closed")) &&
        saved._2.result.nonEmpty) Consequence.unit
        else F.invalid("whole-Phase completion has no actual saved repository result")
      instances <- session.storage.bindInstancesC()(using core.executionContext)
      current <- instances.loadC(saved._1.identity)(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(F.invalid("whole-Phase completion has no current native instance")))
      entry <- completionEntryC(saved._1, current, saved._2.childSessionId)
      completed <- entry match {
        case None => Consequence.success(current)
        case Some(value) => for {
          events <- GoalPhaseDevelopmentEvents.recordsC(d.developmentObservation, saved._1.identity.value,
            value.revision.value, "GoalPhaseCompleted", value.causation.value, core,
            saved._2.developmentOccurredAt.map(java.time.Instant.parse))
          committed <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
            reference("terminal"), saved._1, saved._1.revision, value, TypedValue(codec.typeIdentity, saved._2)),
            ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()), events)(using core.executionContext)
          _ <- ackC("goal-repository-completed")
        } yield committed.receipt.next
      }
    } yield completed
    def terminalC(saved: (InstanceRecord, Payload)): Consequence[V.GoalPhaseAdvanceResult] = for {
      completed <- closeC(saved)
      _ <- if (completed.lifecycle == Lifecycle.Completed && completed.suspension.isEmpty && completed.currentProgression.isEmpty)
        ManagedDevelopmentRuntime.releaseRegisteredWorktreeC(core, d.managedDevelopment,
          session.started.receipt.payload.value.root, "phase:" + completed.identity.value,
          completed.identity.value + "@" + completed.revision.value.toString + ":" + completed.causation.value)
        else F.invalid("Phase borrower release requires the actual terminal frontier")
      locator <- ManagedDevelopmentRuntime.retainRetirementLocatorsC(core, d.managedDevelopment,
        saved._2.temporarySources, completed).transform(_ => Consequence.success(true), _ => Consequence.success(false))
      released <- (if (locator) ManagedDevelopmentRuntime.releaseTemporaryOwnerC(core, d.managedDevelopment,
        saved._2.temporarySources, completed) else Consequence.stateConflict("retirement locator unavailable"))
        .transform(_ => Consequence.success(true), _ => Consequence.success(false))
      dependencies <- if (locator && released) DevelopmentDeliverySynchronization.afterPhaseC(core,
        d.managedDevelopment, saved._2.temporarySources) else Consequence.success(Vector.empty)
      selected = saved._2.input
      observation = d.evidencePolicy.map { p =>
        try CommonEvidenceLifecycle.completedC(CommonEvidence.storage(core, p), d.input.repositoryIdentity,
          d.input.phaseIdentity, completed, core.executionContext.clock)
        catch { case scala.util.control.NonFatal(_) => Consequence.stateConflict("Evidence completion observation interrupted") }
      }
      result = GoalPhasePhaseMetrics.withMetrics(NativeWorkflowOperationOutput.goalComplete(completed.identity.value, selected.plan, selected.base,
        selected.completed, selected.reviewedCandidate.getOrElse(selected.candidate), saved._2.result.get), saved._2.metrics)
    } yield result.copy(message = result.message +
      (if (observation.exists(!_.isSuccess)) " Evidence completion/lifecycle observation is unavailable; completed work remains closed." else "") +
      (if (!locator || !released) " Temporary worktree retirement intent or owner release is unavailable; Phase completion remains valid." else
        DevelopmentDeliverySynchronization.afterPhaseMessage(dependencies)))
    def ackC(point: String): Consequence[Unit] = acknowledge(point) match {
      case Consequence.Success(_) => Consequence.unit
      case _ => org.goldenport.cncf.datastore.DataStoreConditionalTransitionFailure.transactionIndeterminate(
        "Phase repository closure acknowledgement interrupted; child owning intents determine recovery: " + point)
    }
  }
}
