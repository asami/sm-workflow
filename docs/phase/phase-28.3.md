# Phase 28.3: Scala Equality Diagnostics in Ordinary Builds

Status: planned; execution not started
Planned: 2026-11-29 (Asia/Tokyo)
Scheduled: after [Phase 18](phase-18.md) and before [Phase 23](phase-23.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
Predecessor: [Phase 28.2](phase-28.2.md)
Checklist: [Phase 28.3 acceptance](phase-28.3-checklist.md)
Decision: [Equality diagnostics in ordinary Scala builds](../journal/2026/11/2026-11-29-equality-diagnostics-in-ordinary-scala-builds.md)

## Goal

Let Scala 3 check direct equality where strict equality is active. Use
Scalafix for comparison hazards the compiler still permits. Report an
unresolved operand or collection key as incomplete analysis; preserve the
reason and location without issuing a source repair solely for missing type
information. Phase 28.2 qualified a narrow Vector membership rewrite. Its
success did not establish the quality of ordinary FixCheck diagnostics.

## Delivery groups

| Step | Work | Observable outcome |
| --- | --- | --- |
| P283-01 | Reproduce ordinary findings | Freeze the candidate, rule, source span, effective compiler and lint settings and actual inferred operand or key types for selected Phase 25.3, 25.4 and RepositorySync observations. Distinguish affected blockers and out-of-scope reports. Count both diagnostics and distinct expressions. |
| P283-02 | Assign direct comparison checks | Resolve effective Scala 3 strict equality at the expression, including compiler options and lexically scoped imports. With strict equality active and successful compilation, omit duplicate incompatible-type checks on direct equality. Keep compiler failures visible. Outside that scope retain checks for demonstrably incompatible operands. |
| P283-03 | Correct array and collection analysis | Resolve element access, chained collection transformations and key types. Preserve array reference-vs-element diagnostics and collection checks in either strict mode. Keep unresolvable cases visible as analysis limitations, without a violation or an automatic edit. |
| P283-04 | Qualify the installed workflow | Run the before/after cases through actual Step and RepositorySync FixCheck with checking enabled in isolated hosts. Compare issued repairs, retained findings and safety controls, then verify an ordinary production-source candidate with the installed rules. |

## Strict equality helpers in P283-02 and P283-03

After capturing the P283-01 baseline, qualify the Goldenport Core API first
(P283-02). Keep ordinary `==` with Scala 3 strict equality when it expresses
the intended comparison. For a domain-specific `cats.Eq[A]`, qualify
`Typesafe.strictEqualEq(left)(right)`: fix the static type from the left
operand before checking the right, and evaluate the comparison with that Eq.
Qualify `values.typeSafe.strictContainsEq(value)` and `strictIndexOfEq(value)`
with the existing receiver-bound element type and Eq semantics. Keep
`containsEq` and `indexOfEq` as compatible forwarding methods.

Once the resolved Core artifact passes the consumer checks, migrate
sm-workflow's allowlisted membership repair output and the staging-order
lookup in CommitHygiene to the new names (P283-03). Preserve repair
eligibility, revalidation and rollback. Replay the original 25.3
`n.toString == parts(1)` unchanged to measure the lint correction.

Then assess `Typesafe.strictEqualValue` against an actual production
comparison. Record why ordinary strict `==` and the Eq helper do or do not
express its intended behavior, including the distinction between array
identity and element equality where applicable. Defer the helper if no
case justifies it; a documented deferral satisfies this decision.

## Phase acceptance on the Phase 25.3 repair

Use the complete production Scala equality diagnostic set in capture
`335-p253-phase-fixcheck-repair-work.json`, candidate tree
`61b2755bc0b45636c48403ad59f548dfa7de0a4a`. It contains 446 distinct
rule/span findings at 265 spans. Of these, 413 findings at 241 spans blocked
the affected scope; 33 at 24 spans were outside it. Several findings can
block the same expression in this single validation run.

Before changing the rules, classify the 241 blocked spans from source types
and intended behavior as confirmed valid, confirmed invalid, or unresolved.
Retain the reasoning for each disposition. Replay the same source, affected
scope and effective build settings with FixCheck enabled. For valid spans,
report the blocking count before and after, absolute reduction and percentage
reduction. Match by source span across rule changes and include newly blocked
valid spans anywhere in the replayed scope in the after count. Report
unresolved cases and out-of-scope diagnostics separately.

Acceptance requires zero remaining or newly introduced false blockers on the
confirmed valid expressions, including the string/array-element regression.
Every confirmed invalid case must still be detected. Also run labeled invalid
controls through the installed checker even if the historical sample contains
no confirmed violations: mismatched ID comparison under strict compilation,
provably incompatible operands with strict mode off, and actual array
reference/default collection-key comparison under the applicable lint rules.
Record the expected compiler error or lint finding, location and severity.
An unrelated failure, skipped check or blanket suppression cannot satisfy
these controls. Report unrelated blockers separately from equality outcomes.

## Boundaries

Use ordinary application source for acceptance. Keep the P254-01 Spec as a
control: a file-wide strict import produced 47 compiler errors. Deriving
`CanEqual` for Kind, Complexity and Footprint removed the eight direct
comparison errors and four pattern errors, leaving 35 unrelated errors before
test lint. These observations cannot establish that its 16 lint findings
cleared. Keep strict adoption selective in production sources. No blanket
import in Specs, universal CanEqual, array equality rewrite, or Scala 3 import
in the Scala 2 Cozy backend.

Phase 7.2 owns FixCheck selection and repair during synchronization. This
Phase owns the findings produced once FixCheck runs. Phase 29 owns broader
lint quality. Qualification uses isolated enablement and preserves operating
master settings. Report skipped checks separately from executed checks.
