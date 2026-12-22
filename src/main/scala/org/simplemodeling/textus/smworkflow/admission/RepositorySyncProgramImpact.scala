package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.syntax.*
import java.net.URLClassLoader
import java.nio.file.Path
import scala.util.control.NonFatal
import org.goldenport.cncf.validation.{ValidationDiscoveryV1 as D, ValidationOperationBindingV1 as B}
import org.goldenport.cncf.workspace.WorkspaceId
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, ProcessExecutionResult, ProcessExecutionTermination,
  SbtValidationDiscovery as SD, SbtValidationMode as SM, SbtDurableExecutionAttempt, SbtOperation, SbtTarget, GitTreeChange, SbtTestScope}
import GoalPhaseNativeMetadata.given
import WorkflowSbtValidation.given
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as V

/** Declared impact and consumption scopes select existing managed checks.
  * References locate native records; they never supply successful receipts or
  * review acceptance. Exact consumed Git blobs, modes and paths decide reuse.
  * @since   Oct. 28, 2026
  *  version Nov. 28, 2026
  *  version Dec.  4, 2026
  * @version Dec. 22, 2026
  */
private[smworkflow] object RepositorySyncProgramImpact {
  final case class BuildRecord(workspace: String, binding: Option[SD.Binding],
    process: Option[ProcessExecutionResult], managed: Option[WorkflowSbtCompletion.Reference] = None) {
    def available: Option[SD.Build] = managed.flatMap(_.discoveryBuild).flatMap(_.buildC.toOption)
      .orElse(for {
        value <- binding
        raw <- process
        id <- WorkspaceId.parseC(workspace).toOption
        build <- SD.decode(id, value, raw) match {
          case SD.Result.Available(actual) => Some(actual)
          case _ => None
        }
      } yield build)
    def valid: Boolean = process.nonEmpty != managed.nonEmpty &&
      managed.forall(ref => ref.valid && ref.intent.target.workspace.value == workspace &&
        ref.intent.target.discovery && ref.intent.operation == SbtOperation.TestCompile)
    def exited: Boolean = managed.exists(_.termination == "exited") ||
      process.exists(_.termination.isInstanceOf[ProcessExecutionTermination.Exited])
    def knownFailure: Boolean = managed.exists(r => r.termination == "exited" && r.exitCode.exists(_ != 0)) ||
      process.exists(_.termination match {
        case ProcessExecutionTermination.Exited(code) => code != 0
        case _ => false
      })
  }
  object BuildRecord {
    def apply(workspace: String, binding: Option[SD.Binding], process: ProcessExecutionResult): BuildRecord =
      BuildRecord(workspace, binding, Some(process))
  }

  final case class BatchRecord(cases: Vector[SM.Case], facts: WorkflowSbtValidation.Facts,
    process: Option[ProcessExecutionResult], managed: Option[WorkflowSbtCompletion.Reference] = None) {
    def valid: Boolean = cases != null && cases.nonEmpty && facts != null && facts.batch.exists(_.map(_.selected) == cases) &&
      (process.nonEmpty != managed.nonEmpty) && process.forall(WorkflowSbtCapture.valid(_, facts)) &&
      managed.forall(ref => ref.intent.target.batch == cases &&
        V.storedProductOutputValid(V.managedSbtReceipt(ref.intent.ownerContext.check, facts, ref)))
  }
  object BatchRecord {
    def apply(cases: Vector[SM.Case], facts: WorkflowSbtValidation.Facts, process: ProcessExecutionResult): BatchRecord =
      BatchRecord(cases, facts, Some(process))
  }

  final case class Group(sourceTree: String, workspace: String, build: Option[BuildRecord] = None,
    inventory: Option[D.Inventory] = None, cases: Vector[SM.Case] = Vector.empty,
    planned: Vector[Vector[SM.Case]] = Vector.empty, batches: Vector[BatchRecord] = Vector.empty,
    pending: Option[String] = None, refusal: Option[String] = None,
    sbtIntent: Option[WorkflowSbtCompletion.Intent] = None) {
    def valid: Boolean = sourceTree != null && GitObjectId.parseC(sourceTree).isSuccess &&
      WorkspaceId.parseC(workspace).isSuccess && build != null && inventory != null && cases != null &&
      planned != null && batches != null && pending != null && refusal != null &&
      sbtIntent != null && sbtIntent.forall(i => pending.nonEmpty && i.ownerContext.candidateTree.value == sourceTree &&
        i.target.workspace.value == workspace) &&
      build.forall(value => value != null && value.workspace == workspace && value.valid) &&
      (inventory.isEmpty || (build.exists(_.available.nonEmpty) && inventory.exists(value =>
        value.scope.artifacts.forall(_.sourceRevision == sourceTree)) && cases.nonEmpty && planned.flatten == cases)) &&
      batches.size <= planned.size && batches.zip(planned).forall((actual, expected) =>
        actual != null && actual.valid && actual.cases == expected)
    def successful: Boolean = valid && refusal.isEmpty && pending.isEmpty && build.exists(_.available.nonEmpty) &&
      inventory.exists(_.completeness == D.Completeness.COMPLETE) && cases.nonEmpty &&
      batches.size == planned.size && batches.forall(_.facts.outcome == WorkflowSbtValidation.Outcome.Succeeded)
    def knownFailure: Boolean = build.exists(_.knownFailure) ||
      batches.exists(_.facts.outcome == WorkflowSbtValidation.Outcome.Failed)
  }
  private given Encoder[ProcessExecutionResult] = Encoder.instance(WorkflowSbtCapture.encode)
  private given Decoder[ProcessExecutionResult] = Decoder.instance(cursor =>
    WorkflowSbtCapture.decode(cursor.value).left.map(DecodingFailure(_, cursor.history)))
  private given Encoder[SD.Binding] = deriveEncoder
  private given Decoder[SD.Binding] = deriveDecoder
  private given Encoder[BuildRecord] = deriveEncoder[BuildRecord].mapJson(
    _.mapObject(_.filter { case (key, value) => !Set("managed", "process")(key) || !value.isNull }))
  private given Decoder[BuildRecord] = deriveDecoder
  private given Encoder[BatchRecord] = deriveEncoder[BatchRecord].mapJson(
    _.mapObject(_.filter { case (key, value) => !Set("managed", "process")(key) || !value.isNull }))
  private given Decoder[BatchRecord] = deriveDecoder
  object Group {
    given Encoder[Group] = deriveEncoder[Group].mapJson(_.mapObject(_.filter {
      case ("sbtIntent", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Group] = deriveDecoder
  }

  def groupReceipt(identity: String, group: Group): V.Receipt = V.Receipt(identity,
    if (group.successful) "group-completed" else if (group.knownFailure) "group-failed" else "group-incomplete",
    None, "", "", group = Some(group))

  /** Discovery is causally downstream of an actual managed build between native candidate observations. */
  def selectBuiltC(check: V.Check, sourceTree: String, build: BuildRecord): Consequence[(D.Inventory, Vector[SM.Case])] = for {
    observed <- build.available.map(Consequence.success).getOrElse(N.invalid("Ordinary build discovery is unavailable"))
    _ <- if (observed.products.size == 1) Consequence.unit else N.invalid("Ordinary discovery currently requires one product root for one artifact identity")
    scope = D.DiscoveryScope(observed.binding.artifactIdentity, observed.binding.artifactRevision,
      Vector(D.ArtifactScope(observed.binding.componentIdentity, observed.binding.artifactIdentity,
        observed.binding.artifactRevision, sourceTree, observed.products.head, observed.binding.packagePrefix)))
    query = check.metadata.map(_.query).getOrElse(D.SelectionQuery(standardFramework = true))
    inventory <- try {
      val loader = new URLClassLoader(observed.fullClasspath.map(_.toUri.toURL).toArray, classOf[D.Inventory].getClassLoader)
      try D.discoverC(scope, loader, query.explicitSuites) finally loader.close()
    } catch { case NonFatal(error) => N.invalid("Ordinary compiled test discovery is unavailable: " + error.getClass.getSimpleName) }
    _ <- if (inventory.completeness == D.Completeness.COMPLETE) Consequence.unit else N.invalid("Ordinary compiled test discovery is incomplete")
    selected <- D.selectC(inventory, query)
    references = (selected.map(_.reference) ++ check.metadata.toVector.flatMap(_.supplemental)).distinct
    workspace <- WorkspaceId.parseC(build.workspace)
    cases <- references.foldLeft(Consequence.success(Vector.empty[SM.Case])) { (prior, reference) => for {
      values <- prior
      variants <- B.bindVariantsC(inventory, reference, workspace)
    } yield values ++ variants.map(bound => SM.Case(bound.intent.target.scenario.get,
      bound.intent.target.validationMode.get, bound.intent.target.validationProvider)) }
    _ <- if (cases.nonEmpty && cases.distinct == cases) Consequence.unit else N.invalid("Ordinary FULL has no complete distinct runnable variants")
  } yield (inventory, cases)

  private def _group_payload(stage: N.Stage, identity: String, group: Group): N.Payload = {
    val state = stage.payload.validation.get
    stage.payload.copy(validation = Some(state.copy(groups = state.groups.updated(identity, group))))
  }

  private[admission] def groupIntentC(core: org.goldenport.cncf.action.ActionCall.Core,
    group: Group, session: WorkflowInstancePersistence.InstanceIdentity, source: Long,
    head: String, check: String, occurrence: String, attempt: Int, cases: Vector[SM.Case]):
    Consequence[WorkflowSbtCompletion.Intent] = for {
    workspace <- WorkspaceId.parseC(group.workspace)
    context <- WorkflowSbtCompletion.Context.createC(session, Some(occurrence), source.toString,
      GoalPhaseOrderedProgression.Snapshot(head, group.sourceTree), check, attempt)
    target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace,
      validationDiscovery = occurrence == "build", validationBatch = cases))
    intent <- WorkflowSbtCompletion.Intent.freshC(core, context, target,
      if (occurrence == "build") SbtOperation.TestCompile else SbtOperation.TestOnly)
  } yield intent

  private[admission] def groupObservationC(core: org.goldenport.cncf.action.ActionCall.Core,
    group: Group, intent: WorkflowSbtCompletion.Intent, launch: Boolean): Consequence[Option[Group]] = {
    def projectC(returned: Option[WorkflowSbtCompletion.Observed]): Consequence[Option[Group]] = returned match {
      case None => Consequence.success(None)
      case Some(actual) => for {
        kind <- WorkflowSbtValidation.Kind.values.find(k =>
          WorkflowManagedProcessExecution.validationOperation(k) == intent.operation)
          .map(Consequence.success).getOrElse(N.invalid("Invalid ordinary group SBT operation"))
        receipt <- WorkflowSbtCompletion.receiptC(core, kind, intent, actual)
        next = group.copy(pending = None, sbtIntent = None)
        updated = if (intent.target.discovery) {
          val unavailable = actual.evidence.discovery.collect { case SD.Result.Unavailable(reason) => reason }
          next.copy(build = Some(BuildRecord(group.workspace, None, None, receipt.managedSbt)), refusal = unavailable)
        } else next.copy(batches = next.batches :+ BatchRecord(intent.target.batch, receipt.sbt.get, None, receipt.managedSbt))
        _ <- if (updated.valid) Consequence.unit else N.invalid("Managed ordinary validation differs from selected batch or build")
      } yield Some(updated)
    }
    if (!launch) WorkflowManagedProcessExecution.readSbtCompletionC(core, intent).flatMap(projectC)
    else WorkflowManagedProcessExecution.launchSbtCompletionC(core, intent, None).flatMap {
      case SbtDurableExecutionAttempt.Observed(state) => WorkflowSbtCompletion.observedC(intent, state).flatMap(projectC)
      case SbtDurableExecutionAttempt.PreLaunchRejected(cause) =>
        Consequence.success(Some(group.copy(pending = None, sbtIntent = None, refusal = Some(cause.show))))
      case SbtDurableExecutionAttempt.Uncertain(_, cause) => N.uncertain("Managed ordinary validation effect remains unconfirmed: " + cause.show)
    }
  }

  /** One legacy logical check retains every native build/batch occurrence. An intent without result is never replayed. */
  def executeOrdinaryC(store: N.Store, candidate: N.Stage, prepared: N.Stage, check: V.Check,
    index: Int, namespace: String): Consequence[N.Stage] = {
    val prefix = "ordinary-" + index
    def _key_(suffix: String): String = N.candidateKey(namespace, prefix + "-" + suffix)
    def _group_(stage: N.Stage): Group = stage.payload.validation.get.groups.getOrElse(check.identity,
      Group(candidate.payload.indexTree.get, check.workspaceIdentity))
    def _interrupted_(group: Group, suffix: String): Boolean =
      (if (suffix == "build") group.build.flatMap(_.managed) else group.batches.lastOption.flatMap(_.managed)).exists(_.interrupted)
    def occurrenceC(suffix: String, from: N.Stage, cases: Vector[SM.Case]): Consequence[N.Stage] = for {
      saved <- store.loadC(_key_(suffix + "-intent"))
      result <- store.loadC(_key_(suffix + "-result"))
      _ <- if (saved.forall(start => start.record.revision == from.record.revision.next &&
          start.record.history.dropRight(1) == from.record.history) && result.forall(value =>
          saved.exists(start => value.record.revision == start.record.revision.next &&
            value.record.history.dropRight(1) == start.record.history) &&
          _group_(value).sourceTree == candidate.payload.indexTree.get && _group_(value).workspace == check.workspaceIdentity))
        Consequence.unit else N.invalid("Ordinary retained occurrence crosses its native predecessor or candidate")
      recorded <- result match {
        case Some(value) => Consequence.success(value)
        case None => for {
          _ <- V.preconditionsC(store, candidate)
          after <- candidate.payload.after.map(Consequence.success).getOrElse(N.invalid("Ordinary candidate has no observed Head"))
          prepared <- saved match {
            case Some(value) => Consequence.success(value)
            case None => for {
              intent <- groupIntentC(store.core, _group_(from), from.record.identity, from.record.revision.value,
                after.head, check.identity, suffix, 0, cases)
              next <- store.saveC(_key_(suffix + "-intent"), "native-check-prepared", from.record,
                _group_payload(from, check.identity, _group_(from).copy(pending = Some(suffix), sbtIntent = Some(intent))))
            } yield next
          }
          group = _group_(prepared)
          intent <- group.sbtIntent.map(Consequence.success)
            .getOrElse(N.uncertain("Ordinary " + suffix + " has a retained legacy intent without a result"))
          _ <- if (group.pending.contains(suffix) && intent.ownerContext.session == from.record.identity &&
              intent.ownerContext.sourceRevision == from.record.revision && intent.ownerContext.check == check.identity &&
              intent.ownerContext.step.contains(suffix) && intent.ownerContext.attempt == 0 &&
              intent.operation == (if (suffix == "build") SbtOperation.TestCompile else SbtOperation.TestOnly) &&
              intent.ownerContext.candidateHead.value == after.head && intent.ownerContext.candidateTree.value == group.sourceTree &&
              intent.target.workspace.value == check.workspaceIdentity && intent.target.discovery == (suffix == "build") &&
              intent.target.batch == cases) Consequence.unit else N.invalid("Managed occurrence crosses its candidate or selected check")
          actual <- groupObservationC(store.core, group, intent, launch = saved.isEmpty)
          updated <- actual.map(Consequence.success).getOrElse(N.uncertain("Managed ordinary occurrence has no confirmed result"))
          // A stopped runtime admits no Git process. Save its interruption first.
          _ <- if (_interrupted_(updated, suffix)) Consequence.unit else V.preconditionsC(store, candidate)
          _ <- store.acknowledgeC("ordinary-" + suffix + "-executed:" + check.identity)
          next <- store.saveC(_key_(suffix + "-result"), "native-check-recorded", prepared.record,
            _group_payload(prepared, check.identity, updated))
          _ <- store.acknowledgeC("ordinary-" + suffix + "-recorded:" + check.identity)
        } yield next
      }
    } yield recorded
    for {
      _ <- V.preconditionsC(store, candidate)
      built <- occurrenceC("build", prepared, Vector.empty)
      _ <- if (_interrupted_(_group_(built), "build")) Consequence.unit else V.preconditionsC(store, candidate)
      selected <- if (_group_(built).refusal.nonEmpty || !_group_(built).build.exists(_.available.nonEmpty)) Consequence.success(built)
        else store.loadC(_key_("selection-refused")).flatMap {
          case Some(value) if value.record.revision == built.record.revision.next && value.record.history.dropRight(1) == built.record.history =>
            Consequence.success(value)
          case Some(_) => N.invalid("Ordinary retained setup refusal crosses its actual build occurrence")
          case None => store.loadC(_key_("selection")).flatMap {
          case Some(value) if value.record.revision == built.record.revision.next && value.record.history.dropRight(1) == built.record.history &&
              _group_(value).build == _group_(built).build => Consequence.success(value)
          case Some(_) => N.invalid("Ordinary retained selection crosses its actual build occurrence")
          case None => for {
            selection <- selectBuiltC(check, candidate.payload.indexTree.get, _group_(built).build.get)
            workspace <- WorkspaceId.parseC(check.workspaceIdentity)
            planned <- SM.groupCasesC(store.core.executionContext, workspace, selection._2)
            group = _group_(built).copy(inventory = Some(selection._1), cases = selection._2, planned = planned)
            saved <- store.saveC(_key_("selection"), "native-check-recorded", built.record, _group_payload(built, check.identity, group))
          } yield saved
        }
        }.recoverWith { conclusion =>
          store.saveC(_key_("selection-refused"), "native-check-recorded", built.record,
            _group_payload(built, check.identity, _group_(built).copy(refusal = Some(conclusion.show))))
        }
      checked <- _group_(selected).planned.zipWithIndex.foldLeft(Consequence.success(selected)) { case (prior, (cases, ordinal)) => prior.flatMap { current =>
        val group = _group_(current)
        if (group.refusal.nonEmpty || group.knownFailure || group.batches.exists(_.facts.outcome != WorkflowSbtValidation.Outcome.Succeeded)) Consequence.success(current)
        else occurrenceC("batch-" + ordinal, current, cases)
      }}
      group = _group_(checked)
      _ <- if (group.valid) Consequence.unit else N.invalid("Ordinary group lost its exact build/selection/batch coverage")
      state = checked.payload.validation.get
      completed <- if (group.refusal.nonEmpty) Consequence.success(checked) else for {
        saved <- store.saveC(N.candidateKey(namespace, "validation-result-" + index), "native-check-recorded", checked.record,
          checked.payload.copy(validation = Some(state.copy(receipts = state.receipts :+ groupReceipt(check.identity, group),
            groups = state.groups - check.identity))))
        _ <- store.acknowledgeC("merge-check-recorded:" + check.identity)
      } yield saved
    } yield completed
  }

  final case class Coverage(check: V.Check, affectedPaths: Vector[String], inputPaths: Vector[String], reason: String)
  final case class Prior(session: String, validation: String, closure: String)
  final case class Policy(coverage: Vector[Coverage], fullChecks: Vector[V.Check], fullPaths: Vector[String],
    reason: String, priorEvidence: Vector[Prior],
    postReviewValidation: Option[RepositorySyncPostReviewValidation.Binding] = None,
    ordinaryMergeSources: Boolean = false, fixCheckOmitted: Option[Boolean] = None) {
    def checks: Vector[V.Check] = (coverage.map(_.check) ++ fullChecks).distinct
  }
  private[admission] def withoutFixCheck(policy: Policy): Option[Policy] = {
    val coverage = policy.coverage.filterNot(_.check.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
    val full = policy.fullChecks.filterNot(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
    if (coverage == policy.coverage && full == policy.fullChecks && policy.postReviewValidation.isEmpty) Some(policy)
    else Option.when(coverage.nonEmpty || full.nonEmpty)(policy.copy(
      coverage = coverage, fullChecks = full, postReviewValidation = None, fixCheckOmitted = Some(true)))
  }
  final case class Reuse(check: String, validation: String, closure: String, review: Option[String])
  final case class CommentParent(tip: String, tree: String, changedPaths: Vector[String])
  final case class Selection(depth: String, reason: String, checks: Vector[V.Check], reused: Vector[Reuse],
    lintScope: Option[Vector[String]] = None, commentParent: Option[CommentParent] = None,
    skippedInputs: Option[Vector[String]] = None) {
    def skippedAll: Boolean = depth == "SKIPPED" && checks.isEmpty && skippedInputs.exists(_.nonEmpty)
    def fullCoverageSetupReason: Option[String] = Option.when(depth == "FULL" && checks.isEmpty)(
      "ValidationSetupRequired: this candidate requires FULL coverage but no checks remain for FULL")
    def setupReason: Option[String] = fullCoverageSetupReason.orElse(
      Option.when(checks.exists(_.setupRequired.nonEmpty))(checks.flatMap(_.setupRequired).mkString("; ")))
  }
  final case class Evidence(tree: String, validation: String, closure: String,
    checks: Vector[V.Check], receipts: Vector[V.Receipt], review: Option[String], ordinaryInputs: Boolean = false)
  trait EvidencePort { def loadC(source: Prior, store: N.Store): Consequence[Evidence] }
  given Encoder[Coverage] = deriveEncoder
  given Decoder[Coverage] = deriveDecoder
  given Encoder[Prior] = deriveEncoder
  given Decoder[Prior] = deriveDecoder
  given Encoder[Policy] = deriveEncoder[Policy].mapJson(_.mapObject(_.filter {
    case ("postReviewValidation" | "fixCheckOmitted", value) => !value.isNull
    case ("ordinaryMergeSources", value) => value.asBoolean.contains(true)
    case _ => true
  }))
  private val _policy_decoder: Decoder[Policy] = deriveDecoder
  given Decoder[Policy] = Decoder.instance(cursor => for {
    policy <- _policy_decoder.tryDecode(if (cursor.downField("ordinaryMergeSources").focus.isEmpty)
      cursor.value.mapObject(_.add("ordinaryMergeSources", Json.False)).hcursor else cursor)
    binding <- GoalPhaseNativeMetadata.optional[RepositorySyncPostReviewValidation.Binding](cursor, "postReviewValidation")
  } yield policy.copy(postReviewValidation = binding))
  given Encoder[Reuse] = deriveEncoder
  given Decoder[Reuse] = deriveDecoder
  private given Encoder[CommentParent] = deriveEncoder
  private given Decoder[CommentParent] = deriveDecoder
  given Encoder[Selection] = deriveEncoder[Selection].mapJson(_.mapObject(_.filter {
    case ("lintScope" | "commentParent" | "skippedInputs", value) => !value.isNull
    case _ => true
  }))
  private val _selection_decoder: Decoder[Selection] = deriveDecoder
  given Decoder[Selection] = _selection_decoder.emap(value =>
    if (value.commentParent.forall(proof => validCommentParent(proof) && retainedCommentChecks(value)) &&
        value.skippedInputs.forall(paths => paths.nonEmpty && paths.distinct.sorted == paths &&
          paths.forall(RepositorySyncNativeConflictInput.relative)) &&
        (value.depth != "SKIPPED" || value.skippedAll && value.reused.isEmpty && value.commentParent.isEmpty))
      Right(value) else Left("Comment-only reuse requires the verified parent and all original successful check references"))

  private[admission] def withSkipped(selection: Selection, paths: Vector[String]): Selection =
    if (paths.isEmpty) selection
    else selection.copy(reason = selection.reason +
      "; skipped unregistered product validation for: " + paths.mkString(", "), skippedInputs = Some(paths))

  private[admission] def skipped(paths: Vector[String]): Selection =
    withSkipped(Selection("SKIPPED", "No product check is applicable; no product PASS is claimed", Vector.empty, Vector.empty), paths)

  val declaration: ComponentParameterKey[Policy] = ComponentParameterKey.optional(
    "sm-workflow.repository-sync.program-inputs", ComponentParameterDecoder {
      case ConfigurationValue.StringValue(raw) => io.circe.parser.parse(raw).fold(
        _ => N.invalid("program impact configuration is not JSON"), _configured_policy_c)
      case value: ConfigurationValue.ObjectValue => _configured_policy_c(json(value))
      case _ => N.invalid("program impact configuration requires an object")
    })
  private def _configured_policy_c(value: Json): Consequence[Policy] = decodeC(value).flatMap(policy =>
    if (policy.fixCheckOmitted.nonEmpty) N.invalid("fixCheckOmitted is a retained runtime projection, not a declared program-input override")
    else if (!policy.ordinaryMergeSources) Consequence.success(policy)
    else N.invalid("ordinaryMergeSources is retained runtime inference, not a declared program-input override"))

  def resolveC(parameters: ComponentInitializationParameters): Consequence[Option[Policy]] = parameters.resolve(declaration).map(_.value)
  /** Select only already declared typed programs on this repository's exact
    * ordinary workspace. Resolving data installs neither programs nor grants.
    * A Test program alone never establishes FULL coverage; the supplied policy
    * must already declare its coverage and FULL selection semantics.
    */
  def bindOrdinaryC(p: Policy, plan: Json, root: String): Consequence[Policy] = for {
    _ <- validateC(p)
    workspaces <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => N.invalid(e.message), Consequence.success)
    programs <- plan.hcursor.get[Vector[Json]]("sbtPrograms").fold(e => N.invalid(e.message), Consequence.success)
    roots = workspaces.filter(_.hcursor.get[String]("root").contains(root))
      .flatMap(_.hcursor.get[String]("identity").toOption).toSet
    bindings <- p.checks.foldLeft(Consequence.success(Map.empty[String, V.Check])) { (prior, check) => prior.flatMap { values =>
      if (check.native.nonEmpty) Consequence.success(values.updated(check.identity, check))
      else {
      val candidates = programs.filter(program => program.hcursor.get[String]("operation").contains(check.kind.wire) &&
        program.hcursor.get[String]("target").toOption.exists(roots.contains))
        .flatMap(_.hcursor.get[String]("target").toOption).distinct
      // Preserve an existing exact legacy alias when it is genuinely bound to
      // this root. Otherwise require a unique ordinary destination, never pick
      // another repository's same ordinal or silently resolve ambiguity.
      val exact = candidates.filter(_ == check.workspaceIdentity)
      val selected = if (exact.nonEmpty) exact else if (check.workspace.nonEmpty) Vector.empty else candidates
      val resolved = if (selected.size != 1) check.copy(setupRequired = Some(
        "ValidationSetupRequired: check " + check.identity + " (" + check.kind.wire +
          ") requires one declared ordinary SBT workspace for " + root + "; candidates=" + selected.mkString(",")))
        else if (selected.head == "sm-workflow-repository-validation-" + check.ordinal)
          check.copy(workspace = None, setupRequired = None)
        else check.copy(workspace = Some(selected.head), setupRequired = None)
      val grouped = if (resolved.metadata.exists(_.query.standardFramework)) resolved.copy(ordinaryDiscovery = true) else resolved
      Consequence.success(values.updated(check.identity, grouped))
    } } }
    result = p.copy(coverage = p.coverage.map(c => c.copy(check = bindings(c.check.identity))),
      fullChecks = p.fullChecks.map(c => bindings(c.identity)))
    _ <- validateC(result)
  } yield result

  /** Reuse the existing ordinary runtime declaration, not another sync-only test catalogue. */
  def ordinaryPolicyC(parameters: ComponentInitializationParameters, root: String, plan: Json,
    providesFixCheck: Boolean): Consequence[Option[Policy]] = {
    val workspaces = plan.hcursor.get[Vector[Json]]("workspaces").toOption.getOrElse(Vector.empty)
      .filter(_.hcursor.get[String]("root").contains(root)).flatMap(_.hcursor.get[String]("identity").toOption).toSet
    val programs = plan.hcursor.get[Vector[Json]]("sbtPrograms").toOption.getOrElse(Vector.empty)
    val ordinary = programs.filter(program => program.hcursor.get[String]("operation").contains("test-only") &&
      program.hcursor.get[Boolean]("discoveredTests").contains(true) &&
      program.hcursor.get[String]("target").toOption.exists(workspaces))
    if (ordinary.nonEmpty) {
      if (ordinary.size != 1) N.invalid("ValidationSetupRequired: ordinary discovered TestOnly destination is ambiguous")
      else {
        val workspace = ordinary.head.hcursor.get[String]("target").toOption.get
        val full = V.Check("ordinary-project-full", 1, WorkflowSbtValidation.Kind.TestOnly,
          workspace = Some(workspace), ordinaryDiscovery = true)
        val lint = programs.filter(program => program.hcursor.get[String]("target").contains(workspace) &&
          program.hcursor.get[String]("operation").contains("fix-check"))
        val checks = Vector(full) ++ Option.when(providesFixCheck && lint.size == 1)(V.Check("scala-lint", 2, WorkflowSbtValidation.Kind.FixCheck,
          workspace = Some(workspace))).toVector
        val testbindings = programs.filter(program => program.hcursor.get[String]("target").contains(workspace) &&
          program.hcursor.get[String]("operation").contains("test"))
        val admission = Option.when(testbindings.size == 1)(V.Check("ordinary-project-source", 3, WorkflowSbtValidation.Kind.Test,
          workspace = Some(workspace)))
        val coverage = (admission.toVector ++ checks.filter(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))).map(check =>
          Coverage(check, Vector("src"), Vector("src"),
            "Registered source validation; final merge evidence selects the exact typed Test scope"))
        val policy = Policy(coverage, checks, Vector.empty,
          "FULL: ordinary managed TestCompile products/classpath select all applicable non-Slow discovered tests and required modes", Vector.empty)
        validateC(policy).map(_ => Some(policy))
      }
    } else parameters.resolve(ThreeWorkflowRuntimeParameters.definition).flatMap { selected =>
      selected.value match {
        case Some(definition) if definition.target.root == root =>
          val checks = definition.repository.validation.checks
          if (!checks.exists(_.metadata.exists(_.query.standardFramework))) Consequence.success(None)
          else if (checks.exists(_.sbtKind.contains(WorkflowSbtValidation.Kind.Test)))
            N.invalid("ValidationSetupRequired: ordinary FULL requires exact standard framework selection; raw Test cannot establish that coverage")
          else {
            val policy = Policy(Vector.empty, checks, Vector.empty,
              "Ordinary project FULL uses its declared complete framework discovery with Slow excluded", Vector.empty)
            validateC(policy).map(_ => Some(policy))
          }
        case _ => Consequence.success(None)
      }
    }
  }

  def operationC(check: V.Check): Consequence[B.BoundOperation] = for {
    invocation <- check.invocation.map(Consequence.success).getOrElse(N.invalid("Exact ordinary metadata invocation is absent"))
    profile <- check.metadata.map(Consequence.success).getOrElse(N.invalid("Ordinary metadata source profile is absent"))
    _ <- if (invocation.inventory.scope == profile.scope.copy(artifacts = profile.scope.artifacts.sortBy(a =>
        (a.componentIdentity, a.artifactIdentity))) && invocation.inventory.completeness == D.Completeness.COMPLETE)
      Consequence.unit else N.invalid("Ordinary invocation crosses its exact complete source/artifact scope")
    selected <- D.selectC(invocation.inventory, profile.query)
    _ <- if ((selected.map(_.reference) ++ profile.supplemental).contains(invocation.reference)) Consequence.unit
      else N.invalid("Ordinary invocation is outside its exact standard/focused selection")
    workspace <- WorkspaceId.parseC(check.workspaceIdentity)
    variants <- B.bindVariantsC(invocation.inventory, invocation.reference, workspace)
    bound <- variants.find(_.intent.target.validationMode.contains(invocation.mode)).map(Consequence.success)
      .getOrElse(N.invalid("Ordinary invocation changes a required mode variant"))
  } yield bound

  def belongs(check: V.Check, requested: Vector[V.Check]): Boolean = if (requested.contains(check)) true
    else if (check.lintPaths.nonEmpty) belongs(check.copy(lintPaths = None), requested) else check.invocation match {
    case None => requested.contains(check)
    case Some(invocation) => requested.exists(original => original.identity == invocation.hostIdentity &&
      original == check.copy(identity = original.identity, invocation = None)) && operationC(check).isSuccess
  }

  /** A retained selection is re-bound purely; only a new candidate opens its own artifact loader. */
  def prepareOrdinaryC(requested: Vector[V.Check], pending: N.Stage, store: N.Store,
    retained: Option[N.Stage]): Consequence[Vector[V.Check]] = retained.flatMap(_.payload.validation) match {
    case Some(state) if state.sourceRevision == pending.record.revision.value.toString &&
        state.selected.forall(belongs(_, requested)) => Consequence.success(state.selected)
    case Some(_) => N.invalid("Retained ordinary selection crosses its candidate or registered project checks")
    case None => requested.foldLeft(Consequence.success(Vector.empty[V.Check])) { (prior, check) => for {
      values <- prior
      expanded <- check.metadata match {
        case None => Consequence.success(Vector(check))
        case Some(profile) => for {
          _ <- if (profile.source.isEmpty && profile.scope.artifacts.forall(artifact =>
              pending.payload.indexTree.contains(artifact.sourceRevision) &&
                artifact.root.startsWith(Path.of(store.original.repositoryRoot)))) Consequence.unit
            else N.invalid("ValidationSetupRequired: ordinary discovery needs this candidate's exact compiled source/artifact identity")
          workspace <- WorkspaceId.parseC(check.workspaceIdentity)
          selection <- try {
            val loader = new URLClassLoader(profile.scope.artifacts.map(_.root.toUri.toURL).toArray, classOf[D.Inventory].getClassLoader)
            try GoalPhaseValidationMetadata.discoverC(GoalPhaseValidationMetadata.Request(profile.scope, profile.query,
              profile.supplemental, workspace), loader).flatMap(_.requireRunnableC)
            finally loader.close()
          } catch { case NonFatal(error) => N.invalid("Ordinary project discovery is unavailable: " + error.getClass.getSimpleName) }
          operations <- selection.operations.foldLeft(Consequence.success(Vector.empty[B.BoundOperation])) { (prior, bound) => for {
            values <- prior
            // Focused selection can bind a mode-less operation. Use the same
            // default variants as operationC without replacing explicit modes.
            variants <- if (bound.intent.target.validationMode.nonEmpty) Consequence.success(Vector(bound))
              else B.bindVariantsC(selection.inventory, bound.operation.reference, workspace)
            next = values ++ variants
            _ <- if (next.size <= 16) Consequence.unit else N.invalid("Ordinary selected variants exceed the existing 16-check bound")
          } yield next }
          expanded <- operations.zipWithIndex.foldLeft(Consequence.success(Vector.empty[V.Check])) { case (prior, (bound, index)) => for {
            values <- prior
            mode <- bound.intent.target.validationMode.map(Consequence.success)
              .getOrElse(N.invalid("Ordinary selected operation has no bound validation mode"))
          } yield values :+ check.copy(identity = check.identity + "-operation-" + (index + 1),
            invocation = Some(V.Invocation(check.identity, selection.inventory, bound.operation.reference, mode)))
          }
        } yield expanded
      }
      result = values ++ expanded
      _ <- if (result.size <= 16) Consequence.unit else N.invalid("Ordinary selected variants exceed the existing 16-check bound")
    } yield result }
  }

  private def paths(value: Vector[String]): Boolean = value != null && value.nonEmpty && value.size <= 128 &&
    value.distinct == value && value.forall(RepositorySyncNativeConflictInput.relative)
  private def text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.exists(_.isControl)
  def covers(paths: Vector[String], path: String): Boolean = paths.exists(p => path == p || path.startsWith(p + "/"))
  def validateC(p: Policy): Consequence[Unit] = if (p != null && p.coverage != null && p.fullChecks != null &&
      p.fixCheckOmitted != null && p.fixCheckOmitted.forall(identity) &&
      p.coverage.size <= 16 && p.coverage.forall(c => c != null && paths(c.affectedPaths) && paths(c.inputPaths) &&
        text(c.reason) && c.affectedPaths.forall(covers(c.inputPaths, _)) && p.fullPaths != null &&
        (p.fullPaths.forall(covers(c.inputPaths, _)) || (p.postReviewValidation != null && p.postReviewValidation.exists(binding =>
          RepositorySyncPostReviewValidation.Plan(binding, c.check).valid)))) &&
      p.fullPaths != null && (p.fullPaths.isEmpty || paths(p.fullPaths)) && text(p.reason) && p.priorEvidence != null && p.priorEvidence.size <= 16 &&
      p.priorEvidence.distinct == p.priorEvidence && p.priorEvidence.forall(s => s != null && text(s.session) &&
        text(s.validation) && text(s.closure) && s.validation.startsWith(s.session + ":ordered-validation:") && s.validation.endsWith(":validation") &&
        s.closure.startsWith(s.session + ":ordered-step-closure:")) && p.postReviewValidation != null &&
      p.postReviewValidation.forall(binding => binding != null && binding.valid) &&
      (if (p.fixCheckOmitted.contains(true))
        p.postReviewValidation.isEmpty && p.checks.forall(c => c != null && !c.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
      else p.fullChecks.nonEmpty && (p.coverage.nonEmpty ||
        p.fullChecks.exists(check => check != null && (check.ordinaryDiscovery || check.metadata.exists(_.query.standardFramework))) ||
        p.fullPaths.isEmpty && p.fullChecks.exists(c => c != null && c.sbtKind.contains(WorkflowSbtValidation.Kind.Test) &&
          c.effectiveTestScope == SbtTestScope.Full) && p.fullChecks.forall(c => c != null && c.testScope.isEmpty))))
    V.Policy("program-inputs", 1, "required", p.reason, p.checks).validateC
    else N.invalid("program impact requires bounded meaningful consumption/coverage, FULL rationale and native evidence locators")
  def decodeC(value: Json): Consequence[Policy] = value.as[Policy].fold(e => N.invalid(e.message), p => validateC(p).map(_ => p))

  /** FULL is selected for uncovered consumed/unknown behavior or explicit broad
    * input scope, never merely because a merge or commit exists. HEAVY has no
    * selection here. Legacy Test policies retain their original scope; new
    * ordinary FULL groups use actual build discovery and standard framework facts.
    */
  def select(p: Policy, inputs: RepositorySyncDocumentInputs.Assessment): Selection = {
    val affected = (inputs.consumedPaths ++ inputs.unknownPaths).distinct.sorted
    val broad = affected.filter(covers(p.fullPaths, _))
    val uncovered = affected.filterNot(path => p.coverage.exists(c => covers(c.affectedPaths, path)))
    val full = broad.nonEmpty || uncovered.nonEmpty
    val selected = if (full) p.fullChecks else p.coverage.filter(c => affected.exists(covers(c.affectedPaths, _))).map(_.check).distinct
    val reason = if (full) "FULL: changed broad inputs=" + broad.mkString(",") + "; uncovered inputs=" +
      uncovered.mkString(",") + "; " + p.reason
      else "FOCUSED: changed bounded inputs=" + affected.mkString(",") + "; " + p.coverage
        .filter(c => selected.contains(c.check)).map(_.reason).mkString("; ")
    Selection(if (full) "FULL" else "FOCUSED", reason, selected, Vector.empty)
  }

  /** The remote hop integrates contributions from both parents. Every affected
    * input needs declared compile and test coverage, including shared consumers.
    */
  def selectRemote(p: Policy, inputs: RepositorySyncDocumentInputs.Assessment): Selection = {
    val ordinary = select(p, inputs)
    val affected = (inputs.consumedPaths ++ inputs.unknownPaths).distinct.sorted
    val matching = p.coverage.filter(c => affected.exists(covers(c.affectedPaths, _)) ||
      affected.exists(covers(c.inputPaths, _)))
    def _test_(check: V.Check): Boolean = check.sbtKind.contains(WorkflowSbtValidation.Kind.Test) ||
      check.sbtKind.contains(WorkflowSbtValidation.Kind.TestOnly)
    val missing = affected.filter(path =>
      !matching.exists(c => c.check.sbtKind.contains(WorkflowSbtValidation.Kind.Compile) && covers(c.affectedPaths, path)) ||
        !matching.exists(c => _test_(c.check) && covers(c.affectedPaths, path)))
    if (ordinary.depth == "FULL" || inputs.unknownPaths.nonEmpty || missing.nonEmpty)
      Selection("FULL", ordinary.reason + "; remote ordinary FULL: unknown inputs=" + inputs.unknownPaths.mkString(",") +
        "; missing compile/test coverage=" + missing.mkString(","), p.fullChecks, Vector.empty)
    else ordinary.copy(checks = matching.map(_.check).distinct.sortBy(_.ordinal),
      reason = ordinary.reason + "; remote compile/test and shared-consumer coverage")
  }

  /** Both native merge stages use the retained base, parents and final index.
    * No textual diff size, commit kind or conflict flag establishes equivalence. */
  def selectMergeC(store: N.Store, pending: N.Stage, p: Policy,
    inputs: RepositorySyncDocumentInputs.Assessment): Consequence[Selection] = {
    def _delta_(left: String, right: String): Consequence[Vector[GitTreeChange]] = for {
      before <- GitObjectId.parseC(left)
      after <- GitObjectId.parseC(right)
      changes <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
    } yield changes
    pending.payload.before.mergeBase match {
      case None => Consequence.success(_full_selection(p, "retained merge base is unavailable"))
      case Some(base) => for {
        left <- _delta_(base, pending.payload.before.head)
        right <- pending.payload.mergeHead.map(_delta_(base, _)).getOrElse(N.invalid("merge selection has no retained second parent"))
        candidate <- pending.payload.indexTree.map(_delta_(base, _)).getOrElse(N.invalid("merge selection has no retained candidate tree"))
        read = (blob: GitObjectId) => WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.BlobContent(blob))
          .map(_.valueC.toOption.flatMap(_.text))
        selected <- mergeSelectionC(p, inputs, left, right, candidate, read)
        history = WorkflowSourceHistoryParameters.resolveC(store.core.executionContext).toOption.flatMap(_.rule)
        scope <- mergeLintPathsC(left, right, candidate, read, (path, before, after) =>
          history.exists(rule => WorkflowSourceHistoryRule.matchesDateUpdateC(rule, path, before, after).toOption.contains(true)))
      } yield scopedLintSelection(selected, scope)
    }
  }

  /** File-level lint attribution is separate from the whole-candidate test depth.
    * Unknown or unsupported file evidence remains eligible rather than being silently excluded. */
  private[admission] def mergeLintPathsC(left: Vector[GitTreeChange], right: Vector[GitTreeChange],
    candidate: Vector[GitTreeChange], read: GitObjectId => Consequence[Option[String]],
    history: (String, String, String) => Boolean): Consequence[Vector[String]] = {
    val deltas = Vector(left, right, candidate)
    val paths = deltas.flatten.map(_.path.value).filter(_.endsWith(".scala")).distinct.sorted
    paths.foldLeft(Consequence.success(Vector.empty[String])) { (prior, path) => for {
      selected <- prior
      changes = deltas.map(_.filter(_.path.value == path))
      all = changes.flatten
      bases = all.map(c => c.oldMode -> c.oldBlob).distinct
      regular = changes.forall(_.size <= 1) && bases.size == 1 && all.forall(c =>
        Set("000000", "100644", "100755")(c.oldMode) && Set("000000", "100644", "100755")(c.newMode))
      eligible <- if (!regular) Consequence.success(true) else {
        val nodes = changes.map(_.headOption.map(c => c.newMode -> c.newBlob).getOrElse(bases.head))
        val current = nodes(2)
        if (current._2.isEmpty || nodes.take(2).contains(current)) Consequence.success(false)
        else for {
          text <- read(current._2.get)
          equivalent <- nodes.take(2).foldLeft(Consequence.success(false)) { (previous, parent) => previous.flatMap {
            case true => Consequence.success(true)
            case false if parent._1 != current._1 || parent._2.isEmpty => Consequence.success(false)
            case false => read(parent._2.get).map(before => text.exists(after => before.exists(value =>
              ordinaryScalaCommentsEquivalent(value, after) || history(path, value, after))))
          }}
        } yield !equivalent
      }
    } yield if (eligible) selected :+ path else selected }
  }

  private[admission] def scopedLintSelection(selection: Selection, paths: Vector[String]): Selection =
    selection.copy(checks = selection.checks.flatMap(check =>
      if (!check.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck)) Vector(check)
      else if (paths.isEmpty) Vector.empty else Vector(check.copy(lintPaths = Some(paths)))), lintScope = Some(paths))

  private[admission] def validCommentParent(value: CommentParent): Boolean =
    GitObjectId.parseC(value.tip).isSuccess && GitObjectId.parseC(value.tree).isSuccess &&
      value.changedPaths.nonEmpty && value.changedPaths == value.changedPaths.distinct.sorted &&
      value.changedPaths.forall(path => path.endsWith(".scala") && _source_path(path) &&
        RepositorySyncNativeConflictInput.relative(path))

  private[admission] def retainedCommentChecks(selection: Selection): Boolean =
    selection.lintScope.contains(Vector.empty) && selection.checks.nonEmpty &&
      selection.reused.map(_.check) == selection.checks.map(_.identity) &&
      selection.checks.forall(!_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck)) &&
      selection.reused.forall(ref => ref.validation.nonEmpty && ref.closure.nonEmpty)

  /** Compare the complete candidate with one parent, including mode and
    * every path outside the conflict hunks. Unknown blob text is inconclusive.
    */
  private[admission] def commentOnlyChangesC(changes: Vector[GitTreeChange],
    read: GitObjectId => Consequence[Option[String]]): Consequence[Boolean] = {
    val eligible = changes.nonEmpty && changes.map(_.path).distinct.size == changes.size &&
      changes.forall(change => _source_path(change.path.value) && change.path.value.endsWith(".scala") &&
        change.oldMode == change.newMode && Set("100644", "100755")(change.oldMode) &&
        change.oldBlob.nonEmpty && change.newBlob.nonEmpty)
    if (!eligible) Consequence.success(false)
    else changes.foldLeft(Consequence.success(true)) { (prior, change) => prior.flatMap {
      case false => Consequence.success(false)
      case true => for {
        before <- read(change.oldBlob.get)
        after <- read(change.newBlob.get)
      } yield before.exists(old => after.exists(text => ordinaryScalaCommentsEquivalent(old, text)))
    }}
  }

  private[admission] def commentCoverage(selection: Selection, evidence: Evidence): Option[Vector[(V.Check, V.Receipt)]] = {
    val required = selection.checks.filter(!_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
    val checked = required.flatMap { check =>
      val compatible = evidence.checks.filter(original =>
        original == check || (check.testScope.contains("admission") && original == check.copy(testScope = None)))
      compatible match {
        case Vector(original) if original.setupRequired.isEmpty =>
          evidence.receipts.filter(receipt => receipt.identity == original.identity && receipt.externalCapture.isEmpty &&
            V.productSuccessful(receipt, original)) match {
            case Vector(receipt) => Some(original -> receipt)
            case _ => None
          }
        case _ => None
      }
    }
    Option.when(evidence.ordinaryInputs && required.nonEmpty && checked.size == required.size)(checked)
  }

  private[admission] def reuseCommentParentC(store: N.Store, pending: N.Stage, policy: V.Policy,
    program: Policy, selection: Selection): Consequence[Option[(Selection, Map[String, V.Receipt])]] = {
    type Product = (Selection, Map[String, V.Receipt])
    val absent = Option.empty[Product]
    if (selection.setupReason.nonEmpty || policy.setupRequired.nonEmpty || policy.dependencyInputs.nonEmpty ||
        RepositorySyncConsumedInputs.related(store.core) || policy.assessment.exists(_.detailedReview == "required"))
      Consequence.success(absent)
    else {
      def _delta_(left: String, right: String): Consequence[Vector[GitTreeChange]] = for {
        from <- GitObjectId.parseC(left)
        to <- GitObjectId.parseC(right)
        actual <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(from, to)).flatMap(_.valueC)
      } yield actual
      def _read_(blob: GitObjectId): Consequence[Option[String]] =
        WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.BlobContent(blob))
          .map(_.valueC.toOption.flatMap(_.text))
      def _qualify_(parent: String, evidence: Evidence): Consequence[Option[Product]] =
        commentCoverage(selection, evidence) match {
          case None => Consequence.success(absent)
          case Some(checked) => (for {
            parentdelta <- _delta_(parent, evidence.tree)
            actual <- if (parentdelta.nonEmpty) Consequence.success(absent) else for {
              changes <- _delta_(parent, pending.payload.indexTree.get)
              equivalent <- commentOnlyChangesC(changes, _read_)
              proof = CommentParent(parent, evidence.tree, changes.map(_.path.value).sorted)
              refs = checked.map((check, _) => Reuse(check.identity, evidence.validation, evidence.closure, evidence.review))
              checks = checked.map(_._1)
              depth = if (checks.exists(check => check.sbtKind.contains(WorkflowSbtValidation.Kind.Test) &&
                check.effectiveTestScope == SbtTestScope.Full)) "FULL" else selection.depth
              retained = selection.copy(depth = depth,
                reason = "Only ordinary Scala comments differ from verified parent " + parent +
                  "; its compatible successful checks remain applicable",
                checks = checks, reused = refs, lintScope = Some(Vector.empty), commentParent = Some(proof))
            } yield Option.when(equivalent && validCommentParent(proof) && retainedCommentChecks(retained))(
              retained -> checked.map((check, receipt) => check.identity -> receipt).toMap)
          } yield actual).recover(_ => absent)
        }
      for {
        local <- RepositorySyncLocalMain.checkedLocalC(store, pending, policy)
        localTip = pending.payload.before.head
        remote = pending.payload.mergeHead.toVector
        evidence = local.map { previous =>
          val checked = previous.checked.payload.validation.get
          Evidence(previous.source.payload.indexTree.get, previous.validation, previous.closure,
            checked.selected, checked.receipts.drop(2), None, ordinaryInputs = checked.dependencyInputs.isEmpty)
        }
        byLocal <- evidence.fold(Consequence.success(absent))(_qualify_(localTip, _))
        selected <- program.priorEvidence.foldLeft(Consequence.success(byLocal)) { (prior, source) =>
          prior.flatMap {
            case reused @ Some(_) => Consequence.success(reused)
            case None => store.declaration.programEvidence match {
              case None => Consequence.success(absent)
              case Some(port) => port.loadC(source, store).map(Some(_)).recover(_ => None).flatMap {
                case None => Consequence.success(absent)
                case Some(observed) => (Vector(localTip) ++ remote).distinct.foldLeft(Consequence.success(absent)) {
                  (checked, parent) => checked.flatMap {
                    case value @ Some(_) => Consequence.success(value)
                    case None => _qualify_(parent, observed)
                  }
                }
              }
            }
          }
        }
      } yield selected
    }
  }

  private def _full_selection(p: Policy, reason: String): Selection =
    Selection("FULL", "FULL: " + reason + "; " + p.reason,
      p.fullChecks.map(check => check.copy(testScope = None)), Vector.empty)

  /** Only the runtime's inferred default distinguishes ordinary source from its
    * catch-all FULL scope. Explicit broad declarations remain authoritative. */
  private def _merge_policy(p: Policy): Policy = if (!p.ordinaryMergeSources) p
    else p.copy(fullPaths = p.fullPaths.filterNot(path => path == "src" || path.startsWith("src/")))

  private def _source_path(path: String): Boolean = path.startsWith("src/") &&
    (path.endsWith(".scala") || path.endsWith(".java"))

  /** Pure typed Git evidence boundary, shared by local-main and remote merges.
    * A candidate equal to either complete parent file carries that file through.
    * A different candidate needs ordinary-comment equivalence to a parent;
    * composed/edited logic, non-source consumption and uncertainty require FULL. */
  private[admission] def mergeSelectionC(p: Policy, inputs: RepositorySyncDocumentInputs.Assessment,
    baseToLeft: Vector[GitTreeChange], baseToRight: Vector[GitTreeChange], baseToCandidate: Vector[GitTreeChange],
    readBlob: GitObjectId => Consequence[Option[String]]): Consequence[Selection] = {
    val scopepolicy = _merge_policy(p)
    val ordinary = select(scopepolicy, inputs)
    val affected = (inputs.consumedPaths ++ inputs.unknownPaths).distinct.sorted
    val uncertain = inputs.unknownPaths.nonEmpty || inputs.binaryPaths.nonEmpty || inputs.submoduleChanges
    val broader = affected.exists(covers(scopepolicy.fullPaths, _))
    val nonsource = affected.filterNot(_source_path)
    val deltas = Vector(baseToLeft, baseToRight, baseToCandidate)
    val paths = (affected ++ inputs.changedPaths.filter(_source_path)).distinct
    if (inputs.documentOnly && paths.isEmpty) Consequence.success(Selection("DOCUMENT", inputs.reason, Vector.empty, Vector.empty))
    else if (uncertain || broader || nonsource.nonEmpty || ordinary.depth == "FULL")
      Consequence.success(_full_selection(p, "broader, consumed non-source or uncertain input coverage; " + ordinary.reason))
    else paths.foldLeft(Consequence.success(true)) { (prior, path) => prior.flatMap {
      case false => Consequence.success(false)
      case true =>
        val changes = deltas.map(_.filter(_.path.value == path))
        val all = changes.flatten
        val bases = all.map(change => change.oldMode -> change.oldBlob).distinct
        val regular = all.nonEmpty && changes.forall(_.size <= 1) && bases.size == 1 && all.forall(change =>
          Set("000000", "100644", "100755")(change.oldMode) && Set("000000", "100644", "100755")(change.newMode))
        if (!regular || !_source_path(path)) Consequence.success(false)
        else {
          val nodes = changes.map(_.headOption.map(change => change.newMode -> change.newBlob).getOrElse(bases.head))
          val candidate = nodes(2)
          if (nodes.take(2).contains(candidate)) Consequence.success(true)
          else if (!path.endsWith(".scala") || candidate._2.isEmpty) Consequence.success(false)
          else for {
            text <- readBlob(candidate._2.get)
            equivalent <- nodes.take(2).foldLeft(Consequence.success(false)) { (prior, parent) => prior.flatMap {
              case true => Consequence.success(true)
              case false if parent._1 != candidate._1 || parent._2.isEmpty => Consequence.success(false)
              case false => readBlob(parent._2.get).map(other => text.exists(value => other.exists(ordinaryScalaCommentsEquivalent(value, _))))
            } }
          } yield equivalent
        }
    } }.map { equivalent =>
      val checks = (ordinary.checks ++ p.fullChecks.filter(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))).distinct
      val tests = checks.filter(_.sbtKind.contains(WorkflowSbtValidation.Kind.Test))
      val typed = tests.nonEmpty && tests.forall(check =>
        check.metadata.isEmpty && check.invocation.isEmpty && !check.ordinaryDiscovery)
      if (!equivalent || !typed) _full_selection(p, "integrated/edited logic or unsupported source/typed Test coverage")
      else Selection("ADMISSION", "ADMISSION: final source files carry through one parent or differ only in proven ordinary comments; " + ordinary.reason,
        checks.map(check => if (check.sbtKind.contains(WorkflowSbtValidation.Kind.Test))
          check.copy(testScope = Some("admission")) else check), Vector.empty)
    }
  }

  /** A deliberately conservative Scala lexical equivalence. Code, indentation,
    * newlines, strings and backtick identifiers remain exact. Unsupported XML,
    * interpolators, Unicode escapes, character/symbol literals, doc comments
    * and build/tool directives cannot establish ordinary-comment equivalence. */
  private[admission] def ordinaryScalaCommentsEquivalent(left: String, right: String): Boolean =
    _ordinary_scala(left).exists(value => _ordinary_scala(right).contains(value))

  private def _ordinary_scala(source: String): Option[String] = {
    if (source == null || source.contains("\\u") || source.contains('\r')) return None
    val result = new StringBuilder
    val pendingWhitespace = new StringBuilder
    var index = 0
    while (index < source.length) {
      val char = source.charAt(index)
      if (source.startsWith("//", index) || source.startsWith("/*", index)) {
        val line = source.startsWith("//", index)
        if (source.startsWith("/**", index)) return None
        val start = index
        index += 2
        var depth = if (line) 0 else 1
        while (index < source.length && (if (line) source.charAt(index) != '\n' else depth > 0)) {
          if (!line && source.startsWith("/*", index)) { depth += 1; index += 2 }
          else if (!line && source.startsWith("*/", index)) { depth -= 1; index += 2 }
          else { if (source.charAt(index) == '\n') { pendingWhitespace.clear(); result.append('\n') }; index += 1 }
        }
        if (depth != 0) return None
        val comment = source.substring(start + 2, index).toLowerCase(java.util.Locale.ROOT).trim
        if (comment.exists(char => "@$:#<>!".contains(char)) ||
          Vector("scalafix", "scalafmt", "using ", "require ", "$ivy").exists(comment.contains)) return None
        if (!line) pendingWhitespace.append(' ')
      } else if (char == '"' || char == '`') {
        result.append(pendingWhitespace); pendingWhitespace.clear()
        if (char == '"' && index > 0 && Character.isJavaIdentifierPart(source.charAt(index - 1))) return None
        val triple = source.startsWith("\"\"\"", index)
        val delimiter = if (triple) "\"\"\"" else char.toString
        val start = index
        index += delimiter.length
        var closed = false
        while (index < source.length && !closed) {
          if (source.startsWith(delimiter, index)) { index += delimiter.length; closed = true }
          else if (!triple && char == '"' && source.charAt(index) == '\\') index += 2
          else index += 1
        }
        if (!closed) return None
        result.append(source.substring(start, index))
      } else if (char == '\'' || char == '<') return None
      else if (char == ' ' || char == '\t') { pendingWhitespace.append(char); index += 1 }
      else if (char == '\n') { pendingWhitespace.clear(); result.append(char); index += 1 }
      else { result.append(pendingWhitespace); pendingWhitespace.clear(); result.append(char); index += 1 }
    }
    // Only buffered whitespace outside literals and at end of line is discarded.
    Some(result.toString)
  }

  /** Reclassification keeps the actual issued candidate requirement. It may
    * retain a stronger FULL selection, but cannot promote Admission observations
    * to cover newly consumed non-source, unknown or broad inputs. */
  def selectRetained(p: Policy, inputs: RepositorySyncDocumentInputs.Assessment,
    selected: Vector[V.Check]): Selection = {
    val ordinary = select(_merge_policy(p), inputs)
    if (inputs.documentOnly && selected.nonEmpty) {
      // A mapping that establishes document-only changes adds no product work.
      // Preserve the actual checks, including any deliberately unselected lint.
      val depth = if (selected.exists(_.effectiveTestScope == SbtTestScope.Admission)) "ADMISSION"
        else if (selected.forall(p.fullChecks.contains)) "FULL" else "FOCUSED"
      ordinary.copy(depth = depth, checks = selected)
    } else if (selected.exists(_.effectiveTestScope == SbtTestScope.Admission)) {
      val affected = (inputs.consumedPaths ++ inputs.unknownPaths).distinct
      if (ordinary.depth == "FULL" || inputs.unknownPaths.nonEmpty || inputs.binaryPaths.nonEmpty ||
          inputs.submoduleChanges || affected.exists(path => !_source_path(path)))
        _full_selection(p, "reclassified inputs exceed the retained Admission scope")
      else ordinary.copy(depth = "ADMISSION", checks =
        (ordinary.checks ++ p.fullChecks.filter(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))).distinct.map(check =>
        selected.find(original => original.copy(testScope = None) == check).getOrElse(check)))
    } else if (selected == p.fullChecks) ordinary.copy(depth = "FULL", checks = p.fullChecks)
    else ordinary
  }

  def registeredCheck(check: V.Check, checks: Vector[V.Check]): Boolean =
    belongs(check, checks) || (check.scopeValid && check.testScope.nonEmpty && belongs(check.copy(testScope = None), checks))

  /** Native local-hop reuse preserves the original product observations. Current
    * structural checks and semantic review still belong to the remote candidate.
    */
  def reuseLocalC(store: N.Store, pending: N.Stage, policy: V.Policy,
    p: Policy, current: Selection, retained: Vector[Reuse]): Consequence[Option[(Selection, Map[String, V.Receipt])]] =
    RepositorySyncLocalMain.checkedLocalC(store, pending, policy).flatMap {
      case None => Consequence.success(None)
      case Some(prior) =>
        val state = prior.checked.payload.validation.get
        val plan = for {
          inputs <- state.inputs
          impact <- state.impact
          if impact.checks == current.checks && state.selected == current.checks && current.checks.nonEmpty &&
            state.selected.forall(check => belongs(check.copy(testScope = None), p.checks)) &&
            ((state.selected.exists(_.sbtKind.contains(WorkflowSbtValidation.Kind.Compile)) &&
              state.selected.exists(check => check.sbtKind.contains(WorkflowSbtValidation.Kind.Test) ||
                check.sbtKind.contains(WorkflowSbtValidation.Kind.TestOnly))) ||
              state.selected.exists(check => check.sbtKind.contains(WorkflowSbtValidation.Kind.Test) && check.effectiveTestScope == SbtTestScope.Admission) ||
              state.selected.exists(check => check.ordinaryDiscovery && state.receipts.exists(receipt =>
                receipt.identity == check.identity && receipt.group.exists(_.successful)))) &&
            state.receipts.drop(2).zip(state.selected).forall((receipt, check) =>
              receipt.externalCapture.isEmpty && receipt.identity == check.identity && V.productSuccessful(receipt, check))
        } yield impact
        plan match {
          case None => Consequence.success(None)
          case Some(current) => for {
            oldtree <- GitObjectId.parseC(prior.source.payload.indexTree.get)
            newtree <- GitObjectId.parseC(pending.payload.indexTree.get)
            delta <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(oldtree, newtree)).flatMap(_.valueC)
            assessment <- RepositorySyncDocumentInputs.assessChangesC(delta, store.declaration.documentInputs, blob =>
              WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.BlobContent(blob))
                .map(_.valueC.toOption.map(_.text.nonEmpty)))
            equivalent = assessment.documentOnly && assessment.binaryPaths.isEmpty && !assessment.submoduleChanges &&
              !delta.exists(change => covers(p.fullPaths ++ p.coverage.flatMap(_.inputPaths), change.path.value))
            _ <- V.preconditionsC(store, pending)
            reusable = state.selected.map(check => check -> Reuse(check.identity, prior.validation, prior.closure, None))
              .collect { case (check, reference) if reusableProductCheck(check, reference, retained) => reference }
          } yield Option.when(equivalent && reusable.nonEmpty)((current.copy(reason =
            "REUSED: successful actual local-hop checks; checked validation inputs are unchanged; " + current.reason,
            reused = reusable), state.receipts.drop(2).filter(receipt => reusable.exists(_.check == receipt.identity))
            .map(receipt => receipt.identity -> receipt).toMap))
        }
    }

  def prepareC(store: N.Store, pending: N.Stage, inputs: RepositorySyncDocumentInputs.Assessment,
    p: Policy): Consequence[(Selection, Map[String, V.Receipt])] = for {
    _ <- validateC(p)
    selection <- selectMergeC(store, pending, p, inputs)
    _ <- if (selection.checks.nonEmpty) Consequence.unit else N.invalid("changed program inputs have no selected coverage")
    result <- reuseForTreeC(store, pending.payload.indexTree.get, p, selection)
    _ <- V.preconditionsC(store, pending)
  } yield result

  /** Reuse against the actual prepared purpose tree, not the excluded source worktree.
    * The owning native purpose route separately binds its candidate/source facts.
    */
  def reuseForTreeC(store: N.Store, candidateTree: String, p: Policy,
    selection: Selection, retained: Vector[Reuse] = Vector.empty,
    missingEvidenceIsOptional: Boolean = false): Consequence[(Selection, Map[String, V.Receipt])] = for {
    _ <- validateC(p)
    _ <- selection.fullCoverageSetupReason.fold(Consequence.unit)(N.invalid[Unit])
    prior <- p.priorEvidence.foldLeft(Consequence.success(Vector.empty[Evidence])) { (before, source) => for {
      values <- before
      observed <- store.declaration.programEvidence match {
        case Some(port) if missingEvidenceIsOptional => port.loadC(source, store).map(Some(_)).recover(_ => None)
        case Some(port) => port.loadC(source, store).map(Some(_))
        case None if missingEvidenceIsOptional => Consequence.success(None)
        case None => N.invalid("native prior evidence reader is absent")
      }
    } yield values ++ observed }
    result <- prior.foldLeft(Consequence.success((selection, Map.empty[String, V.Receipt]))) { (before, evidence) => for {
      current <- before
      oldTree <- GitObjectId.parseC(evidence.tree)
      newTree <- GitObjectId.parseC(candidateTree)
      delta <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(oldTree, newTree)).flatMap(_.valueC)
      reusable = selection.checks.filterNot(c => current._2.contains(c.identity)).filter { check =>
        reusableProductCheck(check, Reuse(check.identity, evidence.validation, evidence.closure, evidence.review), retained) &&
          // unittest discovery may consume flat files and imports outside the
          // conventional src/tests roots. Do not infer equivalence for its
          // default from that incomplete path inventory.
          defaultDiscoveryReuseAllowed(check.native, delta.isEmpty) &&
          p.coverage.find(coverage => coverage.check == check || coverage.check == check.copy(testScope = None)).exists(coverage => !delta.exists(c => covers(coverage.inputPaths, c.path.value))) &&
          evidence.checks.contains(check) && evidence.receipts.exists(r => r.identity == check.identity && V.productSuccessful(r, check))
      }
      receipts = reusable.map(c => c.identity -> evidence.receipts.find(_.identity == c.identity).get).toMap
      refs = reusable.map(c => Reuse(c.identity, evidence.validation, evidence.closure, evidence.review))
    } yield (current._1.copy(reused = current._1.reused ++ refs), current._2 ++ receipts) }
  } yield result

  /** Coverage equivalence does not establish a new FixCheck's policy or diff base.
    * Confirm an already selected reference during reconstruction of its original validation.
    */
  private[admission] def reusableProductCheck(check: V.Check, reference: Reuse, retained: Vector[Reuse]): Boolean =
    !check.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck) || retained.contains(reference)

  private[admission] def defaultDiscoveryReuseAllowed(request: Option[WorkflowValidation.Request], sameTree: Boolean): Boolean =
    !request.exists(_.successPolicy == "unittest-complete") || sameTree

  /** Composition receives the existing managed native storage. These are reads
    * of actual Start, validation and committed Step closure, never caller claims.
    */
  def evidencePort(storage: WorkflowComponentStorage): EvidencePort = new EvidencePort {
    def loadC(source: Prior, store: N.Store): Consequence[Evidence] = for {
      starts <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
      start <- starts.loadRetainedC(GoalPhaseNativeRun.reference(source.session))(using store.core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(N.invalid("prior native GoalPhase Start is absent")))
      _ <- if (start.receipt.payload.value.root == store.original.repositoryRoot &&
          start.receipt.payload.value.branch == store.context.localBranch &&
          start.receipt.payload.value.participantIdentity == store.context.participantIdentity)
        Consequence.unit else N.invalid("prior native evidence crosses repository/branch/principal")
      validations <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, GoalPhaseNativeValidation.codec)
      validation <- validations.loadRetainedC(WorkflowMechanicalTransition.Reference(source.validation, "1"))(using store.core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(N.invalid("prior native validation is absent")))
      closures <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, GoalPhaseNativeClosure.codec)
      closure <- closures.loadRetainedC(WorkflowMechanicalTransition.Reference(source.closure, "1"))(using store.core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(N.invalid("prior committed native Step closure is absent")))
      instances <- storage.bindInstancesC()(using store.core.executionContext)
      identity = org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity(source.session)
      current <- instances.loadC(identity)(using store.core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(N.invalid("prior native instance is absent")))
      validationPrefix <- GoalPhaseNativeHistory.prefixC(current, validation.receipt.next.revision)
      closurePrefix <- GoalPhaseNativeHistory.prefixC(current, closure.receipt.next.revision)
      _ <- if (validationPrefix == validation.receipt.next && closurePrefix == closure.receipt.next) Consequence.unit
        else N.invalid("prior evidence crosses its actual native instance history")
      v = validation.receipt.payload.value
      c = closure.receipt.payload.value
      _ <- if (validation.receipt.next.identity.value == source.session && closure.receipt.next.identity.value == source.session &&
          validation.receipt.next.revision.value < closure.receipt.next.revision.value &&
          c.input.instance == source.session && c.input.step == v.step && c.input.candidate == v.candidate &&
          c.commit.exists(_.tree == v.candidate.tree) && v.outcome.contains("passed") &&
          v.receipts.size == v.selected.size && GoalPhaseNativeValidation.successful(v.receipts, v.selected) &&
          (c.input.reviewEvidence.nonEmpty || c.input.admission.exists(_.assessment.branch == "admit")))
        Consequence.unit else N.invalid("prior evidence is not applicable successful validation with actual accepted Step closure")
    } yield Evidence(v.candidate.tree, source.validation, source.closure,
      v.selected.filter(c => c.metadata.isEmpty && c.hostIdentity.isEmpty && c.operation.isEmpty && c.dependency.isEmpty)
        .map(c => V.Check(c.identity, c.ordinal, c.kind, testScope = c.testScope)), v.receipts, c.input.reviewEvidence,
      ordinaryInputs = v.dependency.isEmpty && v.dependencyExecutions.isEmpty && v.dependencySource.isEmpty && v.sourceConsumption.isEmpty)
  }

  /** Validation reuse alone never establishes review. The exact complete tree
    * and the actual accepted native Step closure must retain reviewer evidence.
    */
  def reusableReviewC(store: N.Store, tree: String, policy: Policy): Consequence[Option[org.goldenport.cncf.workflow.ContextReference]] =
    policy.priorEvidence.foldLeft(Consequence.success(Option.empty[org.goldenport.cncf.workflow.ContextReference])) { (prior, source) =>
      prior.flatMap {
        case value @ Some(_) => Consequence.success(value)
        case None => store.declaration.programEvidence.map(_.loadC(source, store)).getOrElse(N.invalid("prior purpose review has no native evidence reader"))
          .map(value => if (value.tree == tree && value.review.nonEmpty)
            Some(org.goldenport.cncf.workflow.ContextReference(value.closure, "1")) else None)
      }
    }

  private def json(value: ConfigurationValue): Json = value match {
    case ConfigurationValue.StringValue(v) => Json.fromString(v)
    case ConfigurationValue.NumberValue(v) => Json.fromBigDecimal(v)
    case ConfigurationValue.BooleanValue(v) => Json.fromBoolean(v)
    case ConfigurationValue.ListValue(v) => Json.fromValues(v.map(json))
    case ConfigurationValue.ObjectValue(v) => Json.obj(v.toVector.map((k, v) => k -> json(v))*)
    case ConfigurationValue.NullValue => Json.Null
  }
}
