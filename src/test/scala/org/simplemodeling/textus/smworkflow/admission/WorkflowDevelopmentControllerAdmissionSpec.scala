/**
 * @since   Dec. 14, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.WorkflowComponentStorage
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowDevelopmentControllerAdmissionSpec extends AnyWordSpec with Matchers {
  "Shared repair admission" should {
    "retain admitted review occurrences through native completion and two reopenings" in new GoalPhaseStepReviewRequestFixture {
      import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      val root = new_review_root("finding-native-replay")
      var session = ""
      var initial = Option.empty[GoalPhaseOrderedProgression.State]
      var submittedReference = ""
      var expectedIds = Vector.empty[String]
      var historySize = 0
      var executions = Vector.empty[Long]

      def submit(e: ReviewEpisode, request: V.GoalPhaseAdvanceResult,
        make: GoalPhaseNativeWork.Request => GoalPhaseNativeWork.Result, name: String): Unit = {
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(request.sessionId)).map(x => { assigned = Some(x); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val reference = ContextReference(name, "1")
        val result = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, make(input)), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, result).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(name, "1"),
            reference, "fixture-independent-reviewer", binding)))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
          take(NativeWorkflowOperationInputFixture.submissionC(result))).accepted shouldBe true
      }
      def reconstructed(e: ReviewEpisode): GoalPhaseOrderedProgression.State = {
        val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
          ComponentCreate(e.native.owner, ComponentOrigin.Builtin), e.native.component.initializationParameters, e.native.actor))
        val catalog = take(GoalPhaseRuntimeCatalog.loadC())
        val port = take(GoalPhaseNativeWorkContinuation.bindC(composition.goal, catalog.definition))
        var state = Option.empty[GoalPhaseOrderedProgression.State]
        e.native.prepare(call => for {
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
            composition.goal.instances, composition.goal.continuations)
          reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
          retained <- reader.loadRetainedC(GoalPhaseNativeRun.reference(session))(using call.core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Goal start is absent")))
          native = GoalPhaseNativeRun.Session(storage, retained, retained.receipt.payload.value.participantIdentity, retained.current)
          value <- port.reconstructedControllerC(native, call.core)
        } yield { state = Some(value); () })
        state.getOrElse(fail("Native review controller reconstruction returned no state"))
      }
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        implementation.work.map(_.kind) shouldBe Some("ImplementStep")
        e.complete(implementation, "Original review candidate\n", "inventory-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val first = e.advance(session)
        submit(e, first, _ => GoalPhaseNativeWork.Result("repair", "Two prior defects",
          Vector("Prior recurring defect", "Prior resolved defect")), "inventory-first-report")
        val repair = e.advance(session)
        e.complete(repair, "Repaired review candidate\n", "inventory-repair")
        val review = e.advance(session)
        submit(e, review, input => {
          val ids = input.issues.get.issues.filter(i => i.source == "REVIEW" && i.step == input.stepIdentity.get).map(_.identity)
          ids.size shouldBe 2
          expectedIds = ids
          val dispositions = Vector(
            GoalPhaseFixIssues.Disposition(ids(1), "RESOLVED", "The second prior defect was corrected", None),
            GoalPhaseFixIssues.Disposition(ids(0), "RECURRING", "The first prior defect remains", Some(2)))
          val ancillary = GoalPhaseFindingRecording.Observation("ancillary-hygiene", "HYGIENE", "Separate work", "Unrelated observation")
          GoalPhaseNativeWork.Result("repair", "Recurring and newly observed defects",
            Vector("Equal wording", "Prior recurring defect", "Equal wording"),
            issueReport = Some(GoalPhaseFixIssues.Report(dispositions)),
            reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector(ancillary))))
        }, "inventory-second-report")
        submittedReference = "inventory-second-report"
        initial = Some(reconstructed(e))
        val report = initial.get.ownerFindingEvidence.collect { case x: GoalPhaseOrderedProgression.ReviewFindingEvidence
          if x.reference == submittedReference => x }.last
        report.occurrences.get.map(_.ordinal) shouldBe Vector(1, 2, 3)
        report.occurrences.get(1).issueIdentity shouldBe Some(expectedIds(0))
        report.occurrences.get.flatMap(_.issueIdentity).distinct.size shouldBe 3
        report.occurrences.get.flatMap(_.issueIdentity) should not contain expectedIds(1)
        report.observationIdentities shouldBe Some(Vector("ancillary-hygiene"))
        historySize = e.current(session).history.size
        executions = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val state = reconstructed(e)
        state.findingInventory shouldBe initial.get.findingInventory
        state.ownerFindingEvidence shouldBe initial.get.ownerFindingEvidence
        state.stage shouldBe initial.get.stage
        state.generation shouldBe initial.get.generation
        state.repairs shouldBe initial.get.repairs
        state.ordinaryRepairs shouldBe initial.get.ordinaryRepairs
        state.checksReceipt shouldBe initial.get.checksReceipt
        state.reviewEvidence shouldBe initial.get.reviewEvidence
        e.current(session).history.size shouldBe historySize
        review_executions(root) shouldBe executions
      }}
    }
    "retain a native failed TestCompile sidecar through readback and reconstruction" in new GoalPhaseValidationRecoveryOperationFixture {
      import io.circe.Json
      import java.nio.file.{Files, Path}
      import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      override protected def _recovery_plan = {
        val plan = super._recovery_plan
        plan.copy(steps = plan.steps.map(_.copy(checks = Vector("test-compile"))), phaseChecks = Vector("test-compile"))
      }
      override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
        val host = super.recoveryHost(root)
        val checks = Vector(GoalPhaseNativeValidation.Check("test-compile", 1, WorkflowSbtValidation.Kind.TestCompile))
        host.copy(goal = host.goal.copy(stepValidation = host.goal.stepValidation.copy(checks = checks),
          phaseValidation = host.goal.phaseValidation.copy(checks = checks)))
      }
      override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
        val original = super.process_plan(root, scenario, goal)
        val programs = original.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.map(
          _.mapObject(_.add("operation", Json.fromString("test-compile"))))
        original.mapObject(_.add("sbtPrograms", Json.fromValues(programs)))
      }
      override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
        super._prepare_sbt_build_(root, scenario)
        val source = root.resolve("repository/src/test/scala/NativeTestCompileFailure.scala")
        Files.createDirectories(source.getParent)
        Files.writeString(source, "object NativeTestCompileFailure { val value: Int = \"not an int\" }\n")
      }
      override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
        val commands = super._setup_commands_(root, scenario)
        commands.patch(commands.indexWhere(_.contains("commit")), Vector(Vector("-C", root.resolve("repository").toString,
          "--literal-pathspecs", "add", "--", "src/test/scala/NativeTestCompileFailure.scala")), 0)
      }
      val root = freshRecoveryRoot("finding-native-testcompile")
      var session = ""
      var baseline = Option.empty[GoalPhaseOrderedProgression.State]
      var payload = Option.empty[GoalPhaseNativeValidation.Payload]
      var source = ""
      var historySize = 0
      var sbtExecutions = Vector.empty[Long]
      def reconstructed(e: RecoveryEpisode): GoalPhaseOrderedProgression.State = {
        val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
          ComponentCreate(e.owner, ComponentOrigin.Builtin), e.component.initializationParameters, e.actor))
        val catalog = take(GoalPhaseRuntimeCatalog.loadC())
        val port = take(GoalPhaseNativeWorkContinuation.bindC(composition.goal, catalog.definition))
        var state = Option.empty[GoalPhaseOrderedProgression.State]
        e.prepare(call => for {
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
            composition.goal.instances, composition.goal.continuations)
          reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
          retained <- reader.loadRetainedC(GoalPhaseNativeRun.reference(session))(using call.core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Goal start is absent")))
          native = GoalPhaseNativeRun.Session(storage, retained, retained.receipt.payload.value.participantIdentity, retained.current)
          value <- port.reconstructedControllerC(native, call.core)
        } yield { state = Some(value); () })
        state.getOrElse(fail("Native validation controller reconstruction returned no state"))
      }
      withRecoveryEpisode(root, initialize = true) { e =>
        session = e.start().sessionId
        e.submitImplementation(e.advance(session)).accepted shouldBe true
        val repairRequest = e.advance(session)
        repairRequest.work.map(_.kind) shouldBe Some("RepairStep")
        val history = e.current(session).history
        val index = history.indexWhere(_.causation.value == "ordered-validation:check-intent-0")
        index should be > 0
        source = history(index - 1).revision.value.toString
        val actual = e.retained(session, source, "validation").get.payload
        payload = Some(actual)
        actual.receipts.last.exitCode shouldBe Some(1)
        actual.receipts.last.sbt.get.kind shouldBe WorkflowSbtValidation.Kind.TestCompile
        actual.compilerEvidence shouldBe empty
        baseline = Some(reconstructed(e))
        val evidence = baseline.get.ownerFindingEvidence.collect { case x: GoalPhaseOrderedProgression.ValidationFindingEvidence => x }.last
        evidence.candidate shouldBe actual.candidate
        evidence.failedCheck shouldBe "test-compile"
        val managed = actual.receipts.last.managedSbt.get
        var observed = Option.empty[WorkflowSbtCompletion.Observed]
        e.prepare(call => WorkflowManagedProcessExecution.readSbtCompletionC(call.core, managed.intent).map(value => {
          observed = value
          ()
        }))
        val sidecar = observed.get.evidence.compilerEvidence.get
        sidecar.workspaceId shouldBe managed.intent.target.workspace.value
        sidecar.operation shouldBe managed.intent.operation
        actual.managedCompilerEvidence shouldBe Vector(GoalPhaseNativeValidation.ManagedCompilerEvidence(
          "test-compile", actual.candidate, managed.intent.executionId.value))
        managed.intent.ownerContext.sourceRevision.value.toString shouldBe source
        managed.intent.ownerContext.candidateHead.value shouldBe actual.candidate.head
        managed.intent.ownerContext.candidateTree.value shouldBe actual.candidate.tree
        managed.intent.ownerContext.check shouldBe "test-compile"
        managed.intent.ownerContext.step shouldBe Some(actual.step)
        managed.intent.ownerContext.attempt shouldBe 0
        evidence.attempt shouldBe Some(0)
        evidence.attemptReference shouldBe Some(managed.intent.executionId.value)
        evidence.compilerSidecars shouldBe Vector("sbt-completion:" + managed.intent.executionId.value + "#compilerEvidence")
        val occurrence = baseline.get.findingInventory.unidentified.last.variants.head
        occurrence.sourceRefs should contain (evidence.compilerSidecars.head)
        occurrence.checkProvenance.get.diagnosticLocator shouldBe None
        historySize = history.size
        sbtExecutions = compileExecutions(root)
        sbtExecutions.size shouldBe 1
      }
      (1 to 2).foreach { _ => withRecoveryEpisode(root) { e =>
        e.retained(session, source, "validation").get.payload shouldBe payload.get
        val state = reconstructed(e)
        state.findingInventory shouldBe baseline.get.findingInventory
        state.ownerFindingEvidence shouldBe baseline.get.ownerFindingEvidence
        state.stage shouldBe baseline.get.stage
        state.generation shouldBe baseline.get.generation
        state.repairs shouldBe baseline.get.repairs
        state.ordinaryRepairs shouldBe baseline.get.ordinaryRepairs
        state.checksReceipt shouldBe baseline.get.checksReceipt
        e.current(session).history.size shouldBe historySize
        compileExecutions(root) shouldBe sbtExecutions
      }}
    }
    "project authenticated finding identities without counting replay as a new defect" in {
      val c = WorkflowDevelopmentController
      val a = c.FindingKey("GoalPhase", "session-a", "finding-1")
      val b = c.FindingKey("GoalPhase", "session-a", "finding-2")
      val otherOwner = c.FindingKey("DelegateTask", "session-a", "finding-1")
      val occurrence = c.OccurrenceKey("report", "10", "finding-ref", Some("compile"), Some("attempt-1"))
      val original = c.FindingEvidence(Some(a), occurrence, Some(c.Candidate("head", "tree")),
        Some("plan-1"), Some("major"), Vector("report:10"), Vector("criterion-1"), Vector(b))
      val secondAttempt = original.copy(occurrence = occurrence.copy(attempt = Some("attempt-2")))
      val sameWordsOtherId = original.copy(key = Some(b), dependencies = Vector(a))
      val otherNamespace = original.copy(key = Some(otherOwner), dependencies = Vector.empty)
      val unidentified = original.copy(key = None)
      val conflict = original.copy(severity = Some("minor"))
      val all = Vector(original, secondAttempt, sameWordsOtherId, otherNamespace, unidentified, conflict, original)
      val inventory = c.findingInventory(all)
      c.findingInventory(all.reverse) shouldBe inventory
      inventory.findings.size shouldBe 3
      val first = inventory.findings.find(_.key == a).get
      first.occurrences.size shouldBe 2
      first.occurrences.find(_.key == occurrence).get.variants.size shouldBe 2
      first.occurrences.find(_.key == occurrence).get.incomplete shouldBe true
      inventory.unidentified.size shouldBe 1
      inventory.cyclicDependencies.toSet shouldBe Set(a, b)
      val missing = c.FindingKey("GoalPhase", "session-a", "missing")
      c.findingInventory(Vector(original.copy(dependencies = Vector(missing))))
        .missingDependencies shouldBe Vector(missing)
      c.findingInventory(Vector(original.copy(severity = None))).findings.head.occurrences.head.incomplete shouldBe true
      c.findingInventory(Vector(original, original)).findings.head.occurrences.head.variants.size shouldBe 1
    }
    "classify bound findings conservatively and retain prerequisite blockers" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      def key(s: String) = c.FindingKey("owner", "session", s)
      def occurrence(s: String) = c.OccurrenceKey("report", "1", s, None, Some("attempt"))
      def evidence(s: String, dependencies: Vector[c.FindingKey] = Vector.empty) =
        c.FindingEvidence(Some(key(s)), occurrence(s), Some(candidate), Some("plan"), Some("major"),
          Vector("source:" + s), Vector.empty, dependencies)
      val missing = key("missing")
      val entries = Vector(evidence("a", Vector(key("b"), key("c"))),
        evidence("b", Vector(key("d"))), evidence("c", Vector(key("d"))),
        evidence("d", Vector(key("a"), missing)), evidence("h"), evidence("f"), evidence("s"),
        evidence("u"), evidence("cycle", Vector(key("cycle"))))
      def ground(s: String, kind: c.GroundKind) =
        c.Ground(key(s), occurrence(s), candidate, "plan", "source:" + s, kind)
      val grounds = Vector(ground("a", c.GroundKind.Correctness), ground("b", c.GroundKind.Maintenance),
        ground("h", c.GroundKind.Maintenance), ground("f", c.GroundKind.Enhancement),
        ground("s", c.GroundKind.Stabilization), ground("cycle", c.GroundKind.Maintenance))
      val active = entries.map(_.occurrence).toSet
      val checks = Vector(c.RequiredObservation("required", "unsatisfied", Some("receipt")))
      def assess(values: Vector[c.FindingEvidence], gs: Vector[c.Ground]) =
        c.assessFindings(c.findingInventory(values), candidate, "plan", active, gs, checks)
      val result = assess(entries, grounds)
      assess(entries.reverse ++ entries, grounds.reverse) shouldBe result
      val proposals = result.proposals.map(x => x.key -> x).toMap
      Vector("a", "b", "c", "d").foreach(s => proposals(key(s)).disposition shouldBe c.Disposition.CURRENT)
      proposals(key("a")).blockers shouldBe Vector(missing)
      proposals(key("a")).requiredBy shouldBe Vector(key("a"))
      result.missingEdges shouldBe Vector(c.MissingEdge(key("d"), missing))
      proposals(key("h")).disposition shouldBe c.Disposition.HYGIENE
      proposals(key("f")).disposition shouldBe c.Disposition.FUTURE_ENHANCEMENT
      proposals(key("s")).disposition shouldBe c.Disposition.STABILIZATION
      proposals(key("u")).disposition shouldBe c.Disposition.UNDECIDED
      proposals(key("cycle")).disposition shouldBe c.Disposition.UNDECIDED
      result.requiredChecks shouldBe checks
      result.proposals.forall(!_.approved) shouldBe true
      val stale = c.assessFindings(c.findingInventory(entries), candidate.copy(tree = "other"), "plan", active, grounds, checks)
      stale.proposals.forall(_.disposition == c.Disposition.UNDECIDED) shouldBe true
      val conflicting = assess(entries :+ entries.find(_.key.contains(key("h"))).get.copy(severity = Some("minor")), grounds)
      conflicting.proposals.find(_.key == key("h")).get.disposition shouldBe c.Disposition.UNDECIDED
    }
    "retain missing active occurrence bindings without inventing findings" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      def loc(s: String) = c.OccurrenceKey("report", "1", s, None, None)
      val key = c.FindingKey("owner", "session", "known")
      val known = c.FindingEvidence(Some(key), loc("known"), Some(candidate), Some("plan"), Some("major"),
        Vector("source:known"), Vector.empty, Vector.empty)
      val unidentified = known.copy(key = None, occurrence = loc("unidentified"))
      val inventory = c.findingInventory(Vector(known, unidentified))
      val ground = c.Ground(key, loc("known"), candidate, "plan", "source:known", c.GroundKind.Maintenance)
      val active = Set(loc("known"), loc("unidentified"), loc("missing-z"), loc("missing-a"))
      val result = c.assessFindings(inventory, candidate, "plan", active, Vector(ground), Vector.empty)
      result.missingActiveOccurrences shouldBe Vector(loc("missing-a"), loc("missing-z"))
      result.decisionReasons should contain ("active occurrence evidence unavailable")
      result.proposals.map(_.key) shouldBe Vector(key)
      result.proposals.head.disposition shouldBe c.Disposition.HYGIENE
      result.unidentified.map(_.key) shouldBe Vector(loc("unidentified"))
      val inactive = c.assessFindings(inventory, candidate, "plan", Set.empty, Vector(ground), Vector.empty)
      inactive.missingActiveOccurrences shouldBe empty
      inactive.decisionReasons should not contain "active occurrence evidence unavailable"
      inactive.proposals shouldBe empty
      inactive.unidentified shouldBe empty
    }
    "project authenticated acceptance and checks from the saved plan without changing admission" in {
      val c = WorkflowDevelopmentController
      val r = GoalPhaseRuntimeRepairControl
      val b = GoalPhaseAcceptanceBoundary
      val o = GoalPhaseOrderedProgression
      val conditions = Vector(
        b.EffectiveCondition("all-required", "all", true, "all", "adopted"),
        b.EffectiveCondition("step-required", "step", true, "step", "adopted"),
        b.EffectiveCondition("phase-required", "phase", true, "phase", "adopted"),
        b.EffectiveCondition("step-optional", "step", false, "optional", "adopted"))
      val plan = o.Plan("plan", "saved-revision", "phase", "repo",
        Vector(o.Step("S1", "purpose", Vector("src/A.scala"), Vector.empty, Vector("compile"))),
        Vector("compile"), repairLimit = 2,
        effectiveAcceptance = Some(b.Effective(Some("usage contract"), conditions)))
      val candidate = c.Candidate("head", "tree")
      val inventory = c.findingInventory(Vector.empty)
      val report = b.Report(Vector(b.Observation("all-required", "satisfied", "observed"),
        b.Observation("step-required", "not-evaluated", "pending"),
        b.Observation("step-optional", "satisfied", "optional")), Vector.empty)
      val evidence = r.AcceptanceEvidence(candidate, plan.revision, "acceptance-receipt", report)
      val check = r.RequiredCheckEvidence(candidate, plan.revision, "compile", "unsatisfied", "compile-receipt")
      val actual = r.assessFindingsC(plan, "ImplementStep", inventory, candidate, Set.empty, Vector.empty,
        Some(evidence), Vector(check)).toOption.get
      actual.usage shouldBe Some("usage contract")
      actual.requiredChecks shouldBe Vector(
        c.RequiredObservation("compile", "unsatisfied", Some("compile-receipt"), "check"),
        c.RequiredObservation("all-required", "satisfied", Some("acceptance-receipt")),
        c.RequiredObservation("step-required", "not-evaluated", Some("acceptance-receipt")))
      val absent = r.assessFindingsC(plan, "ReviewPhase", inventory, candidate, Set.empty, Vector.empty,
        None).toOption.get
      absent.requiredChecks.map(_.identity).toSet shouldBe Set("all-required", "phase-required")
      absent.requiredChecks.forall(_.status == "not-evaluated") shouldBe true
      val stale = r.assessFindingsC(plan, "ImplementStep", inventory, candidate, Set.empty, Vector.empty,
        Some(evidence.copy(planRevision = "old")), Vector(check.copy(candidate = candidate.copy(tree = "old"))))
        .toOption.get
      stale.requiredChecks.forall(_.status == "not-evaluated") shouldBe true
      val completed = GoalPhaseNativeWork.Result("completed", "done", Vector.empty, acceptance = Some(report))
      b.admitC(plan, "ImplementStep", completed).isSuccess shouldBe false
      val missingReport = completed.copy(acceptance = None)
      b.admitC(plan, "ImplementStep", missingReport).isSuccess shouldBe false
    }
    "keep mandatory grounds, disputed edges and unidentified occurrences visible" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      def key(s: String) = c.FindingKey("owner", "session", s)
      def loc(s: String) = c.OccurrenceKey("review", "1", s, None, None)
      def finding(s: String, dependencies: Vector[c.FindingKey] = Vector.empty) =
        c.FindingEvidence(Some(key(s)), loc(s), Some(candidate), Some("plan"), Some("major"),
          Vector("source:" + s), Vector.empty, dependencies)
      def ground(s: String, k: c.GroundKind) = c.Ground(key(s), loc(s), candidate, "plan", "source:" + s, k)
      val base = Vector(finding("security"), finding("usage"), finding("failure"),
        finding("target"), finding("disputed", Vector(key("target"))),
        finding("disputed"), finding("history"))
      val unidentified = finding("unknown").copy(key = None)
      val active = (base.filterNot(_.key.contains(key("history"))) :+ unidentified).map(_.occurrence).toSet
      val grounds = Vector(ground("security", c.GroundKind.Security), ground("usage", c.GroundKind.UsageContract),
        ground("failure", c.GroundKind.RequiredFailure), ground("security", c.GroundKind.Maintenance),
        ground("usage", c.GroundKind.Enhancement), ground("failure", c.GroundKind.Stabilization),
        ground("disputed", c.GroundKind.Maintenance), ground("target", c.GroundKind.Maintenance))
      val assessment = c.assessFindings(c.findingInventory(base :+ unidentified), candidate, "plan", active, grounds, Vector.empty)
      val result = assessment.proposals.map(p => p.key -> p).toMap
      Vector("security", "usage", "failure").foreach(s => result(key(s)).disposition shouldBe c.Disposition.CURRENT)
      result(key("disputed")).disposition shouldBe c.Disposition.UNDECIDED
      assessment.disputedEdges shouldBe Vector(c.MissingEdge(key("disputed"), key("target")))
      assessment.unidentified.size shouldBe 1
      result.contains(key("history")) shouldBe false
      assessment.decisionReasons should contain ("active finding identity unavailable")
    }
    "expose conflicting owner assignments to the same original locator" in {
      val c = WorkflowDevelopmentController
      val a = c.FindingKey("GoalPhase", "session", "issue-1")
      val b = c.FindingKey("GoalPhase", "session", "issue-2")
      val otherOwner = c.FindingKey("DelegateTask", "session", "issue-3")
      val otherNamespace = c.FindingKey("GoalPhase", "other-session", "issue-4")
      val locator = c.OccurrenceKey("report", "1", "ordinal-1", None, None)
      val original = c.FindingEvidence(Some(a), locator, Some(c.Candidate("head", "tree")),
        Some("plan"), Some("major"), Vector("report:1"), Vector("criterion"), Vector.empty)
      val sameLocator = original.copy(key = Some(b))
      val inputs = Vector(original, sameLocator, original.copy(key = Some(otherOwner)),
        original.copy(key = Some(otherNamespace)), original)
      val inventory = c.findingInventory(inputs)
      c.findingInventory(inputs.reverse) shouldBe inventory
      Vector(a, b).foreach { id =>
        val occurrence = inventory.findings.find(_.key == id).get.occurrences.head
        occurrence.incomplete shouldBe true
        occurrence.conflictingIdentities shouldBe Vector(a, b)
        occurrence.variants.size shouldBe 1
      }
      Vector(otherOwner, otherNamespace).foreach { id =>
        val occurrence = inventory.findings.find(_.key == id).get.occurrences.head
        occurrence.incomplete shouldBe false
        occurrence.conflictingIdentities shouldBe empty
      }
      val distinct = c.findingInventory(Vector(original,
        sameLocator.copy(occurrence = locator.copy(findingRef = "ordinal-2"))))
      distinct.findings.flatMap(_.occurrences).foreach { occurrence =>
        occurrence.incomplete shouldBe false
        occurrence.conflictingIdentities shouldBe empty
      }
    }
    "retain native failed check and admitted review inputs at the ordered successor" in {
      val o = GoalPhaseOrderedProgression
      val n = GoalPhaseNativeValidation
      val t = WorkflowSbtValidation
      val v = RepositorySyncNativeMergeValidation
      val w = GoalPhaseNativeWork
      val base = o.Snapshot("a" * 40, "b" * 40)
      val candidate = o.Snapshot(base.head, "c" * 40)
      val plan = o.Plan("plan", "1", "phase", "repo",
        Vector(o.Step("S1", "purpose", Vector("src/A.scala"), Vector.empty, Vector("compile"))),
        Vector("compile"), repairLimit = 2,
        effectiveAcceptance = Some(GoalPhaseAcceptanceBoundary.Effective(None, Vector(
          GoalPhaseAcceptanceBoundary.EffectiveCondition("criterion-1", "step", true, "behavior", "project")))))
      val start = o.startC(plan, base).toOption.get
      val work = start.next.asInstanceOf[o.Semantic]
      val ready = start.acceptC(o.SemanticCompleted(work.key, "ready")).toOption.get
      val checking = ready.acceptC(o.CandidateObserved(candidate)).toOption.get
      val receipt = v.Receipt("compile", "exited", Some(1), "out", "diagnostic",
        Some(t.Facts(t.Kind.Compile, t.Outcome.Failed, None, None)))
      val payload = n.Payload("12", "S1", candidate, Vector(n.Check("compile", 1, t.Kind.Compile)),
        Vector(receipt), Some("repair-required"))
      val repair = n.observedStateC(checking, payload, "validation-ref").toOption.get
      val retained = repair.ownerFindingEvidence.head.asInstanceOf[o.ValidationFindingEvidence]
      retained.reference shouldBe "validation-ref"
      retained.sourceRevision shouldBe payload.sourceRevision
      retained.failedCheck shouldBe "compile"
      repair.findingInventory.unidentified.size shouldBe 1
      repair.findingInventory.findings shouldBe empty
      val occurrence = repair.findingInventory.unidentified.head.variants.head
      occurrence.criteria shouldBe empty // The owner did not bind a criterion to this finding.
      occurrence.dependencies shouldBe empty
      occurrence.checkProvenance.get.requiredCriteria shouldBe Vector("criterion-1")
      val contextual = retained.copy(checkDependency = Some("dependency-1"),
        dependencyExecutions = Vector(o.FindingDependencyExecution("compile", 1, "workspace", "operation")),
        blockerCount = 1, blockerIndices = Some(Vector(3)))
      val contextualEvent = o.RepairableChecksObserved(candidate, Vector("compile"), "validation-ref",
        o.RepairDirective("repair", Vector("diagnostic")), comparableFindings = false, findingEvidence = Some(contextual))
      val contextualState = checking.acceptC(contextualEvent).toOption.get
      val provenance = contextualState.findingInventory.unidentified.head.variants.head.checkProvenance.get
      provenance.dependency shouldBe Some("dependency-1")
      provenance.executions.head.operation shouldBe "operation"
      provenance.diagnosticLocator shouldBe Some("validation-ref receipt[0].process.stdout parsed CAR lint JSON findings[3]")
      checking.acceptC(contextualEvent.copy(findingEvidence = Some(contextual.copy(blockerIndices = Some(Vector(-1)))))).isSuccess shouldBe false
      checking.acceptC(contextualEvent.copy(findingEvidence = Some(contextual.copy(
        dependencyExecutions = Vector(o.FindingDependencyExecution("other", 1, "workspace", "operation")))))).isSuccess shouldBe false
      val recovery = GoalPhasePrerequisitePublicationRecovery
      val projection = recovery.findingProjection(repair).get
      recovery.validFindingProjection(projection) shouldBe true
      recovery.validFindingProjection(recovery.findingProjection(contextualState).get) shouldBe true
      val historical = checking.acceptC(contextualEvent.copy(findingEvidence = Some(contextual.copy(blockerIndices = None)))).toOption.get
      recovery.validFindingProjection(recovery.findingProjection(historical).get) shouldBe true
      historical.findingInventory.unidentified.head.variants.head.checkProvenance.get.diagnosticLocator shouldBe None
      recovery.findingProjection(checking) shouldBe None
      val controller = recovery.controller(repair)
      controller.hcursor.downField("findingInputs").focus shouldBe Some(projection)
      val savedLegacy = controller.mapObject(_.remove("findingInputs"))
      recovery.historicalController(repair, savedLegacy) shouldBe savedLegacy
      recovery.historicalController(repair, controller) shouldBe controller
      controller should not be savedLegacy // fresh targets remain exact
      val changed = n.observedStateC(checking, payload.copy(sourceRevision = "13"), "validation-ref").toOption.get
      recovery.controller(changed) should not be (controller)
      recovery.validFindingProjection(io.circe.Json.Null) shouldBe false
      recovery.validFindingProjection(io.circe.Json.arr(projection.asArray.get.head, projection.asArray.get.head)) shouldBe false
      n.observedStateC(checking, payload.copy(candidate = base), "crossed").isSuccess shouldBe false
      val reviewState = checking.acceptC(o.ChecksObserved(candidate, Vector("compile"), "passed-check", true)).toOption.get
      val observation = GoalPhaseFindingRecording.Observation("finding-1", "HYGIENE", "summary", "rationale")
      val result = w.Result("decision-needed", "judgment required", Vector.empty,
        acceptance = Some(GoalPhaseAcceptanceBoundary.Report(Vector(
          GoalPhaseAcceptanceBoundary.Observation("criterion-1", "not-evaluated", "Fixture review requires a decision")), Vector.empty)),
        reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector(observation))))
      GoalPhaseNativeReview.completedStateC(result.copy(acceptance = None), "review-ref", reviewState).isSuccess shouldBe false
      val admitted = GoalPhaseNativeReview.completedStateC(result, "review-ref", reviewState).toOption.get
      admitted.ownerFindingEvidence.size shouldBe 1
      admitted.ownerFindingEvidence.head.asInstanceOf[o.ReviewFindingEvidence].observationIdentities shouldBe Some(Vector("finding-1"))
      admitted.findingInventory.unidentified shouldBe empty
      val emptyReport = result.copy(reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector.empty)))
      val emptyAdmitted = GoalPhaseNativeReview.completedStateC(emptyReport, "empty-review", reviewState).toOption.get
      emptyAdmitted.findingInventory.findings shouldBe empty
      emptyAdmitted.findingInventory.unidentified shouldBe empty
      val actual = result.copy(findings = Vector("same defect", "same defect"))
      val withoutObservations = GoalPhaseNativeReview.completedStateC(actual.copy(reviewObservations = None), "actual-review", reviewState).toOption.get
      val unrelatedObservations = GoalPhaseNativeReview.completedStateC(actual, "actual-review", reviewState).toOption.get
      withoutObservations.findingInventory.unidentified.map(_.key.findingRef) shouldBe Vector("findings[1]", "findings[2]")
      unrelatedObservations.findingInventory shouldBe withoutObservations.findingInventory
      recovery.validFindingProjection(recovery.findingProjection(unrelatedObservations).get) shouldBe true
      recovery.findingProjection(emptyAdmitted).isDefined shouldBe true
      recovery.findingProjection(reviewState) shouldBe None
      GoalPhaseNativeReview.completedStateC(result, "review-ref", checking).isSuccess shouldBe false
    }
    "retain only the failed check's bound compiler sidecar locator" in {
      import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult,
        ProcessExecutionTermination, SbtCompilerEvidence, SbtCompilerEvidenceDisposition, SbtOperation}
      val o = GoalPhaseOrderedProgression
      val n = GoalPhaseNativeValidation
      val t = WorkflowSbtValidation
      val v = RepositorySyncNativeMergeValidation
      val base = o.Snapshot("a" * 40, "b" * 40)
      val candidate = o.Snapshot(base.head, "c" * 40)
      val plan = o.Plan("p", "1", "phase", "repo", Vector(o.Step("S1", "work", Vector("A.scala"),
        Vector.empty, Vector("compile", "test-compile"))), Vector("compile", "test-compile"), repairLimit = 2)
      val start = o.startC(plan, base).toOption.get
      val implemented = start.acceptC(o.SemanticCompleted(start.next.asInstanceOf[o.Semantic].key, "done")).toOption.get
      val checking = implemented.acceptC(o.CandidateObserved(candidate)).toOption.get
      def process(exit: Int): ProcessExecutionResult = {
        val bytes = (if (exit == 0) "success" else "compiler failed").getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        ProcessExecutionResult(ProcessExecutionTermination.Exited(exit), ProcessExecutionCapture(bytes, bytes.size.toLong, false),
          ProcessExecutionCapture(Vector.empty, 0L, false), Vector.empty, 1L, "fixture-compiler")
      }
      def sidecar(p: ProcessExecutionResult, operation: SbtOperation): String = {
        val header = p.termination.toString + "\u0000" + p.safeProgramIdentity + "\u0000" + p.elapsedMillis + "\u0000" +
          p.artifacts.map(a => a.name.toString + ":" + a.kind.toString + ":" + a.byteCount).mkString("|") + "\u0000" +
          p.stdout.byteCount + ":" + p.stdout.truncated + "\u0000" + p.stderr.byteCount + ":" + p.stderr.truncated + "\u0000"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(
          (header.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector ++ p.stdout.content ++ p.stderr.content).toArray)
          .map(b => f"${b & 0xff}%02x").mkString
        SbtCompilerEvidence.encode(SbtCompilerEvidence(SbtCompilerEvidenceDisposition.Missing, "fixture unavailable", "workspace",
          "/fixture", "", "", operation, Vector.empty, Vector.empty, digest))
      }
      val good = process(0)
      val failed = process(1)
      def receipt(id: String, kind: t.Kind, p: ProcessExecutionResult, exit: Int): v.Receipt =
        v.Receipt(id, "exited", Some(exit), new String(p.stdout.content.toArray, java.nio.charset.StandardCharsets.UTF_8), "",
          Some(t.Facts(kind, if (exit == 0) t.Outcome.Succeeded else t.Outcome.Failed, None, None)), Some(p),
          executionWorkspace = Some("workspace"))
      val checks = Vector(n.Check("compile", 1, t.Kind.Compile), n.Check("test-compile", 2, t.Kind.TestCompile))
      val payload = n.Payload("12", "S1", candidate, checks,
        Vector(receipt("compile", t.Kind.Compile, good, 0), receipt("test-compile", t.Kind.TestCompile, failed, 1)),
        Some("repair-required"), newAttempts = Vector(n.NewAttempt("test-compile", 1, "13", "attempt", "14", "participant", "retry")),
        compilerEvidence = Vector(n.CompilerEvidence("compile", candidate, sidecar(good, SbtOperation.Compile)),
          n.CompilerEvidence("test-compile", candidate, sidecar(failed, SbtOperation.TestCompile))))
      val observed = n.observedStateC(checking, payload, "validation-record").toOption.get
      val evidence = observed.ownerFindingEvidence.last.asInstanceOf[o.ValidationFindingEvidence]
      evidence.failedCheck shouldBe "test-compile"
      evidence.attempt shouldBe Some(1)
      evidence.attemptReference shouldBe Some("attempt@14")
      evidence.compilerSidecars shouldBe Vector("validation-record compilerEvidence[1]")
      val occurrence = observed.findingInventory.unidentified.head.variants.head
      occurrence.sourceRefs should contain ("validation-record compilerEvidence[1]")
      occurrence.sourceRefs should not contain "validation-record compilerEvidence[0]"
      n.observedStateC(checking, payload.copy(compilerEvidence = payload.compilerEvidence.updated(1,
        payload.compilerEvidence(1).copy(candidate = base))), "validation-record").isSuccess shouldBe false
    }
    "retain owner-assigned report identities independently of ancillary observations" in {
      val f = GoalPhaseReviewRepairAdoptionFixture
      val i = GoalPhaseFixIssues
      val state = f.review(repairs = 0)
      val priorOpen = f.issue
      val resolved = priorOpen.copy(identity = "issue-2", step = "first", summary = "Earlier resolved defect", status = "RESOLVED")
      val previous = i.State(Vector(resolved, priorOpen), Vector(
        i.Transition("issue-2", None, "OPEN", "earlier"),
        i.Transition("issue-2", Some("OPEN"), "RESOLVED", "resolved"),
        i.Transition("issue-3", None, "OPEN", "prior")), None)
      val request = f.request(state).copy(issues = Some(previous))
      val report = i.Report(Vector(i.Disposition("issue-3", "RECURRING", "Still present", Some(2))))
      val result = GoalPhaseNativeWork.Result("decision-needed", "Independent judgment",
        Vector("identical text", "recurring text", "identical text"),
        acceptance = Some(GoalPhaseAcceptanceBoundary.Report(Vector.empty, Vector.empty)), issueReport = Some(report))
      def project(value: GoalPhaseNativeWork.Result): GoalPhaseOrderedProgression.State = {
        val owner = i.completedAccumulatedC(request, value, "actual-report", Vector.empty).toOption.get
        GoalPhaseNativeReview.completedRequestC(request, value, "actual-report", state, request.review,
          Set.empty[String], owner).toOption.get
      }
      val admitted = project(result)
      val repeated = project(result)
      val occurrences = admitted.ownerFindingEvidence.last.asInstanceOf[GoalPhaseOrderedProgression.ReviewFindingEvidence]
      occurrences.occurrences.get.map(_.issueIdentity) shouldBe Vector(Some("issue-4"), Some("issue-3"), Some("issue-5"))
      occurrences.occurrences.get.map(_.ordinal) shouldBe Vector(1, 2, 3)
      admitted.findingInventory.findings.map(_.key.identity).toSet shouldBe Set("issue-3", "issue-4", "issue-5")
      admitted.findingInventory shouldBe repeated.findingInventory
      val ancillary = GoalPhaseFindingRecording.Observation("other", "HYGIENE", "Unrelated", "Different work")
      val withAncillary = project(result.copy(reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector(ancillary)))))
      val withoutAncillary = project(result.copy(reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector.empty))))
      withAncillary.findingInventory shouldBe admitted.findingInventory
      withoutAncillary.findingInventory shouldBe admitted.findingInventory
      val unbound = GoalPhaseNativeReview.completedRequestC(request, result, "actual-report", state,
        request.review, Set.empty[String], None).toOption.get
      unbound.findingInventory.findings shouldBe empty
      unbound.findingInventory.unidentified.size shouldBe 3
    }
    "project standalone admitted checks, task obligations and original review separately" in {
      val s = StandaloneFixExecution
      val t = WorkflowSbtValidation
      val ref = org.goldenport.cncf.workflow.ContextReference("request", "1")
      val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, t.Kind.Compile),
        GoalPhaseNativeValidation.Check("test", 2, t.Kind.Test))
      val input = s.Input("repo", "task", "objective", Vector("src"), checks.map(_.identity),
        Vector("old condition"), Vector(ref), false, task = Some(s.Task("direct-instruction", Vector("dependency-A"))))
      val amendment = DelegateTaskAcceptanceRevision.Amendment("session", 4, "participant",
        org.goldenport.cncf.workflow.ContextReference("decision", "1"), Vector("old condition"), Vector("new condition"))
      val candidate = s.Candidate("a" * 40, "b" * 40, Vector("src/A.scala"), "diff")
      val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), "", "")
      val state = s.State(input.copy(conditions = Vector("new condition")), "participant", "Repair", 2,
        checks, Some(candidate), Vector(receipt), 1, 1,
        GoalPhaseRuntimeRepairControl.Context(GoalPhaseRuntimeRepairControl.version, 10),
        acceptanceRevisions = Some(Vector(amendment)))
      val work = s.Work("session", "5", "Repair", state)
      val applicability = work.findingApplicabilityC.toOption.get
      applicability.taskDependencies shouldBe Vector("dependency-A")
      applicability.conditions shouldBe Vector("new condition")
      applicability.dueConditions shouldBe Vector("new condition")
      applicability.amendments.map(_.reference) shouldBe Vector(amendment.reference)
      applicability.receipts.head.position shouldBe 0
      work.findingInventory.unidentified.head.key.check shouldBe Some("compile")
      work.findingInventory.unidentified.head.key.findingRef shouldBe "receipt-position:0"
      work.copy(state = state.copy(receipts = Vector(receipt.copy(identity = "test"))))
        .findingApplicabilityC.isSuccess shouldBe false
      val association = WorkflowSbtCapture.Association("component", "session", 3L, "participant",
        "compile", 1, "/repo", "main", "c" * 40, "d" * 40)
      val capture = WorkflowSbtCapture.ExternalReference("artifacts", "check.json", association,
        10L, "e" * 64, 1L, 0L, false, false, "exited", Some(1))
      val historical = work.copy(state = state.copy(receipts = Vector(receipt.copy(
        termination = "external-unhydrated", exitCode = None, externalCapture = Some(capture)))))
      historical.findingApplicabilityC.toOption.get.receipts.head.source.revision shouldBe "3"
      historical.findingInventory.unidentified.head.variants.head.candidate shouldBe
        Some(WorkflowDevelopmentController.Candidate("c" * 40, "d" * 40))
      val origin = StandaloneReviewFix.Origin(org.goldenport.cncf.workflow.ContextReference("report", "3"),
        "review", Vector(StandaloneReviewFix.Finding("F-1", "finding", Vector("src/A.scala"), Vector(ref))))
      val review = work.copy(state = state.copy(input = state.input.copy(task = None, reviewOrigin = Some(origin))))
      review.findingInventory.findings.map(_.key.identity) shouldBe Vector("F-1")
      review.findingInventory.findings.head.occurrences.head.variants.head.criteria shouldBe empty
    }
    "bind implementation and repair entry to their actual owned paths and candidate" in {
      val c = WorkflowDevelopmentController
      val entry = c.WorkEntry(c.WorkKind.Implement, "step", Vector("src"), Vector("src/A.scala"),
        Vector("compile"), Some(c.Candidate("head", "tree")), reviewRequired = true)
      c.workEntryC(entry).toOption shouldBe Some(entry)
      c.workEntryC(entry.copy(kind = c.WorkKind.Repair)).isSuccess shouldBe true
      c.workEntryC(entry.copy(selectedPaths = Vector("other/A.scala"))).isSuccess shouldBe false
      c.workEntryC(entry.copy(candidate = Some(c.Candidate("head", "")))).isSuccess shouldBe false
      c.workEntryC(entry.copy(checks = Vector(""))).isSuccess shouldBe false
    }
    "select only changed owned handwritten Scala sources and skip unchanged retries" in {
      val dirty = Vector(
        RepositorySyncManagedGitObservation.DirtyPath('M', ' ', "src/main/scala/A.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/test/scala/B.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/main/scala/generated/C.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath('D', ' ', "src/main/scala/Deleted.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/main/scala/Outside.scala", None))
      val owns: String => Boolean = _ != "src/main/scala/Outside.scala"
      BoundedWorkRuntime.formattingPaths(Some("old"), "new", dirty, owns) shouldBe
        Vector("src/main/scala/A.scala", "src/test/scala/B.scala")
      BoundedWorkRuntime.formattingPaths(Some("same"), "same", dirty.map(_.copy(worktree = ' ')), owns) shouldBe Vector.empty
      GoalPhaseNativeScalaCleanup.boundedFormatterPath("module/src/main/scala/Module.scala") shouldBe true
      GoalPhaseNativeScalaCleanup.boundedFormatterPath("module/target/src/main/scala/Generated.scala") shouldBe false
    }
    "calculate a cumulative renewal only at an exhausted, valid window" in {
      val c = WorkflowDevelopmentController
      c.renewedRepairLimitC(12, 11, 12, 10).toOption shouldBe Some(22)
      c.renewedRepairLimitC(3, 3, 3, 2).toOption shouldBe Some(5)
      c.renewedRepairLimitC(2, 2, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(4, 4, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(3, 4, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(3, 3, 3, 0).isSuccess shouldBe false
      c.renewedRepairLimitC(Int.MaxValue, Int.MaxValue, Int.MaxValue, 1).isSuccess shouldBe false
      c.admitRepairC(12, 11, 22, ordinaryExempt = false).toOption shouldBe Some(c.RepairCounts(13, 12))
    }
    "preserve ordinary exemptions and refuse invalid or exhausted counts" in {
      val control = GoalPhaseRuntimeRepairControl
      control.admitBatchC(2, 1, 3).toOption shouldBe Some(control.Counts(3, 2))
      control.admitBatchC(2, 1, 3, ordinaryExempt = true).toOption shouldBe Some(control.Counts(3, 1))
      control.admitBatchC(3, 2, 3).isSuccess shouldBe false
      control.admitBatchC(1, 2, 3).isSuccess shouldBe false
      control.admitBatchC(-1, 0, 3).isSuccess shouldBe false
      control.admitBatchC(0, 0, 0).isSuccess shouldBe false
    }
    "bind validation and review transitions to the actual candidate and receipt" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      val other = c.Candidate("head", "other")
      val passed = c.ValidationReceipt(candidate, "check", c.ValidationVerdict.Passed)
      c.validationC(c.Stage.Validation, candidate, passed).toOption shouldBe Some(c.Next.Review)
      c.validationC(c.Stage.Validation, other, passed).isSuccess shouldBe false
      c.validationC(c.Stage.Review, candidate, passed).isSuccess shouldBe false
      c.validationC(c.Stage.Validation, candidate, passed.copy(verdict = c.ValidationVerdict.Failed)).toOption shouldBe Some(c.Next.Repair)
      c.validationC(c.Stage.Validation, candidate, passed.copy(verdict = c.ValidationVerdict.Incomplete)).toOption shouldBe Some(c.Next.Decision)
      val finding = c.ReviewFinding(candidate, "check", "review", c.ReviewVerdict.Repair)
      c.reviewC(c.Stage.Review, candidate, "check", finding).toOption shouldBe Some(c.Next.Repair)
      c.reviewC(c.Stage.Review, other, "check", finding).isSuccess shouldBe false
      c.reviewC(c.Stage.Review, candidate, "different", finding).isSuccess shouldBe false
      c.reviewC(c.Stage.Review, candidate, "check", finding.copy(verdict = c.ReviewVerdict.Accept)).toOption shouldBe Some(c.Next.Accept)
    }
  }
}
