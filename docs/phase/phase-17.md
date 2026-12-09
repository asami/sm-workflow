# Phase 17: Task and Standalone Fix Extensions

Status: planned; implementation and acceptance pending
Planned: 2026-10-26 (Asia/Tokyo)
Owner: sm-workflow development
Scheduled: immediately after [Phase 34](phase-34.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
After formal Phase 17 completion, switch to NICT work before starting [Phase 28.3](phase-28.3.md).
Predecessors: [Phase 6.7](phase-6.7.md) shared Task/FIX route and the delivered [Phase 6.8](phase-6.8.md) delegation contract
Checklist: [P17 acceptance](phase-17-checklist.md)

## Ownership

Consolidate the remaining GTASK/SFIX work after the prioritized single-repository
delivery in 6.7. Preserve the original plan IDs and completion policies.
This is not a second Task/fix engine or a requirement to implement every possible
skill. The original [GoalTask](../notes/goal-task-delivery-plan.md) and
[FIX](../notes/standalone-fix-delivery-plan.md) plans remain requirement detail.

## Practical delivery before Phase 23

Deliver Phase 17 as a whole, keeping X1–X5 and adding X6–X9 below.
Do not reimplement or reopen the existing commands. Bring
`sm-goal-task`, `sm-test-fix`, `sm-review-fix` and `sm-delegate-task`
to practical readiness, preserving each command's scope, review, commit and
publication contract. Phase 17 has two release goals: make eligible local
LLMs and verified complimentary allowances available to ordinary supported
work, and finish operationally necessary functionality in these commands.
An observed functional gap that prevents intended operation, including in
`sm-delegate-task`, is Phase 17 work to implement and validate, not a Phase 22
transfer. Only outstanding live confirmation without a known functional gap
belongs to operational stabilization. Use representative development scenarios and tune the
caller and runtime behavior from observed results. Demonstrate release
readiness in a controlled installed environment; real ongoing project work or
a particular live destination is not a completion gate.

Reuse the shared Textus AI routing and allowance settings/ledger at the
runtime owner, including the delegate destination: deterministic repair
where appropriate, eligible local inference, then verified complimentary
allowance. Do not silently fall through to a paid API route or Codex when
those paths are unavailable; preserve an explicit, separately authorized
choice and record no-call or refusal reasons. Retain selected route,
attributable usage when available, and actual validation. Reuse the narrow
dispatch binding if required, not a second router or ledger. Phase 25.6 keeps
shared-route stabilization, timeouts and comparative measurement; its entire
qualification is not a prerequisite.

The delegation path verifies authorized dispatch, selected checks, local
commit, required `publishLocal`, result return and requester adoption/re-entry
without repeating committed effects. Standalone FIX remains uncommitted;
GoalTask and delegation retain their own completion rules. Real cross-chat
operational confirmation transferred from Phase 6.8 belongs to
[P22-14](phase-22.md#phase-68-delegation-operational-qualification); reuse
attributable Phase 17 or ordinary-use receipts there, without double testing
or marking unobserved outcomes passed.

## Commit existing changes (X8)

Expose two explicit standalone intents for existing uncommitted changes.
Neither requires starting a Goal Phase or a GoalTask. Reuse the native Git
commit preparation/recovery in [Phase 6.8](phase-6.8.md) and applicable
purpose, scope and evidence handling in [Phase 6.9](phase-6.9.md). The
standalone commit does not enter RepositorySync.

- **`sm-review-commit` (review then commit):** review the exact selected diff using the shared
  review route and the applicable independent-review rules. Commit locally
  only when required checks and the review disposition allow it, and the
  candidate still matches the reviewed diff. If the review reports a
  blocker, is inconclusive, or the required reviewer is unavailable, leave
  the changes uncommitted and return the evidence. Do not repair source
  without separate authorization. For review, reuse the same shared dispatch,
  eligibility, model selection, allowance accounting and fallback policy as
  `sm-goal-phase` for equivalent review work, using the applicable host
  configuration and authorization. Local inference and complimentary usage
  are options, not prerequisites; lack of free allowance does not prevent
  an otherwise eligible configured route from reviewing. Do not add a
  command-specific paid route or bypass independent review. When the common
  policy provides no eligible reviewer, return the reason and leave the
  diff uncommitted; never fall back to direct commit.
- **`sm-commit` (direct commit):** on explicit selection, commit the authorized existing
  diff locally without a new review. Do not silently substitute this route
  for a failed or unavailable review. Retain required configured checks and
  hooks; where policy itself requires review, refuse rather than override it.
  Use a supplied commit message when provided and do not require AI only to
  make the commit.

In both routes bind the repository, branch, base and exact authorized
candidate before staging, review or commit as applicable. Preserve unrelated
staged/unstaged/untracked changes, refuse ambiguous or stale scope, and avoid
empty or duplicate commits. Return the commit ID and actual check/review
state (including explicitly not run). No implicit push, synchronization or
publication. These standalone intents do not change existing GoalTask,
delegation or standalone FIX completion rules.

## Shared cause-scoped compiler repair (X9)

Use one shared compiler-repair policy and runtime path for `sm-test-fix`,
`sm-review-fix`, `sm-goal-phase` and `sm-goal-task`, not skill-local copies.
For `sm-review-fix`, enter this path when compiling the review-driven repair
fails; the original review finding and its acceptance contract stay with that
workflow. Share
cause grouping, deterministic/local/API selection and scoped evidence,
candidate-bound repair, recompilation and removal of cleared diagnostics,
and stop decisions. Use the same policy with the caller's effective scope,
settings and remaining budget. Keep authority, required checks, review,
admission and closure in the owning workflow. Standalone FIX returns
uncommitted changes; GoalPhase and GoalTask retain their existing acceptance
and commit rules.

The repair unit is a coherent cause, not one compiler message or necessarily
one file. Start with one file when the cause is local; group independent
diagnostics in that file for a single request when useful. Deduplicate repeated
findings and use source evidence such as the same symbol, API signature or
upstream type/definition to group related failures. An unproven relationship
is not a reason to broaden the candidate. For proven fan-out, inspect the
defining site and a representative use first; avoid issuing repairs for
downstream locations that may disappear on recompilation.

1. Attempt a behavior-preserving deterministic correction first (e.g.,
   an applicable existing Metals or Scalafix rule). Reuse the existing
   validation and refusal rules. Do not dispatch AI for a resolved case.
2. Use an eligible local LLM for bounded single-file work. Give it the
   original diagnostics, the relevant code and only indispensable
   definitions or signatures. Route a known cross-file repair directly to
   an eligible OpenAI API model when local inference is unsuitable; do
   not issue an unnecessary local attempt. Use verified complimentary
   allowance when available and otherwise honor existing route eligibility,
   budget and authorization. No new implicit paid fallback. If no route
   qualifies, return the remaining diagnostics and reason.
3. On a precise missing-evidence request, obtain only the needed evidence
   within the same work scope. Do not repeat identical input without new
   evidence or a materially different approach. Apply the [Phase 30](phase-30.md)
   per-request limits to final serialized UTF-8 input, including instructions
   and follow-ups: local 100,000 bytes, OpenAI API 524,288 bytes (512 KiB),
   or a stricter configured cap. Keep omitted evidence explicit; decline or
   rescope if the required context cannot fit. Bind proposed edits to the
   authorized candidate and reject stale or out-of-scope proposals.
4. Recompile after an admitted cause-level change, then run the originally
   selected verification before accepting the standalone result. Discard
   diagnostics absent from the new compile instead of repairing their old
   locations, and retain actual remaining findings. Stop the ordinary loop
   on repeated nonprogress, spreading/regressing diagnostics, required scope
   expansion or exhausted budget. Preserve the reason and evidence; do not
   reset attempt counters. The Astra-only strategic recovery in
   [Phase 23 P23-05](phase-23.md#bounded-divergence-recovery-p23-05) remains
   a later integration, not a Phase 17 requirement or editing route.

Qualify one real or representative independent single-file compiler error
and one shared-definition failure with multiple downstream diagnostics
through `sm-test-fix` as the first complete trials. Also prove that
`sm-review-fix`, `sm-goal-phase` and `sm-goal-task` reach the same shared
policy without changing their caller-specific completion rules. Use controlled route responses to verify dispatch and
fallback behavior without requiring free quota or live paid inference.
Retain per-attempt route, final serialized bytes, available input/output
tokens, repeats, reruns, validation and result. The controlled qualification
belongs in Phase 17; the paired cost/quality comparison against up-front
input, including repeated context, failed attempts, all validation work
and time to an accepted result, belongs to
[Phase 25.6 P256-10–13](phase-25.6-checklist.md). No savings are assumed.
Standalone FIX still returns uncommitted changes; it does not commit,
publish or synchronize them.

## Delivery order

Phase 17 is the holding plan for remaining extensions, not a requirement to
implement them all in one batch. When real development needs an item, transfer
the smallest coherent slice into the appropriate active or next Phase. Record
the originating GTASK/SFIX and P17 IDs, destination, acceptance conditions and
retained evidence in both plans. The destination then owns execution/acceptance;
mark the source item transferred, not completed or independently executable.
Unselected items remain here. Do not enlarge an already executing Step silently
or reset its Session, history, counts or applicable results. An initial transfer
may be into 6.7; later needs need not reopen a completed 6.7.

| Unit | Transferred remainder | Outcome |
| --- | --- | --- |
| X1 | GTASK-3 wider sources | Referenced specification/Issue/review and combined inputs use existing provenance and explicit adopted requirements; later edits do not silently expand scope |
| X2 | SFIX-3 selection options | Dirty/focused/full options use existing metadata, explicit user scope and preserved unrelated changes; no extra repair engines |
| X3 | GTASK-3 composition | Several coherent dependent units in one Task share history/counts and one integrated Task closure; internal repair does not create new Sessions |
| X4 | GTASK-3 / SFIX-3 integrations | An authorized Phase 14 investigation proposal can enter Task/fix; related-repository selection consumes Phase 7 where needed, with honest partial outcomes |
| X5 | GTASK-4 / SFIX-4 extended adoption | Publish matching extended caller contracts and prove representative use with preserved 6.7 results and active Sessions |
| X6 | Shared AI for Task/FIX and delegation | Eligible local/verified complimentary routes, attributable usage and safe refusal across the existing callers |
| X7 | Delegation readiness | Controlled installed end-to-end delivery and requester re-entry under the Phase 6.8 contract |
| X8 | Standalone commit of existing changes | Explicit `sm-review-commit` and `sm-commit` routes for an authorized uncommitted diff; no Goal Phase/GoalTask required |
| X9 | Cause-scoped compiler repair | Qualify deterministic/local/API repair selection, cause-level recompilation and bounded stops across `sm-test-fix`, `sm-review-fix`, `sm-goal-phase` and `sm-goal-task` |

Use one representative connected scenario per new capability before expanding
breadth. Journal/direct-input Task, basic test/review fix, conditional assessment,
integrated Task review and ordinary commit were allocated to 6.7 and must not be
rebuilt or held back for this Phase.

## Boundaries and dependencies

The three dependency modes, assigned-chat FIFO, required commit/publishLocal
delivery and best-effort synchronization of larger deliveries are owned by
[Phase 7](phase-7.md#dependency-development-delivery-priority--2026-10-26).
X4 consumes that owner for optional Task/FIX integrations; it does not delay or
duplicate the initial Phase 7 route.

Phase 7 remains the owner of multi-repository/workspace/artifact operations;
only X4's related-repository scenario depends on those available capabilities.
Phase 14 remains investigation-only unless repair/development is authorized;
only that integration scenario needs its delivered output. X1-X3 do not wait for
either whole Phase. Phase 9 retains provider routing/model comparison, and
Phase 16 retains development experimentation. These are not moved here.

Review-only and broader validated-commit capabilities are not silently added
beyond the two X8 intents. sm-review-fix is already in 6.7.
Dirty/focused variants are options, not mandatory separate skills.

Preserve distinct Task and fix completion policies, runtime-owned convergence,
existing authorization, all counters and evidence. Reuse qualified 6.7 behavior,
not repeat its full acceptance for every extension. No existing Phase Session
is migrated to a new Task; no source edit, implementation start or acceptance
claim follows from this planning update.
