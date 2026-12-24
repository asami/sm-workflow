# Phase 22: Runtime Stabilization and Difficult Continuations

Status: planned
Selected: 2026-11-18 (Asia/Tokyo)
Owner: sm-workflow development
Checklist: [Phase 22 acceptance](phase-22-checklist.md)
Scheduled: after [Phase 25.5](phase-25.5.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24)

## Allocation and priority

On 2026-11-19 the Human explicitly approved a FORMAL Phase 8 local release
without additional validation or review. This Phase now owns all remaining
unverified portions of the original thirty requirements, as well as the
Workflow management problems described below. Additional release checks are
NOT RUN — USER-APPROVED; no historical failure or unverified condition becomes
PASS. Phase 8 is a valid released predecessor. This Phase's completion and
native management reconciliation are not retrospective Phase 8 release gates.

The following paragraph retains the earlier 2026-11-18 allocation direction;
the explicit 2026-11-19 release disposition governs its remaining obligations.

The Human selected a separate stabilization Phase for difficult residual work.
Phase 8's performance/cost improvements remain required, and Phase 8 continues
through its normal Steps rather than forced closure. Finish a useful bounded
Step and continue to the next instead of expanding one repair indefinitely.
Reach prioritized API-use delivery through the existing Phase 8 -> Phase 8.1 ->
Phase 9 order. The 2026-11-18 allocation placed this Phase after API delivery
and left its exact slot open. The current roadmap schedules it after Phase 25.5.

This transfer covers difficult generalization, robustness and extended assurance.
Required Phase 8 performance/cost behavior and bounded representative acceptance
stay in Phase 8. Authored source, a local publication and older checks do not
establish connected qualification. Accepted Steps, source changes, Sessions,
failed/UNKNOWN observations and repair counts retain their actual meaning.

## Phase 7 operational qualification

P22-11 carries the remaining connected delivery case from the 2026-11-22
[Phase 7 operational integration](phase-7.md#operational-release-follow-up--2026-11-22).
The selected case is `Phase7ManagedDevelopmentSpec`'s
“keep passing canonical checks from certifying B and attribute correctly bound
B failure.” After admitting the fixture's owned capture workspace, its
`DirtyPostCommit` branch reached the retained commit and blocked publication.
The fixture still expects inline exit codes in a compact public receipt.
Confirm actual selected check results through the owning retained-capture route,
then verify that changing tracked or untracked B source after its accepted
commit cannot trigger publication or certify A. Retain the independently
observed B failure and the passing connected delivery case. Record the original
failed test results and complete the unfinished assertions during stabilization.

## Phase 6.8 delegation operational qualification

P22-14 inherits operational-only confirmation from
[Phase 6.8](phase-6.8.md#formal-closure-and-operational-carry-forward):
the actual live leg of P68-16 and the real-environment portions of P68-14,
P68-22 and P68-33. Keep the 6.8 controlled checks and formal closure in its
original Session. This item is separate from P22-11 and does not reopen 6.8
or gate Phase 17's controlled release readiness.

Use an ordinary, explicitly authorized existing-chat delegation when
available. Retain the actual installed build/skill/ABI/settings, request and
destination identities, selected checks, commit, required local publication,
result return and requester artifact adoption/re-entry. Record actual
activation separately from commit or publication, and avoid replaying
completed effects. If actual live recovery provenance is relevant, use only
independently attributable evidence and separately authorized recovery;
otherwise leave that portion unverified. Reuse equivalent Phase 17 or
ordinary-use evidence, and distinguish checked, skipped and unverified.

## Caller results and on-demand diagnostics

P22-12 removes redundant parameter handling to reduce the data the AI caller
has to receive, retain and pass through each workflow call. In Phase 28.1's
`projectSemanticWorkResult`, the caller carried the saved response and stderr
paths in its shared invocation context and forwarded them with progress events.
These paths describe the call's outputs.

Remove `responseReference` and `stderrReference` from invocation context,
intermediate progress, caller handoffs and ordinary return values. Remove the
logic that copies or interprets these path parameters. Return the short values
needed to continue, such as the outcome and next issued action, directly as
structured fields. Keep the existing call and return indicators.

When diagnosis requires more detail, query sm-workflow through a read
Operation. Reuse `EvidenceService.readEvidenceRange` for bounded reads of
managed Evidence and the selection model of
`GoalPhaseService.resolveGoalPhaseDiagnosticInformation` for focused diagnosis.
The latter operates on retained failed-check context for an issued RepairStep.
For caller-owned `response.json` and `stderr.log`, connect the capture to
managed Evidence at save time. The caller program associates the files with
the exact invocation or attempt using the existing result or Evidence
identity. The read Operation resolves that association without an
AI-supplied filesystem path.
Project only the requested data into a suitable format, for example selected
response fields, a structured error summary or bounded matching stderr lines.
The ordinary path completes without fetching those details. The read has no
effect on Session progression or the original execution.

Verify a successful projection can continue from its ordinary result alone.
For a failed call, verify that the read Operation returns selected diagnostics
from the exact attempt, including when a Session contains multiple attempts.
Confirm both routes omit the path parameters throughout ordinary processing.
Compare the information delivered to the AI and the required caller handoffs
before and after on these cases so any reduction is grounded in observation.

## Hygiene and related-project warnings

P22-13 inventories Hygiene and build warnings in sm-workflow and the related
projects that supply its build, validation or runtime. Identify the affected
repositories and current warnings at stabilization start.
Inventory every unresolved Hygiene entry in each in-scope repository's
`docs/journal`, including entries unrelated to a current build warning.
Reconcile duplicates and already-resolved items against current evidence.
Select a bounded subset for this Phase under the existing
[Phase 23 Hygiene policy](phase-23.md#hygiene-selection-during-stabilization-planning--2026-11-19).
Record the selected items and their acceptance conditions. Keep unselected
items open with their original owners.

Attribute each warning to its emitting build step and producing repository.
Prioritize compiler warnings in production and test sources, together with
warning noise in the normal connected build and validation path. Fix selected
warnings in the owning project or generator, under its existing configuration
and validation route. Keep unrelated maintenance in its existing backlog.

Pass the affected producers' build checks and confirm that the selected
warnings are gone in sm-workflow's connected validation using the fixed
artifacts. Update the original Hygiene dispositions with attributable
results. Keep any unresolved Hygiene or warning explicit with its owner and
reason.

## Selected residual work

| Item | Work and acceptance boundary |
| --- | --- |
| P22-01 | Continue the same admitted work after operational conditions change by constructing a compatible runtime from the actual declared environment and source. Use the existing source-succession, publication, artifact-selection and resource owners. Require actual current provenance and affected checks; preserve earlier applicable results and original authority. A changed tree or artifact alone is not a new Human decision. Uncovered authority and unknown effects remain explicit. |
| P22-02 | Generalize captured validation ordering and its historical compatibility through the existing qualification owner. Preserve required check identities, kinds, ordinals, grants, old wire formats and immutable historical receipt order. Complete and qualify the retained source-only supplement. Phase 8 retains its necessary failure-first validation and cost-reduction delivery. |
| P22-03 | Resolve source-history normalization failures involving several managed comment blocks through the existing rule and public result-collection/recovery owner. Preserve original dates/authorship, actual successful prefixes and failure/UNKNOWN history. A normalization failure must not become an unexplained perpetual repair loop or a reason to rerun successful product checks. |
| P22-04 | Finish extended connected qualification of the transferred stabilization features, including real current-runtime construction, stale/crossed provenance refusal and same-Session continuation. Retain Phase 8's bounded checks and actual instructions/cost observations at their own scope; do not move its required acceptance wholesale here. Close with bounded residual dispositions rather than recursive assurance work. |
| P22-05 | Resolve or explicitly disposition every remaining unverified part of original Phase 8 completion rows 1–30, using the preserved per-row requirement/evidence/residual inventory. Retain bounded successes at their actual scope, including fourteen checks and FULL 2,980 tests / 284 suites. Do not claim all thirty criteria passed or invent comparative cost/provider usage. Preserve separately allocated Phase 9, 13 and 11.2 ownership. This is successor assurance, not a condition for the approved Phase 8 release. |
| P22-06 | Reconcile the accepted FORMAL release with retained native management state through existing public owners. Provide an explicit disposition for unresolved issue carryover, including original issue 8 and failed extended qualification ordered-validation:1918, without treating declined/not-reviewed as resolved or manufacturing PASS. Preserve the native independent review's decision-needed outcome, Session, Plan, accepted Steps, failures/UNKNOWNs, repair count 10/10 and successful results. Avoid re-Start, accepted-result replay, duplicate commits/effects and private-state edits. A valid approved NOT RUN release remains consumable by successors. |

The operational requirement is successful execution under the current supported
conditions when an appropriate environment can be built. Preserving a historical
condition is not itself the objective. Historical adoption remains evidence about
its original subject; a reconstructed runtime needs current evidence without
pretending that an old target-specific answer was a new Human answer.

P22-05 consumes the connected routine Step ADMISSION qualification planned in
[Phase 25.2 P252-05](phase-25.2.md#p252-05--short-step-validation-through-cncf-typed-sbt)
for the corresponding Phase 8 requirement. Reuse the result at its observed
scope and keep the remaining Phase 8 rows and historical results attributable.

## Preserved implementation and qualification boundary

The starting material is the released Phase 8 work, including its canonical
source-succession/artifact-applicability and qualification execution-order
supplements. The final bounded native validation completed Compile, TestCompile,
eleven selected connected batches and FULL successfully. Earlier source-only
observations describe an intermediate state. Generalized reconstruction,
historical ordering robustness, extended artifact replacement and the remaining
per-row conditions are still unverified. Assess each retained result at its actual
scope rather than assuming every connected scenario passed.

The original Phase 8 native Session is
`a38c308c60a36de8c7b33336ca8641c7`, Plan
`phase-8-runtime-practical-closure-20261117@1`. Its final retained repair accounting is
10/10 and its actual native state is `Human`, with issue 8 `OPEN/UNRESOLVED`.
The independent Step review returned `decision-needed`; no integrated Phase
review or native Phase terminal transition is claimed. This transfer neither
refunds that allowance nor authorizes an eleventh
attempt, re-Start, accepted-result replay, private-state editing or replacement
of the old consumer Session. Future Phase execution has its own normal admission
and keeps this origin/history attributable.

Operational artifacts stay under
`~/backup/work.d/YYYY/MM/DD/sm-workflow/<target>/`; they are not stored in
`docs/journal`. The [Phase 8 evidence map](../notes/phase8-requirement-evidence-map.md)
and [qualification design](../design/phase8-qualification-connection.md) retain
the original requirements and the distinction between authored and verified work.

## Session and Task configuration isolation

Mac mini owns P22-15 and P22-16 on the existing Phase 22 schedule. These
Steps carry forward the stabilization work from the former P36-03 and
P36-04 proposal. Air can proceed with Toolchain Runner P1-07 independently.
Reuse the fixture and
verified evidence from the [Cozy Phase 97 startup bug fix](../journal/2026/12/2026-12-14-sm-workflow-repair-candidates.md#expired-workspace-bindings-block-cozy-phase-97-startup).
These Steps do not delay Cozy Phase 97.

### P22-15 — Eliminate temporary persistent writes

Audit GoalPhase, delegated work and RepositorySync, including callers,
generated helpers and failure paths. Separate confirmed writers from readers.
Ordinary operations must never create, patch, replace or restore Home or
project configuration, even temporarily.

Keep Session choices and durable store references in Session records. Pass
invocation-specific values through typed operation inputs. Derive Task bindings
from admitted scope and expire them when their owner finishes. On crash,
reconcile ownership before reuse or retirement. Do not delete user directories
or retained evidence. Remove any identified save/edit/restore paths from normal
callers, examples and helpers. Keep explicit operator provisioning separate.
Cover concurrent Sessions and preserve unrelated operator changes.

### P22-16 — Qualify the installed path

Exercise a Cozy Phase 97 equivalent on an ordinary checkout and linked worktree
through prepare, Start and first issued work. Exercise resume, delegated return
and repository sync separately. Verify no transient writes with a filesystem
write observer or read-only configuration fixture as well as before/after
comparison. Document recovery for existing installations and update the
caller contract. Do not require a project-specific workaround.

Exercise absent, valid and legacy configurations. Cover cancellation, restart,
concurrent edits and Task retirement. Verify that another Task cannot inherit
a grant and that operator changes survive interrupted work.

## P22-17 — Repository-wide FixCheck cleanup

Run FixCheck on all sm-workflow Scala production and test sources, including
untouched lines and shared fixtures. Resolve `NoOptionGet` (including paths
that can reach `None.get`) and the other active FixCheck findings. Investigate
unavailable analysis so the findings can be evaluated. Correct the owning
code or rule and qualify the complete source set with the active profile.
Follow the [structured failure and FixCheck rationale](../journal/2026/12/2026-12-16-fixcheck-and-structured-failures.md#model-absence-and-retain-structured-failure-information).
Phase 29 owns qualification of the new string-only `fail(...)` check.

## P22-18 — Defer a failed FixCheck after RepositorySync Start

Deliver this as immediate RepositorySync maintenance for operational use.
Phase 22 carries the resulting acceptance record.

Add an explicit decision to the existing public validation continuation that
defers a completed FixCheck failure for the current Session and candidate.
Preserve the failure, diagnostics, conflict resolution and applicable passing
checks. Record the user decision and continue the remaining validation and
ordinary merge progression through Advance. Show the deferral in the result.
Verify that the decision cannot carry over to another candidate, an unconfirmed
check execution or another type of check. Follow the
[RepositorySync deferral rationale](../journal/2026/12/2026-12-16-fixcheck-and-structured-failures.md#defer-one-failed-fixcheck-in-repositorysync).

## P22-19 — Migrate remaining internal IDs to UniversalId

Phase 22 owns the remaining identifier migration. The common process
execution and recovery work can proceed using the existing CNCF
`ProcessExecutionId` and typed caller context independently of this Step.

Inventory ID issuers and persisted references across GoalPhase, RepositorySync
and DelegateTask. Migrate workflow-owned Session, Workflow, Invocation,
WorkOrder, Request, Review, Continuation and Evidence IDs in groups. Use
distinct `UniversalId` types, allocate once via `IdGenerationContext`, and
serialize the canonical `.value` at storage and protocol boundaries. Reuse
shared CNCF identity types where applicable and coordinate any shared
contract changes with the owner.

Keep replay and idempotency keys stable when separating them from newly
issued IDs. Preserve plan and Step labels, user keys, Git and provider IDs,
and external references. Exercise new issuance and legacy lookup through
ordinary Start, Advance, retry and delegated return. Verify that reopening
an existing Session retains its original assignments, accepted results,
evidence and repair history without reissuing work or repeating effects.

## P22-24 — Heavy specification qualification

On 2026-12-24 the user moved the heavy specification runs of P17-06 to
stabilization. Their selected run on candidate tree
`148d6163e3d54a8abbcda1bc8d0700256d6f4ff3` was interrupted. It has no
accepted result and counts as not passed. Observations made before the
interruption are listed for orientation only.

| Suite | Observation | State |
| --- | --- | --- |
| WorkflowSbtOutputBoundarySpec | 3 cases reported as passing before the interruption | Rerun required |
| GoalPhaseDurableSbtAdmissionRecoveryOperationSpec | 1 case reported as passing before the interruption | Rerun required |
| WorkflowSbtCompletionSpec | 2 cases reported as passing before the interruption | Rerun required |
| RepositorySyncNativeMergeRepairContinuationSpec | 14 cases reported as passing before the interruption | Rerun required |
| IncrementalSbtFailureDiagnosisSpec | No report. It last passed on 13 December, before P17-06 changed the diagnosis code | Unknown |
| RepositorySyncRequiredLintContinuationSpec | No report. It last passed on 23 December | Unknown |
| NativePhase17EntryPointsCliSpec | No report. 4 of 4 cases passed on tree `b155e71f`, in a run that reached its time limit and was not accepted | Unknown |
| DeterministicRepairSpec | No report. In that same run on `b155e71f`, 8 of 43 cases failed | Unknown |

Six of the 8 failed DeterministicRepairSpec cases were changed and have no
accepted rerun. The other two are the packaged Scalafix cases. They are
ignored unless `SM_WORKFLOW_SPEC_FORMATTER_PROGRAMS` is set, so run them with
that setting. One new packaged case for procedure syntax has no result.

P17-06 also changed the code that reads durable check receipts. These suites
use that code and have no accepted run on the candidate:
WorkflowSbtCaptureSpec, BoundedWorkDurableSbtOperationSpec,
RepositorySyncDurableSbtOperationSpec,
GoalPhaseDurableSbtCompletionOperationSpec and
GoalPhaseDurableSbtFailureOperationSpec.

Two further specifications describe replaced behavior:

- VectorMembershipRepairSpec: 7 of 8 cases do not adopt the Phase and Step
  designs that the current workflow requires. Check whether they also need
  execution evidence.
- GoalPhaseValidationRecoveryOperationSpec: at least 3 of 7 cases expect
  output text inside the receipt, or a waiting result where the workflow now
  returns a failure. Its expectations were corrected in the Phase 17 repair of
  2026-12-24; confirm them with the full selection.

Correct VectorMembershipRepairSpec first. Then run the unknown cases on their own before the
full selection, so that test defects are corrected together. Record product
defects separately from test defects.

The `sm-workflow` repository uses the number P22-24 for a list with different
content and its own open cases, and also uses P22-20 to P22-23. Keep both
lists when the repositories are merged.

## P22-25 — Carried P17-07 qualification

On 2026-12-24 the user moved the missing evidence of P17-07 from Phase 17 to
stabilization. P17-07 is committed at `2fdfb544`. The five review issues are
not resolved, and no result is claimed here.

- **Routing and settlement (issue-10, 22).** Supply evidence bound to one
  candidate: reservation and settlement of the daily OpenAI allowance, the
  admission of a Claude proposal through a normal workflow, and the route,
  executor and usage contrasts for Review FIX and DelegateTask.
- **Common controller across the five callers (issue-14, 23).** Compare
  otherwise equal requests with and without compiler evidence, vary one
  property at a time, and exercise validation and re-review cycles. Compare
  renewal, restart, duplicate decisions and Defer.
- **Issue-13** records only that this missing evidence prevented acceptance.
  It closes with the two groups above.

Reuse the observations that P17-07 retained and obtain only the missing ones.

## P22-26 — Unconfirmed Phase 17 cases

On 2026-12-24 the user moved five unconfirmed cases from Phase 17 to
stabilization. Their implementation is committed. The cases have not been
observed, and no result is claimed here. Confirm them in this order:

1. **P17-06:** run the new routes through the installed skills, the installed
   `sm-workflow` command and MCP. This is the closest case to ordinary use.
2. **P17-13:** repair one compiler failure in the package through each of
   `sm-review-fix`, `sm-delegate-task`, `sm-goal-phase` and
   `sm-repository-sync`.
3. **P17-16:** in one connected case, verify intact external files after
   clean-up, range reads, failed-test selection and review. The size,
   exact-limit and damaged-record cases need an accepted run; P22-24 lists
   their suite.
4. **P17-18:** observe one packaged trace of an externally completed
   synchronization that a later Advance adopts.
5. **P17-12:** refuse a compiler-cause packet that is too large, and record the
   observed usage and timing of a common-cause repair.

A failure is a defect to correct in the owning workflow. The move from Phase 17
is not evidence.

## Delivery method

Select one coherent failing path. First establish its end-to-end isolated
behavior using the normal runtime-owned build/publication/validation route;
then run required broader checks and independent review. Reuse existing owners
and attributable results. No second resolver, repair controller, execution
lifecycle or approval gate is introduced by this plan.

The already accepted Phase 8 work remains usable at its actual accepted scope.
This Phase is not a retrospective completion condition for earlier delivery.
