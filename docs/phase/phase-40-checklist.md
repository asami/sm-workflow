# Phase 40 acceptance checklist

Status: planned; all items open.
Plan: [Phase 40](phase-40.md).

- [ ] Capture a concrete recurring task from development, with its origin, evidence, effects and current manual or AI baseline.
- [ ] Demonstrate deduplication and explicit ownership decisions for a shared task, a current-phase blocker and an existing stabilization issue.
- [ ] Compare before and after steps and AI calls for the selected Session lifecycle and both local commit choices. Record tokens and time where observable, without requiring a predetermined saving.
- [ ] Preserve authority and separate unfinished candidates from the first batch's closure. Retain intake for later decisions.

## P40-01 — Cancel

- [ ] P40-01.a: Verify explicit targeting, reason, authority and revision. Reject stale or unauthorized requests. An ordinary wait, timeout or repair limit never cancels a Session.
- [ ] P40-01.b: Stop new work and settle affected children. Verify unresolved effects prevent conflicting work and identify the required observation. Leave unrelated siblings untouched.
- [ ] P40-01.c: Verify durable cancellation, retained history and unchanged source and index. Duplicate requests and late results cannot repeat effects or reopen the Session.

## P40-02 — Restart

- [ ] P40-02.a: Exercise a single restart request and restart after cancellation. Reapply normal Start checks to current inputs and link the old ID to exactly one new ID.
- [ ] P40-02.b: Interrupt between cancellation and Start and after successor creation. Retry without duplication. Verify denied Start leaves the predecessor closed and explains the next action.
- [ ] P40-02.c: Retain applicable results, history and budget accounting. Reject stale classifications and prevent replay of completed or uncertain external effects.
- [ ] P40-02.d: Use the Phase 37 lost-Session fixture with and without a known predecessor ID. Admit exactly one successor after ownership and effects are settled. Preserve known links and explicitly report absent history without claiming cancellation. Include a host without a runtime definition, where the restart request names the Phase.
- [ ] P40-02.e: Restore a completed Step and a partially validated Step from the Phase, checklist and supporting facts. Issue only the missing check, preserve local edits and open findings, and skip repeated implementation, commits and reviews.
- [ ] P40-02.f: Change the selected documents or working tree after assessment. Recompute affected obligations before dispatch. Return progress and the unresolved condition if a prior worker or external effect cannot be reconciled.
- [ ] P40-02.g: Pass a Phase 37 recovery error to explicit restart with missing intermediate records and a lost validation receipt. Report the loss and repeat only the uncovered validation in the new Session. Verify no second confirmation for the same loss.
- [ ] P40-02.h: With no provable completed prefix, restart at the first safe Step using current inputs. Preserve edits and block any conflicting action while a prior effect remains unknown.
- [ ] P40-02.i: Exercise separate Phase 37 handoffs for an ambiguous decision and excessive recovery cost. Show the reason, available evidence, losses and expected rework. Verify that declining restart leaves the Session unchanged and an explicit restart creates only one successor after settlement.
- [ ] P40-02.j: Verify that missing intermediate reasoning, regenerable files or a repeatable check alone do not force a restart. Keep the original Session when Phase 37 can safely continue at reasonable cost.

- [ ] P40-02.k: Through sm-goal-phase, explicitly redesign a healthy Phase with accepted Steps and unfinished edits. Verify fresh Phase strategy and first Step design despite matching Step IDs and checked boxes. Require no recovery error or forced failure. Retry the request and observe one successor.
- [ ] P40-02.l: Reuse a completed library and its applicable tests, adapt an uncommitted parser, and discard the old orchestration and a test that assumes it. Verify the new criteria, implementation and review handoffs reflect those decisions. Recheck the parser and integration, avoid repeating applicable library checks, and review the new design independently.
- [ ] P40-02.m: Exercise current checkout and explicit earlier base selection. Preserve original staged, unstaged and untracked work, commits and history. Verify excluded code is absent from active execution, prior effects are reconciled and no commit or publication is replayed.

## P40-03 — Ordinary use

- [ ] P40-03.a: Reproduce the [Cozy scenario](phase-40.md#p40-03--qualify-the-ordinary-entry-points) through sm-repository-sync. Confirm fresh four-file classification, preserved unpushed commit, settled parent and child, and one successful test-remote update without manual data repair.
- [ ] P40-03.b: Exercise cancelSession and restartSession through sm-goal-phase and sm-goal-task, including interrupted and unresolved cases. Verify current inputs, independent validation and closure for each owner.
- [ ] P40-03.c: Verify ordinary Advance retains a usable Session and uses the same reconstruction decisions as recovery restart. Only explicit redesign reopens the entire design. Document how to inspect known links and recover with missing predecessor records.

## P40-04 — `LocalCommitService`

- [ ] P40-04.a: Exercise `commitCheckpoint` and `commitWithReview` through the installed CLI with selected staged and unstaged modifications, an addition and a deletion. Verify the exact commit message, parent, paths and contents. Preserve unrelated staged and unstaged changes and untracked files.
- [ ] P40-04.b: Exercise a path with both staged and unstaged edits. Require a content choice and verify the selected version is committed with the remainder intact. Refuse empty, stale, conflicting, overlapping or unauthorized selections before any commit.
- [ ] P40-04.c: Verify that `commitCheckpoint` runs only Git checks, records review and tests as `not-run`, and saves the selected changes as a local checkpoint.
- [ ] P40-04.d: Interrupt after the commit and before the result is returned. Repeat the same request and collect the original commit ID. Verify an unresolved result blocks a second commit until the original effect is reconciled.
- [ ] P40-04.e: Call `commitWithReview` using a Session with an applicable accepted review. Verify that the resulting commit receipt references that review and that zero duplicate reviews are issued.
- [ ] P40-04.f: Exercise `commitWithReview` with missing, partial and stale review coverage. Verify that a content review covers the unresolved scope, applicable evidence is reused, and blocking findings stop the commit. Verify the receipt records the actual reused and newly run reviews.
- [ ] P40-04.g: After review change the selected content, parent or branch separately while the caller still reports the approved state. Verify the shared executor observes the difference and creates no stale commit. Recheck only affected scope. An unrelated edit and an unchanged authorized retry require no extra approval. Verify checkpoint selection without adding review.
