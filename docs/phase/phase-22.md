# Phase 22: Runtime Stabilization and Difficult Continuations

Status: planned
Selected: 2026-11-18 (Asia/Tokyo)
Owner: sm-workflow development
Checklist: [Phase 22 acceptance](phase-22-checklist.md)
Scheduled: after [Phase 38](phase-38.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24)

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
and left its exact slot open. The current roadmap schedules it after Phase 38.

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

### RepositorySync FixCheck preparation follow-up

- Partition the complete Scala diff within both the path count and typed input
  byte limits. Aggregate all partitions under the same candidate and check.
  Report a failed or incomplete aggregate when a partition fails or has no
  result. Keep the earlier diagnostics and successful partition results.
- Select the merge validation base using the actual parents and applicable
  validation evidence. Use the 1.0.1-SNAPSHOT integration as a regression:
  374 Scala paths with new text relative to the local parent and 12 relative
  to the remote parent. Reuse the earlier coverage only when its evidence
  applies to the incoming changes. Always include conflict resolutions and
  other unverified changes.
- Let the user defer a confirmed FixCheck preparation rejection for the exact
  candidate. Record that the check did not start and was deferred. Preserve the
  refusal, previous results and Session, and continue the selected Compile,
  Test and ordinary merge requirements.
- Show the effective FixCheck selection and its reason when planning and
  reporting a sync, including when the host setting disables it. Keep normal
  Compile and full Test when starting a sync with FixCheck disabled.
- Reconcile an explicit manual Git synchronization from
  `ValidationPreparationRejected`. Reproduce the 1.0.1-SNAPSHOT FixCheck
  preparation refusal, then commit and push the candidate manually. Ordinary
  Advance currently returns 409 because it still expects a pending merge.
  Reconcile through the existing Session when its retained candidate contents
  and both parents are present in the observed commit, the worktree is clean,
  and the local, tracking, and live remote tips agree. Preserve the existing
  history and report external convergence separately from checks and reviews
  that were not performed.

## P22-19 — Automatic cleanup and retention after completion

Prevent completed work from accumulating disposable files across GoalPhase,
delegated Tasks and RepositorySync. Record the owning Session or Task, the
exact output location and its purpose when creating a scratch directory,
validation copy, intermediate build output or temporary runtime. Identify
which outputs a later Step, consumer or recovery operation still needs.

After recording completion and securing required evidence, automatically
release disposable outputs with no remaining consumers. Apply configurable
retention periods by output class and outcome to the rest. Measure age from
recorded completion. Define and document defaults during implementation.
Revisit due items in bounded batches on subsequent runs, including after a
restart. Missing ownership, completion or policy information means retain.

Recheck ownership, leases, references and path containment before removal.
Protect active, paused, resumable and uncertain work, unresolved failures,
operator holds, user changes and delivery inputs. Do not follow symlinks or
sweep entire `target`, `.codex-workflow` or temporary directories. Report
unattributed legacy files for inspection. Use [Phase 7.2](phase-7.2.md) for
Git worktree retirement, [Phase 6.4](phase-6.4.md) for evidence retention
and the owning cache manager for shared CAR caches.

Provide a dry run with candidate paths, owners, reasons, retention deadlines
and estimated bytes. Record removals, skips, failures and observed free-space
change separately. A partial cleanup must be retryable without replaying work,
changing the recorded result or reopening a completed Phase.

Exercise nested validation checkouts containing source/target, duplicate
ScalaDoc output, suite work directories and session candidates. Separate
durable evidence from copies even when both historically lived under tasks.
Register nested outputs once and preserve references across retries. Test
fixtures must release their own data even outside a workflow. For managed
session candidates consult their actual lifecycle owner. Only temporary
dependency worktrees with explicit retirement intent enter Phase 7.2.
Report storage per owner and distinguish peak usage from residual growth.

### First managed build output

Scoped consumer Compile creates a private adapter input directory for each
request. The CNCF File creation result establishes whether this invocation
created that directory. After the exact Compile exits successfully and sm-workflow
reads back its stored verified result, release the Cozy child generator launch requests
listed by the matching generation evidence. The raw Compile report, child
results, generator resolution audit, generated Scala, worktrees and published
artifacts remain available. The completion response reports each deletion or
hold separately from the build result. Existing directories and interrupted,
failed or unverified builds retain their files. Other build outputs still require
an explicit ownership and retention contract.

## P22-20 — Workflow State Integrity

Make invalid input correctable without damaging the last valid workflow
state. Apply one contract to GoalPhase, GoalTask, DelegateTask, RepositorySync
and Standalone Fix, including launch, claim, acknowledgement, result submission,
Advance and recovery where supported. Qualify the installed paths as well as
the underlying storage operations.

### Control parameter inventory

Inventory every control field at each public operation, caller adapter and
durable transition. Record its owner, authoritative source, type, validation
point, persistence lifetime, current consumer and disposition. Account for
Session and WorkOrder IDs, revisions, workspace roots, paths, evidence
references, launch arguments and the next operation. Classify each as
runtime-derived, an external observation, or an explicit semantic or authority
decision. Remove redundant caller inputs. Resolve derivable data once from
the admitted context and pass it mechanically. Validate external observations
against the issued work. Reject conflicting legacy values before mutation.
Extend P22-12 beyond response paths and retain P22-15 configuration isolation.

### Admission and persistence

1. Parse and decode at the owning boundary. Construct validated value objects
   for identifiers, revisions, paths and references. Report the offending
   field, expected constraint and correction without exposing sensitive data.
2. Resolve references against the intended owner, repository, workspace,
   candidate and authority. Validate business relationships and the proposed
   transition, including work start, prior results and expected revision.
   A syntactically valid path in the wrong workspace must fail here.
3. Validate the complete successor and its ability to encode, reload and
   determine a next action, explicit wait, recoverable error or terminal
   outcome. Publish it atomically against the expected revision. Ensure
   required referenced data is durable before making the state current.
   Use existing storage and concurrency controls.
4. On invalid input, leave the accepted revision, pending assignment,
   evidence, counters and authority intact. Record diagnostics separately.
   Allow corrected input under the same current assignment without a new
   Session or repair charge. Reconcile a stale revision against current facts.

For external effects, retain intent before execution and the observed result
before acceptance. A crash or missing receipt must leave an identifiable
unresolved effect. Never rewind Git, reissue a publication or discard a
valid result because a subsequent save failed. If a stored successor is
unreadable, preserve the record and expose the last verifiable state and
later observations to [Phase 37](phase-37.md). Use its reconstruction policy
and the [Phase 40](phase-40.md) explicit restart boundary.

### Work-specific result validation and correction

Use Cozy P98-03-views to qualify the admission side of
[P17-07 reviewer result delivery](phase-17.md#reviewer-result-delivery-p17-07).
The attempted independent re-review submission carried `completed` despite
a passing summary. The generic conflict about the review report or target
did not identify which input to correct.

Derive the expected result type from the issued assignment. Construct
distinct validated values for implementation outcomes and review verdicts.
Validate before adapter submission and again at the receiving operation
before any workflow state change. For a review or re-review, reject
`outcome=completed` with the field, actual value, permitted verdicts for the
issued kind and correction route. Distinguish a malformed verdict from a
wrong reviewer, stale candidate or inconsistent findings. Keep the original
rejected input as diagnostic evidence. Never convert it to approval.

Allow the original reviewer to correct the format for the same pending
assignment, attempt and candidate in the same Session. Recheck attribution,
independence, evidence and current revision before admission. Preserve
applicable validation, pending work and repair counts. Accept the valid
result once, reconcile duplicates against the recorded decision and reject
conflicting or superseded results. A changed review target requires normal
reassessment.

## P22-21 — Automatic Plan Scope Adjustment

Let GoalPhase extend the current Step's `ownedPaths` in the same Session
when implementation or validation reveals a file needed to meet an
already approved requirement. The runtime owns the adoption decision.
Reuse the existing Plan revision mechanism without requesting a Human
`AdoptPlanRevision` decision for a qualifying adjustment.

1. Identify the exact additional paths, intended edits and the existing
   acceptance criterion they serve. Use a diagnostic, dependency or other
   concrete evidence to establish why the current paths are insufficient.
   Check the cumulative additions against the original authority, including
   explicit exclusions, workspace boundaries and competing work.
2. Automatically adopt necessary source, test and fixture paths and limited
   build wiring within that authority. Assess the effect of the proposed
   edit. A build file name alone never authorizes unrelated changes.
   Preserve the objective, acceptance conditions, required checks and
   review obligations. Check the actual diff against the recorded purpose.
3. Request a Human decision for a changed objective or acceptance condition,
   a repository outside existing authorization, or expanded publication,
   deployment or execution permissions. If necessity or authority remains
   unclear, explain the unresolved difference before editing the added path.
   Preserve the current candidate and Plan if the change is declined.
4. Under P22-20, persist one successor Plan revision before the additional
   edit. Record the prior revision, path delta, rationale, supporting evidence,
   decision and affected checks. Keep staged and unstaged work, accepted
   Steps and repair history. Reuse applicable evidence, repeat affected
   checks and independently review the resulting candidate before commit.
   Resume without reissuing completed work or charging a repair for the
   scope adjustment itself.

### Regression reference — Cozy P98-02

Use an isolated fixture based on Cozy `1d340300` and Phase 98 Plan revision 1.
Retain the in-progress SalesOrder command and typed adapter edits. Reproduce
the case where compilation succeeds but CNCF startup fails because the
`salesOrderCqrsFixture` generator omits the existing canonical component ID.
The Step covers the fixture and modeler sources, while the generator call
lives in the repository root `build.sbt`.

Expect automatic adoption of revision 2 adding only `build.sbt` to P98-02
for passing that ID to the generator. Exercise regeneration, compilation,
the CNCF command runtime test, the required test suite, independent review
and local commit in the same Session. Verify that a request to disable
validation or add a publication effect in the same file cannot follow the
automatic route. Keep the rule independent of Cozy, Step IDs and filenames.

## P22-22 — Migrate remaining internal IDs to UniversalId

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

## P22-23 — Native candidate CLI qualification

On 2026-12-22 the Human deferred the five failing cases of
`GoalPhaseNativeCandidateCliSpec` to stabilization. They were observed on
`5ae70e72` with CNCF `aa95eecd`, in an explicitly selected run that the
Human then chose to stop. The ordinary `test` selection excludes this suite
and passed on the same source.

- close an owned Step against actual integrated HEAD while retaining
  unrelated edits and scoped whole-Phase evidence
- close a Step with its already committed merge after checks and independent
  review of the owned change
- reject a foreign staged document before any selected staging or checks
- reject unrelated replacement history before staging or checks without
  rewriting accepted Steps
- refuse review completion after actual HEAD or the global index drifts from
  the retained candidate

Original result: every case stopped when the fixture started the runtime with
`--component-dev-dir`. CNCF returned `configuration.invalid`: "Packaged Scala
tools require the actual selected CAR archive".

The cause was in the specification. The fixture still used the retired
development launch and sent no execution observation with its submissions. It
now launches the packaged CAR, sends the observation for the issued role, and
expects a repeated whole-Phase request to equal the first one, including its
provider notice. On 2026-12-23 all five cases passed in one selected run on
`5afee029` plus the corrections later committed with this record. The CNCF
change that began refusing the old launch was not identified. Close this item
after the five cases pass again on the committed source.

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

### Phase 37 recovery on the standard configuration

`NativeStandardSessionReconstructionCliSpec` was added on 2026-12-25 and has never
run, so its fixture is unproven. It repeats the GoalPhase recovery cases with the
installed command on a host without a runtime definition. The estimate is about 20
minutes. [Phase 37](phase-37.md) lists what was confirmed by hand and in-process.

### Run of 2026-12-23 in the sm-workflow repository

The `sm-workflow` repository recorded this run under the same number before the
two histories were merged on 2026-12-24. Its results belong to `5ae70e72` and
the corrections named below, not to the merged source.

On 2026-12-23 the Human put the remaining corrections of specifications outside
the ordinary `test` selection on hold and assigned them to stabilization.
The run covered 17 previously unrun suites on `5ae70e72` with CNCF `aa95eecd`:
232 cases passed and 27 failed. Corrections were then made in the
specifications, with one product correction. Later runs used the local CNCF
`0.5.8-SNAPSHOT` published on 2026-12-22 at 21:33 JST.

These suites passed in full after correction: `Phase69ProgramImpactSpec`,
`NativeDelegateTaskDeliveryCliSpec` and
`NativeDelegateTaskScopeCorrectionCliSpec`.

#### DeterministicRepairSpec

The last completed run had 36 passes and 7 failures. Corrections followed for
the cases marked "corrected". They compile, but two attempts to rerun this
suite were stopped before any of its cases reported, so their results are
unknown.

| Case | Observed cause | State |
| --- | --- | --- |
| format the early Metals repair before compiling, testing and reviewing | Review checks no longer carry inline output | corrected: reads the public review excerpt |
| retain one accepted revalidated edit and an unchanged pass | The fixture review had no execution observation | corrected |
| retry formatting after a syntax repair | Failed checks no longer carry inline output | corrected: reads the structured diagnostics |
| run default Scalafix after Metals returns no edit | Product defect: compiler text `{` was placed unquoted in a regular expression, and Advance failed with `PatternSyntaxException` | corrected in `ScalaMetalsRepair`, with a new regression case that has not run |
| restore the original file after diagnostic repair and formatting fail revalidation | Scalafix was selected but reported no program definition for the admitted workspace, profile and operation, so no formatted candidate was compiled | open: decide whether fixture configuration or product owns it |
| derive an exact token deletion from real pinned Scalafix | After the fixture enabled FixCheck, automatic repair skipped the failed check as `unsupported-check-kind` and issued a semantic repair | open: establish the intended owner of this repair |
| preserve legal Scala 3 leaves while repairing an indented structural body | A failed `scala-lint` check gives its repair worker neither output text nor a recognized diagnostic | open: likely needs a product decision on exposing lint violations |

#### Other open cases

- `NativeCommonDelegateTaskCliSpec` (3) and `NativeDelegateTaskRequesterCliSpec`
  (1) fail at startup with an installed command. The messages reject the
  `AiRuntime` component identity or require an OpenAI routing profile.
  `NativeDelegateTaskScopeCorrectionCliSpec` had similar failures and passed
  once its fixture declared the companion capabilities and isolated the user's
  home configuration. Whether that also corrects these four is unconfirmed.
- `NativeSemanticResultProjectionCliSpec`, "read a selected real issued work and
  file artifact using the packaged public Operation", stops at "fixture must
  retain its exact issued work". It was not in the original run and its cause
  is not established. Design adoption missing from the fixture is one candidate.

Rerun `DeterministicRepairSpec` first, then attribute the open cases to a
specification or product owner. Do not weaken or skip a check to obtain a
pass. Preserve the original failed results.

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

## P22-27 — P17-07 requirements planned separately

The `sm-workflow` repository added three requirements to P17-07 while that Step
was completed in `sm-workflow-dev` at `2fdfb544`. The accepted Step did not
examine them. They were kept here when the histories were merged on 2026-12-24.
No result is claimed. The design remains in
[Shared routing](phase-17.md#work-start-acknowledgement) of Phase 17.

**GoalPhase launch fidelity.** Exercise implementation, repair, review and
re-review through the installed adapter. Pass generated launch arguments
without AI transcription. Substitute a nonexistent path and remove the
read-only directive in separate cases. Reject both before worker launch
and retain the discrepancy. Verify normal delivery uses the issued path.

**Work start acknowledgement.** Exercise Prepared → Launched → WorkStarted
→ Completed → Accepted for implementation, repair, review and re-review.
Verify that launch alone grants no work start and completion alone grants
no acceptance. Drop the acknowledgement response, read back the recorded
decision and redeliver it once. Verify one start, rejection of a crossed
worker, attempt or candidate, and no work on a superseded attempt.

**Reviewer result delivery (Cozy P98-03-views).** Exercise review and
re-review through the installed adapter. Confirm that each worker receives
the correct result contract and that its verdict, findings, summary and
evidence references reach the owner without parent AI transcription.
Exercise both acceptance and a request for repair. Replay a passing summary
with `outcome=completed` and verify no automatic conversion to `accept`,
parent rewrite or duplicate review. Route correction to the same reviewer
and verify the original and corrected submissions remain attributable.
Confirm exactly one acceptance under
[P22-20](#work-specific-result-validation-and-correction).

## P22-28 — Synchronization completed by a person after its accepted review

Moved from [Phase 37](phase-37.md#qualification-record) on 2026-12-25. The user
accepted this case as an exception to P37-04-AC-03 and P37-05-AC-03.

A RepositorySync Session holds an accepted review of the merged result and has no
commit intent. A person then commits and pushes exactly that result, or an older
copy of the store is restored after the Session did so. Every selected ref shows
the accepted result, but Advance refuses because no merge is pending. It changes
nothing, and its message names neither an owner nor a next action.

Complete the same Session when the local ref and every selected remote ref show a
commit whose tree is the accepted candidate and whose parents are the reviewed
ones. Keep the accepted checks and review. Do not merge, commit, push or check
again. For any other tip, change nothing and report the difference and who
settles it. The change adds a completion without a commit intent to the
synchronization lifecycle, so include its storage, replay and closure.

The case "close on a result that all refs already show" in
`NativeSessionReconstructionCliSpec` keeps its expectation of completion and is
reported as not met until then.

## P22-29 — Installed repair path of Phase 36

Moved from [Phase 36](phase-36-checklist.md#evidence-and-open-items-of-p36-11) on 2026-12-29 with the
agreement of the user: P36-04-AC-01 to 04 and P36-10-AC-04. Specifications cover the rules.
What is missing are runs on an installed build:

- the path of every entry point: GoalPhase, GoalTask, DelegateTask, RepositorySync and both Standalone Fix entries;
- one real multi-module run with a Metals import, a Scalafix rewrite and the recompilation;
- the complete chain after a refused `Future` import and after timeouts;
- an interruption after a collection and one after an edit, each followed by an ordinary Advance;
- the single causes of the 29 unclassified exits of December 12 to 18, 2026.

## P22-30 — Continue repair diagnosis without a Human decision

The reference case is a RepairStep owning two documentation files. A test
outside that inventory failed and a diagnostic selection returned 403.
Neither observation identified a necessary edit or a choice for the Human.
A plain `decision-needed` submission nevertheless opened an ordinary Human
frontier. Preserve that historical result and any outstanding decision.

1. Add a typed internal `diagnosis-needed` continuation to the existing
   GoalPhase repair path. Bind it to the issued assignment, candidate,
   failed check, issue identities, available evidence and specific missing
   observation. Align native program repair prompts, result schemas, decoders,
   delegated handoffs and submission routing. Replace the binary instruction
   in `GoalPhaseNativeProgramRepair` that treats insufficient granted files
   alone as a reason to request a decision. Keep the current contract for
   older callers. Never reinterpret a genuine Human request as diagnosis.
2. Classify the missing evidence before persisting a Human frontier. Reuse
   retained validation diagnostics, `resolveGoalPhaseDiagnosticInformation`
   and authorized Evidence reads for the exact attempt. Preserve denials,
   missing coverage and uncertainty. A 403 is not evidence of its own cause.
   Enforce read permissions independently of edit scope. Never retry a
   forbidden selection through another route.
3. Return new evidence to the same repair. No new repair attempt, charge
   against the repair limit, validation replay, issue closure or Human
   question follows from diagnosis alone. Deduplicate repeated observations
   across restart. If no permitted evidence can advance the hypothesis,
   surface a typed diagnostic or configuration blocker with the missing
   evidence and a resume condition. Wait for a relevant change without
   spinning or requesting a generic approval.
4. Keep the original candidate, required checks, independent review and
   convergence controls. Route proven missing edit paths through
   [P22-21](#p22-21--automatic-plan-scope-adjustment). Preserve its structured
   proposal semantics, including automatic adoption where eligible. Keep
   actual changes of authority or acceptance and exhausted repair limits
   on their existing decision routes. Apply [P22-20](#p22-20--workflow-state-integrity)
   before committing transitions. An unanswered Human choice still requires
   genuine direction. Resumption alone grants no extra rights.

## Delivery method

Select one coherent failing path. First establish its end-to-end isolated
behavior using the normal runtime-owned build/publication/validation route;
then run required broader checks and independent review. Reuse existing owners
and attributable results. No second resolver, repair controller, execution
lifecycle or approval gate is introduced by this plan.

The already accepted Phase 8 work remains usable at its actual accepted scope.
This Phase is not a retrospective completion condition for earlier delivery.
