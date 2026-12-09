# Phase and Step strategy for AI work — 2026-12-10

Proposed implementation for [Phase 33](../../../phase/phase-33.md).

## Why two decisions

A strategyContext on a WorkOrder describes available inputs. Proving use
requires tracing an adopted directive into the actual request. The current
repair and review selection can pass through when weekly usage information
is missing. By then implementation has already happened. Designing all
details once at Phase entry also misses discoveries in earlier Steps.

## Two durable decisions

After plan adoption and before the first implementation, ask Astra for a
typed Phase strategy keyed by Session, plan revision and relevant project
inputs. Map each Step ID to outputs, owned scope, predecessors, architecture
decisions, acceptance IDs, validation intent and cross-Step risks. Include
a Phase integration and review plan. Check coverage, order and authority
against the adopted plan. Route scope changes through plan revision.

Before each ImplementStep derive a Step strategy from that Phase revision,
current base, accepted predecessor outputs, applicable contracts and open
risks. Prefer Sol for a known approach with clear boundaries. Prefer Astra
for unresolved architecture, cross-component compatibility, conflicting
constraints or repeated non-convergence. Record the reason and actual route.
Include source anchors, invariants, permissible edits, expected behavior,
test targets, prompt guidance, review questions and repair hints.

Use native continuation storage. Persist intent before dispatch and adopt
one validated result per input revision. Reconcile pending attempts on
repeated Advance. Invalidate only affected future decisions after plan or
source changes. Bind each repair and review to its actual candidate.
For older Sessions derive missing guidance at the next unissued boundary,
preserving issued work, accepted results, history and repair counts.

## From design to actual requests

Extend the existing Task Specification and common prompt builder. Resolve
both strategy revisions before rendering. Use Phase 32's purpose-specific prompts and bind current evidence at
dispatch. Later Phase 25.5 can cache the stable portions.

| Consumer | Material to apply |
| --- | --- |
| Implementation | Purpose, scope, behavior to preserve, approach, source anchors and checks |
| Validation | Resolve suggested targets against registered checks and mandatory workflow policy |
| Initial review | Criteria mapped to evidence, complete issued diff, interactions and risks beyond the suggested questions |
| Repair | Failure, reproducer, relevant span, constraints and minimal verification |
| Re-review | Prior issue IDs, corrective diff, check receipts and possible regressions |
| Phase review | Cumulative changes, dependency contracts and integration results |

Keep reviewer judgment independent of the implementer's verdict. Use English
for new AI instructions and preserve quoted evidence. Apply Phase 30 limits
to the rendered request. Obtain missing evidence from the same candidate.

Record selection, attempt, adoption, strategy revisions, WorkOrder, applied
instruction IDs, final section digest and dispatch receipt in workflow
evidence. Compare expected sections with serialized provider inputs and
actual CLI messages using distinctive fixture text. Detect missing guidance
before dispatch. Measure prepared, launched, returned and accepted counts
separately by work kind. Keep raw captures in controlled execution storage.

## Cost and Claude Code

Separate the need for design from the availability of any one allowance.
Missing weekly observations make a quota estimate unknown. Evaluate other
authorized capable routes, record the fallback reason or identify the
missing capability. Select the designer and executor separately.

### Phase 33 immediately after Phase 32

Codex owns the parent interaction. Use the existing dispatch and allowance
records for each decision. Prefer Astra at Phase entry and for difficult
Step design, Sol for routine design. Choose execution independently by
difficulty, available allowance and evidence needs. For example, Sol can
design a routine Step, Terra can implement it and Claude Code Pro can
review it when earlier routes are ineligible. Preserve the Phase 32 order
for spot work after capability, scope, independence, size and quota checks.
Record each exclusion and the actual worker. Return the result through the
parent for typed admission. This path can run on one checkout and one CLI
parent before either advanced capability ships.

### Later shared operation and allocation

[Phase 26](../../../phase/phase-26.md) makes Codex and Claude Code independent
clients of one Server. Test handoff across restarts with pending work and
accepted strategy revisions intact. [Phase 27](../../../phase/phase-27.md)
uses those client identities and observed Phase 32/33 costs to forecast
demand by work class and reset window. Deduplicate shared pools, reserve
capacity for difficult work and allocate verified expiring surplus where
quality permits. Compare with the per-task baseline before enabling dynamic
allocation. Missing forecasts retain the baseline. Account for paid costs,
allowances and elapsed time separately.

## Measurement

Compare prompt effects with the same candidate, evidence, model and output
schema. Then vary routing with strategy fixed. Include repaired, still-broken
and insufficient-evidence cases. Count false acceptance, missed defects,
false findings, format rejection, extra rounds and time to acceptance.
Amortize Phase design once across accepted Steps and reconcile with total
Phase usage including failed attempts. Retain the established route when
savings are marginal or quality evidence is inconclusive.
