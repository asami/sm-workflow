/**
 * @since   Dec. 14, 2026
 * @version Dec. 15, 2026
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
