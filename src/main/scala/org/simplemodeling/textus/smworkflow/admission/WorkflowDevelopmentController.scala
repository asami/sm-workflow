/**
 * @since   Dec. 14, 2026
 * @version Dec. 31, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence

/** Shared policy decisions only. Workflow owners retain their state and effects. */
private[smworkflow] object WorkflowDevelopmentController {
  final case class Candidate(head: String, tree: String)
  enum Stage { case Validation, Review }
  enum ValidationVerdict { case Passed, Failed, Incomplete }
  enum ReviewVerdict { case Accept, Repair, Human, Followup }
  enum Next { case Review, Accept, Repair, Decision, Followup }
  enum WorkKind { case Implement, Repair }
  final case class WorkEntry(kind: WorkKind, scope: String, allowedPaths: Vector[String],
    selectedPaths: Vector[String], checks: Vector[String], candidate: Option[Candidate], reviewRequired: Boolean)
  final case class ValidationReceipt(candidate: Candidate, reference: String, verdict: ValidationVerdict)
  final case class ReviewFinding(candidate: Candidate, validation: String, reference: String, verdict: ReviewVerdict)

  private def text(value: String): Boolean = value != null && value.trim.nonEmpty &&
    !value.exists(c => c == '\u0000' || c == '\r' || c == '\n')
  private def valid(candidate: Candidate): Boolean = candidate != null && text(candidate.head) && text(candidate.tree)

  /** Owner-authenticated work starts against one explicit scope. The returned
    * value grants no file or process capability and cannot change owner policy. */
  def workEntryC(entry: WorkEntry): Consequence[WorkEntry] = {
    def path(value: String): Boolean = text(value) && !value.startsWith("/") &&
      !value.split('/').exists(p => p.isEmpty || p == "." || p == ".." || p == ".git")
    if (entry == null || entry.kind == null || !text(entry.scope) || entry.allowedPaths == null ||
        entry.selectedPaths == null || entry.checks == null || entry.candidate == null ||
        !entry.allowedPaths.forall(path) || !entry.selectedPaths.forall(path) ||
        !entry.checks.forall(text) || !entry.candidate.forall(valid) ||
        !entry.selectedPaths.forall(selected => entry.allowedPaths.exists(owner =>
          selected == owner || selected.startsWith(owner + "/"))))
      Consequence.stateConflict("Development work crosses its admitted scope, candidate or checks")
    else Consequence.success(entry)
  }

  /** Owners authenticate their receipts and candidates before calling this
    * policy. A mismatched binding is never a transition or effect authority. */
  def validationC(stage: Stage, current: Candidate, receipt: ValidationReceipt): Consequence[Next] =
    if (stage != Stage.Validation || !valid(current) || receipt == null || receipt.candidate != current ||
        !text(receipt.reference) || receipt.verdict == null)
      Consequence.stateConflict("Validation crosses its current candidate or receipt")
    else Consequence.success(receipt.verdict match {
      case ValidationVerdict.Passed => Next.Review
      case ValidationVerdict.Failed => Next.Repair
      case ValidationVerdict.Incomplete => Next.Decision
    })

  def reviewC(stage: Stage, current: Candidate, validation: String, finding: ReviewFinding): Consequence[Next] =
    if (stage != Stage.Review || !valid(current) || !text(validation) || finding == null ||
        finding.candidate != current || finding.validation != validation || !text(finding.reference) || finding.verdict == null)
      Consequence.stateConflict("Review crosses its current candidate or validation")
    else Consequence.success(finding.verdict match {
      case ReviewVerdict.Accept => Next.Accept
      case ReviewVerdict.Repair => Next.Repair
      case ReviewVerdict.Human => Next.Decision
      case ReviewVerdict.Followup => Next.Followup
    })

  /** A projection of owner-authenticated retained evidence, not a persisted issue
    * store. Only an owner-provided identity can identify a finding. */
  final case class FindingKey(owner: String, namespace: String, identity: String)
  final case class OccurrenceKey(source: String, revision: String, findingRef: String,
    check: Option[String], attempt: Option[String])
  final case class CheckDependencyExecution(check: String, attempt: Int, workspace: String, operation: String)
  /** Check applicability is not a per-finding criterion or dependency binding. */
  final case class CheckProvenance(requiredCriteria: Vector[String], dependency: Option[String],
    executions: Vector[CheckDependencyExecution], diagnosticLocator: Option[String])
  final case class FindingEvidence(key: Option[FindingKey], occurrence: OccurrenceKey,
    candidate: Option[Candidate], planRevision: Option[String], severity: Option[String],
    sourceRefs: Vector[String], criteria: Vector[String], dependencies: Vector[FindingKey],
    checkProvenance: Option[CheckProvenance] = None)
  final case class FindingOccurrence(key: OccurrenceKey, variants: Vector[FindingEvidence], incomplete: Boolean,
    conflictingIdentities: Vector[FindingKey] = Vector.empty)
  final case class InventoryFinding(key: FindingKey, occurrences: Vector[FindingOccurrence])
  final case class FindingInventory(findings: Vector[InventoryFinding], unidentified: Vector[FindingOccurrence],
    missingDependencies: Vector[FindingKey], cyclicDependencies: Vector[FindingKey],
    reachableDependencies: Vector[(FindingKey, Vector[FindingKey])])

  private def findingKeySort(k: FindingKey): (String, String, String) = (k.owner, k.namespace, k.identity)
  private def occurrenceSort(k: OccurrenceKey): (String, String, String, Int, String, Int, String) =
    (k.source, k.revision, k.findingRef, if (k.check.isDefined) 1 else 0, k.check.getOrElse(""),
      if (k.attempt.isDefined) 1 else 0, k.attempt.getOrElse(""))
  private def validFindingKey(k: FindingKey): Boolean = k != null && text(k.owner) && text(k.namespace) && text(k.identity)

  /** Exact replay coalesces; conflicting observations of the same occurrence
    * remain visible. No message, severity or check is used to infer identity. */
  def findingInventory(evidence: Vector[FindingEvidence]): FindingInventory = {
    def normalize(e: FindingEvidence): FindingEvidence = e.copy(
      sourceRefs = e.sourceRefs.distinct.sorted, criteria = e.criteria.distinct.sorted,
      dependencies = e.dependencies.distinct.sortBy(findingKeySort))
    def variantSort(e: FindingEvidence): String = {
      def part(s: String): String = s.length.toString + ":" + s
      def sequence(values: Vector[String]): String = values.size.toString + ":" + values.map(part).mkString
      def optional(value: Option[String]): Vector[String] = Vector(if (value.isDefined) "1" else "0", value.getOrElse(""))
      val scalars = optional(e.key.map(_.owner)) ++ optional(e.key.map(_.namespace)) ++
        optional(e.key.map(_.identity)) ++ optional(e.candidate.map(_.head)) ++ optional(e.candidate.map(_.tree)) ++
        optional(e.planRevision) ++ optional(e.severity)
      sequence(scalars) + sequence(e.sourceRefs) + sequence(e.criteria) +
        sequence(e.dependencies.flatMap(k => Vector(k.owner, k.namespace, k.identity))) +
        sequence(e.checkProvenance.toVector.flatMap(p =>
          Vector("check-provenance") ++ p.requiredCriteria ++ Vector("dependency") ++ optional(p.dependency) ++
            p.executions.flatMap(x => Vector(x.check, x.attempt.toString, x.workspace, x.operation)) ++
            Vector("diagnostic") ++ optional(p.diagnosticLocator)))
    }
    val (identified, unidentified) = evidence.partition(e => e.key.exists(validFindingKey))
    val attributions = identified.groupBy(e => (e.key.get.owner, e.key.get.namespace, e.occurrence))
      .map { case (scope, values) => scope -> values.flatMap(_.key).distinct.sortBy(findingKeySort) }
    def occurrences(es: Vector[FindingEvidence]): Vector[FindingOccurrence] =
      es.groupBy(_.occurrence).toVector.sortBy(x => occurrenceSort(x._1)).map { case (key, values) =>
        val variants = values.map(normalize).distinct.sortBy(variantSort)
        val conflicts = values.flatMap(_.key.filter(validFindingKey)).flatMap { id =>
          attributions.getOrElse((id.owner, id.namespace, key), Vector.empty)
        }.distinct.sortBy(findingKeySort)
        val conflictingIdentities = if (conflicts.size > 1) conflicts else Vector.empty
        FindingOccurrence(key, variants, conflictingIdentities.nonEmpty || variants.size > 1 || variants.exists(e =>
          e.severity.forall(s => !text(s)) || e.candidate.forall(c => !valid(c)) ||
          e.planRevision.forall(s => !text(s)) || e.sourceRefs.isEmpty || !e.sourceRefs.forall(text) ||
          !text(key.source) || !text(key.revision) || !text(key.findingRef) ||
          !key.check.forall(text) || !key.attempt.forall(text) || !e.dependencies.forall(validFindingKey)),
          conflictingIdentities)
      }
    val findings = identified.groupBy(_.key.get).toVector.sortBy(x => findingKeySort(x._1)).map {
      case (key, values) => InventoryFinding(key, occurrences(values))
    }
    val known = findings.map(_.key).toSet
    val edges = findings.map(f => f.key -> f.occurrences.flatMap(_.variants.flatMap(_.dependencies)).distinct).toMap
    val missing = edges.values.flatten.filterNot(known).toVector.distinct.sortBy(findingKeySort)
    def reaches(start: FindingKey, current: FindingKey, visited: Set[FindingKey]): Boolean =
      edges.getOrElse(current, Vector.empty).exists { next =>
        next == start || (!visited(next) && known(next) && reaches(start, next, visited + next))
      }
    val cycles = findings.map(_.key).filter(k => reaches(k, k, Set(k))).sortBy(findingKeySort)
    def reachable(current: FindingKey, visited: Set[FindingKey]): Set[FindingKey] =
      edges.getOrElse(current, Vector.empty).foldLeft(visited) { (seen, next) =>
        if (seen(next)) seen else if (known(next)) reachable(next, seen + next) else seen + next
      }
    val closure = findings.map(_.key).map(k => k -> (reachable(k, Set(k)) - k).toVector.sortBy(findingKeySort))
    FindingInventory(findings, occurrences(unidentified), missing, cycles, closure)
  }

  /** A proposal is advisory: the owner still authenticates evidence and owns closure. */
  enum Disposition { case CURRENT, HYGIENE, FUTURE_ENHANCEMENT, STABILIZATION, UNDECIDED }
  enum GroundKind { case Correctness, Security, UsageContract, RequiredFailure, Maintenance, Enhancement, Stabilization }
  final case class Ground(key: FindingKey, occurrence: OccurrenceKey, candidate: Candidate,
    planRevision: String, sourceRef: String, kind: GroundKind, owner: Option[String] = None)
  final case class RequiredObservation(identity: String, status: String, reference: Option[String], scope: String = "condition")
  final case class MissingEdge(from: FindingKey, to: FindingKey)
  final case class Proposal(key: FindingKey, disposition: Disposition, rationale: Vector[String],
    risk: String, confidence: String, sourceRefs: Vector[String], prerequisites: Vector[FindingKey],
    blockers: Vector[FindingKey], requiredBy: Vector[FindingKey], owner: Option[String], approved: Boolean = false)
  final case class Assessment(proposals: Vector[Proposal], missingEdges: Vector[MissingEdge],
    requiredChecks: Vector[RequiredObservation], unidentified: Vector[FindingOccurrence],
    decisionReasons: Vector[String], usage: Option[String] = None, disputedEdges: Vector[MissingEdge] = Vector.empty,
    missingActiveOccurrences: Vector[OccurrenceKey] = Vector.empty,
    evidenceIncomplete: Boolean = true)

  /** Classifies only acceptance coverage. The owner must first authenticate the
    * issued action, candidate, participant and evidence; this never grants an
    * effect or substitutes for its independent repair or closure gate. */
  enum DecisionCoverage { case Covered, EvidenceGap, BoundaryChange }
  def assessDecisionCoverage(expected: Option[GoalPhaseAcceptanceBoundary.Effective],
    observed: Option[GoalPhaseAcceptanceBoundary.Effective], kind: String,
    report: Option[GoalPhaseAcceptanceBoundary.Report]): DecisionCoverage = {
    if (expected == null || observed == null || report == null) DecisionCoverage.EvidenceGap
    else if (expected != observed) DecisionCoverage.BoundaryChange
    else if (GoalPhaseAcceptanceBoundary.repairCoverage(observed, kind, report) ==
        GoalPhaseAcceptanceBoundary.RepairCoverage.Covered) DecisionCoverage.Covered
    else DecisionCoverage.EvidenceGap
  }

  /** Only occurrences explicitly selected by an owner for this candidate are active.
    * Historical variants stay in the inventory and do not create current edges. */
  def assessFindings(inventory: FindingInventory, candidate: Candidate, planRevision: String,
    active: Set[OccurrenceKey], grounds: Vector[Ground], required: Vector[RequiredObservation]): Assessment = {
    val activeOccurrences = inventory.findings.map { f =>
      f.key -> f.occurrences.filter(o => active(o.key))
    }.toMap
    def matching(e: FindingEvidence): Boolean = valid(candidate) && text(planRevision) &&
      e.candidate.contains(candidate) && e.planRevision.contains(planRevision)
    val selected = activeOccurrences.map { case (k, os) => k -> os.flatMap(_.variants.filter(matching)) }
    def established(o: FindingOccurrence): Set[FindingKey] = {
      val matchingVariants = o.variants.filter(matching)
      if (matchingVariants.isEmpty || o.conflictingIdentities.nonEmpty || o.variants.exists(e => !matching(e))) Set.empty
      else matchingVariants.map(_.dependencies.toSet).reduce(_ intersect _)
    }
    val edges = activeOccurrences.map { case (k, os) =>
      k -> os.flatMap(o => established(o)).distinct.sortBy(findingKeySort)
    }
    val disputed = activeOccurrences.toVector.flatMap { case (from, os) =>
      os.flatMap { o =>
        val possible = o.variants.filter(matching).flatMap(_.dependencies).toSet
        (possible -- established(o)).toVector.map(to => MissingEdge(from, to))
      }
    }.distinct.sortBy(e => (findingKeySort(e.from), findingKeySort(e.to)))
    val activeKeys = selected.collect { case (k, es) if es.nonEmpty => k }.toSet
    val missing = edges.toVector.flatMap { case (from, targets) =>
      targets.filterNot(activeKeys).map(to => MissingEdge(from, to))
    }.distinct.sortBy(e => (findingKeySort(e.from), findingKeySort(e.to)))
    def reachable(start: FindingKey): Set[FindingKey] = {
      def loop(todo: List[FindingKey], seen: Set[FindingKey]): Set[FindingKey] = todo match {
        case Nil => seen
        case head :: tail if seen(head) => loop(tail, seen)
        case head :: tail => loop(edges.getOrElse(head, Vector.empty).filter(activeKeys).toList ::: tail, seen + head)
      }
      loop(List(start), Set.empty)
    }
    val closures = activeKeys.map(k => k -> reachable(k)).toMap
    val validGrounds = grounds.filter { g =>
      g != null && active(g.occurrence) && g.candidate == candidate && g.planRevision == planRevision &&
        text(g.sourceRef) && g.kind != null && selected.getOrElse(g.key, Vector.empty).exists(e =>
          e.occurrence == g.occurrence && e.sourceRefs.contains(g.sourceRef))
    }
    val mandatoryKinds = Set(GroundKind.Correctness, GroundKind.Security, GroundKind.UsageContract, GroundKind.RequiredFailure)
    val seeds = validGrounds.filter(g => mandatoryKinds(g.kind)).map(_.key).distinct.sortBy(findingKeySort)
    val currentBy = activeKeys.toVector.map(k => k -> seeds.filter(seed => closures(seed)(k))).toMap
    val assessed = inventory.findings.filter(f => activeOccurrences(f.key).nonEmpty).map { f =>
      val os = activeOccurrences(f.key)
      val es = selected(f.key)
      val gs = validGrounds.filter(_.key == f.key)
      val reach = if (activeKeys(f.key)) closures(f.key) else Set.empty[FindingKey]
      val missingTargets = missing.filter(e => reach(e.from)).map(_.to).distinct.sortBy(findingKeySort)
      def incomplete(k: FindingKey): Boolean = {
        val occurrences = activeOccurrences(k)
        occurrences.isEmpty || selected(k).isEmpty || occurrences.exists(o =>
          o.incomplete || o.variants.exists(e => !matching(e)))
      }
      val unresolvedPrerequisite = reach.exists { k =>
        k != f.key && currentBy.getOrElse(k, Vector.empty).isEmpty &&
          validGrounds.filter(_.key == k).map(_.kind).distinct.size != 1
      }
      val uncertain = os.isEmpty || es.isEmpty || missingTargets.nonEmpty ||
        reach.exists(incomplete) || unresolvedPrerequisite || disputed.exists(e => reach(e.from))
      val cyclic = reach.exists(k => edges.getOrElse(k, Vector.empty).contains(k) ||
        edges.getOrElse(k, Vector.empty).exists(n => activeKeys(n) && closures(n)(k)))
      val requiredBy = currentBy.getOrElse(f.key, Vector.empty)
      val optional = gs.map(_.kind).filterNot(mandatoryKinds).distinct
      val disposition = if (requiredBy.nonEmpty) Disposition.CURRENT
        else if (uncertain || cyclic || optional.size != 1) Disposition.UNDECIDED
        else optional.head match {
          case GroundKind.Maintenance => Disposition.HYGIENE
          case GroundKind.Enhancement => Disposition.FUTURE_ENHANCEMENT
          case GroundKind.Stabilization => Disposition.STABILIZATION
          case _ => Disposition.UNDECIDED
        }
      val reasons = Vector(
        Option.when(requiredBy.nonEmpty)("required obligation or established prerequisite"),
        Option.when(uncertain)("incomplete, stale, conflicting or missing prerequisite evidence"),
        Option.when(cyclic && requiredBy.isEmpty)("unanchored dependency cycle"),
        Option.when(requiredBy.isEmpty && optional.size != 1)("optional ground absent or conflicting"),
        Option.when(requiredBy.isEmpty && optional.size == 1 && !uncertain && !cyclic)("owner-supplied " + optional.head.toString + " ground")
      ).flatten
      val owners = gs.flatMap(_.owner).filter(text).distinct.sorted
      (Proposal(f.key, disposition, reasons, if (disposition == Disposition.UNDECIDED || uncertain) "unresolved" else "assessed",
        if (uncertain || disposition == Disposition.UNDECIDED) "uncertain" else "evidenced",
        es.flatMap(_.sourceRefs).distinct.sorted, (reach - f.key).toVector.sortBy(findingKeySort),
        missingTargets, requiredBy, Option.when(owners.size == 1)(owners.head)), uncertain || cyclic)
    }
    val proposals = assessed.map(_._1)
    val checks = required.map { value =>
      if (value.reference.exists(text) && Set("satisfied", "unsatisfied", "not-evaluated")(value.status)) value
      else value.copy(status = "not-evaluated", reference = None)
    }.distinct.sortBy(x => (x.scope, x.identity, x.status, x.reference.getOrElse("")))
    val unidentified = inventory.unidentified.filter(o => active(o.key))
    val knownOccurrences = inventory.findings.flatMap(_.occurrences.map(_.key)).toSet ++
      inventory.unidentified.map(_.key)
    val missingActiveOccurrences = (active -- knownOccurrences).toVector.sortBy(occurrenceSort)
    val reasons = Vector(
      Option.when(!valid(candidate) || !text(planRevision))("candidate or plan binding unavailable"),
      Option.when(unidentified.nonEmpty)("active finding identity unavailable"),
      Option.when(missingActiveOccurrences.nonEmpty)("active occurrence evidence unavailable"),
      Option.when(checks.exists(_.status != "satisfied"))("required check failed or unevaluated"),
      Option.when(proposals.exists(_.disposition == Disposition.UNDECIDED))("finding disposition requires decision"),
      Option.when(missing.nonEmpty)("prerequisite evidence missing"),
      Option.when(disputed.nonEmpty)("prerequisite edges disputed")
    ).flatten
    Assessment(proposals, missing, checks, unidentified, reasons, disputedEdges = disputed,
      missingActiveOccurrences = missingActiveOccurrences,
      evidenceIncomplete = !valid(candidate) || !text(planRevision) || assessed.exists(_._2))
  }

  /** Assessment context is advisory and never changes the owner's admission or verdict. */
  final case class ContextBinding(candidate: Candidate, component: String, owner: String, session: String,
    plan: String, step: String, request: String, continuation: String, assessment: String,
    sequence: String, trigger: String, scope: String, evidenceRevision: String,
    checksReceipt: String = "", allowedChecks: Vector[String] = Vector.empty)
  enum ContextAvailability { case Supplied, Available, Unavailable }
  final case class ContextItem(id: String, criterion: String, reference: String, contentDigest: String,
    required: Boolean, availability: ContextAvailability, content: Option[String])
  final case class ContextLimits(inputBytes: Long, outputBytes: Long, inputTokens: Long, outputTokens: Long,
    turns: Int, totalBytes: Long, totalTokens: Long, maxCostMicros: Long)
  /** Unknown usage is kept unknown; reserved capacity is not released speculatively. */
  final case class ContextUsage(fetchedBytes: Long, preparedBytes: Long, estimatedInputTokens: Long,
    reservedInputTokens: Long, sentBytes: Option[Long],
    returnedBytes: Option[Long], inputTokens: Option[Long], outputTokens: Option[Long], costMicros: Option[Long],
    reservedOutputBytes: Long, reservedOutputTokens: Long, reservedCostMicros: Long)
  final case class ContextTurn(id: String, predecessor: String, requested: Vector[String],
    supplied: Vector[ContextItem], fetchedBytes: Long, sentBytes: Option[Long], returnedBytes: Option[Long],
    inputTokens: Option[Long], outputTokens: Option[Long], costMicros: Option[Long],
    reserveOutputBytes: Long, reserveOutputTokens: Long, reserveCostMicros: Long)
  final case class ContextTransition(turn: ContextTurn, digest: String)
  final case class ContextState(binding: ContextBinding, manifest: Vector[ContextItem], encoded: String,
    digest: String, limits: ContextLimits, usage: ContextUsage, transitions: Vector[ContextTransition],
    instructions: String = "")
  enum ContextDecision { case Ready, Requesting, Refused }
  final case class ContextResult(decision: ContextDecision, state: Option[ContextState], reason: String,
    unresolved: Vector[String])

  /** A routing recommendation only: it neither changes dispositions nor admits
    * an assessment, repair, or owner decision. The owner authenticates the
    * supplied assessment and binding before calling this policy. */
  enum AssessmentRoute { case Deterministic, Advisory, DecisionNeeded }
  final case class AssessmentRouting(route: AssessmentRoute, reason: String,
    obligations: Vector[RequiredObservation], proposals: Vector[Proposal])

  /** The opportunity deliberately excludes the examined candidate and provider:
    * neither a new candidate nor a new route creates another opportunity. */
  final case class DivergenceOpportunity(owner: String, session: String, sequence: String, trigger: String)
  final case class DivergenceAuthority(terminal: Boolean, competingTakeOver: Boolean,
    unresolvedEffect: Boolean, remainingRepairs: Int, scopeApproved: Boolean, alreadyAssessed: Boolean)
  def divergenceEligible(opportunity: DivergenceOpportunity, control: GoalPhaseRuntimeRepairControl.Context,
    authority: DivergenceAuthority): Either[String, DivergenceOpportunity] = {
    if (opportunity == null || !Vector(opportunity.owner, opportunity.session, opportunity.sequence,
        opportunity.trigger).forall(text) || control == null || authority == null)
      Left("opportunity or authority unavailable")
    else if (control.trend.isEmpty)
      Left("comparable divergence evidence unavailable")
    else if (authority.terminal || authority.competingTakeOver || authority.unresolvedEffect ||
        authority.remainingRepairs <= 0 || !authority.scopeApproved || authority.alreadyAssessed)
      Left("owner authority or opportunity unavailable")
    else Right(opportunity)
  }

  def assessmentRouting(assessment: Assessment, binding: ContextBinding, context: ContextResult,
    ambiguityJustification: Option[String]): AssessmentRouting = {
    val checks = Option(assessment).map(_.requiredChecks).getOrElse(Vector.empty)
    val proposals = Option(assessment).map(_.proposals).getOrElse(Vector.empty)
    def result(route: AssessmentRoute, reason: String) = AssessmentRouting(route, reason, checks, proposals)
    if (assessment == null || ambiguityJustification == null)
      result(AssessmentRoute.DecisionNeeded, "assessment unavailable")
    else if (assessment.unidentified.nonEmpty || assessment.missingActiveOccurrences.nonEmpty ||
        assessment.missingEdges.nonEmpty || assessment.disputedEdges.nonEmpty || assessment.evidenceIncomplete)
      result(AssessmentRoute.DecisionNeeded, "finding or prerequisite evidence unresolved")
    else if (!proposals.exists(_.disposition == Disposition.UNDECIDED))
      result(AssessmentRoute.Deterministic, "dispositions resolved by authenticated evidence")
    else if (!ambiguityJustification.exists(text))
      result(AssessmentRoute.DecisionNeeded, "ambiguity requires an explicit justification")
    else if (context == null || context.decision != ContextDecision.Ready || context.unresolved == null ||
        context.unresolved.nonEmpty || context.state == null || !context.state.exists(s =>
          s.binding == binding && contextStateValid(s)))
      result(AssessmentRoute.DecisionNeeded, "assessment context unavailable, incomplete or crossed")
    else result(AssessmentRoute.Advisory, "justified ambiguity with bound complete context")
  }

  private def contextDigest(value: String): String = GoalPhaseApiReview.diffDigest(value)
  private def contextStateDigest(instructions: String, encoded: String, limits: ContextLimits): String =
    contextDigest(io.circe.Json.arr(io.circe.Json.fromString(instructions), io.circe.Json.fromString(encoded),
      io.circe.Json.fromValues(Vector(limits.inputBytes, limits.outputBytes, limits.inputTokens, limits.outputTokens,
        limits.turns.toLong, limits.totalBytes, limits.totalTokens, limits.maxCostMicros).map(io.circe.Json.fromLong))).noSpaces)
  private def contextBindingValid(b: ContextBinding): Boolean = b != null && valid(b.candidate) &&
    Vector(b.component, b.owner, b.session, b.plan, b.step, b.request, b.continuation, b.assessment,
      b.sequence, b.trigger, b.scope, b.evidenceRevision).forall(text) && b.checksReceipt != null &&
    b.allowedChecks != null && b.allowedChecks.forall(text) && b.allowedChecks.distinct == b.allowedChecks
  private def contextItemValid(i: ContextItem): Boolean = i != null && text(i.id) && text(i.criterion) &&
    text(i.reference) && text(i.contentDigest) && i.availability != null && i.content != null &&
    (i.availability match {
      case ContextAvailability.Supplied => i.content.exists(s => s != null && contextDigest(s) == i.contentDigest)
      case _ => i.content.isEmpty
    })
  private def contextLimitsValid(l: ContextLimits): Boolean = l != null && l.inputBytes > 0 && l.outputBytes > 0 &&
    l.inputTokens > 0 && l.outputTokens > 0 && l.turns > 0 && l.totalBytes > 0 && l.totalTokens > 0 && l.maxCostMicros >= 0
  private def contextSum(a: Long, b: Long): Option[Long] =
    if (a < 0 || b < 0 || a > Long.MaxValue - b) None else Some(a + b)
  private def contextOptionalSum(a: Option[Long], b: Option[Long]): Option[Long] =
    for (x <- a; y <- b; z <- contextSum(x, y)) yield z
  private def contextEncode(binding: ContextBinding, items: Vector[ContextItem]): String = {
    import io.circe.Json
    def str(s: String): Json = Json.fromString(s)
    val b = Vector(binding.candidate.head, binding.candidate.tree, binding.component, binding.owner, binding.session,
      binding.plan, binding.step, binding.request, binding.continuation, binding.assessment,
      binding.sequence, binding.trigger, binding.scope, binding.evidenceRevision, binding.checksReceipt) ++
      binding.allowedChecks.sorted
    val bodies = items.flatMap(i => i.content.map(value => i.contentDigest -> value)).distinct.sortBy(_._1)
    Json.obj("binding" -> Json.fromValues(b.map(str)), "manifest" -> Json.fromValues(items.map { i =>
      Json.obj("id" -> str(i.id), "criterion" -> str(i.criterion), "reference" -> str(i.reference),
        "digest" -> str(i.contentDigest), "required" -> Json.fromBoolean(i.required),
        "availability" -> str(i.availability.toString))
    }), "bodies" -> Json.fromValues(bodies.map { case (digest, value) =>
      Json.obj("digest" -> str(digest), "content" -> str(value))
    })).noSpaces
  }
  private def contextUnresolved(items: Vector[ContextItem]): Vector[String] =
    items.filter(i => i.required && i.availability != ContextAvailability.Supplied).map(_.id).sorted
  private def contextResult(state: ContextState): ContextResult = {
    val unresolved = contextUnresolved(state.manifest)
    val unavailable = state.manifest.exists(i => i.required && i.availability == ContextAvailability.Unavailable)
    ContextResult(if (unavailable) ContextDecision.Refused else if (unresolved.nonEmpty) ContextDecision.Requesting
      else ContextDecision.Ready, Some(state), if (unavailable) "required-evidence-unavailable" else "", unresolved)
  }
  /** Project the owner's S03 assessment without promoting historical observations into active facts. */
  def projectAssessment(binding: ContextBinding, inventory: FindingInventory, assessment: Assessment,
    active: Set[OccurrenceKey]): Either[String, Vector[ContextItem]] =
    projectAssessmentInternal(binding, inventory, assessment, active, allowObservedFailure = false)

  /** The owner supplies check executions already authenticated against its
    * retained validation and candidate. A failed result remains a failed
    * obligation; only its availability as evidence changes here. */
  def projectAdvisoryAssessment(binding: ContextBinding, inventory: FindingInventory, assessment: Assessment,
    active: Set[OccurrenceKey], checks: Vector[GoalPhaseRuntimeRepairControl.RequiredCheckEvidence]): Either[String, Vector[ContextItem]] = {
    if (binding == null || assessment == null || checks == null || checks.exists(_ == null) ||
        assessment.requiredChecks.exists(c => c.status == "unsatisfied" && (c.scope != "check" ||
          !checks.exists(x => x.candidate == binding.candidate && x.planRevision == binding.plan &&
            x.identity == c.identity && x.status == "unsatisfied" && c.reference.contains(x.reference) && text(x.reference)))))
      Left("failed-check-evidence-unavailable-or-crossed")
    else projectAssessmentInternal(binding, inventory, assessment, active, allowObservedFailure = true)
  }

  private def projectAssessmentInternal(binding: ContextBinding, inventory: FindingInventory, assessment: Assessment,
    active: Set[OccurrenceKey], allowObservedFailure: Boolean): Either[String, Vector[ContextItem]] = {
    if (!contextBindingValid(binding) || inventory == null || assessment == null || active == null)
      Left("assessment-binding-unavailable")
    else {
      def key(k: FindingKey): String = Vector(k.owner, k.namespace, k.identity).mkString("/")
      def occurrence(o: OccurrenceKey): String = Vector(o.source, o.revision, o.findingRef,
        o.check.getOrElse(""), o.attempt.getOrElse("")).mkString("|")
      def item(id: String, criterion: String, reference: String, body: String, unavailable: Boolean): ContextItem =
        ContextItem(id, criterion, reference, contextDigest(body), true,
          if (unavailable) ContextAvailability.Unavailable else ContextAvailability.Supplied,
          if (unavailable) None else Some(body))
      val activeFindings = inventory.findings.flatMap(f => f.occurrences.filter(o => active(o.key)).map(f.key -> _))
      val stale = activeFindings.exists { case (_, o) => o.variants.exists(v =>
        !v.candidate.contains(binding.candidate) || !v.planRevision.contains(binding.plan)) }
      if (stale) Left("active-assessment-evidence-stale")
      else {
        val proposals = assessment.proposals.map { p =>
          val refs = p.sourceRefs.sorted
          val body = io.circe.Json.obj("finding" -> io.circe.Json.fromString(key(p.key)),
            "disposition" -> io.circe.Json.fromString(p.disposition.toString),
            "rationale" -> io.circe.Json.fromValues(p.rationale.sorted.map(io.circe.Json.fromString)),
            "references" -> io.circe.Json.fromValues(refs.map(io.circe.Json.fromString)),
            "prerequisites" -> io.circe.Json.fromValues(p.prerequisites.map(key).sorted.map(io.circe.Json.fromString)),
            "blockers" -> io.circe.Json.fromValues(p.blockers.map(key).sorted.map(io.circe.Json.fromString)),
            "requiredBy" -> io.circe.Json.fromValues(p.requiredBy.map(key).sorted.map(io.circe.Json.fromString))).noSpaces
          item("finding:" + key(p.key), "finding:" + key(p.key), refs.headOption.getOrElse("unavailable:" + key(p.key)), body,
            unavailable = false)
        }
        val occurrences = activeFindings.map { case (k, o) =>
          val locator = occurrence(o.key)
          val body = io.circe.Json.obj("finding" -> io.circe.Json.fromString(key(k)),
            "occurrence" -> io.circe.Json.fromString(locator),
            "references" -> io.circe.Json.fromValues(o.variants.flatMap(_.sourceRefs).distinct.sorted.map(io.circe.Json.fromString))).noSpaces
          item("occurrence:" + key(k) + ":" + locator, "finding:" + key(k), o.key.findingRef, body, unavailable = false)
        }
        val checks = assessment.requiredChecks.map { c =>
          val body = io.circe.Json.obj("identity" -> io.circe.Json.fromString(c.identity),
            "scope" -> io.circe.Json.fromString(c.scope), "status" -> io.circe.Json.fromString(c.status),
            "reference" -> c.reference.fold(io.circe.Json.Null)(io.circe.Json.fromString)).noSpaces
          item("required:" + c.scope + ":" + c.identity, c.identity, c.reference.getOrElse("unavailable:" + c.identity),
            body, unavailable = false)
        }
        val occurrenceGaps = activeFindings.collect { case (k, o) if o.incomplete =>
          "incomplete-occurrence:" + key(k) + ":" + occurrence(o.key) }
        val checkGaps = assessment.requiredChecks.filter(c =>
          (c.status != "satisfied" && !(allowObservedFailure && c.status == "unsatisfied")) || c.reference.isEmpty)
          .map(c => "unresolved-required:" + c.scope + ":" + c.identity)
        val proposalGaps = assessment.proposals.filter(_.sourceRefs.isEmpty).map(p => "missing-finding-reference:" + key(p.key))
        val gaps = occurrenceGaps ++ checkGaps ++ proposalGaps ++ assessment.missingEdges.map(e => "missing:" + key(e.from) + ":" + key(e.to)) ++
          assessment.disputedEdges.map(e => "disputed:" + key(e.from) + ":" + key(e.to)) ++
          assessment.unidentified.map(o => "unidentified:" + occurrence(o.key)) ++
          assessment.missingActiveOccurrences.map(o => "missing-active:" + occurrence(o)) ++
          (if (allowObservedFailure) Option.when(assessment.evidenceIncomplete)("decision:evidence-incomplete").toVector
            else assessment.decisionReasons.map("decision:" + _))
        val missing = gaps.distinct.sorted.map(id => item(id, id, "unavailable:" + id, id, unavailable = true))
        val all = proposals ++ occurrences ++ checks ++ missing
        if (all.map(_.id).distinct.size != all.size) Left("ambiguous-assessment-identities")
        else Right(all.sortBy(i => (i.criterion, i.reference, i.id)))
      }
    }
  }

  /** The owner must authenticate manifest entries before calling. Unknown or conflicting evidence never establishes coverage. */
  def prepareContext(binding: ContextBinding, manifest: Vector[ContextItem], limits: ContextLimits,
    instructions: String = ""): ContextResult = {
    if (!contextBindingValid(binding) || manifest == null || instructions == null || !contextLimitsValid(limits) ||
        !manifest.nonEmpty || !manifest.forall(contextItemValid) || manifest.map(_.id).distinct.size != manifest.size)
      ContextResult(ContextDecision.Refused, None, "invalid-binding-manifest-or-limits", Vector.empty)
    else {
      val items = manifest.sortBy(i => (i.criterion, i.reference, i.id))
      val encoded = contextEncode(binding, items)
      val bytes = contextInputBytes(instructions, encoded)
      val estimated = (bytes + 2L) / 3L
      if (bytes > limits.inputBytes || bytes > limits.totalBytes || estimated > limits.inputTokens || estimated > limits.totalTokens)
        ContextResult(ContextDecision.Refused, None, "initial-envelope-exceeds-limit", contextUnresolved(items))
      else contextResult(ContextState(binding, items, encoded, contextStateDigest(instructions, encoded, limits), limits,
        ContextUsage(0, bytes, estimated, 0, Some(0), Some(0), Some(0), Some(0), Some(0), 0, 0, 0), Vector.empty, instructions))
    }
  }
  private[admission] def contextInputBytes(instructions: String, encoded: String): Long =
    instructions.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong +
      encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong

  private[admission] def contextStateValid(state: ContextState): Boolean =
    state != null && contextBindingValid(state.binding) && state.manifest != null &&
      state.instructions != null && state.encoded != null && contextLimitsValid(state.limits) &&
      state.encoded == contextEncode(state.binding, state.manifest) &&
      contextStateDigest(state.instructions, state.encoded, state.limits) == state.digest

  /** Each turn is bound to the exact predecessor; replay has no new effect or charge. */
  def advanceContext(state: ContextState, binding: ContextBinding, turn: ContextTurn,
    limits: ContextLimits): ContextResult = {
    def refuse(reason: String): ContextResult = ContextResult(ContextDecision.Refused, Option(state), reason,
      Option(state).map(s => contextUnresolved(s.manifest)).getOrElse(Vector.empty))
    if (state == null || !contextBindingValid(binding) || binding != state.binding || turn == null ||
        !contextLimitsValid(limits) || limits != state.limits || !text(turn.id) || !text(turn.predecessor) || turn.requested == null ||
        turn.supplied == null || turn.sentBytes == null || turn.returnedBytes == null || turn.inputTokens == null ||
        turn.outputTokens == null || turn.costMicros == null) return refuse("invalid-or-crossed-context")
    if (!contextStateValid(state))
      return refuse("invalid-prior-state")
    state.transitions.find(_.turn.id == turn.id) match {
      case Some(previous) if previous.turn == turn && previous.digest == state.digest => return contextResult(state)
      case Some(_) => return refuse("conflicting-or-stale-replay")
      case None => ()
    }
    if (state.usage.sentBytes.isEmpty || state.usage.returnedBytes.isEmpty || state.usage.inputTokens.isEmpty ||
        state.usage.outputTokens.isEmpty || state.usage.costMicros.isEmpty) return refuse("prior-dispatch-uncertain")
    if (turn.predecessor != state.digest) return refuse("stale-predecessor")
    if (state.transitions.size >= limits.turns) return refuse("turn-limit-exhausted")
    if (turn.requested.isEmpty || turn.requested.distinct.size != turn.requested.size ||
        turn.supplied.map(_.id).distinct.size != turn.supplied.size || turn.supplied.map(_.id).toSet != turn.requested.toSet ||
        !turn.supplied.forall(contextItemValid) || !turn.supplied.forall(_.availability == ContextAvailability.Supplied))
      return refuse("invalid-or-no-progress-request")
    val previous = state.manifest.map(i => i.id -> i).toMap
    if (!turn.supplied.forall { value => previous.get(value.id).exists { old =>
      old.availability == ContextAvailability.Available && old.copy(availability = value.availability, content = value.content) == value
    }}) return refuse("unauthorized-or-conflicting-evidence")
    val numeric = Vector(turn.fetchedBytes, turn.reserveOutputBytes, turn.reserveOutputTokens, turn.reserveCostMicros) ++
      turn.sentBytes.toVector ++ turn.returnedBytes.toVector ++ turn.inputTokens.toVector ++ turn.outputTokens.toVector ++ turn.costMicros.toVector
    if (numeric.exists(_ < 0) || (turn.sentBytes.contains(0L) &&
        (turn.inputTokens.exists(_ != 0L) || turn.returnedBytes.exists(_ != 0L) ||
          turn.outputTokens.exists(_ != 0L) || turn.costMicros.exists(_ != 0L))) || turn.fetchedBytes > limits.inputBytes || turn.reserveOutputBytes > limits.outputBytes || turn.reserveOutputTokens > limits.outputTokens ||
        turn.returnedBytes.exists(_ > turn.reserveOutputBytes) || turn.outputTokens.exists(_ > turn.reserveOutputTokens) ||
        turn.costMicros.exists(_ > turn.reserveCostMicros)) return refuse("invalid-usage-or-reservation")
    val updates = turn.supplied.map(i => i.id -> i).toMap
    val items = state.manifest.map(i => updates.getOrElse(i.id, i))
    val encoded = contextEncode(binding, items)
    val bytes = contextInputBytes(state.instructions, encoded)
    val estimate = (bytes + 2L) / 3L
    val u = state.usage
    val totals = for {
      fetched <- contextSum(u.fetchedBytes, turn.fetchedBytes)
      prepared <- contextSum(u.preparedBytes, bytes)
      output <- contextSum(u.reservedOutputBytes, turn.reserveOutputBytes)
      outTokens <- contextSum(u.reservedOutputTokens, turn.reserveOutputTokens)
      cost <- contextSum(u.reservedCostMicros, turn.reserveCostMicros)
      combined <- contextSum(prepared, output)
      inputEstimate <- contextSum(u.estimatedInputTokens, estimate)
      inputReserved <- contextSum(u.reservedInputTokens,
        if (turn.sentBytes.contains(0L)) 0L else math.max(estimate, turn.inputTokens.getOrElse(limits.inputTokens)))
      tokenTotal <- contextSum(math.max(inputEstimate, inputReserved), outTokens)
    } yield (fetched, prepared, output, outTokens, cost, combined, tokenTotal, inputEstimate, inputReserved)
    if (bytes > limits.inputBytes || estimate > limits.inputTokens || turn.sentBytes.exists(x => x != 0L && x != bytes) ||
        turn.inputTokens.exists(_ > limits.inputTokens) || totals.isEmpty || totals.exists(t =>
          t._1 > limits.totalBytes || t._6 > limits.totalBytes || t._7 > limits.totalTokens || t._5 > limits.maxCostMicros))
      return refuse("aggregate-or-turn-limit-exceeded")
    val (fetched, prepared, output, outTokens, cost, _, _, inputEstimate, inputReserved) = totals.get
    val observed = Vector((u.sentBytes, turn.sentBytes), (u.returnedBytes, turn.returnedBytes),
      (u.inputTokens, turn.inputTokens), (u.outputTokens, turn.outputTokens), (u.costMicros, turn.costMicros))
    if (observed.exists { case (Some(a), Some(b)) => contextSum(a, b).isEmpty; case _ => false })
      return refuse("usage-overflow")
    val usage = ContextUsage(fetched, prepared, inputEstimate, inputReserved, contextOptionalSum(u.sentBytes, turn.sentBytes),
      contextOptionalSum(u.returnedBytes, turn.returnedBytes), contextOptionalSum(u.inputTokens, turn.inputTokens),
      contextOptionalSum(u.outputTokens, turn.outputTokens), contextOptionalSum(u.costMicros, turn.costMicros), output, outTokens, cost)
    val digest = contextStateDigest(state.instructions, encoded, limits)
    contextResult(ContextState(binding, items, encoded, digest, limits, usage, state.transitions :+ ContextTransition(turn, digest), state.instructions))
  }

  final case class RepairCounts(automatic: Int, ordinary: Int)

  /** Calculate the next window after the owner has authenticated a distinct
    * renewal direction for the exhausted checkpoint. This calculation itself
    * neither authenticates that direction nor persists or consumes it. Counts
    * remain cumulative; a renewal never resets prior repair history. */
  def renewedRepairLimitC(automatic: Int, ordinary: Int, currentLimit: Int,
    window: Int): Consequence[Int] =
    if (automatic < 0 || ordinary < 0 || ordinary > automatic || currentLimit <= 0 ||
        automatic != currentLimit || window <= 0 || currentLimit > Int.MaxValue - window)
      Consequence.stateConflict("Repair renewal requires an exhausted valid window and a representable next limit")
    else Consequence.success(currentLimit + window)

  /** Admit one repair within an already authorized window. This operation does
    * not grant a renewal or issue work; those belong to the owning workflow. */
  def admitRepairC(automatic: Int, ordinary: Int, limit: Int,
    ordinaryExempt: Boolean): Consequence[RepairCounts] =
    if (automatic < 0 || ordinary < 0 || ordinary > automatic || limit <= 0 ||
        automatic >= limit || (!ordinaryExempt && ordinary == Int.MaxValue))
      Consequence.stateConflict("Runtime repair batch allowance is exhausted or invalid")
    else Consequence.success(RepairCounts(automatic + 1, ordinary + (if (ordinaryExempt) 0 else 1)))
}
