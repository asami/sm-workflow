package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Json, Printer}
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.GivenWhenThen
import org.scalatest.concurrent.TimeLimits
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseCanonicalDependencySourceSuccession as C
import GoalPhaseDependencySourceRevision as R
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take

/** All observations and Human references here are specification-only data.
  * Fixture origin: Nov. 8, 2026; fixture update: Nov. 9, 2026.
  */
private[admission] object CanonicalDependencySourceSpecificationFixture {
  import DependencyValidationSpecificationFixture as D
  import GoalPhaseDependencyValidation as V
  val oldplan = D.plan.copy(steps = D.plan.steps.head.copy(identity = "step-0") +: D.plan.steps)
  val prefixinitial = take(O.startC(oldplan, D.primaryBase, Some(GoalPhaseRuntimeRepairControl.version)))
  val prefiximplemented = take(prefixinitial.acceptC(O.SemanticCompleted(prefixinitial.next.asInstanceOf[O.Semantic].key,
    "SPECIFICATION-ONLY first accepted result")))
  val prefixcandidate = O.Snapshot(D.primaryBase.head, "9" * 40)
  val prefixinspected = take(prefiximplemented.acceptC(O.CandidateObserved(prefixcandidate)))
  val prefixchecked = take(prefixinspected.acceptC(O.ChecksObserved(prefixcandidate, Vector("primary-test"), "prefix-checks", true)))
  val prefixreviewed = take(prefixchecked.acceptC(O.ReviewAdmitted(prefixchecked.next.asInstanceOf[O.Semantic].key,
    prefixcandidate, "prefix-checks", "prefix-independent-review", O.ReviewOutcome.Accept)))
  val prefixintent = take(prefixreviewed.acceptC(O.ClosureIntentSaved(prefixcandidate, "prefix-closure")))
  val originalstate = take(prefixintent.acceptC(O.StepCommitObserved("prefix-closure",
    O.Commit("8" * 40, D.primaryBase.head, prefixcandidate.tree))))
  val prefixapprovals = D.paths.zipWithIndex.map { (path, index) =>
    val proposal = GoalPhaseDependencyScope.Proposal("prefix-unit-" + index, "1", "IMPLEMENTATION", D.requester, D.dependency,
      ContextReference("linked-api", "1"), "SPECIFICATION-ONLY accepted prefix", Vector(path),
      Vector("Preserve existing callers"), Vector(ContextReference("step-0", "1")), Vector.empty)
    V.Approval("step-0", proposal, ContextReference("prefix-answer-" + index, "1"))
  }
  val prefixadmission = V.Admission(D.binding.copy(identity = "prefix-cncf-validation", step = "step-0"), prefixapprovals)
  val prefixcapture = D.capture.copy(plan = ContextReference(oldplan.identity, oldplan.revision), step = "step-0",
    sourceRevision = "8", admission = prefixadmission)
  val acceptedprefix = V.AcceptedPrefix(V.acceptedPrefixSchema, "same-session", ContextReference(oldplan.identity, oldplan.revision),
    "step-0", "10", prefixcapture.candidate, D.paths)
  val predecessor = D.admission.copy(acceptedPrefix = Some(acceptedprefix))
  val original = {
    val previous = DependencySourceRevisionSpecificationFixture.direction
    val proposal = previous.target.proposal.copy(coverage = (D.approvals ++ prefixapprovals).map(a =>
      R.Coverage(a.decision, a.proposal.acceptance, previous.target.binding.checks.map(_.identity))))
    previous.copy(target = previous.target.copy(plan = oldplan, completed = originalstate.completed,
      generation = originalstate.generation, predecessor = predecessor,
      repairProgress = GoalPhaseRepairProgress.snapshot(originalstate),
      ancestors = Vector(R.Ancestor(prefixcapture, "10")), proposal = proposal))
  }
  val plan = original.target.plan.copy(revision = "2", steps = original.target.plan.steps.updated(1,
    original.target.plan.steps(1).copy(ownedPaths = original.target.plan.steps(1).ownedPaths :+ "added-current-step.scala")))
  val inventorydecision = take(originalstate.acceptC(O.NativeFailure("SPECIFICATION-ONLY current-Step inventory question")))
  val started = take(inventorydecision.adoptCurrentInventoryRevisionC(plan, "specification-current-inventory-human"))
  val inspected = take(take(started.acceptC(O.SemanticCompleted(started.next.asInstanceOf[O.Semantic].key,
    "SPECIFICATION-ONLY semantic result"))).acceptC(O.CandidateObserved(O.Snapshot(started.tipSnapshot.head, "6" * 40))))
  val controller = take(inspected.acceptC(O.RepairableChecksObserved(inspected.candidate.get,
    Vector("primary-test"), "specification-prior-failure", O.RepairDirective("specification repair", Vector("repair input")))))
  val binding = original.target.binding.copy(revision = 3, root = "/specification/canonical-cncf", branch = "canonical",
    base = O.Snapshot("4" * 40, "5" * 40), dependency = original.target.binding.dependency.copy(workspace = "cncf-canonical-source"))
  val consumption = R.Consumption(D.requester.workspace, binding.root, original.target.proposal.excludedPaths,
    binding.paths.map(R.ExpectedMode(_, "100644")), Vector(
      R.CheckProgram("primary-test", D.requester.workspace, "test", "specification-canonical-primary"),
      R.CheckProgram("cncf-compile", binding.dependency.workspace, "compile", "specification-canonical-dependency")))
  val source = original.target.proposal.copy(schemaVersion = R.sourceSchema,
    binding = ContextReference(binding.identity, binding.revision.toString), consumption = consumption)
  val guard = R.Guard(binding.root, binding.branch, binding.base.head, binding.base.tree, binding.base.tree,
    Vector.empty, Vector.empty, Vector.empty, Vector.empty, Vector.empty,
    Some(R.CommittedInventory(binding.paths.map(p => R.CommittedEntry(p, Some(R.CommittedObject("100644", "7" * 40)))),
      source.excludedPaths.map(R.CommittedEntry(_, None)))))
  val publisherWorkspace = "specification-producer-primary"
  val publication = {
    val original = PublishedDependencySourceSpecificationFixture.observation
    val old = original.result.publication
    val target = old.request.target.copy(identity = "specification-primary-publication", component = binding.dependency.identity,
      workspace = publisherWorkspace, dependency = None)
    val request = old.request.copy(target = target, input = old.request.input.copy(targetIdentity = target.identity),
      source = LocalPublication.Source(binding.base.head, binding.base.tree, Vector.empty))
    val policy = Json.obj("processPlan" -> Json.obj("sbtPrograms" -> Json.arr(Json.obj(
      "target" -> publisherWorkspace.asJson, "operation" -> "publish-local".asJson,
      "identity" -> "specification-dependency-publication".asJson)), "workspaces" -> Json.arr(Json.obj(
      "identity" -> publisherWorkspace.asJson, "root" -> binding.root.asJson))))
    original.copy(result = original.result.copy(publication = old.copy(request = request)),
      publisherProcessPolicy = Printer.noSpaces.copy(sortKeys = true).print(policy))
  }
  val proposal = C.Proposal(C.proposalSchema, source, publication, ContextReference("specification-adopted-delivery", "1"))
  val primaryRoot = "/specification/workspaces/primary"
  val processPolicy = {
    val routes = consumption.programs
    Json.obj("validation" -> GoalPhaseNativeValidation.Policy("specification-primary", 1,
      Vector(GoalPhaseNativeValidation.Check("primary-test", 1, WorkflowSbtValidation.Kind.Test))).asJson,
      "processPlan" -> Json.obj("sbtPrograms" -> routes.map(p => Json.obj("identity" -> p.program.asJson,
        "target" -> p.workspace.asJson, "operation" -> p.kind.asJson, "capability" -> p.program.asJson)).asJson,
        "workspaces" -> routes.map(p => Json.obj("identity" -> p.workspace.asJson,
          "root" -> (if (p.workspace == binding.dependency.workspace) binding.root else primaryRoot).asJson)).asJson,
        "workspaceGrants" -> routes.map(p => Json.obj("componentId" -> org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name.asJson,
          "workspaceId" -> p.workspace.asJson, "access" -> "manage".asJson)).asJson,
        "grants" -> Json.arr(Json.obj("componentId" -> org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name.asJson,
          "capabilities" -> routes.map(_.program).asJson)))).noSpaces
  }
  val origin = C.Origin("specification-component", "participant", GoalPhaseCandidateRecovery.controllerSnapshot(controller),
    D.approvals ++ prefixapprovals, Some(original), None, None, proposal, primaryRoot, processPolicy,
    Vector(O.HistoryCommit(binding.base.head, binding.base.tree, Vector(original.target.binding.base.head)),
      O.HistoryCommit(original.target.binding.base.head, original.target.binding.base.tree, Vector.empty)))
  val target = original.target.copy(schemaVersion = R.canonicalSchema, questionIdentity = "", sourceRevision = "30",
    pendingRevision = "30", plan = plan, generation = controller.generation,
    repairProgress = GoalPhaseRepairProgress.snapshot(controller), proposal = source, binding = binding,
    preStageGuard = guard, canonicalOrigin = Some(origin))
  val direction = R.Direction(target, ContextReference("specification-canonical-human", "1"), "participant",
    "SPECIFICATION-ONLY independently selected canonical source", Some(C.choice))
  val capture = R.Capture(R.canonicalCaptureSchema, target.sessionId, ContextReference(plan.identity, plan.revision),
    target.step, controller.generation + 1, "34", D.primaryBase, direction, guard, Vector.empty, guard)
}

/** Pure fixtures describe classified native-shaped failures, never authority. */
private[admission] object LaterSourcePublicationSpecificationFixture {
  import CanonicalDependencySourceSpecificationFixture as F
  import PrimaryPublicationRepairSpecificationFixture as P
  import GoalPhasePrerequisitePrimaryRepair as A
  import GoalPhasePrerequisitePublicationRecovery as B
  val plan = F.plan.copy(steps = F.plan.steps :+ F.plan.steps.last.copy(identity = "step-2",
    purpose = "Consume the later dependency API", checks = Vector("primary-later")))
  val initial = take(O.startC(plan, F.target.primaryBase, Some(GoalPhaseRuntimeRepairControl.version)))
  val prefiximplemented = take(initial.acceptC(O.SemanticCompleted(initial.next.asInstanceOf[O.Semantic].key,
    "SPECIFICATION-ONLY first accepted result")))
  val prefixinspected = take(prefiximplemented.acceptC(O.CandidateObserved(F.prefixcandidate)))
  val prefixchecked = take(prefixinspected.acceptC(O.ChecksObserved(F.prefixcandidate, Vector("primary-test"), "prefix-checks", true)))
  val prefixreviewed = take(prefixchecked.acceptC(O.ReviewAdmitted(prefixchecked.next.asInstanceOf[O.Semantic].key,
    F.prefixcandidate, "prefix-checks", "prefix-independent-review", O.ReviewOutcome.Accept)))
  val prefixintent = take(prefixreviewed.acceptC(O.ClosureIntentSaved(F.prefixcandidate, "prefix-closure")))
  val prefixclosed = take(prefixintent.acceptC(O.StepCommitObserved("prefix-closure",
    O.Commit("8" * 40, F.target.primaryBase.head, F.prefixcandidate.tree))))
  val oldimplemented = take(prefixclosed.acceptC(O.SemanticCompleted(prefixclosed.next.asInstanceOf[O.Semantic].key,
    "SPECIFICATION-ONLY earlier implementation")))
  val oldinspected = take(oldimplemented.acceptC(O.CandidateObserved(F.inspected.candidate.get)))
  val oldcontroller = take(oldinspected.acceptC(O.RepairableChecksObserved(oldinspected.candidate.get,
    Vector("primary-test"), "specification-prior-failure", F.controller.repairDirective.get)))
  val olddirection = F.direction.copy(target = F.target.copy(plan = plan, generation = oldcontroller.generation,
    completed = oldcontroller.completed, repairProgress = GoalPhaseRepairProgress.snapshot(oldcontroller),
    canonicalOrigin = Some(F.origin.copy(controller = GoalPhaseCandidateRecovery.controllerSnapshot(oldcontroller)))))
  val oldcapture = F.capture.copy(direction = olddirection, generation = oldcontroller.generation + 1)
  val selected = take(oldcontroller.adoptCanonicalDependencySourceC(olddirection.directive))
  val implemented = take(selected.acceptC(O.SemanticCompleted(selected.next.asInstanceOf[O.Semantic].key,
    "SPECIFICATION-ONLY earlier source implementation")))
  val inspected = take(implemented.acceptC(O.CandidateObserved(O.Snapshot(selected.tipSnapshot.head, "6" * 40))))
  val checked = take(inspected.acceptC(O.ChecksObserved(inspected.candidate.get, Vector("primary-test"), "old-source-checks", true)))
  val reviewed = take(checked.acceptC(O.ReviewAdmitted(checked.next.asInstanceOf[O.Semantic].key,
    checked.candidate.get, "old-source-checks", "independent-old-source-review", O.ReviewOutcome.Accept)))
  val intent = take(reviewed.acceptC(O.ClosureIntentSaved(reviewed.candidate.get, "old-source-closure")))
  val later = take(intent.acceptC(O.StepCommitObserved("old-source-closure",
    O.Commit("1" * 40, intent.candidate.get.head, intent.candidate.get.tree))))
  val validation = take(take(later.acceptC(O.SemanticCompleted(later.next.asInstanceOf[O.Semantic].key,
    "SPECIFICATION-ONLY accepted later implementation"))).acceptC(O.CandidateObserved(O.Snapshot(later.tipSnapshot.head, "2" * 40))))
  val failedcandidate = GoalPhaseNativeCandidate.Payload("60", "step-2", Vector("screen.scala"), Vector("screen.scala"),
    validation.candidate, Vector("screen.scala"), Some("diff --git a/screen.scala b/screen.scala\n+missingApi\n"))
  val primary = P.target.copy(component = F.binding.requester.identity, workspace = F.binding.requester.workspace)
  val processPolicy = {
    val original = io.circe.parser.parse(F.processPolicy).toOption.get
    val process = original.hcursor.get[Json]("processPlan").toOption.get
    val programs = process.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get
    val laterprogram = programs.head.mapObject(_.add("identity", "specification-later-primary".asJson)
      .add("capability", "specification-later-primary".asJson).add("target", "specification-later-workspace".asJson))
    val publisher = Json.obj("identity" -> P.program.asJson, "target" -> primary.workspace.asJson,
      "operation" -> "publish-local".asJson)
    val grants = process.hcursor.get[Vector[Json]]("grants").toOption.get.map(_.mapObject(fields =>
      fields.add("capabilities", (fields("capabilities").get.as[Vector[String]].toOption.get :+
        "specification-later-primary").asJson)))
    val workspaces = process.hcursor.get[Vector[Json]]("workspaces").toOption.get :+
      Json.obj("identity" -> "specification-later-workspace".asJson, "root" -> F.primaryRoot.asJson)
    val workspacegrants = process.hcursor.get[Vector[Json]]("workspaceGrants").toOption.get :+
      Json.obj("componentId" -> org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name.asJson,
        "workspaceId" -> "specification-later-workspace".asJson, "access" -> "manage".asJson)
    val validation = original.hcursor.get[GoalPhaseNativeValidation.Policy]("validation").toOption.get
    P.sorted(original.mapObject(_.add("validation", validation.copy(checks = validation.checks :+
      GoalPhaseNativeValidation.Check("primary-later", 2, WorkflowSbtValidation.Kind.Test)).asJson)
      .add("processPlan", process.mapObject(_.add("sbtPrograms", (programs ++ Vector(laterprogram, publisher)).asJson)
        .add("grants", grants.asJson).add("workspaces", workspaces.asJson).add("workspaceGrants", workspacegrants.asJson)))))
  }
  val failed = {
    val input = LocalPublicationRuntime.prerequisiteInput("same-session", failedcandidate, primary)
    LocalPublication.Result("failed", "Specification terminated real Compile classification",
      LocalPublication.Request(input.copy(requestIdentity = input.requestIdentity + ":prerequisite:0"), primary,
        LocalPublication.Source(validation.candidate.get.head, validation.candidate.get.tree, Vector.empty),
        "participant", "SPECIFICATION-ONLY managed failure", None, Vector.empty), Some(P.process()))
  }
  val failure = A.Failure(F.origin.componentInstance, "participant", "same-session", "62", P.sorted(B.controller(validation)),
    plan, validation.base, validation.generation, validation.completed, GoalPhaseRepairProgress.snapshot(validation),
    "62", failedcandidate, ContextReference("later-implementation", "1"), Vector(primary),
    P.publicationPolicy(Vector(primary)), processPolicy, failed, None, Vector.empty, Vector.empty)
  val repair = take(A.stateC(validation, failure))
  val fact = A.Fact(A.schema, failure, A.directive(failure), P.sorted(B.controller(repair)))
  val saved = A.Saved(P.nativeRecord(63), fact)
  val historical = C.HistoricalPublicationFailure(saved.reference, fact)
  val prefix = C.AcceptedSourcePrefix(ContextReference("same-session", oldcapture.sourceRevision),
    ContextReference("same-session", "50"), oldcapture.step, olddirection.directive, None)
  val binding = F.binding.copy(revision = 4, step = "step-2", base = O.Snapshot("3" * 40, "4" * 40))
  val consumption = F.consumption.copy(programs = F.consumption.programs.updated(0,
    F.consumption.programs.head.copy(check = "primary-later", program = "specification-later-primary", workspace = "specification-later-workspace")))
  val publication = {
    val old = F.publication.result.publication
    F.publication.copy(result = F.publication.result.copy(publication = old.copy(request = old.request.copy(
      source = LocalPublication.Source(binding.base.head, binding.base.tree, Vector.empty)))))
  }
  val proposal = F.proposal.copy(source = F.source.copy(binding = ContextReference(binding.identity, "4"), consumption = consumption),
    evidence = C.SourceEvidence.Local(publication))
  val guard = F.guard.copy(head = binding.base.head, committedTree = binding.base.tree, indexTree = binding.base.tree)
  val origin = F.origin.copy(controller = GoalPhaseCandidateRecovery.controllerSnapshot(repair), originalDirection = Some(olddirection),
    selection = proposal, processPolicy = processPolicy, baseLineage = Vector(
      O.HistoryCommit(binding.base.head, binding.base.tree, Vector(F.binding.base.head)),
      O.HistoryCommit(F.binding.base.head, F.binding.base.tree, Vector.empty)),
    historicalPublicationFailure = Some(historical), acceptedSourcePrefix = Some(prefix))
  val target = F.target.copy(schemaVersion = R.canonicalSuccessorSchema, sourceRevision = "70", pendingRevision = "70",
    plan = plan, step = "step-2", generation = repair.generation, completed = repair.completed,
    repairProgress = GoalPhaseRepairProgress.snapshot(repair), requestingResult = failure.requestingResult,
    proposal = proposal.source, binding = binding, preStageGuard = guard, canonicalOrigin = Some(origin))
  val direction = R.Direction(target, ContextReference("later-source-human", "1"), "participant",
    "SPECIFICATION-ONLY exact later source", Some(C.choice))
  val successor = take(repair.adoptCanonicalDependencySourceC(direction.directive))
  val capture = R.Capture(R.canonicalSuccessorCaptureSchema, "same-session", ContextReference(plan.identity, plan.revision),
    "step-2", successor.generation, "74", repair.base, direction, guard, Vector.empty, guard)
  val fresh = failedcandidate.copy(sourceRevision = "74", candidate = None, changedPaths = Vector.empty, diff = None,
    stagedPaths = Vector.empty, dependencySourceDirection = Some(direction), primaryPublicationRepair = Some(saved.reuse))
  val candidate = fresh.copy(candidate = Some(O.Snapshot(validation.candidate.get.head, "5" * 40)),
    stagedPaths = fresh.selectedPaths, changedPaths = fresh.selectedPaths, diff = Some("SPECIFICATION-ONLY corrected source"),
    dependencySourceGuard = Some(guard), dependencySourceCapture = Some(capture))
  val lineageApproval = {
    val previous = origin.approvals.head.proposal
    GoalPhaseDependencyValidation.Approval(target.step, previous.copy(identity = "later-usage-scope", revision = "2",
      usageContract = previous.usageContract.copy(revision = "2"), paths = binding.paths,
      acceptance = Vector("Consume the newly approved API revision", "Preserve the original caller obligation"),
      dependentWork = Vector(ContextReference(target.step, "1"))), ContextReference("later-usage-human", "1"))
  }
  val lineageSource = proposal.source.copy(coverage = proposal.source.coverage :+
    R.Coverage(lineageApproval.decision, lineageApproval.proposal.acceptance, binding.checks.map(_.identity)))
  val lineageOrigin = origin.copy(approvals = origin.approvals :+ lineageApproval,
    selection = proposal.copy(source = lineageSource))
  val lineageTarget = target.copy(proposal = lineageSource, canonicalOrigin = Some(lineageOrigin))
  val lineageDirection = direction.copy(target = lineageTarget)
  val lineageCapture = capture.copy(direction = lineageDirection)
}

/** Structural lineage data; installed qualification supplies the native proof. */
private[admission] object PriorCoveredSourceSpecificationFixture {
  import CanonicalDependencySourceSpecificationFixture as F
  import LaterSourcePublicationSpecificationFixture as L
  import GoalPhaseDependencyValidation as D
  val standing = D.Approval("step-1", F.predecessor.approvals.head.proposal.copy(
    paths = F.predecessor.binding.paths), ContextReference("coverage-standing-human", "1"))
  val predecessor = D.Admission(F.predecessor.binding, Vector(standing))
  val coverage = R.Coverage(standing.decision, standing.proposal.acceptance, predecessor.binding.checks.map(_.identity))
  val original = F.original.copy(target = F.original.target.copy(predecessor = predecessor, ancestors = Vector.empty,
    proposal = F.original.target.proposal.copy(coverage = Vector(coverage))))
  val extra = standing.copy(proposal = standing.proposal.copy(identity = "coverage-old-extra", paths = Vector("docs/export-contract.md"),
    acceptance = Vector("Preserve the approved ordinary export contract")), decision = ContextReference("coverage-old-extra-human", "1"))
  val oldbinding = F.binding.copy(paths = F.binding.paths ++ extra.proposal.paths)
  val oldconsumption = F.consumption.copy(expectedModes = oldbinding.paths.map(R.ExpectedMode(_, "100644")))
  val oldsource = F.source.copy(coverage = Vector(coverage, R.Coverage(extra.decision, extra.proposal.acceptance,
    oldbinding.checks.map(_.identity))), consumption = oldconsumption)
  val oldguard = F.guard.copy(committedInventory = Some(F.guard.committedInventory.get.copy(selected =
    oldbinding.paths.map(p => R.CommittedEntry(p, Some(R.CommittedObject("100644", "7" * 40)))))))
  val oldorigin = L.olddirection.target.canonicalOrigin.get.copy(approvals = Vector(standing, extra),
    originalDirection = Some(original), selection = F.proposal.copy(source = oldsource))
  val olddirection = L.olddirection.copy(target = L.olddirection.target.copy(predecessor = predecessor, ancestors = Vector.empty,
    binding = oldbinding, proposal = oldsource, preStageGuard = oldguard, canonicalOrigin = Some(oldorigin)))
  val oldcapture = L.oldcapture.copy(direction = olddirection, preStageGuard = oldguard, postStageGuard = oldguard)
  val added = L.lineageApproval.copy(proposal = L.lineageApproval.proposal.copy(paths = Vector("docs/later-contract.md")))
  val binding = L.binding.copy(paths = oldbinding.paths ++ added.proposal.paths)
  val consumption = L.consumption.copy(expectedModes = binding.paths.map(R.ExpectedMode(_, "100644")))
  val source = L.proposal.source.copy(coverage = oldsource.coverage :+
    R.Coverage(added.decision, added.proposal.acceptance, binding.checks.map(_.identity)), consumption = consumption)
  val guard = L.guard.copy(committedInventory = Some(oldguard.committedInventory.get.copy(selected =
    binding.paths.map(p => R.CommittedEntry(p, Some(R.CommittedObject("100644", "7" * 40)))))))
  val origin = L.origin.copy(approvals = Vector(standing, extra, added), originalDirection = Some(olddirection),
    selection = L.proposal.copy(source = source))
  val target = L.target.copy(predecessor = predecessor, ancestors = Vector.empty, binding = binding, proposal = source,
    preStageGuard = guard, canonicalOrigin = Some(origin))
  val direction = L.direction.copy(target = target)
  val capture = L.capture.copy(direction = direction, preStageGuard = guard, postStageGuard = guard)
}

/** Mixed Component approvals are structural data, never authenticated history.
  * Fixture origin and update: Nov. 10, 2026.
  */
private[admission] object MixedDependencySourceSpecificationFixture {
  import CanonicalDependencySourceSpecificationFixture as F
  import GoalPhaseDependencyScope as Scope
  import GoalPhaseDependencyValidation as D
  val cncf = F.predecessor.binding.dependency
  val launcher = cncf.copy(identity = "org.goldenport.launcher", repository = "cncf-launcher", workspace = "launcher-source")
  val cncfPaths = Vector.tabulate(5)(index => "src/main/scala/CncfContinuation" + index + ".scala")
  val launcherPaths = Vector.tabulate(6)(index => "src/main/scala/LauncherContinuation" + index + ".scala")
  val oldPaths = Vector.tabulate(39)(index => "src/main/scala/RetainedContract" + index + ".scala")
  final case class Selection(target: R.Target, direction: R.Direction, capture: R.Capture,
    standing: D.Approval, selected: D.Approval, other: D.Approval)

  private def _fixture(selected: Scope.Component, other: Scope.Component,
    selectedpaths: Vector[String], otherpaths: Vector[String]): Selection = {
    val oldbinding = F.predecessor.binding.copy(dependency = selected, paths = oldPaths)
    val standing = F.predecessor.approvals.head.copy(proposal = F.predecessor.approvals.head.proposal.copy(
      identity = selected.repository + "-standing", dependency = selected, paths = oldPaths,
      reason = "SPECIFICATION-ONLY retained Component contract", acceptance = Vector("Preserve all retained caller obligations")),
      decision = ContextReference(selected.repository + "-standing-human", "1"))
    val added = standing.copy(proposal = standing.proposal.copy(identity = selected.repository + "-current-scope",
      dependency = selected.copy(workspace = selected.workspace + "-approved"),
      usageContract = standing.proposal.usageContract.copy(revision = "2"), paths = selectedpaths,
      reason = "SPECIFICATION-ONLY current Step continuation for " + selected.repository,
      acceptance = Vector("Preserve existing callers", "Complete the selected Component continuation")),
      decision = ContextReference(selected.repository + "-current-human", "1"))
    val unrelated = added.copy(proposal = added.proposal.copy(identity = other.repository + "-current-scope", dependency = other,
      usageContract = ContextReference(other.repository + "-usage", "1"), paths = otherpaths,
      reason = "SPECIFICATION-ONLY independently approved continuation for " + other.repository,
      acceptance = Vector("Preserve the other Component callers", "Complete the other Component continuation")),
      decision = ContextReference(other.repository + "-current-human", "1"))
    val predecessor = D.Admission(oldbinding, Vector(standing))
    val binding = F.binding.copy(dependency = selected.copy(workspace = F.binding.dependency.workspace),
      paths = oldPaths ++ selectedpaths)
    val consumption = F.consumption.copy(expectedModes = binding.paths.map(R.ExpectedMode(_, "100644")))
    val source = F.source.copy(coverage = Vector(standing, added).map(a =>
      R.Coverage(a.decision, a.proposal.acceptance, binding.checks.map(_.identity))), consumption = consumption)
    val publication = {
      val result = F.publication.result
      val request = result.publication.request
      F.publication.copy(result = result.copy(publication = result.publication.copy(request = request.copy(
        target = request.target.copy(component = selected.identity)))))
    }
    val guard = F.guard.copy(committedInventory = Some(F.guard.committedInventory.get.copy(selected = binding.paths.map(path =>
      R.CommittedEntry(path, Some(R.CommittedObject("100644", "7" * 40)))))))
    val origin = F.origin.copy(approvals = Vector(standing, added, unrelated), originalDirection = None,
      selection = F.proposal.copy(source = source, evidence = C.SourceEvidence.Local(publication)), baseLineage = Vector(
        O.HistoryCommit(binding.base.head, binding.base.tree, Vector(oldbinding.base.head)),
        O.HistoryCommit(oldbinding.base.head, oldbinding.base.tree, Vector.empty)))
    val target = F.target.copy(predecessor = predecessor, ancestors = Vector.empty, proposal = source,
      binding = binding, predecessorGuard = None, preStageGuard = guard, canonicalOrigin = Some(origin))
    val direction = F.direction.copy(target = target)
    val capture = F.capture.copy(direction = direction, preStageGuard = guard, postStageGuard = guard)
    Selection(target, direction, capture, standing, added, unrelated)
  }
  def selections: Vector[Selection] = Vector(_fixture(cncf, launcher, cncfPaths, launcherPaths),
    _fixture(launcher, cncf, launcherPaths, cncfPaths))
}

/** Canonical source contracts use specification-only observations and authority.
  * @since   Nov.  8, 2026
  * @version Nov. 18, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseCanonicalDependencySourceSuccessionSpec extends AnyWordSpec with Matchers with GivenWhenThen with TimeLimits {
  import CanonicalDependencySourceSpecificationFixture as F

  /** Shared immutable Directions model repeated source selections, not native
    * authentication or a permission to execute the selected source. */
  private def _shared_source_history(size: Int): Vector[R.Direction] =
    (1 to size).foldLeft((F.controller, Vector(F.direction))) { case ((state, history), index) =>
      val prior = history.last
      val selected = take(state.adoptCanonicalDependencySourceC(prior.directive))
      val binding = prior.target.binding.copy(revision = prior.target.binding.revision + 1)
      val proposal = prior.target.proposal.copy(binding = ContextReference(binding.identity, binding.revision.toString))
      val origin = prior.target.canonicalOrigin.get.copy(
        controller = GoalPhaseCandidateRecovery.controllerSnapshot(selected),
        originalDirection = Some(prior), previousDirection = Some(prior),
        selection = prior.target.canonicalOrigin.get.selection.copy(source = proposal),
        baseLineage = Vector(O.HistoryCommit(binding.base.head, binding.base.tree, Vector.empty)))
      val revision = (30 + index * 10).toString
      val target = prior.target.copy(sourceRevision = revision, pendingRevision = revision,
        generation = selected.generation, repairProgress = GoalPhaseRepairProgress.snapshot(selected),
        binding = binding, proposal = proposal, canonicalOrigin = Some(origin))
      (selected, history :+ prior.copy(target = target,
        directive = ContextReference("specification-repeated-source-" + index, "1")))
    }._2

  "Same-purpose current-runtime continuation" should {
    "derive a distinct receipt while retaining original authority and reject forged or crossed receipts" in {
      Given("an existing canonical owner history with unchanged Plan, coverage and admitted source ownership")
      val history = _shared_source_history(1)
      val prior = history.head
      val target = history.last.target
      C.targetValid(target) shouldBe true
      val receipt = C.authorityReuse(target).getOrElse(fail("Expected the exact same-purpose successor relation"))
      receipt.previous shouldBe prior.directive
      receipt.frontier shouldBe ContextReference(target.sessionId, target.sourceRevision)
      val direction = history.last.copy(directive = ContextReference(
        target.sessionId + ":same-purpose-canonical-source:" + target.sourceRevision, "1"))
      val checkpoint = C.Checkpoint(direction, Some(receipt))
      C.codec.decode(C.codec.encode(checkpoint)) shouldBe Right(checkpoint)
      direction.directive should not be prior.directive
      direction.target.canonicalOrigin.get.originalDirection shouldBe Some(prior)
      Vector(receipt.copy(previous = ContextReference("forged-authority", "1")),
        receipt.copy(frontier = ContextReference("crossed-session", target.sourceRevision)),
        receipt.copy(publication = ContextReference("unobserved-publication", "1"))).foreach { crossed =>
        C.codec.decode(C.codec.encode(checkpoint.copy(authorityReuse = Some(crossed)))).isLeft shouldBe true
      }
      C.codec.decode(C.codec.encode(checkpoint.copy(authorityReuse = None))).isLeft shouldBe true
      C.codec.decode(C.codec.encode(checkpoint.copy(direction = direction.copy(directive = prior.directive)))).isLeft shouldBe true
      val origin = target.canonicalOrigin.get
      C.authorityReuse(target.copy(step = "another-work")) shouldBe None
      C.authorityReuse(target.copy(binding = target.binding.copy(
        dependency = target.binding.dependency.copy(identity = "another-owner")))) shouldBe None
      C.authorityReuse(target.copy(proposal = target.proposal.copy(coverage = target.proposal.coverage.tail))) shouldBe None
      C.authorityReuse(target.copy(canonicalOrigin = Some(origin.copy(approvals = Vector.empty)))) shouldBe None
    }

    "leave pending or unknown worker effects with their existing explicit lifecycle owner" in {
      val history = _shared_source_history(1)
      val target = history.last.target
      val origin = target.canonicalOrigin.get
      val request = DependencyValidationSpecificationFixture.request.copy(kind = "RepairStep", selectedPlan = target.plan,
        generation = target.generation, completed = target.completed, repairDirective = F.controller.repairDirective,
        repairProgress = Some(target.repairProgress))
      val pending = C.Pending(ContextReference("specification-uncertain-worker", target.sourceRevision), "1", request)
      val uncertain = target.copy(canonicalOrigin = Some(origin.copy(pending = Some(pending),
        selection = origin.selection.copy(workerLifecycle = Some(C.WorkerLifecycle(true, true))))))
      C.authorityReuse(uncertain) shouldBe None
      C.choicesFor(uncertain) shouldBe Vector(C.pendingChoice, "Defer")
    }
  }

  "Formal Maven release source evidence" should {
    "read only a scoped versioned release and reject contradictory artifacts or source" in {
      import GoalPhaseFormalReleaseEvidence as Release
      import org.simplemodeling.textus.smworkflow.preparation.NativeDependencySourceRevisionPreparation
      val binding = F.binding
      val scope = Release.context("specification-component", F.target.sessionId, "participant", binding)
      val coordinate = Release.MavenCoordinate("org.example", "dependency", "0.5.10")
      val destination = "https://releases.example.invalid/maven/"
      val artifacts = Vector("jar", "pom").map(extension => Release.PublishedArtifact(extension,
        destination + coordinate.path(extension), "1" * 64, "1" * 64))
      val receipt = Release.Receipt(Release.schema, scope, Release.Release(binding.dependency.repository,
        binding.dependency.identity, binding.base.head, binding.base.tree, "release-owner",
        Some("/separate/publisher"), "Maven packaging, transfer and public readback",
        ContextReference("source-provenance", "1"), ContextReference("terminal-publication", "1"),
        "published", ContextReference("public-readback", "1"), coordinate, destination, artifacts))
      val reference = ContextReference("scope-bound-release", "1")
      val observed = Release.Observation(reference, "native-issuer", "2026-12-28T00:00:00Z", receipt)
      observed.asJson.as[Release.Observation] shouldBe Right(observed)
      Release.matches(observed, scope, binding) shouldBe true
      Release.matches(observed, scope.copy(sessionId = "crossed"), binding) shouldBe false
      Release.matches(observed, scope.copy(participant = "crossed"), binding) shouldBe false
      Release.matches(observed, scope.copy(binding = reference), binding) shouldBe false
      Release.matches(observed, scope, binding.copy(base = binding.base.copy(tree = "8" * 40))) shouldBe false
      Release.matches(observed, scope, binding.copy(dependency = binding.dependency.copy(repository = "other"))) shouldBe false
      Vector(
        receipt.release.copy(publicationOutcome = "packaged"),
        receipt.release.copy(coordinate = coordinate.copy(version = "0.5.10-SNAPSHOT")),
        receipt.release.copy(artifacts = artifacts.take(1)),
        receipt.release.copy(artifacts = artifacts.updated(0, artifacts.head.copy(publicReadbackSha256 = "2" * 64))),
        receipt.release.copy(destination = "https://other.example.invalid/maven/")).foreach { crossed =>
        receipt.copy(release = crossed).asJson.as[Release.Receipt].isLeft shouldBe true
      }
      val proposal = C.Proposal(C.formalReleaseProposalSchema, F.source, C.SourceEvidence.Formal(reference),
        F.proposal.adoptedDelivery, None)
      proposal.asJson.as[C.Proposal] shouldBe Right(proposal)
      proposal.asJson.hcursor.keys.get.toSet shouldBe Set("schemaVersion", "source", "formalReleaseEvidence", "adoptedDelivery")
      proposal.asJson.mapObject(_.add("publication", F.publication.asJson)).as[C.Proposal].isLeft shouldBe true
      C.proposalValid(proposal.copy(workerLifecycle = Some(C.WorkerLifecycle(true, true)))) shouldBe false
      C.targetValid(F.target.copy(canonicalOrigin = Some(F.origin.copy(selection = proposal, formalRelease = Some(observed))))) shouldBe false
      val prepared = take(NativeDependencySourceRevisionPreparation.prepareFormalReleaseC(receipt, reference,
        "native-issuer", java.time.Instant.parse(observed.observedAt)))
      val stored = take(NativeExternalEvidence.decodeStorageC(prepared.record.getString(NativeExternalEvidence.storageField).get))
      stored.participant shouldBe scope.participant
      stored.binding.as[Release.Receipt] shouldBe Right(receipt)
    }
  }

  "P611-HISTORY-EVALUATION-01 Immutable canonical source histories" should {
    "retain all source relations across repeated multi-generation shared ancestry" in {
      Given("specification-only canonical selections with shared original and previous Directions across eighteen generations")
      val history = _shared_source_history(18)
      When("ordinary validators repeatedly traverse the same retained source history")
      val valid = failAfter(Span(30, Seconds)) {
        Vector.fill(20)(history.forall(direction =>
          C.originValid(direction.target.canonicalOrigin.get) && C.targetValid(direction.target) && R.directionValid(direction)))
      }
      Then("each exact immutable history remains valid and selection advances generation without consuming repair counts")
      valid shouldBe Vector.fill(20)(true)
      history.last.target.generation shouldBe F.target.generation + 18
      history.last.target.repairProgress shouldBe F.target.repairProgress
      val origin = history.last.target.canonicalOrigin.get
      (origin.originalDirection.get eq origin.previousDirection.get) shouldBe true
    }

    "round trip shared source history with the unchanged closed fields and isolate changed nested copies" in {
      Given("three successive shared source selections small enough to retain both literal ancestry branches in the wire format")
      val direction = _shared_source_history(3).last
      val checkpoint = C.Checkpoint(direction)
      val wire = C.codec.encode(checkpoint)
      When("the ordinary strict codec reconstructs the same immutable history and its predicates are reused")
      val decoded = failAfter(Span(30, Seconds)) {
        C.codec.decode(wire).toOption.get
      }
      val target = decoded.direction.target
      val origin = target.canonicalOrigin.get
      val prior = origin.previousDirection.get
      val priororigin = prior.target.canonicalOrigin.get
      val crossedparticipant = prior.copy(participant = "crossed-specification-participant")
      val crossedselection = prior.copy(target = prior.target.copy(canonicalOrigin = Some(priororigin.copy(
        selection = priororigin.selection.copy(source = prior.target.proposal.copy(binding = ContextReference("crossed-binding", "1")))))))
      val crossed = Vector(crossedparticipant, crossedselection).map(value =>
        target.copy(canonicalOrigin = Some(origin.copy(previousDirection = Some(value)))))
      Then("both Boolean entry paths re-evaluate changed copies while the original decoded value and its exact JSON remain valid")
      decoded shouldBe checkpoint
      Vector.fill(10)(C.targetValid(target) && R.targetValid(target)) shouldBe Vector.fill(10)(true)
      crossed.foreach { value =>
        C.targetValid(value) shouldBe false
        R.targetValid(value) shouldBe false
        value.asJson.as[R.Target].isLeft shouldBe true
        val restored = value.copy(canonicalOrigin = Some(value.canonicalOrigin.get.copy(previousDirection = Some(prior))))
        R.targetValid(restored) shouldBe true
        restored.asJson.as[R.Target] shouldBe Right(target)
      }
      C.codec.encode(decoded) shouldBe wire
      val targetfields = Set("schemaVersion", "sessionId", "questionIdentity", "sourceRevision", "pendingRevision", "plan",
        "step", "generation", "primaryBase", "completed", "repairProgress", "requestingResult", "predecessor", "ancestors",
        "proposal", "binding", "preStageGuard", "canonicalOrigin") ++ target.predecessorGuard.toVector.map(_ => "predecessorGuard")
      target.asJson.asObject.get.keys.toSet shouldBe targetfields
      origin.asJson.asObject.get.keys.toSet shouldBe Set("componentInstance", "participant", "controller", "approvals",
        "originalDirection", "previousDirection", "selection", "primaryRoot", "processPolicy", "baseLineage")
      C.originValid(null) shouldBe false
      C.targetValid(null) shouldBe false
      R.targetValid(null) shouldBe false
      C.targetValid(target.copy(canonicalOrigin = null)) shouldBe false
      R.targetValid(target.copy(canonicalOrigin = null)) shouldBe false
      R.targetValid(target) shouldBe true
    }
  }
  "Declared non-input canonical source relation" should {
    "require proposal v2, target v12 and capture v13 while keeping actual publication literal" in {
      Given("an authenticated-shaped canonical target and an earlier actual publication with separate descendant applicability")
      val observation = CommittedNoninputApplicabilitySpecificationFixture.observation
      val proposal = F.proposal.copy(schemaVersion = C.applicabilityProposalSchema, evidence = C.SourceEvidence.Local(observation))
      val target = F.target.copy(schemaVersion = R.canonicalApplicabilitySchema,
        canonicalOrigin = Some(F.origin.copy(selection = proposal)))
      val direction = F.direction.copy(target = target)
      val capture = F.capture.copy(schemaVersion = R.canonicalApplicabilityCaptureSchema, direction = direction)
      When("the new source and capture pass their version-specific closed contracts")
      val decoded = target.asJson.as[R.Target]
      Then("current clean binding and guard select the same fact and old schemas cannot acquire its meaning")
      C.proposalValid(proposal) shouldBe true
      C.publicationMatches(observation, F.binding) shouldBe true
      R.targetValid(target) shouldBe true
      decoded shouldBe Right(target)
      R.captureValid(capture) shouldBe true
      C.proposalValid(proposal.copy(schemaVersion = C.proposalSchema)) shouldBe false
      R.targetValid(target.copy(schemaVersion = R.canonicalSchema)) shouldBe false
      R.captureValid(capture.copy(schemaVersion = R.canonicalCaptureSchema)) shouldBe false
      C.proposalValid(F.proposal.copy(schemaVersion = C.applicabilityProposalSchema)) shouldBe false
      observation.result.publication shouldBe CommittedNoninputApplicabilitySpecificationFixture.previous
    }
    "version successor source and captures independently while refusing crossed source guards" in {
      Given("a later native source target whose original accepted prefix remains unchanged")
      val original = LaterSourcePublicationSpecificationFixture.target
      val origin = original.canonicalOrigin.get
      val publication = origin.selection.localPublication.get
      val previous = publication.result.publication.copy(request = publication.result.publication.request.copy(
        source = LocalPublication.Source("a" * 40, "b" * 40, Vector.empty)))
      val fact = CommittedNoninputApplicabilitySpecificationFixture.fact(previous,
        publication.result.publication.request.source, original.binding.root, original.binding.branch,
        publication.destination, publication.artifact)
      val observation = publication.copy(result = publication.result.copy(publication = previous, applicability = Some(fact)))
      val target = original.copy(schemaVersion = R.canonicalApplicabilitySuccessorSchema,
        canonicalOrigin = Some(origin.copy(selection = origin.selection.copy(schemaVersion = C.applicabilityProposalSchema,
          evidence = C.SourceEvidence.Local(observation)))))
      val direction = LaterSourcePublicationSpecificationFixture.direction.copy(target = target)
      When("the retained new successor capture is constructed without observing historical source again")
      val capture = LaterSourcePublicationSpecificationFixture.capture.copy(schemaVersion = R.canonicalApplicabilitySuccessorCaptureSchema,
        direction = direction)
      Then("the successor has its explicit schema and immutable historical prefix while crossings refuse")
      R.targetValid(target) shouldBe true
      R.captureValid(capture) shouldBe true
      R.canonicalCaptureSchemaFor(direction) shouldBe R.canonicalApplicabilitySuccessorCaptureSchema
      R.targetValid(target.copy(schemaVersion = R.canonicalSuccessorSchema)) shouldBe false
      R.captureValid(capture.copy(schemaVersion = R.canonicalSuccessorCaptureSchema)) shouldBe false
      R.targetValid(target.copy(preStageGuard = target.preStageGuard.copy(head = "e" * 40))) shouldBe false
      C.publicationMatches(observation, original.binding.copy(base = O.Snapshot("e" * 40, "f" * 40))) shouldBe false
    }
  }
  private def _inspection_fixture: (O.State, C.InspectionFrontier, R.Target) = {
    import GoalPhaseDevelopmentReconstruction as X
    import GoalPhasePlanRevision as PlanRevision
    val accepted = take(F.controller.acceptC(O.SemanticCompleted(F.controller.next.asInstanceOf[O.Semantic].key,
      "SPECIFICATION-ONLY accepted current Repair")))
    val selected = take(accepted.reconstructDevelopmentC(accepted.plan, changed = true, sourceTargetGeneration = None))
    val proposal = PlanRevision.Proposal("specification-current-development", "1", "Keep accepted work after checkpoint",
      selected.plan.copy(effectiveAcceptance = None))
    val payload = X.Payload(F.target.sessionId, "29", F.origin.participant, F.origin.componentInstance,
      ContextReference("specification-goal-definition", "1"),
      X.Documents("docs/phase.md", "docs/checklist.md", "Current development", "Current acceptance",
        PlanRevision.Captured(proposal, selected.plan)),
      X.Observation(F.primaryRoot, "main", "a" * 40, "b" * 40, "b" * 40, Vector.empty),
      X.Assessment(Vector.empty, Vector.empty, Vector.empty, freshCapture = true, retainEvidence = false),
      "SPECIFICATION-ONLY nonacceptance checkpoint; native history supplies actual authority", None,
      Some(F.target.requestingResult), None, None, selected.plan.phaseOwnedPaths)
    val frontier = C.InspectionFrontier(ContextReference(F.target.sessionId, "30"), payload)
    val origin = F.origin.copy(controller = GoalPhaseCandidateRecovery.controllerSnapshot(selected),
      inspectionFrontier = Some(frontier))
    val target = F.target.copy(generation = selected.generation,
      repairProgress = GoalPhaseRepairProgress.snapshot(selected), canonicalOrigin = Some(origin))
    (selected, frontier, target)
  }
  "Reconstructed inspection source selection" should {
    "match authorized primary paths when staging changes Git status order" in {
      Given("a tracked source followed by a newly added document in the original Git status")
      import GoalPhaseCandidateObservationContinuation.Dirty
      import GoalPhaseStagePrelaunchRecovery as Staging
      val source = "src/fixture.scala"
      val document = "docs/fixture.md"
      val authorized = Vector(Staging.WorktreeFile(source, Some("c291cmNl")),
        Staging.WorktreeFile(document, Some("ZG9jdW1lbnQ=")))

      When("the staged Git status lists the added document before the modified source")
      val added = Dirty("A", " ", document, None)
      val modified = Dirty("M", " ", source, None)
      val observed = Vector(added, modified)

      Then("both literal paths match without changing the recorded input order")
      Staging.completedPathsMatch(observed, authorized) shouldBe true
      Staging.completedPathsMatch(Vector(added, added), authorized) shouldBe false
      Staging.completedPathsMatch(observed.take(1), authorized) shouldBe false
      Staging.completedPathsMatch(Vector(added.copy(path = "docs/unowned.md"), modified), authorized) shouldBe false
      Staging.completedPathsMatch(Vector(added.copy(index = "R", renamedFrom = Some("docs/old.md")), modified),
        authorized) shouldBe false
    }

    "keep one fully staged primary index eligible for committed dependency selection" in {
      Given("completed primary staging, a retained accepted result and a declared committed dependency successor")
      import GoalPhaseDevelopmentReconstruction as X
      import GoalPhaseCandidateObservationContinuation.Dirty
      val (current, frontier, target) = _inspection_fixture
      val path = current.plan.steps(current.cursor).ownedPaths.head
      val observed = frontier.reconstruction.observation.copy(indexTree = "c" * 40,
        dirty = Vector(Dirty("M", " ", path, None)))
      val payload = frontier.reconstruction.copy(observation = observed, stagedPrimary = Some(X.StagedPrimary(Vector(path))))
      val staged = frontier.copy(reconstruction = payload)
      val selected = target.copy(canonicalOrigin = target.canonicalOrigin.map(_.copy(inspectionFrontier = Some(staged))))

      When("the source revision target carries the recorded index rather than the old clean checkpoint")
      val next = take(current.adoptCanonicalDependencySourceC(F.direction.directive))
      val wire = X.codec.encode(payload)

      Then("the staged index remains a candidate input and the existing authority, prefix and accounting are retained")
      C.inspectionFrontierValid(staged) shouldBe true
      R.targetValid(selected) shouldBe true
      take(R.targetC(GoalPhaseNativeMetadata.record(selected.asJson))) shouldBe selected
      X.codec.decode(wire) shouldBe Right(payload)
      wire.hcursor.get[String]("schemaVersion") shouldBe Right(X.stagedSchema)
      next.stage shouldBe O.Stage.InspectCandidate
      next.completed shouldBe current.completed
      next.candidate shouldBe None
      GoalPhaseRepairProgress.snapshot(next) shouldBe GoalPhaseRepairProgress.snapshot(current)
    }

    "refuse unfinished or crossed primary staging even with a valid committed dependency proposal" in {
      Given("a dependency successor and the current selected primary Step")
      import GoalPhaseDevelopmentReconstruction as X
      import GoalPhaseCandidateObservationContinuation.Dirty
      val (current, frontier, _) = _inspection_fixture
      val path = current.plan.steps(current.cursor).ownedPaths.head
      val payload = frontier.reconstruction
      val observed = payload.observation.copy(indexTree = "c" * 40,
        dirty = Vector(Dirty("M", " ", path, None)))
      val staged = payload.copy(observation = observed, stagedPrimary = Some(X.StagedPrimary(Vector(path))))

      When("the proposed checkpoint carries partial staging, crossed paths, or uncertainty about a later effect")
      val crossed = Vector(
        staged.copy(observation = observed.copy(dirty = Vector(Dirty("M", "M", path, None)))),
        staged.copy(observation = observed.copy(dirty = Vector(Dirty("M", " ", "external.scala", None)))),
        staged.copy(observation = observed.copy(indexTree = observed.tree)),
        staged.copy(assessment = staged.assessment.copy(uncertainEffects = Vector("A dependent effect may have started"))))

      Then("no incompatible observation supplies a reconstruction frontier")
      crossed.foreach(value => C.inspectionFrontierValid(frontier.copy(reconstruction = value)) shouldBe false)
    }

    "preserve accepted Repair and prefix while selecting one source generation before candidate capture" in {
      Given("an accepted current Repair and clean nonacceptance checkpoint selected by native reconstruction")
      val (current, frontier, target) = _inspection_fixture
      When("one independently admitted source Direction advances only the existing inspection generation")
      val next = take(current.adoptCanonicalDependencySourceC(F.direction.directive))
      Then("the stage remains inspection, accepted work stays literal and the checkpoint is not a Step acceptance")
      C.inspectionFrontierValid(frontier) shouldBe true
      R.targetValid(target) shouldBe true
      next.stage shouldBe O.Stage.InspectCandidate
      next.next shouldBe a[O.Inspect]
      next.plan shouldBe current.plan
      next.base shouldBe current.base
      next.tipSnapshot shouldBe current.tipSnapshot
      next.completed shouldBe current.completed
      next.completed shouldBe F.controller.completed
      next.repairDirective shouldBe current.repairDirective
      next.pendingRepair shouldBe current.pendingRepair
      next.repairControl shouldBe current.repairControl
      next.repairObservations shouldBe current.repairObservations
      next.generation shouldBe current.generation + 1
      GoalPhaseRepairProgress.snapshot(next) shouldBe GoalPhaseRepairProgress.snapshot(current)
      next.tipSnapshot.head should not be frontier.reconstruction.observation.head
    }
    "roundtrip the exact opaque reconstruction while legacy origins omit the new optional field" in {
      Given("a reconstructed inspection target and the unchanged legacy Repair target")
      val (_, frontier, target) = _inspection_fixture
      When("the targets cross owner and public Record codecs")
      val publictarget = R.targetC(GoalPhaseNativeMetadata.record(target.asJson))
      val owner = target.asJson.as[R.Target]
      val frontierwire = frontier.asJson.as[C.InspectionFrontier]
      Then("the new proof remains complete and absent legacy metadata remains absent")
      owner shouldBe Right(target)
      take(publictarget) shouldBe target
      frontierwire shouldBe Right(frontier)
      F.target.asJson.hcursor.downField("canonicalOrigin").downField("inspectionFrontier").succeeded shouldBe false
      F.target.asJson.as[R.Target] shouldBe Right(F.target)
    }
    "refuse missing crossed stale uncertain or pending inspection proofs without changing the historical target" in {
      Given("one exact inspection frontier with no unfinished candidate or worker")
      import GoalPhaseDevelopmentReconstruction as X
      val (_, frontier, target) = _inspection_fixture
      val origin = target.canonicalOrigin.get
      val payload = frontier.reconstruction
      val pending = C.Pending(ContextReference(target.sessionId, target.sourceRevision), "1",
        DependencyValidationSpecificationFixture.request.copy(kind = "RepairStep"))
      val invalidorigins = Vector(
        origin.copy(inspectionFrontier = None),
        origin.copy(inspectionFrontier = Some(frontier.copy(record = ContextReference("foreign", "30")))),
        origin.copy(inspectionFrontier = Some(frontier.copy(record = ContextReference(target.sessionId, "31")))),
        origin.copy(inspectionFrontier = Some(frontier.copy(reconstruction = payload.copy(participant = "foreign")))),
        origin.copy(inspectionFrontier = Some(frontier.copy(reconstruction = payload.copy(componentInstance = "foreign")))),
        origin.copy(inspectionFrontier = Some(frontier.copy(reconstruction = payload.copy(semanticResult = Some(ContextReference("foreign", "1")))))),
        origin.copy(inspectionFrontier = Some(frontier.copy(reconstruction = payload.copy(observation = payload.observation.copy(indexTree = "c" * 40))))),
        origin.copy(inspectionFrontier = Some(frontier.copy(reconstruction = payload.copy(assessment = X.Assessment(
          Vector.empty, Vector.empty, Vector("unresolved old effect"), freshCapture = true, retainEvidence = false))))),
        origin.copy(pending = Some(pending), selection = origin.selection.copy(workerLifecycle = Some(C.WorkerLifecycle(true, true)))),
        origin.copy(controller = origin.controller.copy(candidate = Some(F.inspected.candidate.get))),
        origin.copy(controller = origin.controller.copy(checksReceipt = Some("not-unstarted"))),
        origin.copy(controller = origin.controller.copy(closureIntent = Some("not-unstarted"))),
        origin.copy(controller = origin.controller.copy(stage = "Decision")),
        origin.copy(controller = origin.controller.copy(stage = "Repair")))
      When("each crossed value is offered to the exact target and owner codec")
      val candidates = invalidorigins.map(value => target.copy(canonicalOrigin = Some(value)))
      val malformed = Vector(frontier.asJson.mapObject(_.add("reconstruction", Json.Null)),
        frontier.asJson.mapObject(_.remove("record")), frontier.asJson.mapObject(_.add("authority", Json.True)))
      Then("no value grants source selection and the original valid target remains readable")
      candidates.foreach(value => R.targetValid(value) shouldBe false)
      candidates.foreach(_.asJson.as[R.Target].isLeft shouldBe true)
      malformed.foreach(_.as[C.InspectionFrontier].isLeft shouldBe true)
      R.targetValid(target) shouldBe true
    }
    "refuse source selection once inspection has a candidate or a native Human decision" in {
      Given("an unstarted inspection before any candidate or check result")
      val (current, _, _) = _inspection_fixture
      val inspected = take(current.acceptC(O.CandidateObserved(O.Snapshot(current.tipSnapshot.head, "c" * 40))))
      val decision = take(current.acceptC(O.NativeFailure("SPECIFICATION-ONLY unresolved native decision")))
      When("source selection is attempted beyond that unstarted boundary")
      val active = inspected.adoptCanonicalDependencySourceC(F.direction.directive)
      val unresolved = decision.adoptCanonicalDependencySourceC(F.direction.directive)
      Then("both active candidate and unanswered Human frontiers retain their owning continuation")
      active.isSuccess shouldBe false
      unresolved.isSuccess shouldBe false
    }
  }
  "LSR-01 Later source and genuine publication failure" should {
    import LaterSourcePublicationSpecificationFixture as L
    import GoalPhasePrerequisitePrimaryRepair as A
    "R11 append only the selected Component approval while retaining both current Step approval records" in {
      Given("two valid specification-only Component approvals in the same unfinished Step; pure fixtures authenticate no native Human history")
      import MixedDependencySourceSpecificationFixture as M
      M.selections.foreach { fixture =>
        val target = fixture.target
        val origin = target.canonicalOrigin.get
        val approvals = origin.approvals
        When("either Component is selected and the target Direction and capture cross strict and public DTO codecs")
        val publictarget = R.targetC(GoalPhaseNativeMetadata.record(target.asJson))
        val directionwire = io.circe.parser.parse(take(GoalPhaseNativeMetadata.record(fixture.direction.asJson).toJsonStringC)).toOption.get
        val capturewire = io.circe.parser.parse(take(GoalPhaseNativeMetadata.record(fixture.capture.asJson).toJsonStringC)).toOption.get
        val publiccapture = for {
          wire <- GoalPhaseNativeMetadata.normalizePublicJson(capturewire)
          direction <- R.decodePublicDirection(wire.hcursor.downField("direction").focus.get)
          capture <- wire.mapObject(_.add("direction", direction.asJson)).as[R.Capture].left.map(_.message)
        } yield capture
        val reversedsource = target.proposal.copy(coverage = target.proposal.coverage.reverse)
        val reversedtarget = target.copy(proposal = reversedsource,
          canonicalOrigin = Some(origin.copy(selection = origin.selection.copy(source = reversedsource))))
        Then("only that dependency's complete paths and obligations append while the literal global approval vector survives")
        approvals.foreach(a => GoalPhaseDependencyValidation.approvalValid(a) shouldBe true)
        R.targetValid(target) shouldBe true
        target.asJson.as[R.Target] shouldBe Right(target)
        origin.originalDirection shouldBe None
        R.targetValid(reversedtarget) shouldBe true
        reversedtarget.asJson.as[R.Target] shouldBe Right(reversedtarget)
        take(publictarget) shouldBe target
        fixture.direction.asJson.as[R.Direction] shouldBe Right(fixture.direction)
        R.decodePublicDirection(directionwire) shouldBe Right(fixture.direction)
        fixture.capture.asJson.as[R.Capture] shouldBe Right(fixture.capture)
        publiccapture shouldBe Right(fixture.capture)
        take(publictarget).canonicalOrigin.get.approvals shouldBe Vector(fixture.standing, fixture.selected, fixture.other)
        target.binding.paths shouldBe M.oldPaths ++ fixture.selected.proposal.paths
        target.binding.paths.intersect(fixture.other.proposal.paths) shouldBe empty
        target.proposal.coverage shouldBe Vector(fixture.standing, fixture.selected).map(a =>
          R.Coverage(a.decision, a.proposal.acceptance, target.binding.checks.map(_.identity)))
        fixture.selected.step shouldBe target.step
        fixture.other.step shouldBe target.step
        fixture.selected.proposal.requester shouldBe fixture.other.proposal.requester
        fixture.selected.proposal.dependency.identity shouldBe target.binding.dependency.identity
        fixture.selected.proposal.dependency.repository shouldBe target.binding.dependency.repository
        fixture.selected.proposal.dependency.workspace should not be target.predecessor.binding.dependency.workspace
        fixture.selected.proposal.dependency.workspace should not be target.binding.dependency.workspace
        target.repairProgress shouldBe F.target.repairProgress
        target.completed shouldBe F.target.completed
        if (target.binding.dependency.identity == M.cncf.identity) {
          M.oldPaths.size shouldBe 39
          fixture.selected.proposal.paths.size shouldBe 5
          fixture.other.proposal.paths.size shouldBe 6
          target.binding.paths.size shouldBe 44
          (target.binding.paths ++ fixture.other.proposal.paths).size shouldBe 50
        } else target.binding.paths.size shouldBe 45
      }
    }
    "R11 refuse borrowed unrelated scope and crossed selected approvals without filtering global conflicts" in {
      Given("both same-Step Component approvals plus retained39 and the complete selected acceptance and check obligations")
      import MixedDependencySourceSpecificationFixture as M
      M.selections.foreach { fixture =>
        val target = fixture.target
        val origin = target.canonicalOrigin.get
        val approval = fixture.selected
        val coverage = target.proposal.coverage
        def _target_(approvals: Vector[GoalPhaseDependencyValidation.Approval] = origin.approvals,
          paths: Vector[String] = target.binding.paths, entries: Vector[R.Coverage] = coverage): R.Target = {
          val source = target.proposal.copy(coverage = entries,
            consumption = F.consumption.copy(expectedModes = paths.map(R.ExpectedMode(_, "100644"))))
          val guard = target.preStageGuard.copy(committedInventory = Some(target.preStageGuard.committedInventory.get.copy(
            selected = paths.map(path => R.CommittedEntry(path, Some(R.CommittedObject("100644", "7" * 40)))))))
          target.copy(binding = target.binding.copy(paths = paths), proposal = source, preStageGuard = guard,
            canonicalOrigin = Some(origin.copy(approvals = approvals, selection = origin.selection.copy(source = source))))
        }
        val crossed = Vector(approval.copy(step = "another-step"),
          approval.copy(proposal = approval.proposal.copy(requester = approval.proposal.requester.copy(identity = "foreign-requester"))),
          approval.copy(proposal = approval.proposal.copy(usageContract = ContextReference("foreign-usage", "2"))),
          approval.copy(proposal = approval.proposal.copy(dependency = approval.proposal.dependency.copy(identity = fixture.other.proposal.dependency.identity))),
          approval.copy(proposal = approval.proposal.copy(dependency = approval.proposal.dependency.copy(repository = fixture.other.proposal.dependency.repository))))
        val borrowed = R.Coverage(fixture.other.decision, fixture.other.proposal.acceptance, target.binding.checks.map(_.identity))
        val own = coverage.last
        When("own approval scope or coverage is crossed or another Component's approval is used to expand the selected binding")
        val invalid = crossed.map(a => _target_(approvals = Vector(fixture.standing, a, fixture.other))) ++ Vector(
          _target_(approvals = Vector(fixture.standing, fixture.other)),
          _target_(paths = target.binding.paths ++ fixture.other.proposal.paths),
          _target_(entries = coverage :+ borrowed),
          _target_(paths = target.binding.paths ++ fixture.other.proposal.paths, entries = coverage :+ borrowed),
          _target_(entries = coverage.init),
          _target_(entries = coverage.init :+ own.copy(acceptance = own.acceptance.dropRight(1))),
          _target_(entries = coverage.init :+ own.copy(acceptance = Vector("Changed selected obligation"))),
          _target_(entries = coverage.init :+ own.copy(checks = Vector.empty)),
          _target_(entries = coverage.init :+ own.copy(checks = Vector("foreign-check"))),
          _target_(approvals = origin.approvals :+ fixture.other.copy(decision = approval.decision)),
          _target_(paths = target.binding.paths.updated(0, target.binding.paths(1)).updated(1, target.binding.paths.head)),
          target.copy(binding = target.binding.copy(dependency = target.binding.dependency.copy(identity = fixture.other.proposal.dependency.identity))),
          target.copy(binding = target.binding.copy(dependency = target.binding.dependency.copy(repository = fixture.other.proposal.dependency.repository))),
          target.copy(preStageGuard = target.preStageGuard.copy(head = "9" * 40)))
        Then("every crossing refuses and unrelated valid approval records remain literal without granting selected paths")
        invalid.foreach { value =>
          R.targetValid(value) shouldBe false
          value.asJson.as[R.Target].isLeft shouldBe true
        }
        origin.approvals shouldBe Vector(fixture.standing, approval, fixture.other)
      }
    }
    "retain only uniquely resolved prior covered approvals and append the later Step approval with its exact path" in {
      Given("structural predecessor1 plus old canonical extra1 and later Usage revision2 approval1; these records supply no native authority")
      import PriorCoveredSourceSpecificationFixture as P
      When("the complete target Direction and capture cross owner and public codecs")
      val publictarget = R.targetC(GoalPhaseNativeMetadata.record(P.target.asJson))
      val directionwire = io.circe.parser.parse(take(GoalPhaseNativeMetadata.record(P.direction.asJson).toJsonStringC)).toOption.get
      val capturewire = io.circe.parser.parse(take(GoalPhaseNativeMetadata.record(P.capture.asJson).toJsonStringC)).toOption.get
      val publiccapture = for {
        wire <- GoalPhaseNativeMetadata.normalizePublicJson(capturewire)
        direction <- R.decodePublicDirection(wire.hcursor.downField("direction").focus.get)
        capture <- wire.mapObject(_.add("direction", direction.asJson)).as[R.Capture].left.map(_.message)
      } yield capture
      Then("old coverage2 stays literal before new1 and both approved path suffixes and the original reservation survive")
      P.target.asJson.as[R.Target] shouldBe Right(P.target)
      take(publictarget) shouldBe P.target
      R.decodePublicDirection(directionwire) shouldBe Right(P.direction)
      P.direction.asJson.as[R.Direction] shouldBe Right(P.direction)
      P.capture.asJson.as[R.Capture] shouldBe Right(P.capture)
      publiccapture shouldBe Right(P.capture)
      P.target.predecessor.approvals shouldBe Vector(P.standing)
      P.origin.originalDirection shouldBe Some(P.olddirection)
      P.oldcapture.direction shouldBe P.olddirection
      P.olddirection.asJson.as[R.Direction] shouldBe Right(P.olddirection)
      P.oldcapture.asJson.as[R.Capture] shouldBe Right(P.oldcapture)
      P.oldsource.coverage.size shouldBe 2
      P.source.coverage shouldBe P.oldsource.coverage :+ R.Coverage(P.added.decision,
        P.added.proposal.acceptance, P.binding.checks.map(_.identity))
      P.origin.approvals.map(_.proposal.usageContract) shouldBe Vector(P.standing.proposal.usageContract,
        P.extra.proposal.usageContract, P.added.proposal.usageContract)
      P.binding.paths shouldBe P.predecessor.binding.paths ++ Vector("docs/export-contract.md", "docs/later-contract.md")
      P.capture.preStageGuard shouldBe P.guard
      P.target.repairProgress shouldBe L.target.repairProgress
      P.target.repairProgress.ordinaryCount shouldBe 1
      P.target.repairProgress.limit shouldBe 10
    }
    "refuse missing changed conflicting foreign or caller-only retained coverage without erasing old approval obligations" in {
      Given("the exact structural old covered extra approval and later source target")
      import PriorCoveredSourceSpecificationFixture as P
      def _target_(approvals: Vector[GoalPhaseDependencyValidation.Approval], coverage: Vector[R.Coverage]): R.Target = {
        val source = P.source.copy(coverage = coverage)
        P.target.copy(proposal = source, canonicalOrigin = Some(P.origin.copy(approvals = approvals,
          selection = P.origin.selection.copy(source = source))))
      }
      val changed = P.extra.copy(proposal = P.extra.proposal.copy(acceptance = Vector("Changed old acceptance")))
      val foreign = Vector(P.extra.copy(step = "foreign-step"),
        P.extra.copy(proposal = P.extra.proposal.copy(requester = P.extra.proposal.requester.copy(identity = "foreign"))),
        P.extra.copy(proposal = P.extra.proposal.copy(dependency = P.extra.proposal.dependency.copy(repository = "foreign"))),
        P.extra.copy(proposal = P.extra.proposal.copy(usageContract = ContextReference("foreign-usage", "1"))))
      val unrelated = P.extra.copy(step = "step-0", proposal = P.extra.proposal.copy(identity = "unselected-earlier-scope",
        dependentWork = Vector(ContextReference("step-0", "1"))), decision = ContextReference("unselected-global-human", "1"))
      val unselectedold = P.olddirection.copy(target = P.olddirection.target.copy(canonicalOrigin = Some(
        P.oldorigin.copy(approvals = P.oldorigin.approvals :+ unrelated))))
      val unselected = P.target.copy(canonicalOrigin = Some(P.origin.copy(originalDirection = Some(unselectedold),
        approvals = P.origin.approvals :+ unrelated)))
      val missingold = P.olddirection.copy(target = P.olddirection.target.copy(canonicalOrigin = Some(
        P.oldorigin.copy(approvals = Vector(P.standing)))))
      val conflictingstanding = P.standing.copy(proposal = P.standing.proposal.copy(
        usageContract = ContextReference("linked-api", "changed")))
      val conflictingold = P.olddirection.copy(target = P.olddirection.target.copy(canonicalOrigin = Some(
        P.oldorigin.copy(approvals = Vector(conflictingstanding, P.extra)))))
      When("a literal prior approval coverage entry guard or native-shaped ancestor is crossed")
      val invalid = Vector(_target_(Vector(P.standing, P.added), P.source.coverage),
        _target_(Vector(P.standing, changed, P.added), P.source.coverage),
        _target_(P.origin.approvals :+ changed, P.source.coverage),
        _target_(P.origin.approvals, P.source.coverage.tail),
        _target_(P.origin.approvals, P.source.coverage.reverse),
        _target_(P.origin.approvals, P.source.coverage.takeRight(1)),
        _target_(P.origin.approvals, P.source.coverage.updated(1, P.source.coverage(1).copy(acceptance = Vector("Changed")))),
        _target_(P.origin.approvals, P.source.coverage.updated(1, P.source.coverage(1).copy(checks = Vector("foreign-check")))),
        _target_(P.origin.approvals :+ unrelated, P.source.coverage :+ R.Coverage(unrelated.decision,
          unrelated.proposal.acceptance, P.binding.checks.map(_.identity))),
        P.target.copy(canonicalOrigin = Some(P.origin.copy(originalDirection = None))),
        P.target.copy(canonicalOrigin = Some(P.origin.copy(originalDirection = Some(missingold)))),
        P.target.copy(canonicalOrigin = Some(P.origin.copy(originalDirection = Some(conflictingold)))),
        P.target.copy(preStageGuard = P.guard.copy(head = "9" * 40)),
        P.target.copy(canonicalOrigin = Some(P.origin.copy(baseLineage = P.origin.baseLineage.updated(1,
          P.origin.baseLineage.last.copy(tree = "9" * 40))))),
        P.target.copy(binding = P.binding.copy(paths = P.binding.paths.dropRight(1))),
        P.target.copy(ancestors = L.target.ancestors)) ++ foreign.map(a =>
          _target_(Vector(P.standing, a, P.added), P.source.coverage))
      Then("crossed targets refuse and unrelated old global records confer no additional inherited coverage")
      invalid.foreach { target =>
        R.targetValid(target) shouldBe false
        target.asJson.as[R.Target].isLeft shouldBe true
      }
      R.targetValid(unselected) shouldBe true
    }
    "retain complete independently approved Usage revisions within one identity across the accepted source prefix" in {
      Given("a specification-only accepted Usage revision1 and a distinct current-Step approval of revision2 with its own full acceptance")
      val oldcoverage = L.olddirection.target.proposal.coverage
      val oldapprovals = L.origin.approvals
      When("the exact later target direction and capture cross public and strict owner codecs")
      val publictarget = R.targetC(GoalPhaseNativeMetadata.record(L.lineageTarget.asJson))
      val directionwire = io.circe.parser.parse(take(GoalPhaseNativeMetadata.record(L.lineageDirection.asJson).toJsonStringC)).toOption.get
      val publicdirection = R.decodePublicDirection(directionwire)
      val capturewire = io.circe.parser.parse(take(GoalPhaseNativeMetadata.record(L.lineageCapture.asJson).toJsonStringC)).toOption.get
      val publiccapture = for {
        wire <- GoalPhaseNativeMetadata.normalizePublicJson(capturewire)
        direction <- R.decodePublicDirection(wire.hcursor.downField("direction").focus.get)
        capture <- wire.mapObject(_.add("direction", direction.asJson)).as[R.Capture].left.map(_.message)
      } yield capture
      val opaque = L.lineageApproval.copy(proposal = L.lineageApproval.proposal.copy(
        usageContract = ContextReference("linked-api", "approved-next")))
      val opaquevalid = R.targetValid(L.lineageTarget.copy(canonicalOrigin = Some(L.lineageOrigin.copy(
        approvals = L.origin.approvals :+ opaque))))
      Then("both literal refs and complete per-decision obligations survive without changing the cause prefix or repair reservation")
      R.targetValid(L.lineageTarget) shouldBe true
      take(publictarget) shouldBe L.lineageTarget
      publicdirection shouldBe Right(L.lineageDirection)
      publiccapture shouldBe Right(L.lineageCapture)
      L.lineageTarget.asJson.as[R.Target] shouldBe Right(L.lineageTarget)
      L.lineageDirection.asJson.as[R.Direction] shouldBe Right(L.lineageDirection)
      L.lineageCapture.asJson.as[R.Capture] shouldBe Right(L.lineageCapture)
      L.lineageOrigin.approvals.init shouldBe oldapprovals
      oldapprovals.map(_.proposal.usageContract).distinct shouldBe Vector(ContextReference("linked-api", "1"))
      L.lineageOrigin.approvals.last.proposal.usageContract shouldBe ContextReference("linked-api", "2")
      L.lineageSource.coverage.startsWith(oldcoverage) shouldBe true
      L.lineageSource.coverage.last shouldBe R.Coverage(L.lineageApproval.decision,
        L.lineageApproval.proposal.acceptance, L.binding.checks.map(_.identity))
      L.lineageOrigin.originalDirection shouldBe Some(L.olddirection)
      L.lineageOrigin.historicalPublicationFailure shouldBe Some(L.historical)
      L.lineageTarget.repairProgress shouldBe L.target.repairProgress
      L.lineageTarget.repairProgress.ordinaryCount shouldBe 1
      L.lineageTarget.repairProgress.limit shouldBe 10
      opaquevalid shouldBe true
    }
    "refuse foreign boundaries and incomplete or rewritten approval acceptance while retaining literal inherited references" in {
      Given("the exact same-identity revision lineage and the complete ordered old and new coverage")
      val approval = L.lineageApproval
      val scope = approval.proposal
      def _target_(approvals: Vector[GoalPhaseDependencyValidation.Approval], coverage: Vector[R.Coverage]): R.Target = {
        val source = L.lineageSource.copy(coverage = coverage)
        L.lineageTarget.copy(proposal = source, canonicalOrigin = Some(L.lineageOrigin.copy(approvals = approvals,
          selection = L.lineageOrigin.selection.copy(source = source))))
      }
      val foreign = Vector(scope.copy(usageContract = scope.usageContract.copy(identity = "foreign-usage")),
        scope.copy(requester = scope.requester.copy(identity = "foreign-requester")),
        scope.copy(dependency = scope.dependency.copy(identity = "foreign-component")),
        scope.copy(dependency = scope.dependency.copy(repository = "foreign-repository")))
      val coverage = L.lineageSource.coverage
      val oldentry = coverage.head
      val newentry = coverage.last
      When("one boundary, native approval, original acceptance or inherited reference is removed or crossed")
      val targets = foreign.map(value => _target_(L.origin.approvals :+ approval.copy(proposal = value), coverage)) ++ Vector(
        _target_(L.origin.approvals, coverage),
        _target_(L.lineageOrigin.approvals, coverage.tail),
        _target_(L.lineageOrigin.approvals, coverage.init),
        _target_(L.lineageOrigin.approvals, coverage.updated(0, oldentry.copy(acceptance = Vector("Replaced old obligation")))),
        _target_(L.lineageOrigin.approvals, coverage.updated(0, oldentry.copy(acceptance = oldentry.acceptance.dropRight(1)))),
        _target_(L.lineageOrigin.approvals, coverage.updated(coverage.size - 1, newentry.copy(acceptance = Vector("Replaced new obligation")))),
        _target_(L.lineageOrigin.approvals, coverage.updated(coverage.size - 1, newentry.copy(acceptance = newentry.acceptance.dropRight(1)))),
        _target_(L.lineageOrigin.approvals.updated(0, L.origin.approvals.head.copy(proposal =
          L.origin.approvals.head.proposal.copy(usageContract = ContextReference("linked-api", "2")))), coverage),
        L.lineageTarget.copy(canonicalOrigin = Some(L.lineageOrigin.copy(originalDirection = Some(
          L.olddirection.copy(directive = ContextReference("replacement-original-human", "1")))))))
      Then("the structural codecs refuse every crossed target without claiming native Human authentication")
      targets.foreach { target =>
        R.targetValid(target) shouldBe false
        target.asJson.as[R.Target].isLeft shouldBe true
      }
      R.targetValid(L.target) shouldBe true
      F.target.asJson.as[R.Target] shouldBe Right(F.target)
      F.capture.asJson.as[R.Capture] shouldBe Right(F.capture)
    }
    "resolve current same-core routes without reinterpreting retained predecessor registrations as future extensions" in {
      Given("the actual old and current fixture captures with one source core and different fixed current-Step routes")
      val old = R.consumptionOf(L.oldcapture)
      val current = R.consumptionOf(L.capture)
      val declarations: Vector[R.ConsumptionRecord] = Vector(old, current)
      val basis = take(GoalPhaseCanonicalCheckConsumption.basisC(L.direction))
      val selected = Vector(GoalPhaseNativeValidation.Check("primary-later", 2, WorkflowSbtValidation.Kind.Test))
      When("the source owner projects only proven literal ancestors before the unchanged canonical policy and check resolver")
      val view = take(C.currentRegistrationsC(L.direction, declarations))
      val resolved = GoalPhaseCanonicalCheckConsumption.resolveC(Some(current), Some(basis), L.plan, selected,
        sameStepCapture = true, retained = None, declarations = view, phasePolicy = None)
      val policy = GoalPhaseCanonicalCheckConsumption.policyC(basis, L.origin.processPolicy, L.origin.processPolicy, view, None)
      val unprojected = GoalPhaseCanonicalCheckConsumption.resolveC(Some(current), Some(basis), L.plan, selected,
        sameStepCapture = true, retained = None, declarations = declarations, phasePolicy = None)
      Then("the current route is selected while the original declaration vector and accepted source remain literal")
      view shouldBe Vector(current)
      take(resolved) shouldBe Some(current)
      policy.isSuccess shouldBe true
      unprojected.isSuccess shouldBe false
      declarations shouldBe Vector(old, current)
      R.consumptionOf(L.oldcapture) shouldBe old
      L.direction.target.canonicalOrigin.get.originalDirection shouldBe Some(L.olddirection)
    }
    "preserve unrelated ambiguity and reject duplicate declarations or crossed claimed source lineage" in {
      Given("the same-core successor, an unrelated route, and exact predecessor declarations retained as history")
      val old = R.consumptionOf(L.oldcapture)
      val current = L.consumption
      val declarations: Vector[R.ConsumptionRecord] = Vector(old, current)
      val unrelated = current.copy(programs = current.programs.updated(0, current.programs.head.copy(program = "unrelated-fixed-route")))
      val basis = take(GoalPhaseCanonicalCheckConsumption.basisC(L.direction))
      val selected = Vector(GoalPhaseNativeValidation.Check("primary-later", 2, WorkflowSbtValidation.Kind.Test))
      val crossed = L.direction.copy(target = L.target.copy(canonicalOrigin = Some(L.origin.copy(originalDirection = Some(
        L.olddirection.copy(target = L.olddirection.target.copy(sessionId = "foreign-session")))))))
      When("projection receives unrelated same-core declarations, hidden duplicate ancestors, crossed lineage or a legacy direction")
      val view = take(C.currentRegistrationsC(L.direction, declarations :+ unrelated))
      val refused = GoalPhaseCanonicalCheckConsumption.resolveC(Some(current), Some(basis), L.plan, selected,
        sameStepCapture = true, retained = None, declarations = view, phasePolicy = None)
      val legacy = C.currentRegistrationsC(L.olddirection, declarations)
      val legacybasis = take(GoalPhaseCanonicalCheckConsumption.basisC(L.olddirection))
      Then("only exact historical records are filtered; unrelated ambiguity and the old resolver contract still refuse")
      view shouldBe Vector(current, unrelated)
      refused.isSuccess shouldBe false
      GoalPhaseCanonicalCheckConsumption.policyC(basis, L.origin.processPolicy, L.origin.processPolicy, view, None).isSuccess shouldBe false
      C.currentRegistrationsC(L.direction, declarations :+ old).isSuccess shouldBe false
      C.currentRegistrationsC(L.direction, declarations :+ current).isSuccess shouldBe false
      C.currentRegistrationsC(L.direction, declarations :+ null).isSuccess shouldBe false
      C.currentRegistrationsC(crossed, declarations).isSuccess shouldBe false
      take(legacy) shouldBe declarations
      GoalPhaseCanonicalCheckConsumption.policyC(legacybasis, L.olddirection.target.canonicalOrigin.get.processPolicy,
        L.olddirection.target.canonicalOrigin.get.processPolicy, take(legacy), None).isSuccess shouldBe false
    }
    "round trip the separate publication cause and accepted earlier Step while preserving legacy bytes" in {
      Given("a classified pre-check Compile failure after a pure accepted earlier source Step, with no old later-Step source capture")
      val legacy = F.target.asJson
      When("the v11 target and v12 capture cross the public Record and strict owner codecs")
      val publictarget = R.targetC(GoalPhaseNativeMetadata.record(L.target.asJson))
      val context = C.publicationContext(L.historical)
      Then("the literal original and accepted prefix remain separate from current source and repair accounting")
      A.factValid(L.fact) shouldBe true
      R.directionValid(L.olddirection) shouldBe true
      R.targetValid(L.target) shouldBe true
      take(publictarget) shouldBe L.target
      L.target.asJson.as[R.Target] shouldBe Right(L.target)
      L.capture.asJson.as[R.Capture] shouldBe Right(L.capture)
      context.publication shouldBe L.failed
      context.testsExecuted shouldBe false
      L.failedcandidate.dependencySourceCapture shouldBe None
      L.target.canonicalOrigin.get.originalDirection shouldBe Some(L.olddirection)
      L.target.completed shouldBe L.repair.completed
      GoalPhaseRepairProgress.snapshot(L.successor) shouldBe GoalPhaseRepairProgress.snapshot(L.repair)
      legacy.hcursor.downField("canonicalOrigin").downField("historicalPublicationFailure").succeeded shouldBe false
      legacy.hcursor.downField("canonicalOrigin").downField("acceptedSourcePrefix").succeeded shouldBe false
      legacy.as[R.Target] shouldBe Right(F.target)
      F.capture.asJson.as[R.Capture] shouldBe Right(F.capture)
    }
    "reject crossed missing null stale and mixed cause or version fields" in {
      Given("the exact later-Step publication target and immutable native-shaped reservation")
      val origins = Vector(L.origin.copy(acceptedSourcePrefix = None),
        L.origin.copy(acceptedSourcePrefix = Some(L.prefix.copy(closure = ContextReference("foreign", "50")))),
        L.origin.copy(acceptedSourcePrefix = Some(L.prefix.copy(closure = ContextReference("same-session", "71")))),
        L.origin.copy(historicalPublicationFailure = Some(L.historical.copy(repair = ContextReference("same-session", "64")))),
        L.origin.copy(historicalPublicationFailure = Some(L.historical.copy(repair = ContextReference("foreign", "63")))),
        L.origin.copy(controller = L.origin.controller.copy(ordinaryRepairs = L.origin.controller.ordinaryRepairs + 1)))
      When("one exact relation, version discriminator, source binding or required field is crossed")
      val targets = origins.map(o => L.target.copy(canonicalOrigin = Some(o))) ++ Vector(
        L.target.copy(schemaVersion = R.canonicalSchema),
        L.target.copy(binding = L.binding.copy(step = L.olddirection.target.step)),
        L.target.copy(plan = L.plan.copy(identity = "foreign-plan")))
      val malformed = Vector(L.historical.asJson.mapObject(_.remove("fact")),
        L.historical.asJson.mapObject(_.add("fact", Json.Null)),
        L.historical.asJson.mapObject(_.add("authority", Json.True)))
      Then("none decodes into a usable direction or fabricated check failure")
      targets.foreach(value => R.targetValid(value) shouldBe false)
      malformed.foreach(_.as[C.HistoricalPublicationFailure].isLeft shouldBe true)
      L.target.asJson.mapObject(_.add("canonicalOrigin", L.origin.asJson.mapObject(
        _.add("historicalPublicationFailure", Json.Null)))).as[R.Target].isLeft shouldBe true
      L.capture.copy(schemaVersion = R.canonicalCaptureSchema).asJson.as[R.Capture].isLeft shouldBe true
      F.capture.copy(schemaVersion = R.canonicalSuccessorCaptureSchema).asJson.as[R.Capture].isLeft shouldBe true
    }
    "select only the effective authenticated structural source sequence for Step and Phase execution" in {
      Given("old accepted source and a later source with different current-Step fixed routes; tuples carry no native authority")
      val accepted = Vector(L.oldcapture -> Some("50"))
      val complete = accepted :+ (L.capture -> Some("80"))
      When("the structural selector proves each consumption change against the exact prior source and closure")
      val step = GoalPhaseNativeValidation.sourceConsumptionSequenceC(accepted :+ (L.capture -> None))
      val phase = GoalPhaseNativeValidation.sourceConsumptionSequenceC(complete)
      val legacy = GoalPhaseNativeValidation.sourceConsumptionSequenceC(accepted)
      val unowned = GoalPhaseNativeValidation.admittedSourceConsumptionC(Some(L.capture), None)
      Then("current execution uses the new routes while original captures and single-base behavior remain literal")
      take(step) shouldBe Some(L.consumption)
      take(phase) shouldBe Some(L.consumption)
      take(legacy) shouldBe Some(R.consumptionOf(L.oldcapture))
      take(unowned) shouldBe Some(L.consumption)
      Vector(accepted :+ (L.capture.copy(direction = F.direction) -> None),
        Vector(L.oldcapture -> Some("51"), L.capture -> None),
        Vector(L.oldcapture -> None, L.capture -> None),
        Vector(L.capture -> Some("80"), L.oldcapture -> None)).foreach(entries =>
        GoalPhaseNativeValidation.sourceConsumptionSequenceC(entries).isSuccess shouldBe false)
    }
  }
  "E1 Canonical committed source and current Plan lineage" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E1, rules:R10,R11,R12, phase:6.11") {
    "round trip distinct closed proposal target direction and capture without management file identities" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R10–R12 E1; specification-only Plan1 Direction and current Plan2 one-path append")
      When("the canonical proposal and native committed representation are encoded")
      val proposalvalid = C.proposalValid(F.proposal)
      val targetvalid = R.targetValid(F.target)
      val proposal = F.proposal.asJson.as[C.Proposal]
      val publicrecord = GoalPhaseNativeMetadata.record(F.proposal.asJson)
      val canonicalpublic = C.isProposal(publicrecord)
      val publicproposal = C.proposalC(publicrecord)
      val target = F.target.asJson.as[R.Target]
      val direction = F.direction.asJson.as[R.Direction]
      val capture = F.capture.asJson.as[R.Capture]
      val originalwire = F.target.canonicalOrigin.get.originalDirection.get.asJson
      val predecessorwire = F.original.asJson
      val guardwire = F.target.preStageGuard.asJson.noSpaces
      val stagedpaths = R.stagingPaths(F.direction, None, F.guard)
      Then("the original lineage stays literal and only the canonical guard uses native entries")
      proposalvalid shouldBe true
      targetvalid shouldBe true
      proposal shouldBe Right(F.proposal)
      canonicalpublic shouldBe true
      publicproposal.toOption shouldBe Some(F.proposal)
      target shouldBe Right(F.target)
      direction shouldBe Right(F.direction)
      capture shouldBe Right(F.capture)
      originalwire shouldBe predecessorwire
      F.target.completed shouldBe F.originalstate.completed
      F.target.completed.map(_.step) shouldBe Vector("step-0")
      F.target.ancestors.map(_.capture) shouldBe Vector(F.prefixcapture)
      guardwire should not include "sha256"
      F.target.preStageGuard.selectedFiles shouldBe empty
      F.target.binding.root should not be F.original.target.binding.root
      F.target.binding.branch should not be F.original.target.binding.branch
      F.target.binding.base should not be F.original.target.binding.base
      stagedpaths shouldBe empty
      F.publication.result.publication.request.target.dependency shouldBe None
      F.publication.result.publication.request.participant shouldBe "external-publisher"
    }
  }
  "E2 Canonical contracts fail closed" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E2, rules:R10,R11,R12, phase:6.11") {
    "reject null unknown mixed versions and crossed source lineage modes approvals or programs" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R10–R12 E2; a complete specification-only target")
      When("one required canonical source fact or contract is crossed")
      val targets = Vector(F.target.copy(schemaVersion = R.sourceSchema), F.target.copy(canonicalOrigin = None),
        F.target.copy(plan = F.original.target.plan), F.target.copy(binding = F.binding.copy(root = "/crossed")),
        F.target.copy(binding = F.binding.copy(dependency = F.binding.dependency.copy(identity = "crossed"))),
        F.target.copy(binding = F.binding.copy(dependency = F.binding.dependency.copy(repository = "crossed"))),
        F.target.copy(binding = F.binding.copy(requester = F.binding.requester.copy(workspace = "crossed"))),
        F.target.copy(binding = F.binding.copy(base = F.binding.base.copy(head = "9" * 40))),
        F.target.copy(preStageGuard = F.guard.copy(dirty = Vector(R.Dirty("?", "?", "foreign.scala", None)))),
        F.target.copy(preStageGuard = F.guard.copy(indexTree = "9" * 40)),
        F.target.copy(preStageGuard = F.guard.copy(committedInventory = Some(F.guard.committedInventory.get.copy(
          selected = F.guard.committedInventory.get.selected.updated(0, F.guard.committedInventory.get.selected.head.copy(
            entry = Some(R.CommittedObject("100755", "7" * 40)))))))),
        F.target.copy(binding = F.binding.copy(paths = F.binding.paths :+ "unapproved.scala")),
        F.target.copy(canonicalOrigin = Some(F.origin.copy(approvals = Vector.empty))),
        F.target.copy(canonicalOrigin = Some(F.origin.copy(processPolicy = "{}"))),
        F.target.copy(canonicalOrigin = Some(F.origin.copy(controller = F.origin.controller.copy(
          phaseRecordingPaths = Vector("active-recording.md"))))),
        F.target.copy(canonicalOrigin = Some(F.origin.copy(controller = F.origin.controller.copy(
          candidateParent = Some(F.target.primaryBase))))),
        F.target.copy(proposal = F.source.copy(consumption = F.consumption.copy(programs =
          F.consumption.programs.updated(0, F.consumption.programs.head.copy(program = "arbitrary"))))))
      Then("none can become a canonical Direction")
      targets.foreach(t => withClue(t.toString)(R.targetValid(t) shouldBe false))
      Vector(F.target.asJson.mapObject(_.add("canonicalOrigin", Json.Null)),
        F.target.asJson.mapObject(_.add("authority", Json.True)),
        F.target.asJson.mapObject(_.add("schemaVersion", R.publishedSchema.asJson))).foreach(_.as[R.Target].isLeft shouldBe true)
      F.guard.asJson.mapObject(_.add("committedInventory", Json.Null)).as[R.Guard].isLeft shouldBe true
      F.guard.asJson.mapObject(_.add("digest", Json.fromString("invented"))).as[R.Guard].isLeft shouldBe true
      R.captureValid(F.capture.copy(stagedPaths = F.binding.paths)) shouldBe false
      R.captureValid(F.capture.copy(schemaVersion = R.sourceCaptureSchema)) shouldBe false
    }
  }
  "E3 Pending worker lifecycle and retained repair budget" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E3, rules:R10,R13, phase:6.11") {
    "require explicit ended-worker and unknown-effects assertions while preserving the reserved repair" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R10,R13 E3; an actual-shaped unclaimed Repair request, not proof of nonexecution")
      val request = DependencyValidationSpecificationFixture.request.copy(kind = "RepairStep", selectedPlan = F.plan,
        generation = F.controller.generation, completed = F.controller.completed, repairDirective = F.controller.repairDirective,
        repairProgress = Some(GoalPhaseRepairProgress.snapshot(F.controller)))
      val pending = C.Pending(ContextReference("specification-original-repair", "30"), "1", request)
      val proposal = F.proposal.copy(workerLifecycle = Some(C.WorkerLifecycle(true, true)))
      val target = F.target.copy(canonicalOrigin = Some(F.origin.copy(pending = Some(pending), selection = proposal)))
      When("the trusted exact Human Direction authorizes source succession")
      val next = take(F.controller.adoptCanonicalDependencySourceC(F.direction.directive))
      Then("one generation changes, counters and reservations stay literal and ordinary work remains due")
      R.targetValid(target) shouldBe true
      C.choicesFor(target) shouldBe Vector(C.pendingChoice, "Defer")
      pending.asJson.as[C.Pending] shouldBe Right(pending)
      pending.asJson.mapObject(_.add("status", "CLAIMED".asJson)).as[C.Pending].isLeft shouldBe true
      pending.asJson.mapObject(_.add("claimId", "live-worker".asJson)).as[C.Pending].isLeft shouldBe true
      C.proposalValid(proposal.copy(workerLifecycle = Some(C.WorkerLifecycle(false, true)))) shouldBe false
      C.proposalValid(proposal.copy(workerLifecycle = Some(C.WorkerLifecycle(true, false)))) shouldBe false
      R.targetValid(target.copy(canonicalOrigin = Some(target.canonicalOrigin.get.copy(selection = F.proposal)))) shouldBe false
      next.generation shouldBe F.controller.generation + 1
      next.stage shouldBe F.controller.stage
      GoalPhaseRepairProgress.snapshot(next) shouldBe GoalPhaseRepairProgress.snapshot(F.controller)
      next.pendingRepair shouldBe F.controller.pendingRepair
      next.repairObservations shouldBe F.controller.repairObservations
      next.repairDirective shouldBe F.controller.repairDirective
      next.plan shouldBe F.controller.plan
      next.completed shouldBe F.controller.completed
      next.next.asInstanceOf[O.Semantic].key.kind shouldBe O.WorkKind.RepairStep
      F.inspected.adoptCanonicalDependencySourceC(F.direction.directive).isSuccess shouldBe false
    }
  }
  "E4 Exact historical failed-check guidance" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E4, rules:R12,R13, phase:6.11") {
    "retain admitted terminal failure references and reject incomplete crossed or active projections" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R12,R13 E4; specification-only terminal previous check failure")
      val check = GoalPhaseNativeValidation.Check("primary-test", 1, WorkflowSbtValidation.Kind.Test)
      val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1),
        "SPECIFICATION-ONLY actual-shaped failure", "", Some(WorkflowSbtValidation.Facts(
          WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Outcome.Failed, None, None)))
      val validation = GoalPhaseNativeValidation.Payload("20", F.target.step, F.inspected.candidate.get,
        Vector(check), Vector(receipt), Some("repair-required"))
      val context = take(GoalPhaseNativeWork.checkFailureContextC(Vector("screen.scala"), "specification-only diff", validation))
      val failure = C.HistoricalFailure(ContextReference(F.target.sessionId, "24"), ContextReference(F.target.sessionId, "28"), context)
      val target = F.target.copy(canonicalOrigin = Some(F.origin.copy(historicalFailure = Some(failure))))
      val crossed = Vector(failure.copy(validation = failure.validation.copy(identity = "crossed-session")),
        failure.copy(validation = failure.validation.copy(revision = "24")),
        failure.copy(context = context.copy(validation = validation.copy(outcome = None))),
        failure.copy(context = context.copy(validation = validation.copy(outcome = Some("passed")))))
      val future = target.copy(canonicalOrigin = Some(target.canonicalOrigin.get.copy(historicalFailure =
        Some(failure.copy(validation = failure.validation.copy(revision = "31"))))))
      val active = target.asJson.hcursor.downField("canonicalOrigin").focus.get.mapObject(_.add("activeCheck", Json.True))
      When("the closed canonical origin records only this prior native terminal context")
      val failurevalid = C.failureValid(failure)
      val decoded = failure.asJson.as[C.HistoricalFailure]
      val targetvalid = R.targetValid(target)
      val crossedvalid = crossed.map(C.failureValid)
      val futurevalid = R.targetValid(future)
      val activeorigin = active.as[C.Origin]
      Then("the failure is retained as guidance without qualifying the new candidate")
      failurevalid shouldBe true
      decoded shouldBe Right(failure)
      targetvalid shouldBe true
      crossedvalid.foreach(_ shouldBe false)
      futurevalid shouldBe false
      activeorigin.isLeft shouldBe true
    }
  }
  "E5 Independent canonical evidence references" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E5, rules:R10,R12, phase:6.11") {
    "require direction recollection artifact and adopted delivery at the real evidence time" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R10,R12 E5; exact specification-only description and Human answer")
      import org.simplemodeling.textus.smworkflow.value as V
      val reference = V.WorkflowArtifactReference(F.direction.directive.identity, F.direction.directive.revision)
      val description = V.GoalPhaseDependencySourceRevisionDescriptionResult(F.target.sessionId, "direction-required", R.message,
        F.origin.componentInstance, R.targetRecord(F.target), R.choicesFor(F.target), R.adoptionOperation)
      val input = V.GoalPhaseDependencySourceRevisionAdoptionInput(F.target.sessionId, description.target, C.choice, F.direction.rationale, reference)
      val references = Vector(reference, V.WorkflowArtifactReference(F.publication.recollectionReference.identity, F.publication.recollectionReference.revision),
        V.WorkflowArtifactReference(F.publication.artifact.identity, F.publication.artifact.revision),
        V.WorkflowArtifactReference(F.proposal.adoptedDelivery.identity, F.proposal.adoptedDelivery.revision))
      def _prepare_(values: Vector[V.WorkflowArtifactReference], at: String) =
        org.simplemodeling.textus.smworkflow.preparation.NativeDependencySourceRevisionPreparation.prepareC(description, input, reference,
          V.WorkflowExecutionEvidence(values, Some("participant"), None, None), "participant", "specification-only-host", java.time.Instant.parse(at))
      When("the passive evidence preparation receives the exact complete references")
      val prepared = _prepare_(references, "2026-11-08T00:00:00Z")
      val missing = references.indices.map(i => _prepare_(references.patch(i, Nil, 1), "2026-11-08T00:00:00Z"))
      val premature = _prepare_(references, "2026-11-06T00:00:00Z")
      Then("each required reference and the publication observation time remain independently checked")
      prepared.isSuccess shouldBe true
      missing.foreach(_.isSuccess shouldBe false)
      premature.isSuccess shouldBe false
    }
  }
  "E6 Accepted prefix preservation in the native pure continuation" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E6, rules:R13, phase:6.11") {
    "keep completed commits reviews original base and current repair accounting literal" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R13 E6; a pure two-Step native controller with a genuinely closed first Step")
      val plan = F.original.target.plan.copy(steps = F.original.target.plan.steps :+
        F.original.target.plan.steps.head.copy(identity = "step-2"))
      val initial = take(O.startC(plan, F.target.primaryBase))
      val implemented = take(initial.acceptC(O.SemanticCompleted(initial.next.asInstanceOf[O.Semantic].key, "specification-only first result")))
      val candidate = O.Snapshot(initial.base.head, "8" * 40)
      val inspected = take(implemented.acceptC(O.CandidateObserved(candidate)))
      val checked = take(inspected.acceptC(O.ChecksObserved(candidate, Vector("primary-test"), "specification-first-checks", true)))
      val reviewed = take(checked.acceptC(O.ReviewAdmitted(checked.next.asInstanceOf[O.Semantic].key, candidate,
        "specification-first-checks", "specification-first-review", O.ReviewOutcome.Accept)))
      val intent = take(reviewed.acceptC(O.ClosureIntentSaved(candidate, "specification-first-closure")))
      val current = take(intent.acceptC(O.StepCommitObserved("specification-first-closure", O.Commit("9" * 40, candidate.head, candidate.tree))))
      When("the native owner admits one canonical source generation for the next semantic stage")
      val next = take(current.adoptCanonicalDependencySourceC(F.direction.directive))
      Then("accepted prefix and real repair accounting remain untouched")
      next.completed shouldBe current.completed
      next.completed.map(_.step) shouldBe Vector("step-0")
      next.base shouldBe initial.base
      next.plan shouldBe current.plan
      next.generation shouldBe current.generation + 1
      GoalPhaseRepairProgress.snapshot(next) shouldBe GoalPhaseRepairProgress.snapshot(current)
    }
  }
  "E7 Committed inventory structural validity without application count limits" must afterWord(
    "in spec:goal-phase-dependency-source-revision, example:E7, rules:R11, phase:6.11") {
    "accept selected and excluded inventories above128 while rejecting duplicate crossed and unsafe paths" in {
      Given("docs/spec/goal-phase-dependency-source-revision.md R11 E7; specification-only native-shaped entries establish no Git observation or authority")
      val selected = Vector.tabulate(129)(index => R.CommittedEntry("src/main/scala/Unit" + index + ".scala",
        Some(R.CommittedObject(if (index % 2 == 0) "100644" else "100755", "7" * 40))))
      val excluded = Vector.tabulate(130)(index => R.CommittedEntry("docs/noninput/Unit" + index + ".md", None))
      val inventory = R.CommittedInventory(selected, excluded)
      val guard = F.guard.copy(committedInventory = Some(inventory))
      val invalid = Vector(inventory.copy(selected = selected :+ selected.head),
        inventory.copy(excluded = excluded :+ excluded.head),
        inventory.copy(excluded = excluded :+ selected.head),
        inventory.copy(selected = selected.updated(0, selected.head.copy(path = "../outside.scala"))),
        inventory.copy(excluded = excluded.updated(0, excluded.head.copy(path = "/outside.md"))))
      val malformed = Vector(inventory.asJson.mapObject(_.add("selected", Json.Null)),
        inventory.asJson.mapObject(_.add("excluded", Json.Null)),
        inventory.asJson.mapObject(_.remove("selected")), inventory.asJson.mapObject(_.remove("excluded")),
        inventory.asJson.mapObject(_.add("authority", Json.True)), inventory.copy(selected = Vector.empty).asJson,
        inventory.copy(selected = selected.updated(0, selected.head.copy(entry = Some(R.CommittedObject("120000", "7" * 40))))).asJson,
        inventory.copy(selected = selected.updated(0, selected.head.copy(entry = Some(R.CommittedObject("100644", "invalid-blob"))))).asJson)
      When("the complete inventories pass through the canonical structural validator and real inventory and Guard wire codecs")
      val canonicalvalid = C.guardValid(guard)
      val guardvalid = R.guardValid(guard)
      val decodedinventory = inventory.asJson.as[R.CommittedInventory]
      val decodedguard = guard.asJson.as[R.Guard]
      val invalidshapes = invalid.map(value => C.guardValid(guard.copy(committedInventory = Some(value))))
      val invalidinventories = invalid.map(_.asJson.as[R.CommittedInventory])
      val invalidguards = invalid.map(value => guard.copy(committedInventory = Some(value)).asJson.as[R.Guard])
      val malformedinventories = malformed.map(_.as[R.CommittedInventory])
      Then("inventory counts add no application refusal while uniqueness literal path safety and exact wire fields remain mandatory")
      canonicalvalid shouldBe true
      guardvalid shouldBe true
      decodedinventory shouldBe Right(inventory)
      decodedguard shouldBe Right(guard)
      invalidshapes.foreach(_ shouldBe false)
      invalidinventories.foreach(_.isLeft shouldBe true)
      invalidguards.foreach(_.isLeft shouldBe true)
      malformedinventories.foreach(_.isLeft shouldBe true)
    }
  }
}
