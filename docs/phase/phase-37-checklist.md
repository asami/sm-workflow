# Phase 37 acceptance checklist

Status: closed on 2026-12-25 at `aca6d58b`; the whole-Phase test and independent
review passed. The accepted exceptions below are not met here. Phases 22 and 40
own them.

[Phase 37 plan](phase-37.md) · [Phase 17 handoff](phase-17-checklist.md) · [Phase 38 handoff](phase-38.md) · [Phase 36 handoff](phase-36.md)

## P37-01 — Reconstruct obligations from retained facts

- [x] Corrupt the latest state in isolation after a valid revision. Establish
  the last verifiable revision for the same work, preserve the unreadable
  record and reconcile later artifacts and Git effects. Exclude unrelated
  records and report unresolved gaps without moving the active revision back.

- [x] Start with only the selected Phase and matching checklist. Reconstruct
  dependencies, recorded progress and unresolved proof by item ID without
  requiring a Session. Detect wrong pairs and unadopted edits.
- [x] Add Git and working-tree facts, test and review evidence incrementally.
  Reconcile checked items missing proof and unchecked items already committed.
  Preserve partial changes and identify only the uncovered work.

- [x] A current and a supported legacy Session with equivalent facts yield
  the same next obligation despite different stored stages. The decision
  identifies its evidence and preserves the original Session and history.
- [x] Crossed work, changed purpose and unreadable evidence produce distinct
  reasons. A missing optional field alone does not block valid work.
- [x] A consistent Session follows its ordinary path with no extra revision,
  validation, provider request or approval.

## P37-02 — Reuse evidence and accept corrections

- [x] Omit intermediate AI reasoning and remove a regenerable workspace.
  Recreate only the required outputs from verified inputs and advance in the
  same Session without a prompt. Preserve source edits and the Git index.
- [x] Remove a required review receipt while retaining applicable tests and
  open findings. Reissue only the uncovered independent review. Confirm a
  missing external receipt prompts observation before any repeat.

- [x] Replay the P254-01 FixCheck selection change and P17-07 strategy
  revision. Matching Compile and ADMISSION successes survive. No successful
  check restarts and exactly one independent review is issued.
- [x] Add a required suite, change the check program and change the candidate
  independently. Only uncovered or invalidated obligations run. Evidence
  from another candidate cannot satisfy the current check by name alone.
- [x] Correct a rejected P18-W2-style submission against its original
  WorkOrder. Both versions remain readable, one effective result is accepted
  and no worker or repair count is duplicated. Reject a conflicting late
  correction, fabricated evidence and an attempt to overwrite accepted work.
- [x] Preserve applicable independent review findings. A review requiring
  more implementation returns to the authorized Step with those issues open.

## P37-03 — Resume atomically on ordinary Advance

- [x] Contrast a rejected input with a damaged saved successor. Accept the
  corrected input once in the first case. In the second, use a later verified
  commit to avoid duplicate execution and reconcile a worker with a missing
  start acknowledgement. Return the assessment for Phase 40 if unsafe.

- [x] Correct a stale marker and recheck missing validation in the same
  Session despite incomplete history. When continuation would overwrite
  edits or require guessing a material decision, return a recovery error with preserved facts,
  gaps, unresolved effects and restart eligibility. Verify no further
  automatic attempt, cancellation or successor creation.
- [x] Compare a cheap regeneration with a technically feasible but excessive
  recovery. Continue the first automatically even with partial cost data.
  For the second, return the comparison, remaining work and Phase 40 option
  without cancelling the Session or launching more work.

- [x] Interrupt before persistence, after claim and after execution before
  receipt. Concurrent Advance, repeated Submit and restart yield one logical
  successor, with no duplicate worker, charge, commit, publication or return.
- [x] A confirmed prelaunch refusal advances to the next eligible route.
  A live worker is collected. An uncertain external effect is reconciled
  against its destination before a repeat is considered.
- [x] Recoverable conflicts produce zero Human prompts. A conflicting goal,
  destructive choice or unresolved duplicate-effect risk presents the actual
  alternatives and impact. Existing authority is reused within its scope.
- [x] Unchanged evidence cannot cause an endless retry or polling loop.
  The public response identifies the missing fact and recovery owner.
  Repair totals, window decisions and divergence stops survive restart.

## P37-04 — Apply one policy across workflow owners

- [x] GoalPhase and GoalTask resume the affected Step or unit, retaining
  prior acceptance and all outstanding integration checks.
- [x] DelegateTask handles a corrected return and a lost acknowledgment.
  The destination returns once and the requester independently verifies adoption.
- [x] RepositorySync reconciles an externally completed sync against the
  intended refs and candidate, preserves missing checks and refuses unrelated
  tips. No completed Git effect is repeated.
  Accepted exception (user, 2026-12-25): a synchronization that a person completes
  after the accepted review is out of scope; see P22-28 in the
  [Phase 22 checklist](phase-22-checklist.md).
- [x] Both Standalone Fix entry points retain the original failure or finding,
  applicable checks and owner-specific closure. All five workflows exercise
  the shared decision path through public operations.

## P37-05 — Qualify recovery on previously unseen combinations

- [x] Compare equivalent evidence with an intact, stale and absent Session.
  Derive the same next obligation. With the Session absent, return the
  assessment in a recovery error without executing effects. Remove one
  validation receipt and select only that validation. Pass these fixtures to
  [Phase 40](phase-40.md) without making its delivery a prerequisite.
  Accepted exception (user, 2026-12-25): when the whole Session record is lost on a
  host without a runtime definition, only the original refusal is returned; see
  [P40-02](phase-40.md#p40-02--restart-from-current-state).

- [x] Freeze the build and expected actions before revealing held-out cases.
  Include at least one new combination per workflow, a legacy record with a
  corrected result, and an interruption during partial validation.
- [x] Every recoverable case reaches the expected next action and subsequent
  acceptance through the installed CLI without code or stored-state edits.
  Record case counts, actual versus required operations, Human prompts,
  duplicate effects and false acceptances. Require zero unnecessary prompts,
  duplicate effects and false acceptances. Keep unresolved cases visible.
  Accepted exception (user, 2026-12-25): a synchronization that a person completes
  after the accepted review is out of scope; see P22-28 in the
  [Phase 22 checklist](phase-22-checklist.md).
- [x] Independent review verifies both recovery and refusal cases, including
  restart on the same Session. Retain the qualification references and the
  handoffs to Phases 38 and 36 outside the journal.
