/**
 * @since   Dec. 14, 2026
 * @version Dec. 30, 2026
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
    missingActiveOccurrences: Vector[OccurrenceKey] = Vector.empty)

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
    val proposals = inventory.findings.filter(f => activeOccurrences(f.key).nonEmpty).map { f =>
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
      Proposal(f.key, disposition, reasons, if (disposition == Disposition.UNDECIDED || uncertain) "unresolved" else "assessed",
        if (uncertain || disposition == Disposition.UNDECIDED) "uncertain" else "evidenced",
        es.flatMap(_.sourceRefs).distinct.sorted, (reach - f.key).toVector.sortBy(findingKeySort),
        missingTargets, requiredBy, Option.when(owners.size == 1)(owners.head))
    }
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
      missingActiveOccurrences = missingActiveOccurrences)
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
