# Force closure bug fixes

Date: 2026-12-11 (Asia/Tokyo)

## Phase force closure

The standard runtime could not dispatch the public force-closure service
during the manual closure of Phase 33. The existing service closed the
original Session through the explicitly configured runtime composition.
The fix should make the same operation available through the standard route
with the owning host's configured evidence and storage permissions.
[Phase 33 closure](../../../phase/phase-33.md#manual-closure) ·
[Force closure contract](../../../spec/workflow-force-closure.md)

Use a Phase with a pending Step review to check that the standard runtime
accepts the exact Human direction, retains the prior history and incomplete
work, and reports `ForcedClosed` on readback. Check that a delayed result
leaves the recorded closure intact.

## Step force closure

Investigate closing the current Step by Human direction within a GoalPhase.
Check how the runtime represents the outcome, preserves the Step's existing
results and unfinished work, and handles a result that arrives after closure.

Determine how the enclosing Phase should proceed when later Steps depend on
unfinished work. Capture that decision before selecting the fix and cover
both cases, with and without a dependent Step.
