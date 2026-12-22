# Phase 37: Automatic Session Reconstruction and Recovery

Status: planned, execution not started
Planned: 2026-12-15 (Asia/Tokyo)
Schedule: [Phase 17](phase-17.md) → Phase 37 → [Phase 38](phase-38.md) → [Phase 36](phase-36.md) → [Phase 35](phase-35.md).
Checklist: [Phase 37 acceptance](phase-37-checklist.md)
Design rationale: [Reconstructing the next action](../journal/2026/12/2026-12-15-session-reconstruction.md)

## Goal

Use best-effort reconstruction to resume the same Session automatically.
Partial information loss and limited rework are acceptable when the next
action is derivable, authorized, safe to repeat and proportionate in cost.
Preserve source edits and verified outcomes. Complete Session history is
unnecessary. If the Session itself is lost, still assess the work and return
that assessment for an explicit [Phase 40](phase-40.md) restart.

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

When the latest state cannot be read or contradicts its prerequisites,
locate the last verifiable revision for the same work. Check its identity,
accepted transitions and required references. Use it as a starting point
for analysis. Preserve the damaged record and inspect later submissions,
worker acknowledgements, artifacts, Git changes and external outcomes before
selecting work. Never roll the active revision back to that point. If no
revision is usable, continue the assessment from the authoritative inputs.

For GoalPhase, use the selected Phase file and its matching Phase Checklist
as the authoritative pair. The Phase defines purpose, Step order, dependencies,
scope and acceptance conditions. The checklist records progress by item ID.
Resolve the repository, document revision and item bindings before comparing
progress. Distinguish unadopted edits from a selected change of requirements.

Start with that pair even if no Session data survives. Match each item to
Git history, HEAD, index, working tree, artifacts, tests, reviews and actual
external results. Include available Session facts such as issued work, claims,
accepted submissions, authority and cumulative repair history. Preserve local
edits as work in progress. A checked item records progress but cannot supply
a missing required test result. An unchecked item with a verified commit
needs reconciliation before another implementation is issued.

Return a per-item assessment with supporting references, conflicts, missing
facts and the earliest unmet prerequisite. Include completed effects that
must not be repeated. Keep missing evidence distinct from failed work.
When only validation is missing, run just the uncovered checks or review.
Do not infer permission, reset budgets or fabricate history from absent data.
Read supported legacy records with their original semantics. Identify
satisfied, outstanding, contradicted and unresolved obligations. Distinguish
a stale progress marker from a change in requirements or candidate.

### P37-02 — Reuse evidence and accept corrections

Classify gaps by their impact on the next action. Record the missing fact,
the substitute evidence or repeatable action and the resulting decision.

| Missing information | Automatic response within the same Session |
| --- | --- |
| Intermediate AI reasoning or optional metadata | Continue from observable results when the decision and its authority are established. |
| Temporary workspace or generated output | Regenerate from verified inputs in a fresh owned location. Preserve existing sources, index and uncommitted edits. |
| Step progress marker | Reconcile the selected Phase and checklist with Git and available acceptance records. |
| Test or review evidence | Repeat only uncovered checks or independent review. Keep known findings open until resolved. |
| Outcome of a commit, push, publication or other external action | Observe the destination through its owner. Reuse a verified result. Never infer non-execution from a missing receipt. |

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

Distinguish an invalid input rejected before a transition from an unreadable
state discovered after a write. In the first case, keep the current assignment
and accept a corrected submission. In the second, record the evidence used
to reconstruct progress and any unresolved interval. A later verified commit
or delivery still counts. A launch without proof of work start or termination
requires owner reconciliation before reassignment. If the current Session
cannot safely accept a successor, return the assessment for explicit restart.

Choose the earliest unmet prerequisite in the adopted dependency order.
Reuse completed effects, collect running work and reconcile uncertain
effects before retry. Persist the reconstruction and next action against
the observed revision. Recover across interruption and concurrent callers.
Reuse the existing claim and result mechanisms. Bound retries when the
same conflict recurs without new evidence.

Before repeating work, compare the remaining recovery effort with restarting
from the earliest verifiable point. Consider steps to repeat, time and AI
usage where observable, remaining budgets and progress since the last attempt.
Use existing limits. A missing estimate alone does not block a safe retry.
Recheck the observed inputs before acting.

Return a distinct recovery error if the Session is unusable, continuation
would overwrite source work or require guessing a material decision, an
effect remains unresolved after reconciliation, bounded recovery makes no
progress, or the evidence shows further recovery would be disproportionately
costly. Include the cost comparison and its basis when cost triggers the stop.
Identify the reason, preserved work, missing or conflicting facts, outstanding
effects and the earliest supportable next action. Indicate whether an explicit
restart is possible or what must first be settled. Stop automatic attempts.
Never cancel, create a successor or silently relax acceptance on this path.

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

Use the accepted task, delegation, sync request or finding and its owner’s
records for workflows without Phase documents. Use typed owner properties
for these differences. Keep admission, persistence,
effect execution and closure with the owner. Preserve the existing public
operations and supported historical Sessions.

### P37-05 — Qualify recovery on previously unseen combinations

Replay historical cases and independently prepared combinations of known
facts withheld from implementation. Require the same installed build to
handle recoverable combinations through normal calls without case-specific
patches, manual state edits or redundant Human decisions. Preserve a usable
Session. For a lost Session, qualify the reconstruction result independently
of Phase 40 successor creation. Compare
actual launches and outcomes against an independently specified set of
required actions. Reject false success as well as unnecessary replay.

## Handoff

Supply the rejected-input, unreadable-state and interrupted-effect cases
to [P22-20](phase-22.md#p22-20--workflow-state-integrity) for cross-workflow
qualification. Phase 37 can qualify with existing observations and isolated
fixtures before Phase 22 runs.

Provide [P40-02](phase-40.md#p40-02--restart-from-current-state) with the
same assessment and lost-Session fixtures. Phase 37 determines what remains.
Phase 40 owns explicit cancellation, new identity and admission.

Pass the reconstruction contract and interruption cases to
[Phase 38](phase-38.md) for delegated delivery and then to
[Phase 36](phase-36.md) for semantic evidence reuse. Keep provider selection
and diagnostic enrichment in their owning Phases. Close only against the
[acceptance checklist](phase-37-checklist.md).
