# Phase 37: Automatic Session Reconstruction and Recovery

Status: planned, execution not started
Planned: 2026-12-15 (Asia/Tokyo)
Schedule: [Phase 17](phase-17.md) → Phase 37 → [Phase 38](phase-38.md) → [Phase 36](phase-36.md) → [Phase 35](phase-35.md).
Checklist: [Phase 37 acceptance](phase-37-checklist.md)
Design rationale: [Reconstructing the next action](../journal/2026/12/2026-12-15-session-reconstruction.md)

## Goal

When stored progress disagrees with the work already done, use ordinary
Advance to determine the next justified action in the same Session. Recover
automatically within existing authority, retain applicable work and run
only outstanding obligations. Make a corrected result usable without
requiring a new recovery implementation for each combination of symptoms.

Build on [P17-07](phase-17.md#x6--shared-routing) and
[runtime-owned repair control](../spec/runtime-owned-repair-control.md).
Phase 17 supplies normal execution and its existing recovery paths. Phase 37
reconciles contradictory or incomplete progress across those paths. Keep
the March 10 demo priority and the Phase 17 compiler baseline for Phase 36.

## Delivery order

Deliver P37-01 through P37-03 on one GoalPhase case. Apply the same decisions
to the other owners in P37-04. Qualify the installed path in P37-05.
Each Step uses its matching section in the acceptance checklist.

### P37-01 — Reconstruct obligations from retained facts

On a recoverable transition conflict, collect the current Session revision,
adopted purpose, scope, conditions, authority, candidate, issued work,
results, checks, review decisions, effects and cumulative repair history.
Read supported legacy records with their original semantics. Identify
satisfied, outstanding, contradicted and unresolved obligations. Distinguish
a stale progress marker from a change in requirements or candidate.

### P37-02 — Reuse evidence and accept corrections

Match each check to its candidate, actual purpose and coverage. Preserve a
matching success across plan revisions even when optional historical
settings are unavailable. Recheck only affected or missing coverage. Retain
valid reviews and open findings, including independent review obligations.

Allow an attributable correction to a rejected result through the owner's
public submission path. Link it to the original issue and result, validate
the actual work and current contract, and record one effective disposition.
An already accepted result remains authoritative until a permitted owner
transition supersedes it. A formatting correction costs no repair attempt.

### P37-03 — Resume atomically on ordinary Advance

Choose the earliest unmet prerequisite in the adopted dependency order.
Reuse completed effects, collect running work and reconcile uncertain
effects before retry. Persist the reconstruction and next action against
the observed revision. Recover across interruption and concurrent callers.
Reuse the existing claim and result mechanisms. Bound retries when the
same conflict recurs without new evidence.

Proceed automatically for derivable state, permitted checks and ordinary
repairs. Present a Human decision only for a material choice or required
authority that remains after investigation. Explain the evidence, impact,
options and recommendation. Preserve existing divergence and repair limits.

### P37-04 — Apply one policy across workflow owners

| Entry point | Owner-specific qualification |
| --- | --- |
| GoalPhase | Plan and strategy revision, Step scope, retained validations and independent review |
| GoalTask | Unit dependencies, completed prefix and integrated acceptance |
| DelegateTask | Corrected delivery, ReturnReady, requester adoption and separate destination history |
| RepositorySync | Candidate identity, actual Git effects, manual convergence and remaining checks |
| Standalone Fix | Test and review entry points, original failure, repair windows and completion rules |

Use typed owner properties for these differences. Keep admission, persistence,
effect execution and closure with the owner. Preserve the existing public
operations and supported historical Sessions.

### P37-05 — Qualify recovery on previously unseen combinations

Replay historical cases and independently prepared combinations of known
facts withheld from implementation. Require the same installed build to
handle recoverable combinations through normal calls with no case-specific
patch, new Session, manual state edit or redundant Human decision. Compare
actual launches and outcomes against an independently specified set of
required actions. Reject false success as well as unnecessary replay.

## Handoff

Pass the reconstruction contract and interruption cases to
[Phase 38](phase-38.md) for delegated delivery and then to
[Phase 36](phase-36.md) for semantic evidence reuse. Keep provider selection
and diagnostic enrichment in their owning Phases. Close only against the
[acceptance checklist](phase-37-checklist.md).
