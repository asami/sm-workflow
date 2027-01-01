package org.simplemodeling.textus.smworkflow.admission

import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{GitExecutionOutcome, GitIndexCheck, GitObjectId, GitOperation, GitTreeChange,
  ProcessExecutionResult, ProcessExecutionTermination, SbtDurableExecutionAttempt, SbtExecutionAttempt, SbtExecutionResult, SbtTarget, SbtTestScope,
  ValidationCheckExecutionAttempt, ValidationCheckId, ValidationCheckTarget, ScalaToolApplyTarget}
import org.goldenport.cncf.workspace.*
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.validation.ValidationDiscoveryV1 as D
import GoalPhaseNativeMetadata.given
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import RepositorySyncNativeProgressStore as N
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E
import WorkflowValidation.given

/** Actual managed checks, with native intent/result boundaries. Nothing here
  * accepts a caller's success claim or runs an unrecorded retained intent again.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 29, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncNativeMergeValidation {
  final case class Invocation(hostIdentity: String, inventory: D.Inventory,
    reference: D.OperationReference, mode: String)
  object Invocation {
    given Encoder[Invocation] = deriveEncoder
    given Decoder[Invocation] = deriveDecoder
  }
  final case class Check(identity: String, ordinal: Int, kind: WorkflowSbtValidation.Kind = WorkflowSbtValidation.Kind.Test,
    workspace: Option[String] = None, setupRequired: Option[String] = None,
    metadata: Option[GoalPhaseNativeMetadata.Profile] = None, invocation: Option[Invocation] = None, ordinaryDiscovery: Boolean = false,
    testScope: Option[String] = None, lintPaths: Option[Vector[String]] = None,
    native: Option[WorkflowValidation.Request] = None,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None) {
    def sbtKind: Option[WorkflowSbtValidation.Kind] = if (native == null || native.nonEmpty) None else Option(kind)
    def effectiveTestScope: SbtTestScope = if (testScope.contains("admission")) SbtTestScope.Admission else SbtTestScope.Full
    def scopeValid: Boolean = native != null && kind != null && (if (native.nonEmpty) kind == WorkflowSbtValidation.Kind.Test && native.exists(r => r != null && r.check == identity && r.workspace == workspaceIdentity && r.binding != null && r.binding.nonEmpty) && metadata.isEmpty && invocation.isEmpty && !ordinaryDiscovery && testScope.isEmpty && lintPaths.isEmpty else true) && metadata != null && invocation != null && lintPaths != null && lintPaths.forall(paths => kind == WorkflowSbtValidation.Kind.FixCheck && paths.nonEmpty && paths.distinct == paths && paths.forall(org.simplemodeling.scalalint.ScalaLintDelta.pathValid)) && testScope != null && testScope.forall(scope => kind == WorkflowSbtValidation.Kind.Test &&
      scope == "admission" && !ordinaryDiscovery && metadata.isEmpty && invocation.isEmpty) &&
      testOnlySuites != null && testOnlySuites.forall(suites => suites.valid && kind == WorkflowSbtValidation.Kind.TestOnly &&
        native.isEmpty && metadata.isEmpty && invocation.isEmpty && !ordinaryDiscovery)
    def workspaceIdentity: String = workspace.getOrElse("sm-workflow-repository-validation-" + ordinal)
  }
  object Check {
    given Encoder[Check] = Encoder.instance(value => {
      val fields = Json.obj("identity" -> value.identity.asJson, "ordinal" -> value.ordinal.asJson)
      val kind = if (value.native.nonEmpty || value.sbtKind.contains(WorkflowSbtValidation.Kind.Test)) fields else fields.mapObject(_.add("kind", value.kind.asJson))
      val workspace = value.workspace.fold(kind)(workspace => kind.mapObject(_.add("workspace", workspace.asJson)))
      val setup = value.setupRequired.fold(workspace)(reason => workspace.mapObject(_.add("setupRequired", reason.asJson)))
      val metadata = value.metadata.fold(setup)(profile => setup.mapObject(_.add("metadata", profile.asJson)))
      val invocation = value.invocation.fold(metadata)(invocation => metadata.mapObject(_.add("invocation", invocation.asJson)))
      val ordinary = if (value.ordinaryDiscovery) invocation.mapObject(_.add("ordinaryDiscovery", Json.True)) else invocation
      val scoped = value.testScope.fold(ordinary)(scope => ordinary.mapObject(_.add("testScope", scope.asJson)))
      val lint = value.lintPaths.fold(scoped)(paths => scoped.mapObject(_.add("lintPaths", paths.asJson)))
      val native = value.native.fold(lint)(request => lint.mapObject(_.add("native", request.asJson)))
      value.testOnlySuites.fold(native)(s => native.mapObject(_.add("testClasses", s.asJson)))
    })
    given Decoder[Check] = Decoder.instance(cursor => for {
      identity <- cursor.get[String]("identity")
      ordinal <- cursor.get[Int]("ordinal")
      native <- GoalPhaseNativeMetadata.optional[WorkflowValidation.Request](cursor, "native")
      _ <- Either.cond(native.isEmpty || cursor.downField("kind").focus.isEmpty, (), DecodingFailure("Native check cannot contain an SBT kind", cursor.history))
      kind <- if (native.nonEmpty) Right(WorkflowSbtValidation.Kind.Test) else WorkflowSbtValidation.checkKind(cursor)
      workspace <- GoalPhaseNativeMetadata.optional[String](cursor, "workspace")
      setup <- GoalPhaseNativeMetadata.optional[String](cursor, "setupRequired")
      metadata <- GoalPhaseNativeMetadata.optional[GoalPhaseNativeMetadata.Profile](cursor, "metadata")
      invocation <- GoalPhaseNativeMetadata.optional[Invocation](cursor, "invocation")
      ordinary <- GoalPhaseNativeMetadata.optional[Boolean](cursor, "ordinaryDiscovery")
      scope <- GoalPhaseNativeMetadata.optional[String](cursor, "testScope")
      lint <- GoalPhaseNativeMetadata.optional[Vector[String]](cursor, "lintPaths")
      suites <- GoalPhaseNativeMetadata.optional[WorkflowSbtValidation.TestOnlySuites](cursor, "testClasses")
      check = Check(identity, ordinal, kind, workspace, setup, metadata, invocation, ordinary.getOrElse(false), scope, lint, native, suites)
      _ <- Either.cond(check.scopeValid, (), DecodingFailure("Invalid repository Test scope", cursor.history))
      _ <- Either.cond(workspace.forall(value => org.goldenport.cncf.workspace.WorkspaceId.parseC(value).isSuccess), (),
        DecodingFailure("Invalid validation workspace", cursor.history))
    } yield check)
  }
  final case class Policy(identity: String, revision: Int, mode: String, reason: String, checks: Vector[Check],
    assessment: Option[RepositorySyncMergeAssessment.Policy] = None,
    impact: Option[RepositorySyncProgramImpact.Policy] = None,
    setupRequired: Option[String] = None,
    dependencyInputs: Option[Json] = None,
    pythonDefaultInputs: Option[Vector[String]] = None,
    skipUnregistered: Boolean = false, pythonDefaultUnregistered: Boolean = false,
    ordinaryDiscoveryInputs: Option[Vector[String]] = None) {
    /** Already selected effects retain their original obligations on upgrade.
      * All fields describing those obligations continue to compare exactly. */
    def matchesRetained(retained: Policy): Boolean = this == retained ||
      (!retained.skipUnregistered && skipUnregistered &&
        copy(skipUnregistered = false, pythonDefaultUnregistered = false, ordinaryDiscoveryInputs = None) == retained)

    def validateC: Consequence[Unit] = if (id(identity) && revision > 0 && reason != null &&
        reason.trim.nonEmpty && checks != null &&
        checks.forall(c => c != null && id(c.identity) && !Set("index-local", "index-remote")(c.identity) &&
          c.scopeValid && c.ordinal > 0) && checks.map(_.identity).distinct.size == checks.size &&
        checks.map(_.ordinal).distinct.size == checks.size &&
        assessment != null && impact != null && setupRequired != null && dependencyInputs != null &&
        pythonDefaultInputs != null && pythonDefaultInputs.forall(paths => paths != null && paths.nonEmpty &&
          paths.distinct == paths && paths.forall(RepositorySyncNativeConflictInput.relative) && impact.nonEmpty) &&
        ordinaryDiscoveryInputs != null && ordinaryDiscoveryInputs.forall(paths => paths != null && paths.nonEmpty &&
          paths.distinct == paths && paths.forall(RepositorySyncNativeConflictInput.relative) && impact.nonEmpty) &&
        (!pythonDefaultUnregistered || skipUnregistered && pythonDefaultInputs.nonEmpty) &&
        setupRequired.forall(value => value != null && value.trim.nonEmpty && !value.exists(_.isControl)) &&
        ((mode == "explicit-no-product-tests" && checks.isEmpty) || (mode == "required" && checks.nonEmpty)))
      assessment.fold(Consequence.unit)(RepositorySyncMergeAssessment.validateC)
      else N.invalid("pending-merge validation policy is incomplete or contradictory")
  }
  object Policy {
    given Encoder[Policy] = deriveEncoder[Policy].mapJson(_.mapObject(_.filter {
      case ("assessment" | "impact" | "setupRequired" | "dependencyInputs" | "pythonDefaultInputs" | "ordinaryDiscoveryInputs", value) =>
        !value.isNull
      case ("skipUnregistered" | "pythonDefaultUnregistered", value) => value.asBoolean.contains(true)
      case _ => true
    }))
    private val _decoder: Decoder[Policy] = deriveDecoder
    given Decoder[Policy] = Decoder.instance(cursor => for {
      value <- _decoder.tryDecode(cursor.value.mapObject(fields =>
        Vector("skipUnregistered", "pythonDefaultUnregistered").foldLeft(fields) { (current, field) =>
          if (current.contains(field)) current else current.add(field, Json.False)
        }).hcursor)
      setup <- GoalPhaseNativeMetadata.optional[String](cursor, "setupRequired")
    } yield value.copy(setupRequired = setup))
  }
  private[admission] def withoutFixCheckAssessment(policy: RepositorySyncMergeAssessment.Policy): RepositorySyncMergeAssessment.Policy =
    if (policy.scalaLint == "not-applicable") policy
    else policy.copy(scalaLint = "not-applicable", lintReason = "FixCheck was disabled for this RepositorySync Session")

  private[admission] def withoutFixCheckC(policy: Policy): Consequence[Policy] = {
    val checks = policy.checks.filterNot(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
    if (policy.mode == "required" && checks.isEmpty)
      N.invalid("FixCheck was disabled and no other repository product validation is configured")
    else Consequence.success(policy.copy(checks = checks,
      assessment = policy.assessment.map(withoutFixCheckAssessment),
      impact = policy.impact.flatMap(RepositorySyncProgramImpact.withoutFixCheck)))
  }
  final case class Receipt(identity: String, termination: String, exitCode: Option[Int], stdout: String, stderr: String,
    sbt: Option[WorkflowSbtValidation.Facts] = None,
    processObservation: Option[ProcessExecutionResult] = None,
    group: Option[RepositorySyncProgramImpact.Group] = None,
    externalCapture: Option[WorkflowSbtCapture.ExternalReference] = None,
    carLint: Option[GoalPhaseCarLint.Observation] = None,
    lintAttestation: Option[ScalaLintRepair.Attestation] = None,
    common: Option[WorkflowValidation.Attempt] = None,
    executionWorkspace: Option[String] = None,
    observedTarget: Option[WorkflowSbtValidation.ObservedTarget] = None,
    native: Option[WorkflowValidation.NativeObservation] = None,
    compilerEvidence: Option[CompilerEvidence] = None,
    managedSbt: Option[WorkflowSbtCompletion.Reference] = None) {
    def sbtProgram: Option[String] = managedSbt.map(_.program).orElse(processObservation.map(_.safeProgramIdentity))
  }
  final case class CompilerEvidence(head: String, tree: String, sidecar: String) derives io.circe.Codec.AsObject
  object Receipt {
    private val _car_lint_schema = "sm-workflow.native-car-lint-receipt.v1"
    private val _managed_sbt_schema = "sm-workflow.managed-sbt-completion.v1"

    // Public Record serialization omits null-valued optional fields. Restrict
    // equivalence to these two legacy Facts fields; all other fields, including
    // unknown or nested fields, must still match the typed encoding exactly.
    private def externalFactsMatch(facts: WorkflowSbtValidation.Facts, raw: Json): Boolean = {
      val normalized = raw.mapObject { fields =>
        Vector("selection", "reason").foldLeft(fields) { (prior, key) =>
          if (prior.contains(key)) prior else prior.add(key, Json.Null)
        }
      }
      facts.asJson == normalized
    }
    given Encoder[Receipt] = Encoder.instance(value => {
      if (value.managedSbt.nonEmpty) {
        Json.obj("schemaVersion" -> _managed_sbt_schema.asJson, "identity" -> value.identity.asJson,
          "sbt" -> value.sbt.get.asJson, "completion" -> value.managedSbt.get.asJson)
      } else if (value.native.nonEmpty) {
        Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-validation-check.v1"),
          "identity" -> value.identity.asJson, "native" -> value.native.get.asJson)
      } else if (value.carLint.nonEmpty) {
        val observation = value.carLint.get
        Json.obj("schemaVersion" -> _car_lint_schema.asJson, "identity" -> value.identity.asJson,
          "root" -> observation.root.asJson, "process" -> WorkflowSbtCapture.encode(observation.process))
      } else if (value.externalCapture.nonEmpty) Json.obj("schemaVersion" -> WorkflowSbtCapture.externalReceiptSchema.asJson,
        "identity" -> value.identity.asJson, "sbt" -> value.sbt.get.asJson,
        "externalCapture" -> value.externalCapture.get.asJson)
      else if (value.group.nonEmpty) Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-sbt-validation-group.v1"),
        "identity" -> value.identity.asJson, "group" -> value.group.get.asJson)
      else if (value.processObservation.nonEmpty) Json.obj("schemaVersion" -> WorkflowSbtCapture.schema.asJson,
        "identity" -> value.identity.asJson, "sbt" -> value.sbt.get.asJson,
        "process" -> WorkflowSbtCapture.encode(value.processObservation.get)).mapObject { fields =>
          val lint = value.lintAttestation.fold(fields)(attestation => fields.add("lintAttestation", attestation.asJson))
          val common = value.common.fold(lint)(attempt => lint.add("common", attempt.asJson))
          val workspace = value.executionWorkspace.fold(common)(w => common.add("executionWorkspace", w.asJson))
          val target = value.observedTarget.fold(workspace)(target => workspace.add("observedTarget", target.asJson))
          value.compilerEvidence.fold(target)(evidence => target.add("compilerEvidence", evidence.asJson))
        }
      else {
      val fields = Json.obj("identity" -> value.identity.asJson, "termination" -> value.termination.asJson,
        "exitCode" -> value.exitCode.asJson, "stdout" -> value.stdout.asJson, "stderr" -> value.stderr.asJson)
      value.sbt.fold(fields)(facts => fields.mapObject(_.add("sbt", facts.asJson)))
      }
    })
    given Decoder[Receipt] = Decoder.instance(cursor => if (cursor.get[String]("schemaVersion").contains(_managed_sbt_schema)) for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == Set("schemaVersion", "identity", "sbt", "completion")), (),
        DecodingFailure("Invalid managed SBT receipt shape", cursor.history))
      identity <- cursor.get[String]("identity")
      facts <- cursor.get[WorkflowSbtValidation.Facts]("sbt")
      completion <- cursor.get[WorkflowSbtCompletion.Reference]("completion")
      receipt = managedSbtReceipt(identity, facts, completion)
      _ <- Either.cond(storedProductOutputValid(receipt), (), DecodingFailure("Invalid managed SBT receipt", cursor.history))
    } yield receipt
    else if (cursor.get[String]("schemaVersion").contains("sm-workflow.native-validation-check.v1")) for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == Set("schemaVersion", "identity", "native")), (), DecodingFailure("Malformed native validation receipt", cursor.history))
      identity <- cursor.get[String]("identity")
      native <- cursor.get[WorkflowValidation.NativeObservation]("native")
      _ <- Either.cond(id(identity) && native.request.check == identity, (), DecodingFailure("Native receipt crosses its check", cursor.history))
    } yield nativeReceipt(identity, native)
    else if (cursor.get[String]("schemaVersion").contains(_car_lint_schema)) for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == Set("schemaVersion", "identity", "root", "process")), (),
        DecodingFailure("Malformed CAR lint receipt", cursor.history))
      identity <- cursor.get[String]("identity")
      rawRoot <- cursor.get[String]("root")
      root <- scala.util.Try(java.nio.file.Path.of(rawRoot)).toEither.left.map(_ => DecodingFailure("Invalid CAR lint root", cursor.history))
      raw <- cursor.get[Json]("process")
      process <- WorkflowSbtCapture.decode(raw).left.map(DecodingFailure(_, cursor.history))
      receipt <- carLintReceiptC(identity, root, process).toOption.toRight(DecodingFailure("Invalid CAR lint process", cursor.history))
    } yield receipt
    else if (cursor.get[String]("schemaVersion").contains("sm-workflow.native-sbt-validation-group.v1")) for {
      identity <- cursor.get[String]("identity")
      group <- cursor.get[RepositorySyncProgramImpact.Group]("group")
      _ <- Either.cond(id(identity) && group.valid, (), DecodingFailure("Invalid ordinary validation group", cursor.history))
    } yield RepositorySyncProgramImpact.groupReceipt(identity, group)
    else if (cursor.get[String]("schemaVersion").contains(WorkflowSbtCapture.externalReceiptSchema)) for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == Set("schemaVersion", "identity", "sbt", "externalCapture")), (),
        DecodingFailure("Malformed external SBT receipt", cursor.history))
      identity <- cursor.get[String]("identity")
      facts <- cursor.get[WorkflowSbtValidation.Facts]("sbt")
      rawFacts <- cursor.get[Json]("sbt")
      reference <- cursor.get[WorkflowSbtCapture.ExternalReference]("externalCapture")
      _ <- Either.cond(id(identity) && facts.valid && externalFactsMatch(facts, rawFacts) && WorkflowSbtCapture.selectedKind(facts.kind) &&
        WorkflowSbtCapture.externalReferenceValid(reference) && reference.association.check == identity, (),
        DecodingFailure("Invalid external SBT observation reference", cursor.history))
    } yield Receipt(identity, "external-unhydrated", None, "", "", Some(facts), None, None, Some(reference))
    else if (cursor.downField("schemaVersion").focus.nonEmpty) for {
      schema <- cursor.get[String]("schemaVersion")
      _ <- Either.cond(schema == WorkflowSbtCapture.schema && cursor.keys.exists(keys =>
        Set(Set("schemaVersion", "identity", "sbt", "process"),
          Set("schemaVersion", "identity", "sbt", "process", "lintAttestation"),
          Set("schemaVersion", "identity", "sbt", "process", "common", "executionWorkspace", "observedTarget"),
          Set("schemaVersion", "identity", "sbt", "process", "lintAttestation", "common", "executionWorkspace", "observedTarget"))(keys.toSet - "compilerEvidence")), (), DecodingFailure("Unknown or malformed raw SBT receipt", cursor.history))
      identity <- cursor.get[String]("identity")
      facts <- cursor.get[WorkflowSbtValidation.Facts]("sbt")
      raw <- cursor.get[Json]("process")
      process <- WorkflowSbtCapture.decode(raw).left.map(DecodingFailure(_, cursor.history))
      attestation <- GoalPhaseNativeMetadata.optional[ScalaLintRepair.Attestation](cursor, "lintAttestation")
      common <- GoalPhaseNativeMetadata.optional[WorkflowValidation.Attempt](cursor, "common")
      workspace <- GoalPhaseNativeMetadata.optional[String](cursor, "executionWorkspace")
      target <- GoalPhaseNativeMetadata.optional[WorkflowSbtValidation.ObservedTarget](cursor, "observedTarget")
      compiler <- GoalPhaseNativeMetadata.optional[CompilerEvidence](cursor, "compilerEvidence")
      _ <- Either.cond(compiler.forall(e => e.head != null && e.head.nonEmpty && e.tree != null && e.tree.nonEmpty &&
        cursor.downField("compilerEvidence").focus.contains(e.asJson) &&
        org.goldenport.cncf.processexecution.SbtCompilerEvidence.decodeRetainedC(e.sidecar, process).isSuccess), (),
        DecodingFailure("Invalid retained compiler evidence", cursor.history))
      _ <- Either.cond(target.forall(t => cursor.downField("observedTarget").focus.contains(t.asJson)), (),
        DecodingFailure("Malformed observed SBT target", cursor.history))
      _ <- Either.cond(workspace.forall(w => WorkspaceId.parseC(w).isSuccess), (),
        DecodingFailure("Invalid execution workspace", cursor.history))
      _ <- Either.cond(common.forall(a => cursor.downField("common").focus.contains(a.asJson)), (),
        DecodingFailure("Malformed common SBT observation", cursor.history))
      _ <- Either.cond(attestation.forall(a => ScalaLintRepair.valid(a) && a.checkIdentity == identity && facts.kind == WorkflowSbtValidation.Kind.FixCheck), (), DecodingFailure("Invalid lint attestation", cursor.history))
      _ <- Either.cond((id(identity) || (identity.startsWith("metadata:") && GoalPhaseNativeMetadata.runtimeIdentityValid(identity))) &&
        WorkflowSbtCapture.valid(process, facts), (), DecodingFailure("Contradictory raw SBT observation", cursor.history))
      _ <- Either.cond(common.forall(WorkflowSbtValidation.commonObservationMatches(_, identity, facts, process, workspace, target)), (),
        DecodingFailure("Contradictory common SBT observation", cursor.history))
    } yield Receipt(identity, WorkflowSbtCapture.termination(process), WorkflowSbtCapture.exitCode(process),
      WorkflowSbtCapture.text(process.stdout).value, WorkflowSbtCapture.text(process.stderr).value, Some(facts), Some(process), lintAttestation = attestation, common = common, executionWorkspace = workspace, observedTarget = target, compilerEvidence = compiler)
    else for {
      identity <- cursor.get[String]("identity")
      termination <- cursor.get[String]("termination")
      exit <- cursor.get[Option[Int]]("exitCode")
      stdout <- cursor.get[String]("stdout")
      stderr <- cursor.get[String]("stderr")
      sbt <- if (cursor.keys.exists(_.exists(_ == "sbt"))) cursor.get[WorkflowSbtValidation.Facts]("sbt").map(Some(_))
        else Right(None)
    } yield Receipt(identity, termination, exit, stdout, stderr, sbt))

    /** The historical merge-repair parent derived six fields, including sbt:null. */
    val mergeRepairEncoder: Encoder[Receipt] = Encoder.instance(value =>
      if (value.managedSbt.nonEmpty || value.native.nonEmpty || value.processObservation.nonEmpty || value.group.nonEmpty ||
          value.externalCapture.nonEmpty || value.carLint.nonEmpty) summon[Encoder[Receipt]].apply(value)
      else Json.obj("identity" -> value.identity.asJson, "termination" -> value.termination.asJson,
        "exitCode" -> value.exitCode.asJson, "stdout" -> value.stdout.asJson,
        "stderr" -> value.stderr.asJson, "sbt" -> value.sbt.asJson))

    val mergeRepairDecoder: Decoder[Receipt] = Decoder.instance(cursor =>
      if (cursor.downField("schemaVersion").focus.nonEmpty) summon[Decoder[Receipt]].apply(cursor)
      else for {
        identity <- cursor.get[String]("identity")
        termination <- cursor.get[String]("termination")
        exit <- cursor.get[Option[Int]]("exitCode")
        stdout <- cursor.get[String]("stdout")
        stderr <- cursor.get[String]("stderr")
        sbt <- cursor.get[Option[WorkflowSbtValidation.Facts]]("sbt")
      } yield Receipt(identity, termination, exit, stdout, stderr, sbt))
  }

  private[admission] def managedSbtReceipt(identity: String, facts: WorkflowSbtValidation.Facts,
    completion: WorkflowSbtCompletion.Reference): Receipt =
    Receipt(identity, completion.termination, completion.exitCode, "", "", Some(facts),
      executionWorkspace = Some(completion.intent.target.workspace.value),
      lintAttestation = completion.intent.target.lintInput.flatMap(ScalaLintRepair.attest(identity, _)), managedSbt = Some(completion))
  def compactExternalC(identity: String, facts: WorkflowSbtValidation.Facts, process: ProcessExecutionResult,
    reference: WorkflowSbtCapture.ExternalReference): Consequence[Receipt] =
    if (id(identity) && facts != null && WorkflowSbtCapture.selectedKind(facts.kind) &&
      WorkflowSbtCapture.externalReferenceValid(reference) && reference.association.check == identity && WorkflowSbtCapture.externalMatches(reference, facts, process))
      Consequence.success(Receipt(identity, WorkflowSbtCapture.termination(process), WorkflowSbtCapture.exitCode(process),
        WorkflowSbtCapture.text(process.stdout).value, WorkflowSbtCapture.text(process.stderr).value,
        Some(facts), Some(process), None, Some(reference)))
    else Consequence.stateConflict("External receipt requires its exact actual selected Test/TestOnly observation")
  /** Hydration is an owner File read; an unhydrated v3 reference cannot pass checks. */
  def hydrateExternalC(core: org.goldenport.cncf.action.ActionCall.Core, receipt: Receipt,
    expected: WorkflowSbtCapture.Association, limits: org.goldenport.cncf.resource.ResourceReadLimits,
    readWorkspace: Option[String] = None): Consequence[Receipt] = for {
    reference <- Option(receipt).flatMap(_.externalCapture).map(Consequence.success)
      .getOrElse(Consequence.stateConflict("External capture reference is absent"))
    facts <- Option(receipt.sbt).flatten.map(Consequence.success).getOrElse(Consequence.stateConflict("External capture facts are absent"))
    _ <- if (expected != null && receipt.identity == expected.check && reference.association == expected && Option(receipt.group).exists(_.isEmpty))
      Consequence.unit else Consequence.stateConflict("External capture owner or check differs")
    process <- WorkflowSbtCapture.hydrateC(core, reference, expected, facts, limits, readWorkspace, verifyEmission = true)
    stdout = WorkflowSbtCapture.text(process.stdout)
    stderr = WorkflowSbtCapture.text(process.stderr)
    _ <- if ((process.stdout.truncated || stdout.textStatus == "complete") &&
      (process.stderr.truncated || stderr.textStatus == "complete")) Consequence.unit
      else Consequence.stateConflict("Hydrated external capture contradicts its text observation")
    hydrated = receipt.copy(termination = WorkflowSbtCapture.termination(process), exitCode = WorkflowSbtCapture.exitCode(process),
      stdout = stdout.value, stderr = stderr.value,
      processObservation = Some(process))
  } yield hydrated
  final case class State(mode: String, reason: String, selected: Vector[Check], sourceRevision: String, receipts: Vector[Receipt],
    inputs: Option[RepositorySyncDocumentInputs.Assessment] = None,
    impact: Option[RepositorySyncProgramImpact.Selection] = None,
    groups: Map[String, RepositorySyncProgramImpact.Group] = Map.empty,
    dependencyInputs: Option[Json] = None,
    sbtIntent: Option[WorkflowSbtCompletion.Intent] = None)
  private given Encoder[State] = deriveEncoder[State].mapJson(_.mapObject(_.filter {
    case ("groups", value) => !value.asObject.exists(_.isEmpty)
    case ("inputs" | "impact" | "dependencyInputs" | "sbtIntent", value) => !value.isNull
    case _ => true
  }))
  private val _state_decoder: Decoder[State] = deriveDecoder
  private given Decoder[State] = Decoder.instance(cursor => _state_decoder.tryDecode(
    if (cursor.downField("groups").focus.isEmpty) cursor.value.mapObject(_.add("groups", Json.obj())).hcursor else cursor))
  private[admission] val stateCodec = new WorkflowResultJsonV1.PayloadCodec[State] {
    val typeIdentity = "RepositorySyncNativeValidationState"
    def encode(value: State): Json = value.asJson
    def decode(value: Json): Either[String, State] =
      Option(value).toRight("native validation facts are missing").flatMap(_.as[State].left.map(_.message))
  }

  def waitC(store: N.Store, pending: N.Stage, policy: Option[Policy],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port] = None,
    namespace: String = ""): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    observed <- policy match {
      case Some(value) => advanceWithSetupC(store, pending, value, namespace)
      case None => Consequence.success(pending -> Option.empty[String])
    }
    (stage, setup) = observed
    detail = stage.payload.stage match {
      case "PendingMergePrepared" if setup.nonEmpty => setup.get
      case "MergeValidated" => "Actual selected merge checks passed. Independent semantic review, commit, push and convergence remain incomplete."
      case "ValidationPreparationRejected" =>
        RepositorySyncMergeCheckContinuation.preparationMessage(stage.payload.validationPreparation)
      case "ValidationChecking" if stage.payload.validation.exists(s => !successful(s.receipts, selected = s.selected)) =>
        "Actual failed or indeterminate validation is retained. Repair or Human direction is required; checks are not replayed."
      case "ValidationChecking" => "A retained check intent has no recorded result. Validation is indeterminate; no automatic replay."
      case _ => "An explicit host validation policy is required. No product-test skip, review acceptance or convergence is inferred."
    }
    wire <- if (stage.payload.stage == "MergeValidated" && review.nonEmpty) review.get.advanceC(store.identity, store.core)
      else Consequence.success(WorkflowRetainedSnapshot.withRepositoryValidation(store, stage,
        NativeWorkflowOperationOutput.repositoryWait(stage.record.identity.value, detail,
          if (setup.nonEmpty) "ValidationSetupRequired" else stage.payload.stage)))
  } yield wire

  def advanceC(store: N.Store, pending: N.Stage, policy: Policy, namespace: String = ""): Consequence[N.Stage] =
    advanceWithSetupC(store, pending, policy, namespace).map(_._1)

  private[admission] def qualifyCompletedMergeC(store: N.Store, candidate: N.Candidate, source: N.Stage,
    policy: Policy): Consequence[Unit] = for {
    selected <- advanceWithSetupC(store, candidate.pending, policy, candidate.namespace, retainedOnly = true)
    _ <- if (selected._2.isEmpty && selected._1.payload == source.payload) Consequence.unit
      else N.invalid("retained review validation differs from the currently applicable merge checks")
  } yield ()

  private[admission] def advanceWithSetupC(store: N.Store, pending: N.Stage, policy: Policy, namespace: String,
    retainedOnly: Boolean = false): Consequence[(N.Stage, Option[String])] = for {
    _ <- policy.validateC
    _ <- if (pending.payload.stage == "PendingMergePrepared" && pending.payload.indexTree.nonEmpty &&
        pending.payload.mergeHead.nonEmpty && pending.payload.after.nonEmpty) Consequence.unit
      else N.invalid("validation requires the genuine selected pending merge")
    inputs <- if (store.declaration.runtimeCleanSync) RepositorySyncDocumentInputs.captureC(store, pending).map(Some(_))
      else Consequence.success(None)
    actualInputs = inputs.map(_with_consumed_inputs(store, _))
    prepared <- actualInputs.fold(Consequence.success((Option.empty[RepositorySyncProgramImpact.Selection],
      Map.empty[String, Receipt])))(_impact_c(store, pending, policy, _, namespace))
    setup <- actualInputs.fold(Consequence.success(Option.empty[String]))(
      _setup_reason_for_selection(store, pending, policy, _, namespace, prepared._1))
    result <- if (setup.nonEmpty)
      Consequence.success(pending)
    else _selected_c(store, pending, policy, merge = true, namespace = namespace, inputs = actualInputs,
      impact = prepared._1, reused = prepared._2, retainedOnly = retainedOnly)
  } yield (result, setup)

  /** Select only files present in the retained index tree. PendingPaths alone
    * includes deletions; tree changes provide the candidate-side file mode. */
  private[admission] def formatterCandidatePathsC(paths: Vector[String],
    changes: Vector[GitTreeChange]): Consequence[Vector[String]] = {
    val selected = paths.filter(GoalPhaseNativeScalaCleanup.boundedFormatterPath).distinct
    val byPath = changes.groupBy(_.path.value)
    if (selected.exists(path => byPath.get(path).forall(_.size != 1)))
      N.invalid("Formatter selection lacks unique candidate tree evidence")
    else if (selected.exists(path => !Set("000000", "100644", "100755")(byPath(path).head.newMode)))
      N.invalid("Formatter selection has an unsupported candidate file mode")
    else Consequence.success(selected.filter(path => byPath(path).head.newMode != "000000"))
  }

  /** Format a newly selected merge before any selected validation. Each
    * worktree mutation and each index mutation has its own native intent. */
  private[admission] def formatPendingC(store: N.Store, pending: N.Stage, namespace: String): Consequence[N.Stage] = {
    if (pending.payload.formatting.exists(p => p.next == p.paths.size && p.pendingPath.isEmpty &&
          pending.payload.indexTree.contains(p.index)) ||
        !(namespace.isEmpty || namespace.matches("(?:repair|push-continuation)-[1-9][0-9]*"))) return Consequence.success(pending)
    def key(name: String) = N.candidateKey(namespace, "format-" + name)
    for {
      existingCheck <- store.loadC(N.candidateKey(namespace, "validation-intent-0"))
      complete <- store.loadC(key("pending-merge"))
      result <- complete match {
        case Some(value) => store.currentMergeCandidateC(value.record).flatMap { actual =>
          if (actual.namespace == namespace && actual.pending == value &&
              value.record.history.exists(_.revision == pending.record.revision) &&
              value.record.history.take(pending.record.history.size) == pending.record.history)
            Consequence.success(value)
          else N.invalid("Retained formatted merge crosses its selected original candidate")
        }
        case None if existingCheck.nonEmpty => Consequence.success(pending)
        case None => for {
          started <- store.loadC(key("started"))
          selected <- started match {
            case Some(value) =>
              if (value.payload.stage == "MergeFormatting" && value.record.history.dropRight(1) == pending.record.history &&
                  value.payload.copy(stage = pending.payload.stage, formatting = pending.payload.formatting) == pending.payload)
                Consequence.success(value)
              else N.invalid("Retained merge formatting selection crosses its original candidate")
            case None => for {
              _ <- preconditionsC(store, pending)
              workspace = RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository")
              configured <- GoalPhaseNativeScalaCleanup.boundedFormatterConfiguredC(store.core,
                java.nio.file.Path.of(pending.payload.root), workspace)
              result <- if (!configured) Consequence.success(pending) else for {
                plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(store.core)
                workspaces <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => N.invalid(e.message), Consequence.success)
                _ <- if (workspaces.count(row => row.hcursor.get[String]("identity").contains(workspace) &&
                  row.hcursor.get[String]("root").contains(pending.payload.root)) == 1) Consequence.unit
                  else N.invalid("Formatter workspace crosses the retained merge worktree")
                enabled <- WorkflowScalaLintAction.formatterEnabledC(store.core, java.nio.file.Paths.get(pending.payload.root),
                  workspace)
                result <- if (!enabled) Consequence.success(pending) else for {
                parent <- GitObjectId.parseC(pending.payload.before.head)
                paths <- E.executeGitC(store.core, GitOperation.PendingPaths(parent)).flatMap(_.valueC)
                index <- pending.payload.indexTree.map(GitObjectId.parseC).getOrElse(N.invalid("Merge formatting has no candidate index"))
                beforeTree <- GitObjectId.parseC(pending.payload.before.tree)
                changes <- E.executeGitC(store.core, GitOperation.TreeChanges(beforeTree, index)).flatMap(_.valueC)
                scalaPaths <- formatterCandidatePathsC(paths.map(_.value), changes)
                _ <- _format_merge_parents_c(store, pending, index.value, None)
                _ <- scalaPaths.zipWithIndex.foldLeft(Consequence.unit) { case (prior, (path, index)) =>
                  prior.flatMap(_ => E.preflightGoalCandidateStageC(store.core, index + 1, path))
                }
                result <- if (scalaPaths.isEmpty) Consequence.success(pending) else for {
                  index <- pending.payload.indexTree.map(Consequence.success).getOrElse(N.invalid("Merge formatting has no candidate index"))
                  progress = BoundedWorkRuntime.FormattingProgress(index, workspace, scalaPaths, 0, Vector.empty)
                  saved <- store.saveC(key("started"), "native-format-started", pending.record,
                    pending.payload.copy(stage = "MergeFormatting", formatting = Some(progress)))
                } yield saved
                } yield result
              } yield result
            } yield result
          }
          result <- if (selected.payload.stage == "PendingMergePrepared") Consequence.success(selected)
            else _format_merge_files_c(store, pending, selected, namespace)
        } yield result
      }
    } yield result
  }

  private def _format_merge_parents_c(store: N.Store, pending: N.Stage,
    index: String, allowWorktreePath: Option[String]): Consequence[G.Native] = for {
    native <- G.inspectC(store.core)
    _ <- store.scopeC(native.observed)
    tree <- G.indexTreeC(store.core)
    _ <- if (pending.payload.after.exists(a => a.head == native.observed.head && a.tree == native.observed.tree &&
      a.branch == native.observed.branch && a.trackingTip == native.observed.trackingTip) &&
      pending.payload.mergeHead == native.mergeHead && native.mergeHead == native.observed.trackingTip &&
      native.observed.head == pending.payload.before.head && tree == index &&
      native.observed.dirty.forall(d => !d.unmerged && d.index != '?' && d.index != '!' &&
        (d.worktree == ' ' || allowWorktreePath.contains(d.path)))) Consequence.unit
      else N.invalid("Formatter crossed the retained merge parents, index or worktree")
  } yield native

  private def _format_merge_files_c(store: N.Store, pending: N.Stage, started: N.Stage,
    namespace: String): Consequence[N.Stage] = {
    def key(name: String) = N.candidateKey(namespace, "format-" + name)
    val count = started.payload.formatting.map(_.paths.size).getOrElse(0)
    (0 until count).foldLeft(Consequence.success(started)) { (prior, ordinal) => prior.flatMap { current =>
      if (current.payload.stage != "MergeFormatting") Consequence.success(current)
      else for {
        progress <- current.payload.formatting.map(Consequence.success).getOrElse(N.invalid("Merge formatting progress is absent"))
        result <- if (progress.pendingPath.nonEmpty && progress.effects.lastOption.forall(_.disposition != "changed")) Consequence.success(current)
          else if (ordinal < progress.next) Consequence.success(current)
          else if (ordinal != progress.next || !progress.paths.isDefinedAt(ordinal)) N.invalid("Merge formatting path order changed")
          else for {
            observed <- store.loadC(key("result-" + ordinal))
            selected <- observed match {
              case Some(value) => Consequence.success(value)
              case None => for {
                intent <- store.loadC(key("intent-" + ordinal))
                next <- intent match {
                  case Some(value) => Consequence.success(value) // Original effect remains unknown; never replay.
                  case None => for {
                    _ <- _format_merge_parents_c(store, pending, progress.index, None)
                    path = progress.paths(ordinal)
                    target <- GoalPhaseNativeScalaCleanup.boundedFormatterTargetC(store.core,
                      java.nio.file.Paths.get(pending.payload.root), progress.workspace,
                      store.identity + ":merge-format:" + current.record.revision.value, path)
                    selected <- target match {
                      case None => N.invalid("Formatter configuration changed after its retained merge selection")
                      case Some(preview) => for {
                        _ <- if (preview.files.size == 1 && preview.files.head.value == path &&
                          preview.configuration.sources.size == 1 && preview.configuration.sources.head.path.value == path)
                          Consequence.unit else N.invalid("Formatter target crosses its selected merge source")
                        hash = preview.configuration.sources.head.sha256
                        intentProgress = progress.copy(pendingPath = Some(path), pendingHash = Some(hash),
                          configurationHash = Some(preview.configuration.sha256))
                        prepared <- store.saveC(key("intent-" + ordinal), "native-format-prepared", current.record,
                          current.payload.copy(stage = "MergeFormattingIntent", formatting = Some(intentProgress)))
                        target = ScalaToolApplyTarget(preview, preview.files)
                        attempt <- WorkflowScalaToolProcess.scalafmtApplyC(store.core, target)
                        actual = BoundedWorkRuntime._format_result(target, hash, attempt)
                        (status, effects) = actual
                        nextProgress = if (status == "changed" || status == "uncertain") intentProgress.copy(effects = progress.effects ++ effects)
                          else progress.copy(next = if (status == "parse-error") progress.paths.size else ordinal + 1,
                            effects = progress.effects ++ effects)
                        recorded <- store.saveC(key("result-" + ordinal), "native-format-recorded", prepared.record,
                          current.payload.copy(stage = "MergeFormatting", formatting = Some(nextProgress)))
                      } yield recorded
                    }
                  } yield selected
                }
              } yield next
            }
            staged <- if (selected.payload.stage != "MergeFormatting" || selected.payload.formatting.isEmpty ||
                selected.payload.formatting.get.pendingPath.isEmpty ||
                selected.payload.formatting.get.effects.lastOption.forall(_.disposition != "changed")) Consequence.success(selected)
              else _stage_formatted_merge_c(store, pending, selected, namespace, ordinal)
          } yield staged
      } yield result
    }}.flatMap { current => current.payload.formatting match {
      case Some(progress) if current.payload.stage == "MergeFormatting" && progress.next == progress.paths.size && progress.pendingPath.isEmpty => for {
        native <- _format_merge_parents_c(store, pending, progress.index, None)
        saved <- store.saveC(key("pending-merge"), "native-format-candidate-observed", current.record,
          current.payload.copy(stage = "PendingMergePrepared", indexTree = Some(progress.index), after = Some(native.observed),
            validation = None, assessment = None))
      } yield saved
      case _ => Consequence.success(current)
    }}
  }

  private def _stage_formatted_merge_c(store: N.Store, pending: N.Stage, selected: N.Stage,
    namespace: String, ordinal: Int): Consequence[N.Stage] = {
    def key(name: String) = N.candidateKey(namespace, "format-" + name)
    for {
      result <- store.loadC(key("stage-result-" + ordinal))
      value <- result match {
        case Some(retained) => Consequence.success(retained)
        case None => for {
          intent <- store.loadC(key("stage-intent-" + ordinal))
          staged <- intent match {
            case Some(value) => Consequence.success(value) // Stage may have happened; do not replay.
            case None => for {
              progress <- selected.payload.formatting.map(Consequence.success).getOrElse(N.invalid("Formatted merge lost its progress"))
              path <- progress.pendingPath.map(Consequence.success).getOrElse(N.invalid("Formatted merge has no selected path"))
              effect <- progress.effects.lastOption.filter(e => e.path == path && e.disposition == "changed" && e.after.nonEmpty)
                .map(Consequence.success).getOrElse(N.invalid("Formatted merge has no exact applied effect"))
              _ <- _format_merge_parents_c(store, pending, progress.index, Some(path))
              workspace <- WorkspaceId.parseC(progress.workspace)
              file <- WorkspaceFilePath.parseC(path)
              bytes <- WorkflowFileExecution.readBytesC(store.core, FileTarget(workspace), file, FileRepresentation.Identity,
                FileReadPolicy(org.goldenport.cncf.resource.ResourceReadLimits(1048576)))
              _ <- if (bytes.bytes.exists(value => effect.after.contains(GoalPhaseNativeScalaCleanup.hashBytes(value.toArray)))) Consequence.unit
                else N.invalid("Formatted merge bytes changed before staging")
              _ <- E.preflightGoalCandidateStageC(store.core, ordinal + 1, path)
              prepared <- store.saveC(key("stage-intent-" + ordinal), "native-format-stage-prepared", selected.record,
                selected.payload.copy(stage = "MergeFormattingStageIntent"))
              _ <- E.stageGoalCandidateC(store.core, ordinal + 1, path).flatMap(_.valueC)
              native <- G.inspectC(store.core)
              _ <- store.scopeC(native.observed)
              _ <- if (pending.payload.mergeHead == native.mergeHead && native.observed.head == pending.payload.before.head &&
                pending.payload.after.exists(a => a.branch == native.observed.branch && a.trackingTip == native.observed.trackingTip) &&
                native.observed.dirty.forall(d => !d.unmerged && d.worktree == ' ' && d.index != '?' && d.index != '!'))
                Consequence.unit else N.invalid("Formatted merge staging changed its parents or left unknown worktree changes")
              tree <- G.indexTreeC(store.core)
              after <- WorkflowFileExecution.readBytesC(store.core, FileTarget(workspace), file, FileRepresentation.Identity,
                FileReadPolicy(org.goldenport.cncf.resource.ResourceReadLimits(1048576)))
              _ <- if (after.bytes.exists(value => effect.after.contains(GoalPhaseNativeScalaCleanup.hashBytes(value.toArray)))) Consequence.unit
                else N.invalid("Formatted merge bytes changed during staging")
              next = progress.copy(index = tree, next = ordinal + 1, pendingPath = None, pendingHash = None, configurationHash = None)
              recorded <- store.saveC(key("stage-result-" + ordinal), "native-format-stage-recorded", prepared.record,
                selected.payload.copy(stage = "MergeFormatting", formatting = Some(next)))
            } yield recorded
          }
        } yield staged
      }
    } yield value
  }

  private def _with_consumed_inputs(store: N.Store, inputs: RepositorySyncDocumentInputs.Assessment):
      RepositorySyncDocumentInputs.Assessment = {
    val consumed = RepositorySyncConsumedInputs.changes(store.core)
    if (consumed.isEmpty) inputs else inputs.copy(changedPaths = (inputs.changedPaths ++ consumed).distinct.sorted,
      consumedPaths = (inputs.consumedPaths ++ consumed).distinct.sorted)
  }

  /** Admit only an exact, previously issued legacy plan for the same candidate.
    * The effective selected checks remain those of that intent, including any
    * discovered operations; a scoped check cannot stand in for a Full check. */
  private[admission] def retainedLegacySelection(state: State, policy: Policy,
    inputs: RepositorySyncDocumentInputs.Assessment, sourceRevision: String, remote: Boolean): Boolean =
    policy.impact.exists { impact =>
      val legacy = if (remote) RepositorySyncProgramImpact.selectRemote(impact, inputs)
        else RepositorySyncProgramImpact.select(impact, inputs)
      state.sourceRevision == sourceRevision && state.mode == policy.mode &&
        state.dependencyInputs == policy.dependencyInputs &&
        RepositorySyncDocumentInputs.applicable(state.inputs, Some(inputs)) &&
        state.impact.exists(old => Set("FOCUSED", "FULL").contains(old.depth) &&
          legacy.depth == old.depth && legacy.checks == old.checks &&
          state.selected.forall(check => RepositorySyncProgramImpact.belongs(check, old.checks)) &&
          old.checks.forall(check => state.selected.exists(selected => RepositorySyncProgramImpact.belongs(selected, Vector(check)))) &&
          state.selected.map(check => old.checks.indexWhere(original =>
            RepositorySyncProgramImpact.belongs(check, Vector(original)))) ==
            state.selected.map(check => old.checks.indexWhere(original =>
              RepositorySyncProgramImpact.belongs(check, Vector(original)))).sorted &&
          state.selected.forall(check => RepositorySyncProgramImpact.registeredCheck(check, policy.checks)))
    }

  private def _impact_c(store: N.Store, pending: N.Stage, policy: Policy,
    inputs: RepositorySyncDocumentInputs.Assessment, namespace: String):
      Consequence[(Option[RepositorySyncProgramImpact.Selection], Map[String, Receipt])] = {
    val eligible = store.declaration.runtimeCleanSync && namespace.isEmpty && store.namespace.isEmpty &&
      policy.dependencyInputs.isEmpty &&
      pending.payload.requiredLint.isEmpty && pending.payload.formalFailure.isEmpty &&
      pending.payload.mergeCheckContinuation.isEmpty && pending.payload.repairContext.isEmpty &&
      pending.payload.continuation.isEmpty && pending.payload.pushContinuation.isEmpty
    val retainedPolicy = pending.payload.requiredLint.map(_.target.validationPolicy)
      .orElse(pending.payload.formalFailure.map(_.target.validationPolicy))
      .orElse(pending.payload.mergeCheckContinuation.map(_.target.validationPolicy))
    val retainedInputs = pending.payload.requiredLint.flatMap(_.target.retainedSelection.inputs)
      .orElse(pending.payload.formalFailure.flatMap(_.target.mergeState).flatMap(_.inputs))
      .orElse(pending.payload.mergeCheckContinuation.filter(_.target.revised.isEmpty).flatMap(direction =>
        N.codec.decode(direction.target.intentPayload).toOption.flatMap(_.validation).flatMap(_.inputs)))
    val supplement = retainedPolicy.nonEmpty
    val scope = applicableProgram(selectionPolicy(policy, retainedPolicy, retainedInputs), inputs)
    def _native_(selection: RepositorySyncProgramImpact.Selection): Boolean = selection.reused.exists(reuse =>
      reuse.validation.startsWith(store.identity + ":native-local-main-local-") &&
        reuse.closure == store.identity + ":native-local-main-local-commit-observed")
    for {
      current <- if (inputs.documentOnly) Consequence.success(Option.empty[RepositorySyncProgramImpact.Selection])
        else scope.program match {
          case Some(value) => RepositorySyncProgramImpact.validateC(policy.impact.get).flatMap(_ =>
            RepositorySyncProgramImpact.selectMergeC(store, pending, value, scope.inputs))
            .map(selection => Some(RepositorySyncProgramImpact.withSkipped(selection, scope.skipped)))
          case None => Consequence.success(Option.when(scope.skipped.nonEmpty)(RepositorySyncProgramImpact.skipped(scope.skipped)))
        }
      first <- store.loadC(N.candidateKey(namespace, "validation-intent-0"))
      retained = first.flatMap(_.payload.validation).flatMap(_.impact)
      comments <- (policy.impact, current) match {
        case (Some(program), Some(selection)) if eligible &&
            (first.isEmpty || retained.exists(_.commentParent.nonEmpty)) =>
          RepositorySyncProgramImpact.reuseCommentParentC(store, pending, policy, program, selection)
        case _ => Consequence.success(Option.empty[(RepositorySyncProgramImpact.Selection, Map[String, Receipt])])
      }
      result <- comments match {
        case Some((selection, receipts)) if first.isEmpty || retained.exists(old =>
            old.commentParent == selection.commentParent && old.checks == selection.checks && old.reused == selection.reused) =>
          Consequence.success((Some(retained.getOrElse(selection)), receipts))
        case _ if retained.exists(_.commentParent.nonEmpty) =>
          N.invalid("Retained comment-only validation no longer matches the verified parent and its checks")
        case Some(_) => N.invalid("Only a fresh or previously proved comment-only merge can reuse the parent checks")
        case None =>
          val legacy = first.exists(value => value.record.revision == pending.record.revision.next &&
              value.record.history.dropRight(1) == pending.record.history &&
              value.payload.indexTree == pending.payload.indexTree &&
              value.payload.mergeHead == pending.payload.mergeHead && value.payload.before == pending.payload.before &&
              value.payload.after == pending.payload.after && value.payload.validation.exists(state =>
                retainedLegacySelection(state, policy, inputs, pending.record.revision.value.toString,
                  store.declaration.hop.exists(_.cursor.phase == "remote"))))
          for {
            _ <- if (retained.forall(old => current.exists(now => old.depth == now.depth &&
                (old.skippedInputs.isEmpty || old.skippedInputs == now.skippedInputs) && (old.checks == now.checks || (old.lintScope.isEmpty &&
                old.checks.filterNot(c => now.lintScope.contains(Vector.empty) && c.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck)).map(_.copy(lintPaths = None)) == now.checks.map(_.copy(lintPaths = None)))))) || legacy) Consequence.unit
              else N.invalid("Retained merge selection crosses the current parent/index logic or typed Test scope")
            effective = if (legacy || retained.exists(_.lintScope.isEmpty)) retained else current
            prior <- if (eligible && effective.nonEmpty && retained.forall(_native_)) policy.impact match {
              case Some(value) => RepositorySyncProgramImpact.reuseLocalC(store, pending, policy, value, effective.get,
                retained.toVector.flatMap(_.reused))
              case None => Consequence.success(None)
            } else Consequence.success(None)
            local = prior.filter(value => value._1.checks == effective.toVector.flatMap(_.checks) &&
              (!policy.assessment.exists(_.requiresLint(inputs.changedPaths)) || value._1.checks.exists(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))))
            _ <- if (retained.exists(_native_) && !local.exists(value => retained.exists(old =>
                old.checks == value._1.checks && old.reused == value._1.reused)))
              N.invalid("Retained local-hop reuse no longer matches its actual checked references and selected plan") else Consequence.unit
            result <- if (local.nonEmpty) Consequence.success((Some(retained.getOrElse(local.get._1)), local.get._2))
              else (effective, policy.impact) match {
                case (Some(selection), Some(value)) if retained.exists(_.reused.nonEmpty) =>
                  RepositorySyncProgramImpact.reuseForTreeC(store, pending.payload.indexTree.get,
                    value, selection.copy(reused = Vector.empty), retained.toVector.flatMap(_.reused)).flatMap { (selected, receipts) =>
                      if (retained.exists(_.reused == selected.reused)) Consequence.success((Some(selected), receipts))
                      else N.invalid("Retained prior reuse no longer matches its actual evidence references")
                    }
                case (Some(selection), Some(value)) if selection.checks.nonEmpty && retained.isEmpty && !supplement && policy.dependencyInputs.isEmpty &&
                    policy.setupRequired.isEmpty && (policy.skipUnregistered || _python_layout_setup(policy, inputs).isEmpty) &&
                    !selection.checks.exists(_.setupRequired.nonEmpty) =>
                  RepositorySyncProgramImpact.reuseForTreeC(store, pending.payload.indexTree.get, value, selection,
                    missingEvidenceIsOptional = true)
                    .map((selected, receipts) => (Some(selected), receipts))
                case _ => Consequence.success((retained.orElse(current), Map.empty[String, Receipt]))
              }
          } yield result
      }
    } yield result
  }

  private[admission] def setupReason(policy: Policy, inputs: RepositorySyncDocumentInputs.Assessment): Option[String] =
    if (inputs.documentOnly) None
    else if (policy.skipUnregistered) policy.setupRequired.orElse(ordinarySelection(policy, inputs).flatMap(_.setupReason))
    else policy.setupRequired.orElse(_python_layout_setup(policy, inputs)).orElse(policy.impact match {
      case None => Some("ValidationSetupRequired: required ordinary project impact/FULL coverage is unavailable; " +
        "consumed=" + inputs.consumedPaths.mkString(",") + "; unknown=" + inputs.unknownPaths.mkString(","))
      case Some(impact) => RepositorySyncProgramImpact.select(impact, inputs).setupReason
    })

  private[admission] final case class ApplicableProgram(program: Option[RepositorySyncProgramImpact.Policy],
    inputs: RepositorySyncDocumentInputs.Assessment, skipped: Vector[String])

  private[admission] def selectionPolicy(policy: Policy, retained: Option[Policy],
    retainedInputs: Option[RepositorySyncDocumentInputs.Assessment] = None): Policy =
    if (policy.dependencyInputs.nonEmpty || retained.exists(p => !p.skipUnregistered) ||
      retainedInputs.exists(_.ordinaryUnknownPaths.isEmpty))
      policy.copy(skipUnregistered = false)
    else policy

  private def _default_python_covers(scope: Vector[String], path: String): Boolean = {
    val parts = path.split("/")
    val name = parts.last
    val root = parts.length == 1 && name.matches("(?U)test\\w*\\.py")
    val nested = parts.length > 1 && (parts.exists(part => part == "test" || part == "tests") ||
      name.endsWith(".py") && (name.startsWith("test") || name.endsWith("_test.py") || name.endsWith("_spec.py")))
    root || !nested && RepositorySyncProgramImpact.covers(scope, path)
  }

  /** Only attributed changes outside the registered scopes are exempt. An
    * admitted declaration stays required even when its binding is broken. */
  private[admission] def applicableProgram(policy: Policy, inputs: RepositorySyncDocumentInputs.Assessment): ApplicableProgram = {
    import RepositorySyncProgramImpact.covers
    if (!policy.skipUnregistered || inputs.documentOnly) ApplicableProgram(policy.impact, inputs, Vector.empty)
    else {
      val affected = (inputs.consumedPaths ++ inputs.unknownPaths).distinct.sorted
      def ordinaryFullPaths(p: RepositorySyncProgramImpact.Policy): Vector[String] =
        policy.ordinaryDiscoveryInputs.toVector.flatten.filterNot(path =>
          p.coverage.exists(c => covers(c.affectedPaths, path)))
      def covered(path: String): Boolean = policy.pythonDefaultInputs match {
        case Some(scope) => !policy.pythonDefaultUnregistered && _default_python_covers(scope, path)
        case None => policy.impact.exists(p =>
          p.coverage.isEmpty && p.fullPaths.isEmpty && policy.ordinaryDiscoveryInputs.isEmpty && p.fullChecks.nonEmpty ||
          covers(p.fullPaths ++ ordinaryFullPaths(p), path) ||
          p.coverage.exists(c => covers(c.affectedPaths, path) || covers(c.inputPaths, path)))
      }
      val (applicable, skipped) = affected.partition(covered)
      val program = policy.impact.filter(_ => applicable.nonEmpty).map { p =>
        val matched = p.coverage.filter(c => applicable.exists(path => covers(c.affectedPaths, path) || covers(c.inputPaths, path)))
        val broad = policy.pythonDefaultInputs.nonEmpty || applicable.exists(covers(p.fullPaths ++ ordinaryFullPaths(p), _))
        val full = if (broad) p.fullChecks
          else p.fullChecks.filter(check => matched.exists(_.check == check) || !p.coverage.exists(_.check == check))
        p.copy(coverage = matched, fullChecks =
          if (!broad && full.isEmpty && p.fullChecks.nonEmpty) matched.map(_.check).distinct else full)
      }
      def keep(path: String): Boolean = !skipped.contains(path)
      ApplicableProgram(program, inputs.copy(changedPaths = inputs.changedPaths.filter(keep),
        consumedPaths = inputs.consumedPaths.filter(keep), unknownPaths = inputs.unknownPaths.filter(keep),
        binaryPaths = inputs.binaryPaths.filter(keep), gitlinkPaths = inputs.gitlinkPaths.filter(keep),
        ordinaryUnknownPaths = inputs.ordinaryUnknownPaths.map(_.filter(keep))), skipped)
    }
  }

  private[admission] def ordinarySelection(policy: Policy, inputs: RepositorySyncDocumentInputs.Assessment,
    retained: Option[Vector[Check]] = None): Option[RepositorySyncProgramImpact.Selection] = {
    val selected = applicableProgram(policy, inputs)
    if (inputs.documentOnly && retained.forall(_.isEmpty)) None
    else selected.program.map { program =>
      val impact = retained.fold(RepositorySyncProgramImpact.select(program, selected.inputs))(
        RepositorySyncProgramImpact.selectRetained(program, selected.inputs, _))
      RepositorySyncProgramImpact.withSkipped(impact, selected.skipped)
    }.orElse(Option.when(selected.skipped.nonEmpty)(RepositorySyncProgramImpact.skipped(selected.skipped)))
  }

  private def _python_layout_setup(policy: Policy, inputs: RepositorySyncDocumentInputs.Assessment): Option[String] =
    policy.pythonDefaultInputs.flatMap { scope =>
      // Root unittest discovery uses test*.py and does not guarantee traversal
      // into nested test directories. Counts from an unrelated suite cannot
      // show that changed tests in those directories were discovered.
      val affected = (inputs.consumedPaths ++ inputs.unknownPaths).distinct
      val outside = affected.filterNot(_default_python_covers(scope, _))
      val python = affected.exists(path => _default_python_covers(scope, path) || path.endsWith(".py") || path.endsWith(".pyi") ||
        RepositorySyncProgramImpact.covers(scope, path))
      val reason = if (!python) "ValidationSetupRequired: no registered check covers these changed inputs. " +
        "Configure sm-workflow.repository-sync.program-inputs and its fixed check for this candidate, then resume this Session."
      else policy.checks.flatMap(_.setupRequired).headOption.getOrElse(
        "ValidationSetupRequired: Python check python-unittest (default discovery) requires declared coverage. " +
          "Configure sm-workflow.repository-sync.program-inputs and the matching fixed check for this candidate, then resume this Session.")
      Option.when(outside.nonEmpty)(reason + " Changed inputs outside the default discovery scope: " + outside.take(12).mkString(", "))
    }

  private[admission] def scopedValidationSetup(checks: Vector[Check]): Option[String] = {
    val unsupported = checks.filter(check => check.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck) ||
      (check.sbtKind.contains(WorkflowSbtValidation.Kind.Test) && !check.ordinaryDiscovery))
    Option.when(unsupported.nonEmpty)("ValidationSetupRequired: the selected consumer input cannot be passed to " +
      unsupported.map(check => check.identity + " (" + check.kind.wire + ")").mkString(", "))
  }

  private def _scoped_validation_setup(core: org.goldenport.cncf.action.ActionCall.Core, checks: Vector[Check]): Option[String] =
    if (RepositorySyncConsumedInputs.hasScopedInput(core)) scopedValidationSetup(checks) else None

  private def _setup_reason_for_selection(store: N.Store, pending: N.Stage, policy: Policy,
    inputs: RepositorySyncDocumentInputs.Assessment, namespace: String,
    selection: Option[RepositorySyncProgramImpact.Selection]): Consequence[Option[String]] = {
    val setup = if (inputs.documentOnly) None else policy.setupRequired.orElse(
      if (policy.skipUnregistered && policy.dependencyInputs.isEmpty) None else _python_layout_setup(policy, inputs)).orElse(selection match {
      case Some(value) => value.setupReason
      case None => setupReason(policy, inputs)
    }).orElse(_scoped_validation_setup(store.core, selection.toVector.flatMap(_.checks)))
    if (setup.nonEmpty || selection.exists(_.lintScope.contains(Vector.empty)) || !policy.assessment.exists(_.requiresLint(inputs.changedPaths)) ||
        pending.payload.requiredLint.nonEmpty || pending.payload.formalFailure.nonEmpty ||
        pending.payload.mergeCheckContinuation.nonEmpty || selection.exists(_.checks.exists(_.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))))
      Consequence.success(setup)
    else store.loadC(N.candidateKey(namespace, "validation-intent-0")).map(first => Option.when(first.isEmpty)(
      "ValidationSetupRequired: the pending merge policy requires a selected FixCheck. " +
        "Check the project's fixCheck command and its managed binding."))
  }

  /** Equal, local-ahead and fast-forward integrations introduce no semantic
    * merge candidate. Check the actual clean selected index and host policy;
    * do not issue an unrelated merge review or manufacture a merge commit.
    */
  def advanceIntegratedC(store: N.Store, integrated: N.Stage, policy: Policy): Consequence[N.Stage] = for {
    _ <- policy.validateC
    source <- integrationSourceC(integrated)
    selected <- integratedPolicyC(store, source, policy)
    value <- _selected_c(store, source, selected._1, merge = false, namespace = "", inputs = selected._2, impact = selected._3)
  } yield value

  private[admission] def integratedSetupReasonC(store: N.Store, integrated: N.Stage, policy: Policy): Consequence[Option[String]] =
    if (!RepositorySyncConsumedInputs.related(store.core)) Consequence.success(None)
    else for {
      source <- integrationSourceC(integrated)
      inputs <- RepositorySyncDocumentInputs.captureIntegratedC(store, source)
    } yield setupReason(policy.copy(skipUnregistered = false), inputs).orElse(if (inputs.documentOnly) None
      else _scoped_validation_setup(store.core, policy.impact.toVector.flatMap(impact =>
        RepositorySyncProgramImpact.select(impact, inputs).checks)))

  private def _python_check(check: Check): Boolean =
    check.native.exists(request => Set("python-unittest", "python-pytest")(request.binding))

  private[admission] def pythonAdmissionSetup(payload: N.Payload): Option[String] =
    payload.validationExecutionError.filter(_.kind == "admission-rejected").flatMap { error =>
      payload.validation.toVector.flatMap(_.selected).find(check => check.identity == error.check && _python_check(check)).map { check =>
        val cursor = error.conclusion.hcursor
        val reason = cursor.get[String]("reason").orElse(cursor.get[String]("interpretation"))
          .getOrElse("CNCF rejected the process before launch")
        val details = Vector("policy", "parameter", "capability", "permission").flatMap { key =>
          cursor.get[String](key).toOption.map(value => s"$key=$value")
        }
        val diagnostic = (Vector(reason) ++ details).mkString(" ").map(c => if (c.isControl) ' ' else c).take(1024)
        s"ValidationSetupRequired: Python check ${check.identity} in workspace ${check.workspaceIdentity}: " +
          diagnostic + ". Correct admission for the same registered check, then resume this Session."
      }
    }

  private def integratedPolicyC(store: N.Store, source: N.Stage, policy: Policy,
    assess: (N.Store, N.Stage) => Consequence[RepositorySyncDocumentInputs.Assessment] = RepositorySyncDocumentInputs.captureIntegratedC):
      Consequence[(Policy, Option[RepositorySyncDocumentInputs.Assessment], Option[RepositorySyncProgramImpact.Selection])] = for {
    inputs <- if (RepositorySyncConsumedInputs.related(store.core))
      assess(store, source).map(Some(_))
      else Consequence.success(Option.empty[RepositorySyncDocumentInputs.Assessment])
    selection <- inputs.filterNot(_.documentOnly) match {
      case None => Consequence.success(Option.empty[RepositorySyncProgramImpact.Selection])
      case Some(actual) => policy.impact.map(impact => RepositorySyncProgramImpact.validateC(impact)
        .flatMap { _ =>
          val selected = RepositorySyncProgramImpact.select(impact, actual)
          setupReason(policy.copy(skipUnregistered = false), actual).fold(Consequence.success(Option(selected)))(
            N.invalid[Option[RepositorySyncProgramImpact.Selection]])
        })
        .getOrElse(N.invalid("ValidationSetupRequired: changed integrated consumed inputs require the ordinary program-impact policy"))
    }
    // Related clean integration uses the same metadata selector as a merge,
    // without a synthetic merge/review or tree-only prior receipt reuse.
    selectedPolicy = if (inputs.nonEmpty) policy.copy(checks = selection.toVector.flatMap(_.checks),
      mode = if (selection.exists(_.checks.nonEmpty)) "required" else "explicit-no-product-tests") else policy
  } yield (selectedPolicy, inputs, selection)

  // The original validated index remains the subject after an owned push or
  // final fetch. Convergence checks current Git and reconciles retained effects.
  private[admission] def completedIntegratedC(store: N.Store, value: N.Stage, source: N.Stage,
    policy: Policy): Consequence[Unit] = for {
    selected <- integratedPolicyC(store, source, policy, RepositorySyncDocumentInputs.retainedIntegrationC)
    _ <- _scoped_validation_setup(store.core, selected._1.checks).map(N.invalid[Unit]).getOrElse(Consequence.unit)
    _ <- completedC(value, source, selected._1, merge = false)
    _ <- if (!RepositorySyncConsumedInputs.related(store.core) || value.payload.validation.exists { state =>
      RepositorySyncDocumentInputs.applicable(state.inputs, selected._2) &&
        selected._1.checks.forall(check => state.selected.exists(RepositorySyncProgramImpact.belongs(_, Vector(check))))
    }) Consequence.unit else N.invalid("retained integration validation omitted a current check or changed input assessment")
    issuedPush <- store.loadC("push-intent")
    _ <- if (issuedPush.nonEmpty) Consequence.unit else RepositorySyncConsumedInputs.verifyC(store.core)
  } yield ()

  private[admission] def integrationSourceC(integrated: N.Stage): Consequence[N.Stage] =
    if (integrated.payload.stage == "Integrated" && integrated.payload.mergeHead.isEmpty &&
        integrated.payload.method.exists(Set("equal", "local-ahead", "fast-forward")) &&
        integrated.payload.after.nonEmpty) Consequence.success(integrated.copy(payload = integrated.payload.copy(indexTree = Some(integrated.payload.after.get.tree))))
      else N.invalid("validation requires the genuine selected clean nonmerge integration")

  private[admission] def completedC(value: N.Stage, source: N.Stage, policy: Policy, merge: Boolean): Consequence[Unit] = for {
    state <- value.payload.validation.map(Consequence.success).getOrElse(N.invalid("retained validation facts are missing"))
    _ <- if (state.sourceRevision == source.record.revision.value.toString && applies(state, policy)) Consequence.unit
      else N.invalid("retained checks belong to a different candidate or selected policy")
    _ <- if (state.receipts.forall(_.compilerEvidence.forall(e => e.head == source.payload.before.head &&
      source.payload.indexTree.contains(e.tree)))) Consequence.unit else N.invalid("Compiler evidence belongs to another candidate")
    _ <- if (state.receipts.size == state.selected.size + (if (merge) 2 else 1) && successful(state.receipts, merge, state.selected))
      Consequence.unit else N.invalid("required executed checks are missing or did not pass")
  } yield ()

  private def _selected_c(store: N.Store, pending: N.Stage, policy: Policy, merge: Boolean,
    namespace: String, inputs: Option[RepositorySyncDocumentInputs.Assessment] = None,
    impact: Option[RepositorySyncProgramImpact.Selection] = None, reused: Map[String, Receipt] = Map.empty,
    retainedOnly: Boolean = false): Consequence[N.Stage] = for {
    _ <- preconditionsC(store, pending)
    requested = if (store.declaration.runtimeCleanSync && merge) impact.map(_.checks).getOrElse(Vector.empty) else policy.checks
    _ <- if (requested.forall(_.setupRequired.isEmpty)) Consequence.unit
      else N.invalid(requested.flatMap(_.setupRequired).mkString("; "))
    _ <- _scoped_validation_setup(store.core, requested).map(N.invalid[Unit]).getOrElse(Consequence.unit)
    retainedselection <- store.loadC(N.candidateKey(namespace, "validation-intent-0"))
    direction = pending.payload.mergeCheckContinuation.filter(value => merge && namespace.equals(
      RepositorySyncMergeCheckContinuation.namespace(value.target)))
    mergecheck = direction.nonEmpty
    deferred = RepositorySyncMergeCheckContinuation.deferredCheck(direction)
    planned <- if (requested.exists(_.ordinaryDiscovery)) Consequence.success(requested)
      else RepositorySyncProgramImpact.prepareOrdinaryC(requested, pending, store, retainedselection.filter(_ => deferred.isEmpty))
    _ <- if (!retainedOnly || requested.forall(check =>
      planned.exists(RepositorySyncProgramImpact.belongs(_, Vector(check))))) Consequence.unit
      else N.invalid("retained merge validation omits a currently selected check")
    _ <- if (deferred.isEmpty || direction.exists(_.target.selectedChecks == planned)) Consequence.unit
      else N.invalid("FixCheck deferral crosses the current selected checks")
    checks = planned.filterNot(deferred.contains)
    seed <- if (mergecheck) RepositorySyncMergeCheckContinuation.seedC(store, pending, namespace, policy, checks)
      else if (merge && pending.payload.formalFailure.nonEmpty)
      RepositorySyncFormalFailureContinuation.seedC(store, pending, namespace, policy, checks)
      else if (merge) RepositorySyncRequiredLintContinuation.seedC(store, pending, namespace, policy, checks)
      else Consequence.success(pending.payload.continuation.filter(_.choice == "AuthorizeNewValidation")
        .map(_.target.successfulPrefix).getOrElse(Vector.empty))
    complete <- store.loadC(N.candidateKey(namespace, if (merge) "merge-validated" else "integration-validated"))
    selected <- complete match {
      case Some(value) => for {
        _ <- completedC(value, pending, policy, merge)
        _ <- if (value.payload.validation.exists(state => RepositorySyncDocumentInputs.applicable(state.inputs, inputs))) Consequence.unit
          else N.invalid("retained validation crosses its actual document/consumption inputs")
        _ <- if (value.payload.validation.exists(state => state.selected == checks) &&
          ((pending.payload.requiredLint.isEmpty && pending.payload.formalFailure.isEmpty && !mergecheck) || value.payload.validation.exists(state =>
            state.receipts.take(seed.size) == seed))) Consequence.unit
          else N.invalid("retained supplemented validation crosses its authenticated successful prefix")
      } yield value
      case None if retainedOnly => N.invalid("review refresh requires the existing completed merge validation")
      case None => for {
        // An already recorded selection remains observable for the explicitly
        // approved recovery. A genuinely new candidate must select required
        // lint before its first SBT effect, even under a document-only claim.
        first <- store.loadC(N.candidateKey(namespace, "validation-intent-0"))
        revised = pending.payload.mergeCheckContinuation.exists(_.target.revised.nonEmpty)
        _ <- if (merge && first.isEmpty && pending.payload.requiredLint.isEmpty && pending.payload.formalFailure.isEmpty &&
            (!mergecheck || revised))
          RepositorySyncRequiredLintContinuation.preflightC(store, pending,
            if (impact.exists(_.lintScope.contains(Vector.empty))) None else policy.assessment, inputs, checks)
          else Consequence.unit
        _ <- if (seed.isEmpty || (if (mergecheck) RepositorySyncMergeCheckContinuation.validPrefix(seed, checks)
          else if (merge && pending.payload.formalFailure.nonEmpty)
            RepositorySyncFormalFailureContinuation.validPrefix(seed, checks, merge = true)
          else if (merge) pending.payload.requiredLint.nonEmpty &&
            RepositorySyncRequiredLintContinuation.validPrefix(seed, checks.dropRight(1))
          else RepositorySyncValidationContinuation.validPrefix(seed, policy))) Consequence.unit
          else N.invalid("continuation seed is not a successful contiguous selected prefix")
        selected <- _checks_c(store, pending, policy,
          State(policy.mode, impact.map(_.reason).getOrElse(policy.reason) +
            RepositorySyncMergeCheckContinuation.deferredMessage(direction),
            checks,
            pending.record.revision.value.toString, seed, inputs, impact, dependencyInputs = policy.dependencyInputs), merge, namespace, reused)
      } yield selected
    }
  } yield selected

  private def _checks_c(store: N.Store, pending: N.Stage, policy: Policy, selection: State, merge: Boolean,
    namespace: String, reused: Map[String, Receipt] = Map.empty): Consequence[N.Stage] = {
    val structural = if (merge) 2 else 1
    val checks = Vector(Check("index-local", 0)) ++ (if (merge) Vector(Check("index-remote", 0)) else Vector.empty) ++ selection.selected
    val checking = if (merge) "ValidationChecking" else "IntegrationValidationChecking"
    val seeded = if (selection.receipts.nonEmpty) pending.copy(payload = pending.payload.copy(validation = Some(selection))) else pending
    checks.zipWithIndex.foldLeft(Consequence.success(seeded)) { case (prior, (check, index)) => prior.flatMap { current =>
      if (index < selection.receipts.size || current.payload.validationExecutionError.nonEmpty) Consequence.success(current)
      else for {
        retry <- if (check.native.nonEmpty)
          returnedErrorRetryC(store, namespace, current, selection, check, index, merge)
          else Consequence.success((current, 0))
        (attemptSource, attemptOrdinal) = retry
        suffix = retrySuffix(attemptOrdinal)
        retained <- store.loadC(N.candidateKey(namespace, "validation-result-" + index + suffix))
        rejected <- store.loadC(N.candidateKey(namespace, "validation-preparation-rejected-" + index + suffix))
        selected <- if (!mayRunCheck(attemptSource.payload.copy(validationExecutionError = None), index, merge))
          Consequence.success(attemptSource)
        else (retained, rejected) match {
          case (Some(_), Some(_)) => N.invalid("selected check cannot have both an execution result and preparation refusal")
          case (None, Some(value)) => for {
            intent <- store.loadC(N.candidateKey(namespace, "validation-intent-" + index + suffix)).flatMap(
              _.map(Consequence.success).getOrElse(N.invalid("typed preparation refusal lacks its original intent")))
            _ <- if (value.record.revision == intent.record.revision.next && value.record.history.dropRight(1) == intent.record.history &&
                value.payload.validationPreparation.exists(r => RepositorySyncMergeCheckContinuation.validPreparation(r) &&
                  r.workspaceId == check.workspaceIdentity && r.kind == check.kind) &&
                intent.payload.validation.exists(state => state.sourceRevision == selection.sourceRevision &&
                  state.selected == selection.selected && state.receipts.size == index) &&
                value.payload == intent.payload.copy(stage = "ValidationPreparationRejected", validationPreparation = value.payload.validationPreparation))
              Consequence.unit else N.invalid("retained typed refusal crosses its exact intent, candidate or check")
          } yield value
          case (Some(value), None) =>
            if (value.payload.validation.exists(state => state.sourceRevision == selection.sourceRevision &&
                state.receipts.size == index + 1 && state.selected == selection.selected && applies(state, policy) &&
                state.receipts.last.compilerEvidence.forall(e => e.head == pending.payload.before.head && pending.payload.indexTree.contains(e.tree)) &&
                state.receipts.last.identity == check.identity && (index < structural ||
                  receiptMatches(state.receipts.last, check)))) Consequence.success(value)
            else N.invalid("retained check result crosses the selected candidate/check")
          case (None, None) => for {
            intent <- store.loadC(N.candidateKey(namespace, "validation-intent-" + index + suffix))
            saved <- intent match {
              case Some(value) if check.ordinaryDiscovery && !reused.contains(check.identity) =>
                RepositorySyncProgramImpact.executeOrdinaryC(store, pending, value, check, index, namespace)
              case Some(value) if value.payload.validation.exists(_.sbtIntent.nonEmpty) =>
                _managed_product_c(store, pending, value, check, index, attemptOrdinal, namespace, launch = false)
              case Some(value) => Consequence.success(value)
              case None => for {
                _ <- preconditionsC(store, pending)
                receipts = attemptSource.payload.validation.map(_.receipts).getOrElse(selection.receipts)
                context <- if (index >= structural && !reused.contains(check.identity) && check.native.isEmpty &&
                    !check.ordinaryDiscovery && check.kind != WorkflowSbtValidation.Kind.FixCheck)
                  _managed_product_intent_c(store, pending, selection, check, attemptOrdinal).map(Some(_))
                else Consequence.success(Option.empty[WorkflowSbtCompletion.Intent])
                state = selection.copy(receipts = receipts, sbtIntent = context)
                prepared <- store.saveC(N.candidateKey(namespace, "validation-intent-" + index + suffix), "native-check-prepared", attemptSource.record,
                  pending.payload.copy(stage = checking, validation = Some(state)))
                recorded <- if (check.ordinaryDiscovery && !reused.contains(check.identity))
                  RepositorySyncProgramImpact.executeOrdinaryC(store, pending, prepared, check, index, namespace)
                  else if (context.nonEmpty)
                    _managed_product_c(store, pending, prepared, check, index, attemptOrdinal, namespace, launch = true)
                  else for {
                _ <- store.acknowledgeC("merge-check-prepared:" + check.identity)
                observed <- if (index < structural) for {
                  parent <- GitObjectId.parseC(if (index == 0) pending.payload.after.get.head else pending.payload.mergeHead.get)
                  checked <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(parent))
                  // Successful facts pass the typed value gate. Negative actual
                  // captures still become ordinary failed/indeterminate receipts.
                  raw <- checked.outcome match {
                    case GitExecutionOutcome.Succeeded => checked.valueC.map(_ => checked.processResult)
                    case _ => Consequence.success(checked.processResult)
                  }
                  receipt <- receiptC(check.identity, raw)
                } yield prepared.payload.copy(validation = Some(state.copy(receipts = receipts :+ receipt)))
                  else reused.get(check.identity) match {
                    case Some(actual) => Consequence.success(prepared.payload.copy(validation = Some(state.copy(receipts = receipts :+ actual))))
                    case None if check.native.nonEmpty => for {
                      attempt <- E.commonValidationAttemptC(store.core, check.native.get,
                        Some(reason => _save_execution_error_c(store, prepared, namespace, index, attemptOrdinal, check, "returned-error", reason)))
                      outcome <- attempt match {
                        case E.CommonValidationAttempt.Observed(observed) =>
                          WorkflowValidation.prerequisiteConclusion(observed) match {
                            case Some(cause) => _save_execution_error_c(store, prepared, namespace, index, attemptOrdinal,
                              check, "prerequisite-unavailable", cause, Some(observed))
                            case None => Consequence.success(prepared.payload.copy(
                              validation = Some(state.copy(receipts = receipts :+ nativeReceipt(check.identity, observed)))))
                          }
                        case E.CommonValidationAttempt.AdmissionRejected(reason) if _python_check(check) =>
                          _execution_error_c(store, namespace, index, attemptOrdinal, check, "admission-rejected", reason, None)
                            .map(error => prepared.payload.copy(validationExecutionError = Some(error)))
                        case E.CommonValidationAttempt.AdmissionRejected(reason) =>
                          _save_execution_error_c(store, prepared, namespace, index, attemptOrdinal, check, "admission-rejected", reason)
                        case E.CommonValidationAttempt.Uncertain(reason) =>
                          _save_execution_error_c(store, prepared, namespace, index, attemptOrdinal, check, "uncertain", reason)
                      }
                    } yield outcome
                    case None if (merge || RepositorySyncConsumedInputs.related(store.core)) && check.invocation.nonEmpty => for {
                      base <- productTargetC(check)
                      target <- RepositorySyncConsumedInputs.targetC(store.core, base)
                      attempt <- RepositorySyncProgramImpact.operationC(check)
                        .flatMap(E.validationOperationAttemptC(store.core, _))
                      payload <- productAttemptPayloadC(prepared.payload, check, attempt, target)
                    } yield payload
                    case None if merge || RepositorySyncConsumedInputs.related(store.core) =>
                      E.repositoryValidationTargetedAttemptC(store.core, check.ordinal, check.kind, check.workspace,
                        lintBase = Some(pending.payload.before.head), testScope = check.effectiveTestScope, lintPaths = check.lintPaths,
                        compilerEvidenceRequested = Set(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Kind.TestCompile)(check.kind),
                        testOnlySuites = check.testOnlySuites).flatMap { (target, attempt) =>
                        _product_attempt_payload_c(prepared.payload, check, attempt, target, allowPreparedLint = true)
                      }
                    case None => E.repositoryValidationC(store.core, check.ordinal, check.kind,
                      lintBase = Some(pending.payload.before.head), workspaceIdentity = check.workspace,
                      testOnlySuites = check.testOnlySuites)
                      .flatMap(sbtReceiptC(check.identity, check.kind, _))
                      .map(receipt => prepared.payload.copy(validation = Some(state.copy(receipts = receipts :+ receipt))))
                  }
                recorded <- (observed.validationExecutionError, observed.validationPreparation) match {
                  case (Some(_), _) => store.saveC(N.candidateKey(namespace, "validation-error-" + index + suffix),
                    "native-check-recorded", prepared.record, observed)
                  case (_, Some(_)) => store.saveC(N.candidateKey(namespace, "validation-preparation-rejected-" + index + suffix),
                    "native-check-preparation-rejected", prepared.record, observed)
                  case (None, None) => for {
                    _ <- store.acknowledgeC((if (reused.contains(check.identity)) "merge-check-reused:" else "merge-check-executed:") + check.identity)
                    value <- store.saveC(N.candidateKey(namespace, "validation-result-" + index + suffix), "native-check-recorded", prepared.record,
                      observed)
                    _ <- store.acknowledgeC("merge-check-recorded:" + check.identity)
                  } yield value
                }
                  } yield recorded
              } yield recorded
            }
          } yield saved
        }
      } yield selected
    }}.flatMap { current =>
      current.payload.validation match {
        case Some(state) if state.receipts.size == checks.size && successful(state.receipts, merge, state.selected) => for {
          _ <- preconditionsC(store, pending)
          tree <- pending.payload.indexTree.fold(N.invalid[String]("Validation requires the selected candidate tree"))(Consequence.success)
          currentTree <- current.payload.indexTree.fold(N.invalid[String]("Validation lost the selected candidate tree"))(Consequence.success)
          expected = WorkflowDevelopmentController.Candidate(pending.payload.before.head, tree)
          observed = WorkflowDevelopmentController.Candidate(current.payload.before.head, currentTree)
          _ <- state.receipts.lastOption.fold(Consequence.unit) { receipt =>
            WorkflowDevelopmentController.validationC(WorkflowDevelopmentController.Stage.Validation, expected,
              WorkflowDevelopmentController.ValidationReceipt(observed, receipt.identity, WorkflowDevelopmentController.ValidationVerdict.Passed))
              .flatMap(action => if (action == WorkflowDevelopmentController.Next.Review) Consequence.unit
                else N.invalid("Validation did not admit review of the candidate"))
          }
          validated <- store.saveC(N.candidateKey(namespace, if (merge) "merge-validated" else "integration-validated"), "native-validation-admitted", current.record,
            pending.payload.copy(stage = if (merge) "MergeValidated" else "IntegrationValidated", validation = Some(state)))
          _ <- store.acknowledgeC(if (merge) "merge-validated" else "integration-validated")
        } yield validated
        case _ => Consequence.success(current)
      }
    }
  }

  private def _managed_product_context_c(pending: N.Stage, state: State, check: Check,
    attempt: Int): Consequence[WorkflowSbtCompletion.Context] = for {
    after <- pending.payload.after.map(Consequence.success).getOrElse(N.invalid("Managed check has no observed candidate Head"))
    tree <- pending.payload.indexTree.map(Consequence.success).getOrElse(N.invalid("Managed check has no observed index tree"))
    context <- WorkflowSbtCompletion.Context.createC(pending.record.identity, None, state.sourceRevision,
      GoalPhaseOrderedProgression.Snapshot(after.head, tree), check.identity, attempt)
  } yield context

  private def _managed_product_intent_c(store: N.Store, pending: N.Stage, state: State, check: Check,
    attempt: Int): Consequence[WorkflowSbtCompletion.Intent] = for {
    owner <- _managed_product_context_c(pending, state, check, attempt)
    target <- if (check.invocation.nonEmpty)
      RepositorySyncProgramImpact.operationC(check).flatMap(E.managedValidationOperationTargetC(store.core, _))
    else E.managedValidationTargetC(store.core, check.ordinal, check.kind, check.workspace,
      testScope = check.effectiveTestScope, testOnlySuites = check.testOnlySuites)
    intent <- WorkflowSbtCompletion.Intent.freshC(store.core, owner, target, E.validationOperation(check.kind))
  } yield intent

  private def _managed_product_c(store: N.Store, pending: N.Stage, prepared: N.Stage, check: Check,
    index: Int, attempt: Int, namespace: String, launch: Boolean): Consequence[N.Stage] = {
    val suffix = retrySuffix(attempt)
    def resultC(state: State, intent: WorkflowSbtCompletion.Intent,
      observed: Option[WorkflowSbtCompletion.Observed]): Consequence[N.Stage] = observed match {
      case None => Consequence.success(prepared)
      case Some(actual) => for {
        receipt <- WorkflowSbtCompletion.receiptC(store.core, check.kind, intent, actual)
        _ <- if (receiptMatches(receipt, check)) Consequence.unit else N.invalid("Managed check result crosses its selection")
        // Runtime stop closes Git admission too. Save the interruption of this
        // exact admitted candidate before any new process.
        _ <- if (receipt.managedSbt.exists(_.interrupted)) Consequence.unit else preconditionsC(store, pending)
        recorded <- store.saveC(N.candidateKey(namespace, "validation-result-" + index + suffix),
          "native-check-recorded", prepared.record,
          prepared.payload.copy(validation = Some(state.copy(receipts = state.receipts :+ receipt, sbtIntent = None))))
        _ <- store.acknowledgeC("merge-check-recorded:" + check.identity)
      } yield recorded
    }
    for {
      state <- prepared.payload.validation.map(Consequence.success).getOrElse(N.invalid("Managed check selection is absent"))
      intent <- state.sbtIntent.map(Consequence.success).getOrElse(N.invalid("Managed check intent is absent"))
      context <- _managed_product_context_c(pending, state, check, attempt)
      structural = if (prepared.payload.stage == "ValidationChecking") 2 else 1
      _ <- if (state.sourceRevision == pending.record.revision.value.toString && state.receipts.size == index &&
          state.selected.lift(index - structural).contains(check) && context == intent.ownerContext &&
          intent.operation == E.validationOperation(check.kind) && intent.target.workspace.value == check.workspaceIdentity &&
          intent.target.testScope == check.effectiveTestScope && intent.target.testOnlySuites == check.testOnlySuites)
        Consequence.unit else N.invalid("Managed check intent crosses its candidate or selected validation")
      recorded <- if (!launch) E.readSbtCompletionC(store.core, intent).flatMap(resultC(state, intent, _))
        else for {
          _ <- store.acknowledgeC("merge-check-prepared:" + check.identity)
          returned <- E.launchSbtCompletionC(store.core, intent, None)
          result <- returned match {
            case SbtDurableExecutionAttempt.PreLaunchRejected(cause) => for {
              refusal <- RepositorySyncMergeCheckContinuation.preparationRefusalC(check,
                SbtExecutionAttempt.AdmissionRejected(intent.target.sbt, intent.operation, cause), intent.target.sbt)
              saved <- store.saveC(N.candidateKey(namespace, "validation-preparation-rejected-" + index + suffix),
                "native-check-preparation-rejected", prepared.record,
                prepared.payload.copy(stage = "ValidationPreparationRejected", validationPreparation = Some(refusal)))
            } yield saved
            case SbtDurableExecutionAttempt.Uncertain(_, cause) =>
              N.uncertain("Managed repository check has no confirmed result: " + cause.show)
            case SbtDurableExecutionAttempt.Observed(actual) => for {
              _ <- store.acknowledgeC("merge-check-executed:" + check.identity)
              observed <- WorkflowSbtCompletion.observedC(intent, actual)
              saved <- resultC(state, intent, observed)
            } yield saved
          }
        } yield result
    } yield recorded
  }

  /** The real loop applies this gate before looking up or executing a later check. */
  private[admission] def mayRunCheck(payload: N.Payload, index: Int, merge: Boolean): Boolean =
    payload.validationPreparation.isEmpty && payload.validationExecutionError.isEmpty && !payload.validation.exists(state =>
      state.receipts.size < index || !successful(state.receipts, merge, state.selected))

  private[admission] def retrySuffix(attempt: Int): String =
    if (attempt == 0) "" else "-retry-" + attempt

  /** Read an actual result through the complete immutable returned-error chain.
    * An intent without either result or returned error is still resultless. */
  private[admission] def retainedCheckResultC(store: N.Store, namespace: String, index: Int): Consequence[Option[(N.Stage, N.Stage)]] = {
    def loop(ordinal: Int, previous: Option[N.Stage]): Consequence[Option[(N.Stage, N.Stage)]] = {
      val suffix = retrySuffix(ordinal)
      val intentKey = N.candidateKey(namespace, "validation-intent-" + index + suffix)
      for {
        intent <- store.loadC(intentKey)
        result <- store.loadC(N.candidateKey(namespace, "validation-result-" + index + suffix))
        error <- store.loadC(N.candidateKey(namespace, "validation-error-" + index + suffix))
        _ <- if (previous.isEmpty || intent.forall(i => previous.exists(p =>
            i.record.revision == p.record.revision.next && i.record.history.dropRight(1) == p.record.history &&
            i.payload == p.payload.copy(validationExecutionError = None)))) Consequence.unit
          else N.invalid("retry intent crosses its previous returned error")
        selected <- (intent, result, error) match {
          case (Some(i), None, Some(e)) => for {
            state <- i.payload.validation.map(Consequence.success).getOrElse(N.invalid("returned error has no validation selection"))
            offset = if (i.payload.stage == "ValidationChecking") 2 else 1
            check <- state.selected.lift(index - offset).map(Consequence.success)
              .getOrElse(N.invalid("returned error has no selected native check"))
            _ <- if (check.native.nonEmpty && e.record.revision == i.record.revision.next &&
                e.record.history.dropRight(1) == i.record.history && e.payload.copy(validationExecutionError = None) == i.payload &&
                e.payload.validationExecutionError.exists(value => value.check == check.identity &&
                  value.intent == store.reference(intentKey).identity && N.validExecutionError(value, check.native))) Consequence.unit
              else N.invalid("returned error crosses its selected intent or observation")
            next <- if (ordinal < Int.MaxValue) loop(ordinal + 1, Some(e)) else N.invalid("validation retry ordinal exhausted")
          } yield next
          case (Some(i), Some(r), None) if ordinal == 0 || (r.record.revision == i.record.revision.next &&
              r.record.history.dropRight(1) == i.record.history) => Consequence.success(Some(i -> r))
          case (_, None, None) => Consequence.success(None)
          case _ => N.invalid("retained validation result, intent and error are inconsistent")
        }
      } yield selected
    }
    loop(0, None)
  }

  /** Returned errors are immutable predecessors of a fresh attempt. A saved
    * intent without a result or error is never permission to run it again. */
  private[admission] def returnedErrorRetryC(store: N.Store, namespace: String, source: N.Stage,
    selection: State, check: Check, index: Int, merge: Boolean): Consequence[(N.Stage, Int)] = {
    def loop(previous: N.Stage, attempt: Int): Consequence[(N.Stage, Int)] = {
      val suffix = retrySuffix(attempt)
      val intentKey = N.candidateKey(namespace, "validation-intent-" + index + suffix)
      for {
        intent <- store.loadC(intentKey)
        result <- store.loadC(N.candidateKey(namespace, "validation-result-" + index + suffix))
        rejection <- store.loadC(N.candidateKey(namespace, "validation-preparation-rejected-" + index + suffix))
        error <- store.loadC(N.candidateKey(namespace, "validation-error-" + index + suffix))
        next <- error match {
          case None => Consequence.success(previous -> attempt)
          case Some(saved) => for {
            issued <- intent.map(Consequence.success).getOrElse(N.invalid("returned validation error lacks its actual intent"))
            _ <- if (result.isEmpty && rejection.isEmpty &&
                issued.record.history.dropRight(1) == previous.record.history &&
                issued.record.revision == previous.record.revision.next &&
                issued.payload.stage == (if (merge) "ValidationChecking" else "IntegrationValidationChecking") &&
                issued.payload.validation.exists(s => s.sourceRevision == selection.sourceRevision &&
                  s.selected == selection.selected && s.receipts == previous.payload.validation.map(_.receipts).getOrElse(selection.receipts)) &&
                saved.record.history.dropRight(1) == issued.record.history && saved.record.revision == issued.record.revision.next &&
                saved.payload.copy(validationExecutionError = None) == issued.payload &&
                saved.payload.validationExecutionError.exists(e => e.check == check.identity &&
                  e.intent == store.reference(intentKey).identity && N.validExecutionError(e, check.native)))
              Consequence.unit else N.invalid("returned validation error crosses its exact intent, candidate or successful prefix")
            value <- if (attempt < Int.MaxValue) loop(saved, attempt + 1)
              else N.invalid("validation attempt ordinal exhausted")
          } yield value
        }
      } yield next
    }
    loop(source, 0)
  }

  private def _save_execution_error_c[A](store: N.Store, intent: N.Stage, namespace: String, index: Int, attempt: Int,
    check: Check, kind: String, cause: org.goldenport.Conclusion,
    observation: Option[WorkflowValidation.NativeObservation] = None): Consequence[A] = {
    val saved = for {
      failure <- _execution_error_c(store, namespace, index, attempt, check, kind, cause, observation)
      _ <- store.saveC(N.candidateKey(namespace, "validation-error-" + index + retrySuffix(attempt)), "native-check-recorded", intent.record,
        intent.payload.copy(validationExecutionError = Some(failure)))
    } yield ()
    saved match {
      case Consequence.Success(_) => Consequence.Failure(cause)
      case Consequence.Failure(storageCause) => Consequence.Failure(storageCause ++ cause)
    }
  }

  private def _execution_error_c(store: N.Store, namespace: String, index: Int, attempt: Int, check: Check,
    kind: String, cause: org.goldenport.Conclusion, observation: Option[WorkflowValidation.NativeObservation]):
      Consequence[N.ValidationExecutionError] = for {
    raw <- org.goldenport.cncf.observability.ConclusionDiagnostics.classify(cause).toRecord.toJsonStringC
    json <- io.circe.parser.parse(raw).fold(error => N.invalid(error.message), Consequence.success)
    key = N.candidateKey(namespace, "validation-intent-" + index + retrySuffix(attempt))
    failure = N.ValidationExecutionError(check.identity, store.reference(key).identity, kind, json, observation.map(_.asJson))
    _ <- if (N.validExecutionError(failure, check.native)) Consequence.unit else N.invalid("validation error evidence crosses its selected check")
  } yield failure

  /** The owning UoW has returned this typed attempt. No diagnostic prose can
    * become a process receipt, and uncertainty leaves the original intent alone.
    */
  private[admission] def productTargetC(check: Check): Consequence[SbtTarget] =
    if (check == null || check.native == null || check.native.nonEmpty || check.sbtKind.isEmpty)
      N.invalid("SBT target requires an actual SBT check")
    else if (check.invocation.nonEmpty) RepositorySyncProgramImpact.operationC(check).map(_.intent.target)
    else org.goldenport.cncf.workspace.WorkspaceId.parseC(check.workspaceIdentity)
      .flatMap(workspace => if (check.scopeValid) Consequence.success(SbtTarget(workspace, testScope = check.effectiveTestScope,
        compilerEvidenceRequested = Set(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Kind.TestCompile)(check.kind),
        suiteClasses = check.testOnlySuites.map(_.classes)))
        else N.invalid("Selected repository Test scope is invalid"))

  private[admission] def productAttemptPayloadC(prepared: N.Payload, check: Check,
    actual: SbtExecutionAttempt): Consequence[N.Payload] =
    productTargetC(check).flatMap(productAttemptPayloadC(prepared, check, actual, _))

  /** The check loop resolves this exact target with the invocation-local consumed
    * input before executing. Every outcome is admitted against that same subject.
    */
  private[admission] def productAttemptPayloadC(prepared: N.Payload, check: Check,
    actual: SbtExecutionAttempt, target: SbtTarget): Consequence[N.Payload] =
    _product_attempt_payload_c(prepared, check, actual, target, allowPreparedLint = false)

  private def _product_attempt_payload_c(prepared: N.Payload, check: Check,
    actual: SbtExecutionAttempt, target: SbtTarget, allowPreparedLint: Boolean): Consequence[N.Payload] = for {
    state <- prepared.validation.map(Consequence.success).getOrElse(N.invalid("product attempt has no selected intent state"))
    merge <- prepared.stage match {
      case "ValidationChecking" => Consequence.success(true)
      case "IntegrationValidationChecking" => Consequence.success(false)
      case _ => N.invalid("product attempt has no selected merge or clean integration intent")
    }
    structural = if (merge) 2 else 1
    _ <- if (prepared.validationPreparation.isEmpty &&
        state.selected.lift(state.receipts.size - structural).contains(check) &&
        RepositorySyncFormalFailureContinuation.validPrefix(state.receipts, state.selected, merge)) Consequence.unit
      else N.invalid("product attempt differs from its exact successful prefix and selected check")
    base <- productTargetC(check)
    expected = if (target != null && allowPreparedLint && check.invocation.isEmpty &&
      check.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck)) base.copy(lintInput = target.lintInput) else base
    _ <- if (target != null && target.copy(scopedInput = None) == expected &&
        target.scopedInput.forall(_.buildWorkspace == target.workspaceId)) Consequence.unit
      else N.invalid("product attempt expected target differs from its selected check")
    _ <- E.attemptTargetC(actual, target, WorkflowManagedProcessExecution.validationOperation(check.kind))
    result <- actual match {
      case SbtExecutionAttempt.Observed(result) => for {
        receipt <- sbtReceiptC(check.identity, check.kind, result)
        candidate <- prepared.indexTree.map(tree => WorkflowDevelopmentController.Candidate(prepared.before.head, tree))
          .map(Consequence.success).getOrElse(N.invalid("SBT evidence requires the selected candidate"))
        _ <- WorkflowSbtValidation.compilerEvidenceC(candidate, result)
        compiler <- result.compilerEvidenceJson match {
          case Some(raw) => org.goldenport.cncf.processexecution.SbtCompilerEvidence.decodeRetainedC(raw, result.processResult)
            .map(_ => Some(CompilerEvidence(candidate.head, candidate.tree, raw)))
          case None => Consequence.success(None)
        }
      } yield prepared.copy(validation = Some(state.copy(receipts = state.receipts :+
        receipt.copy(lintAttestation = if (check.sbtKind.contains(WorkflowSbtValidation.Kind.FixCheck))
          target.lintInput.flatMap(ScalaLintRepair.attest(check.identity, _)) else None, compilerEvidence = compiler))))
      case rejection: SbtExecutionAttempt.AdmissionRejected => RepositorySyncMergeCheckContinuation.preparationRefusalC(check, rejection, target)
        .map(refusal => prepared.copy(stage = "ValidationPreparationRejected", validationPreparation = Some(refusal)))
      case SbtExecutionAttempt.Uncertain(_, _, conclusion) if conclusion != null =>
        N.uncertain("actual typed check attempt remains UNKNOWN: " + conclusion.show)
      case _ => N.uncertain("typed check attempt has no attributable outcome; original intent remains UNKNOWN")
    }
  } yield result

  private[admission] def applies(state: State, policy: Policy): Boolean =
    state.mode == policy.mode && state.dependencyInputs == policy.dependencyInputs &&
      state.selected.forall(check => RepositorySyncProgramImpact.belongs(check, policy.checks) ||
        (policy.impact.nonEmpty && state.impact.exists(_.checks.contains(check)) && check.scopeValid &&
          check.testScope.nonEmpty && RepositorySyncProgramImpact.belongs(check.copy(testScope = None), policy.checks)))

  private[admission] def knownFailure(value: N.Stage, policy: Policy): Boolean =
    value.payload.stage == "ValidationChecking" && value.payload.validation.exists { state =>
      val offset = state.receipts.size - 3
      applies(state, policy) && offset >= 0 && state.selected.lift(offset).exists { check =>
        val failed = state.receipts.last
        successful(state.receipts.dropRight(1), merge = true, selected = state.selected) &&
          failed.identity == check.identity && receiptMatches(failed, check) &&
          (if (check.native.nonEmpty) failed.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Failed)
           else storedProductOutputValid(failed) && ((failed.termination == "exited" && failed.exitCode.exists(_ != 0)) ||
            failed.group.exists(_.knownFailure)))
      }
    }

  /** Read the retained executed prefix only. Incomplete intents, missing results
    * and uncertain terminations cannot become a known-failure repair source. */
  private[admission] def retainedFailureC(store: N.Store, pending: N.Stage, policy: Policy,
    namespace: String): Consequence[Option[N.Stage]] = for {
    seed <- if (pending.payload.mergeCheckContinuation.exists(direction => namespace == RepositorySyncMergeCheckContinuation.namespace(direction.target)))
      RepositorySyncMergeCheckContinuation.retainedSeedC(store, pending, namespace, policy,
        RepositorySyncMergeCheckContinuation.remainingChecks(pending.payload.mergeCheckContinuation.get))
      else if (pending.payload.formalFailure.nonEmpty)
      RepositorySyncFormalFailureContinuation.retainedSeedC(store, pending, namespace, policy,
        pending.payload.formalFailure.get.target.selectedChecks)
      else pending.payload.requiredLint match {
      case Some(direction) => RepositorySyncRequiredLintContinuation.seedC(store, pending, namespace, policy,
        direction.target.expandedChecks)
      case None => Consequence.success(Vector.empty[Receipt])
    }
    results <- (0 until policy.checks.size + 2).foldLeft(Consequence.success(Vector.empty[N.Stage])) { (prior, index) =>
      prior.flatMap(values => retainedCheckResultC(store, namespace, index)
        .map(found => values ++ found.toVector.map(_._2)))
    }
    selected = results.lastOption.filter(value => knownFailure(value, policy) && value.payload.validation.exists(state =>
      state.sourceRevision == pending.record.revision.value.toString && state.receipts.take(seed.size) == seed &&
        state.receipts.size == seed.size + results.size))
  } yield selected

  private[admission] def prepareFailureC(store: N.Store, failed: N.Stage, policy: Policy,
    namespace: String): Consequence[N.Stage] = for {
    _ <- if (knownFailure(failed, policy) && policy.assessment.nonEmpty) Consequence.unit
      else N.invalid("check-origin repair requires an actual known failure and explicitly selected policy")
    retained <- store.loadC(N.candidateKey(namespace, "validation-repair-required"))
    selected <- retained match {
      case Some(saved) if saved.payload == failed.payload.copy(stage = "ValidationRepairRequired") => Consequence.success(saved)
      case Some(_) => N.invalid("check-origin repair source crosses retained validation")
      case None => store.saveC(N.candidateKey(namespace, "validation-repair-required"), "native-validation-repair-required",
        failed.record, failed.payload.copy(stage = "ValidationRepairRequired"))
    }
  } yield selected


  private[admission] def preconditionsC(store: N.Store, pending: N.Stage): Consequence[Unit] = for {
    _ <- RepositorySyncConsumedInputs.verifyC(store.core)
    native <- G.inspectC(store.core)
    _ <- store.scopeC(native.observed)
    tree <- G.indexTreeC(store.core)
    _ <- if (pending.payload.after.exists(v => v.head == native.observed.head && v.tree == native.observed.tree &&
        v.branch == native.observed.branch && v.trackingTip == native.observed.trackingTip) && pending.payload.indexTree.contains(tree) &&
        pending.payload.mergeHead == native.mergeHead && (if (pending.payload.mergeHead.nonEmpty)
          native.observed.head == pending.payload.before.head && native.observed.trackingTip == pending.payload.mergeHead &&
            native.observed.dirty.forall(p => !p.unmerged && p.worktree == ' ' && p.index != '?' && p.index != '!')
        else pending.payload.method.exists(Set("equal", "local-ahead", "fast-forward")) &&
          native.observed.dirty.isEmpty && native.observed.tree == tree)) Consequence.unit
      else N.invalid("actual pending merge cannot establish validation preconditions")
  } yield ()

  private[admission] def receiptC(identity: String, result: ProcessExecutionResult): Consequence[Receipt] =
    _receipt_c(identity, result, id(identity))

  private[admission] def nativeReceipt(identity: String, observation: WorkflowValidation.NativeObservation): Receipt =
    Receipt(identity, WorkflowSbtCapture.termination(observation.process), WorkflowSbtCapture.exitCode(observation.process),
      WorkflowSbtCapture.text(observation.process.stdout).value, WorkflowSbtCapture.text(observation.process.stderr).value,
      native = Some(observation))

  private def _receipt_c(identity: String, result: ProcessExecutionResult, valididentity: Boolean): Consequence[Receipt] = {
    if (!valididentity || result == null || result.stdout == null || result.stderr == null ||
        result.stdout.content == null || result.stderr.content == null ||
        result.stdout.truncated || result.stderr.truncated ||
        result.stdout.byteCount < 0 || result.stderr.byteCount < 0 ||
        result.stdout.byteCount != result.stdout.content.size.toLong || result.stderr.byteCount != result.stderr.content.size.toLong)
      N.uncertain("validation result has invalid identity, missing capture, truncation or byte-count mismatch; retained intent is not replayable")
    else try {
      def _text_(bytes: Vector[Byte]) = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toArray)).toString
      val out = _text_(result.stdout.content); val err = _text_(result.stderr.content)
      if (out.contains('\u0000') || err.contains('\u0000')) N.uncertain("validation capture is not ordinary text")
      else result.termination match {
        case ProcessExecutionTermination.Exited(code) => Consequence.success(Receipt(identity, "exited", Some(code), out, err))
        case ProcessExecutionTermination.NotStarted => Consequence.success(Receipt(identity, "not-started", None, out, err))
        case ProcessExecutionTermination.Cancelled => Consequence.success(Receipt(identity, "cancelled", None, out, err))
        case ProcessExecutionTermination.TimedOut => Consequence.success(Receipt(identity, "timed-out", None, out, err))
        case ProcessExecutionTermination.TerminationUnconfirmed => Consequence.success(Receipt(identity, "termination-unconfirmed", None, out, err))
        case _ => Consequence.success(Receipt(identity, "indeterminate", None, out, err))
      }
    } catch { case scala.util.control.NonFatal(_) => N.uncertain("validation capture is not UTF-8") }
  }
  private[admission] def sbtReceiptC(identity: String, kind: WorkflowSbtValidation.Kind,
    result: SbtExecutionResult): Consequence[Receipt] = for {
    facts <- WorkflowSbtValidation.factsC(kind, result)
    _ <- if ((id(identity) || (identity != null && identity.startsWith("metadata:") &&
        GoalPhaseNativeMetadata.runtimeIdentityValid(identity))) && WorkflowSbtCapture.valid(result.processResult, facts))
      Consequence.unit else N.uncertain("typed SBT observation has invalid identity, capture or contradictory actual facts; intent is not replayable")
    process = result.processResult
  } yield Receipt(identity, WorkflowSbtCapture.termination(process), WorkflowSbtCapture.exitCode(process),
    WorkflowSbtCapture.text(process.stdout).value, WorkflowSbtCapture.text(process.stderr).value, Some(facts), Some(process))

  /** A reassessment changes interpretation, never the retained process observation. */
  private[admission] def withSbtFacts(receipt: Receipt, facts: WorkflowSbtValidation.Facts): Receipt =
    receipt.copy(sbt = Some(facts), common = receipt.common.map(a => a.copy(
      verdict = WorkflowSbtValidation.commonVerdict(facts.outcome),
      evidence = WorkflowSbtValidation.commonEvidence(facts))))

  private[admission] def carLintReceiptC(identity: String, root: java.nio.file.Path,
    process: ProcessExecutionResult): Consequence[Receipt] =
    if (!id(identity)) N.uncertain("Invalid CAR lint receipt identity")
    else GoalPhaseCarLint.observationC(root, process).map(observation =>
      Receipt(identity, WorkflowSbtCapture.termination(process), WorkflowSbtCapture.exitCode(process),
        WorkflowSbtCapture.text(process.stdout).value, WorkflowSbtCapture.text(process.stderr).value, carLint = Some(observation)))

  private def _receipt_kind(receipt: Receipt, expected: WorkflowSbtValidation.Kind): Boolean =
    receipt != null && expected != null && receipt.sbt != null && receipt.group != null && receipt.carLint.isEmpty &&
      (if (receipt.group.nonEmpty) expected == WorkflowSbtValidation.Kind.TestOnly && receipt.group.exists(_.valid)
      else receipt.sbt match {
      case None => expected == WorkflowSbtValidation.Kind.Test
      case Some(facts) => facts != null && facts.valid && facts.kind == expected
    })

  private[admission] def productSuccessful(receipt: Receipt,
    expectedKind: WorkflowSbtValidation.Kind = WorkflowSbtValidation.Kind.Test): Boolean =
    if (receipt != null && receipt.group.nonEmpty) expectedKind == WorkflowSbtValidation.Kind.TestOnly &&
      receipt.group.exists(_.successful) && storedProductOutputValid(receipt)
    else _receipt_kind(receipt, expectedKind) && receipt.termination == "exited" && receipt.exitCode != null &&
      receipt.exitCode.contains(0) && storedProductOutputValid(receipt) &&
      receipt.processObservation.forall(p => !p.stdout.truncated && !p.stderr.truncated &&
        WorkflowSbtCapture.text(p.stdout).textStatus == "complete" && WorkflowSbtCapture.text(p.stderr).textStatus == "complete") &&
      receipt.sbt.forall(_.outcome == WorkflowSbtValidation.Outcome.Succeeded) &&
      productScopeMatches(receipt, receipt.sbt.map(_.effectiveTestScope).getOrElse(SbtTestScope.Full))

  /** Scope and reporter rows are part of the selected product observation. */
  private[admission] def receiptMatches(receipt: Receipt, check: Check): Boolean =
    receipt != null && check != null && check.scopeValid && (if (check.native.nonEmpty)
      receipt.native.exists(_.request == check.native.get) && receipt.native.exists(n => nativeReceipt(receipt.identity, n) == receipt)
    else receipt.native.isEmpty && _receipt_kind(receipt, check.kind) &&
      check.testOnlySuites.forall(suites => receipt.sbt.exists(suites.matches)) &&
      productScopeMatches(receipt, check.effectiveTestScope))

  private[admission] def productSuccessful(receipt: Receipt, check: Check): Boolean =
    receiptMatches(receipt, check) && (if (check.native.nonEmpty)
      receipt.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Passed)
    else productSuccessful(receipt, check.kind))

  private[admission] def emptyAdmission(receipt: Receipt): Boolean =
    _receipt_kind(receipt, WorkflowSbtValidation.Kind.Test) && receipt.termination == "exited" &&
      receipt.exitCode.contains(0) && storedProductOutputValid(receipt) &&
      receipt.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.AdmissionEmpty) &&
      productScopeMatches(receipt, SbtTestScope.Admission)

  private[admission] def productScopeMatches(receipt: Receipt, scope: SbtTestScope,
    allowHistoricalInvalidAdmission: Boolean = false): Boolean = receipt.managedSbt match {
    case Some(reference) =>
      reference.intent.target.testScope == scope && receipt.sbt.exists(_.effectiveTestScope == scope)
    case None =>
      WorkflowSbtValidation.scopeReceiptValid(receipt.sbt, receipt.processObservation, scope, allowHistoricalInvalidAdmission)
  }

  /** CNCF bounds acquisition; retained historical and typed text preserve complete results. */
  private[admission] def storedProductOutputValid(receipt: Receipt): Boolean =
    receipt != null && receipt.sbt != null && receipt.processObservation != null && receipt.group != null &&
      receipt.externalCapture != null && receipt.carLint != null && receipt.managedSbt != null &&
      receipt.compilerEvidence != null && receipt.compilerEvidence.forall(e => e != null && e.head != null &&
        e.head.nonEmpty && e.tree != null && e.tree.nonEmpty && receipt.processObservation.exists(p =>
          org.goldenport.cncf.processexecution.SbtCompilerEvidence.decodeRetainedC(e.sidecar, p).isSuccess)) &&
      (if (receipt.managedSbt.nonEmpty) receipt.managedSbt.exists(ref => ref.valid &&
        (id(receipt.identity) || (receipt.identity != null && receipt.identity.startsWith("metadata:") &&
          GoalPhaseNativeMetadata.runtimeIdentityValid(receipt.identity))) && ref.intent.ownerContext.check == receipt.identity && receipt.sbt.exists(facts =>
          facts.valid && facts.effectiveTestScope == ref.intent.target.testScope &&
            E.validationOperation(facts.kind) == ref.intent.operation &&
            (facts.outcome != WorkflowSbtValidation.Outcome.Succeeded ||
              (ref.exitCode.contains(0) && ref.stdoutComplete && ref.stderrComplete))) &&
        receipt.termination == ref.termination && receipt.exitCode == ref.exitCode &&
        receipt.executionWorkspace.contains(ref.intent.target.workspace.value) &&
        ref.intent.target.testOnlySuites.forall(suites => receipt.sbt.exists(suites.matches)) && receipt.stdout.isEmpty &&
        receipt.stderr.isEmpty && receipt.processObservation.isEmpty && receipt.externalCapture.isEmpty &&
        receipt.native.isEmpty && receipt.carLint.isEmpty && receipt.group.isEmpty)
      else if (receipt.carLint.nonEmpty) receipt.carLint.exists(observation =>
        scala.util.Try(java.nio.file.Path.of(observation.root)).toOption.exists(root =>
          carLintReceiptC(receipt.identity, root, observation.process).toOption.contains(receipt)))
      else _stored_sbt_output_valid(receipt))

  private def _stored_sbt_output_valid(receipt: Receipt): Boolean =
      (receipt.externalCapture.isEmpty || (receipt.group.isEmpty && receipt.processObservation.exists(p =>
        receipt.sbt.exists(f => WorkflowSbtCapture.externalMatches(receipt.externalCapture.get, f, p))))) &&
      (if (receipt.group.nonEmpty) receipt.group.exists(group => group.valid &&
        RepositorySyncProgramImpact.groupReceipt(receipt.identity, group) == receipt)
      else receipt.processObservation match {
      case Some(process) => receipt.sbt.exists(facts => WorkflowSbtCapture.valid(process, facts)) &&
        receipt.termination == WorkflowSbtCapture.termination(process) && receipt.exitCode == WorkflowSbtCapture.exitCode(process) &&
        receipt.stdout == WorkflowSbtCapture.text(process.stdout).value && receipt.stderr == WorkflowSbtCapture.text(process.stderr).value
      case None => receipt.sbt match {
      case None => _stored_text(receipt.stdout) && _stored_text(receipt.stderr)
      case Some(facts) => facts != null && facts.valid && _ordinary_text(receipt.stdout) && _ordinary_text(receipt.stderr)
      }
    })

  /** Structural failures newly common to both parents block. Findings inherited
    * from only one parent are not newly introduced merge defects.
    */
  private[admission] def successful(receipts: Vector[Receipt], merge: Boolean = true, selected: Vector[Check] = Vector.empty): Boolean = {
    def structural(r: Receipt): Option[GitIndexCheck] =
      if (r == null || r.termination != "exited" || r.exitCode == null || r.exitCode.isEmpty ||
          !_stored_text(r.stdout) || !_stored_text(r.stderr) ||
          (r.externalCapture.nonEmpty && !storedProductOutputValid(r))) None
      else GitIndexCheck.parseStoredC(r.exitCode.get, r.stdout, r.stderr).toOption
    val count = if (merge) 2 else 1
    val first = receipts.take(count)
    val facts = first.map(structural)
    facts.forall(_.nonEmpty) && (first.size < 2 ||
      (facts(0).get.findingKeys intersect facts(1).get.findingKeys).isEmpty) &&
      receipts.drop(count).zipWithIndex.forall { case (receipt, index) =>
        if (selected.isEmpty) productSuccessful(receipt)
        else selected.lift(index).exists(check => receipt != null && receipt.identity == check.identity &&
          (productSuccessful(receipt, check) ||
            (check.effectiveTestScope == SbtTestScope.Admission && emptyAdmission(receipt) &&
              receipts.drop(count).take(index).zip(selected).exists { (prior, compile) =>
                compile.sbtKind.contains(WorkflowSbtValidation.Kind.Compile) && productSuccessful(prior, compile)
              })))
      }
  }
  private def _ordinary_text(text: String): Boolean = text != null && !text.contains('\u0000') &&
    StandardCharsets.UTF_8.newEncoder().canEncode(text)
  private def _stored_text(text: String): Boolean = _ordinary_text(text)
  private def id(value: String): Boolean = value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
}
