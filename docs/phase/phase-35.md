# Phase 35: Improve review and repair routing through acceptance

Status: planned, execution not started
Planned: 2026-12-13 (Asia/Tokyo)
Scheduled: immediately after [Phase 36](phase-36.md) and before [Phase 28.3](phase-28.3.md) in the [roadmap](README.md#adopted-development-priority--2026-11-24)
Checklist: [Phase 35 acceptance](phase-35-checklist.md)
Rationale: [Phase 34 cases and implementation choices](../journal/2026/12/2026-12-13-review-repair-routing.md)

## Goal

Increase the number of ordinary reviews and repairs completed by local
models and verified daily OpenAI capacity. Keep Claude Code available when
an earlier route cannot carry the evidence. Measure accepted work, quality
and total cost through completion. Reuse [Phase 30](phase-30.md) packaging
and [Phase 32](phase-32.md) routing in the existing dispatcher.

Use the semantic diagnostic enrichment and measured baseline delivered by Phase 36 for compiler-repair routing and payload optimization. Preserve existing review-specific evidence requirements.

## Delivery

### P35-01 — Reconstruct the Phase 34 baseline

Join preparation, route decisions, launches, follow-ups, validation and
admission by request, candidate and attempt. Use the completed Phase 34 cohort in the journal.
Reconcile 25 review and 29 repair WorkOrders with provider events, including
reissues and missing events. Recover the 14 review-finding repair exclusions
from the actual WorkOrders. Compare the separate CNCF DelegateTask cohort
against Phase 17 X6/X7 reference resolution. Preserve evidence gaps.

### P35-02 — Separate route eligibility from payload construction

Build a shared description of the work and its required evidence. Evaluate
local, verified daily, Claude and Codex in order under their own constraints.
Replay the 21 oversized reviews and 14 repair scope exclusions.
Distinguish absent scope from a complete scope exceeding a renderer limit. Allow Claude evaluation even when a complete
OpenAI payload cannot be built. Record CLI eligibility before any shared
size exit. Preserve independence, scope checks and pending follow-up ownership.

### P35-03 — Fit more work into the local context

Select evidence by acceptance condition or diagnostic. Deduplicate, split
independent questions and reconcile coverage. Recover missing context from
the same candidate within each route's byte, token and attempt budgets.

### P35-04 — Diagnose and recover unusable responses

Distinguish provider completion, conversion, native admission and verified
repair. Trace all six daily review responses through four review WorkOrders.
Reproduce four typed refusals and two missing follow-up evidence cases.
Follow the four daily and three local repair responses through proposal
admission, application and validation. Reconcile ambiguous launch records
before retrying. Preserve the executor of each round in fallback messages.
Correct the failing boundary and retain actionable rejection reasons.

### P35-05 — Qualify ordinary operation

Compare matched runs through ordinary Advance. Require an improvement in
accepted local or verified daily work at preserved quality and demonstrate
the oversized-review path to Claude. Report total cost, time and limitations
before independent review. Report settled usage per admitted task and
tokens spent on unresolved attempts separately, including zero-admission
cohorts. Compare the CNCF reference cases separately from GoalPhase. Carry broader provider qualification to
[Phase 25.6](phase-25.6.md).
