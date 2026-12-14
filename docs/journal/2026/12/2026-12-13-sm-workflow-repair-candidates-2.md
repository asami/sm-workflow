# sm-workflow repair candidates after the Phase 34 maintenance pass

This second set follows the [previous repair candidates](2026-12-13-sm-workflow-repair-candidates.md).
The P17-15 cases expose four different decisions. A repair can make progress
inside one failing test. A continuation can acknowledge an earlier stop.
A tool can fail before launch. A supplier can finish before the requester
learns of the delivery. Each decision needs evidence specific to that boundary.

## 1. A recurring test name hides progress inside the test

**Implemented — repair trend classification.** In the CNCF delegation
`P17-15-CNCF-SCALA-WORKSPACE-20261213`, the same large-worktree test
covered BSP discovery, Metals, recompilation, Scalafix and Scalafmt.
Metals added the missing import and the changed source compiled. Later
failures concerned the SemanticDB location and the compatibility of
Scalafix with the Scala version. The retained finding still identified
the same failed test. Four identical finding sets satisfy the stall rule
in `GoalPhaseRuntimeRepairControl.Context`.

**Proposed repair.** Have the check adapter attach a stable failure identity
to each finding. Use the check, suite and case, the failed operation or
assertion, and the normalized diagnostic code or cause. Keep completed
milestones separately. Exclude volatile paths, timestamps, generation IDs
and candidate hashes from cause equality. Retain the original receipts for
attribution. Prefer typed tool results over text matching.

Compare findings within the same repair objective. A newly completed
milestone followed by a different failure is progress. A case name alone
is insufficient evidence of divergence. If older receipts lack detail,
retain that uncertainty and continue within the existing budget. Preserve
detection of a persistent cause, alternating causes and sustained growth
of unresolved findings. Splitting one fixture into more tests would only
address this particular producer.

The [repair trend policy](../../../spec/runtime-owned-repair-control.md#minimal-runtime-policy-v1)
uses the selected check and retained assertion site or compiler diagnostic site
for comparison. The complete report remains available to the repair. A report
without a comparable site leaves the trend unknown.

**Regression.** Replay the P17-15 sequence under a single test name.
Expect automatic continuation through the distinct failures. Also exercise
four repetitions of one cause with changing temporary paths, an A/B/A/B
cycle and a growing unresolved set. Each genuine divergence must still stop.

## 2. One new failure reopens an acknowledged trend

**Implemented — DelegateTask continuation.** At 5/10 the generation 6 decision
covered observations from generations 3–6. After `ContinueRepair`, the
generation 7 decision at 6/10 used generations 4–7. Three observations
had already contributed to the previous decision. Only one was new.
The two stops therefore provided little independent evidence of a stall.

**Proposed repair.** In the [DelegateTask continuation contract](../../../spec/delegate-task.md),
bind an accepted trend continuation to the last acknowledged observation
reference and repair scope. Persist this boundary with the accepted
direction. Reconstruct it on replay from the exact retained decision where
available. Keep the full observation history for audit and count only fresh,
distinct observations toward the next trend stop. Repeated reads or retries
of the same result must not advance that window. Apply the same semantics
where other workflows share the trend evaluator.

Continue ordinary in-scope repairs automatically until fresh evidence
establishes divergence or the cumulative limit of ten is reached. Preserve
all counters, applicable successful checks and failed attempts across
continuations. Separate unresolved process effects and genuinely new
authority from trend decisions. An existing pending Human decision still
requires its supported admission path.

GoalTask and DelegateTask keep the acknowledged observations in the admitted
direction. Completion of its authorized Repair starts a fresh trend with the
same cumulative allowance. This works with previously stored directions.

**Regression.** Admit the generation 6 direction, restart the host and
replay generation 7. Expect no new trend question from the overlapping
window. Verify that a fresh full window of repeated failures can stop,
that `Defer` holds the task, and that continuation at 9/10 leaves exactly
one ordinary repair available.

## 3. A workspace refusal becomes an indefinite Metals wait

**Partially addressed — integration verification pending.** The consumer
P17-15 record `scala-metals:297:result` identifies a CNCF workspace
snapshot refusal before BSP launch. The worktree exceeded the aggregate
size limit and contained nested links. The generic refusal lost the first
failing gate. The resulting `UNKNOWN` held the Session in `phase.Repair`,
outside validation recovery. The original missing `ContinuationIdentity`
import remained actionable.

**Proposed repair.** CNCF should bind direct tools to relevant inputs,
retain bounded preimages for permitted writes and preserve compiler/BSP
candidate agreement. Report the failed stage and reason. In sm-workflow,
retain the distinction introduced by `2975ab7b` between proven prelaunch
refusal and uncertain execution. On ordinary Advance, consume a proven
refusal once and pass the original diagnostic to ordinary repair. For
legacy records require positive evidence of prelaunch failure. Missing
process fields alone cannot establish this. For genuinely uncertain effects,
collect termination and changes against the original attempt before retry.

**Regression.** Exercise the old refusal, an unconfirmed process and a
changed candidate. Verify idempotent continuation and preservation of the
failed check and applicable successes. With the published CNCF artifact and
the installed sm-workflow CAR, qualify a large real worktree with unrelated
nested links through BSP, Metals Quick Fix, recompilation, Scalafix and
Scalafmt. Verify the original Session can leave Wait without a new Start.

## 4. ReturnReady leaves the requester waiting for a worker launch

**Open — delivery and notification.** For
`P17-15-TEXTUS-AI-EXPLICIT-FAMILY`, the supplier had a formal
`ReturnReady` at revision 38 and a published artifact. Its chat asked for
permission to notify the requester, whose last visible question still
concerned launching the worker. Reading the retained handoff allowed the
requester to verify the delivery. The observation alone does not identify
whether the caller, transport or runtime imposed the extra question.

**Proposed repair.** Capture the original authorization reference, task,
return destination and permitted result fields at dispatch. Carry them
through covered repairs and check them at return. Use the authorized
notification route directly when they match. If transport cannot deliver,
expose the precise reason and an authorized, durable return reference.
Before asking about stale work, reconcile the matching destination result
through the public delivery operations. Deduplicate by request, destination
Session and return revision. Independently verify the candidate, checks,
review and artifact identity before consumer adoption.

**Regression.** Cover a normal return, a covered repair, lost or duplicate
notification and a requester restart. Expect one delivery observation and
one adoption without a second worker launch or publication. Reject a stale
artifact, and request a decision only for uncovered disclosure or changed
authority. A ready return alone cannot satisfy consumer integration.

## 5. Validation setup consumes the ten-repair allowance

**Open — DelegateTask repair accounting.** The CNCF P17-15 delegation
reached 10/10 at generation 11 and offered `ContinueOneRepair`. Three
of the ten submitted repairs concerned only the private validation
environment. Repair 05 selected sbt for Metals, 06 corrected the SemanticDB
output path and 07 selected a compatible Scalafix version. The candidate
tree remained `09df681216d75362a86a9a20559d71920ac54a98` across
generations 5–8. Changes to the checked-in test fixture are a different
case because they change the candidate delivered to the consumer.

`StandaloneFixExecution` admits a repair batch before the next inspection.
The existing ordinary-count exemption still increments the automatic
counter in `GoalPhaseRuntimeRepairControl.admitBatchC`. Improving the
trend classifier in section 1 alone would still exhaust this allowance.

**Proposed repair.** Give validation setup and retries a distinct runtime
operation. Bind it to the failed check, candidate, environment revision
and original attempt. Verify the candidate and check contract before and
after the operation. Require attributable evidence of the setup change
or a confirmed no-effect retry. An unchanged tree or a worker's summary
alone cannot establish eligibility. Keep a separate bounded attempt count
and termination reason for validation recovery. Show both counts to the
caller. Preserve all failures, and rerun checks affected by the changed
environment. Deduplicate replayed results by attempt identity.

Count product, tracked test and build changes, including mixed repairs,
against the ten-repair ceiling. A test edit adding retry logic counts once.
For the generation 11 Metals case, allow at most one additional fixture
attempt after confirmed termination, complete empty effects and unchanged
inputs. Require the exact `scala.concurrent.Future` action, observed edit
and successful recompilation. A Java-only response must still fail after
the retry. Stop on uncertain effects and reconcile them before proceeding.

**Regression.** Replay the ten submissions under the proposed policy.
Expect seven candidate repairs and three setup operations when the
evidence qualifies. Verify the tenth actual repair still exhausts the
budget. Exercise duplicate delivery, repeated setup failure, a changed
test assertion and an inconclusive tool result. Preserve the historical
10/10 decision and its existing continuation options during migration.
