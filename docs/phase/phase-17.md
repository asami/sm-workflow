# Phase 17: Task, Standalone Fix and RepositorySync Readiness

Status: closed on 2026-12-24 at `99772926`, with unconfirmed cases carried to Phase 22.
The whole-Phase check passed (3,647 tests, 0 failures) and the independent review
accepted the result. The user removed the carried conditions from the required
acceptance of this Phase. [P22-24](phase-22.md#p22-24--heavy-specification-qualification)
to [P22-27](phase-22.md#p22-27--p17-07-requirements-planned-separately) own them.
They remain unconfirmed.
Planned: 2026-10-26 (Asia/Tokyo)
Owner: sm-workflow development
Scheduled: immediately after [Phase 34](phase-34.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
Next: [Phase 37](phase-37.md) → [Phase 38](phase-38.md) → [Phase 36](phase-36.md) → [Phase 35](phase-35.md).
Predecessors: [Phase 6.7](phase-6.7.md) shared Task/FIX route and the delivered [Phase 6.8](phase-6.8.md) delegation contract
Checklist: [P17 acceptance](phase-17-checklist.md)

## Ownership

Consolidate the remaining GTASK/SFIX work after the prioritized single-repository
delivery in 6.7. Preserve the original plan IDs and completion policies.
This is not a second Task/fix engine or a requirement to implement every possible
skill. The original [GoalTask](../notes/goal-task-delivery-plan.md) and
[FIX](../notes/standalone-fix-delivery-plan.md) plans remain requirement detail.

## Release scope

Deliver all twelve units in the order below. Close Phase 17 when P17-01 through
P17-18 pass through the installed entry points, known functional blockers
are resolved and X5 verifies the combined release. Use controlled projects,
two test chats and controlled provider responses where appropriate.
Do not reimplement or reopen the existing commands. Bring
`sm-goal-task`, `sm-test-fix`, `sm-review-fix` and `sm-delegate-task`
to practical readiness, preserving each command's scope, review, commit and
publication contract. Phase 17 has two release goals: make eligible local
LLMs and verified complimentary allowances available to ordinary supported
work, and finish operationally necessary functionality in these commands and
RepositorySync, including validation and recovery after external synchronization.
An observed functional gap that prevents intended operation, including in
`sm-delegate-task`, is Phase 17 work to implement and validate, not a Phase 22
transfer. Only outstanding live confirmation without a known functional gap
belongs to operational stabilization, with three exceptions that the user decided
on 2026-12-24. The heavy specification runs of P17-06 moved to
[P22-24](phase-22.md#p22-24--heavy-specification-qualification) and stay
recorded as not passed. The missing evidence of P17-07 moved to
[P22-25](phase-22.md#p22-25--carried-p17-07-qualification) and stays
recorded as not supplied. The unconfirmed cases of P17-06, 12, 13, 16 and 18
moved to [P22-26](phase-22.md#p22-26--unconfirmed-phase-17-cases) and stay recorded as
unconfirmed. The exceptions cover nothing else. Phase 17 does not wait for these
items; it still needs its own whole-Phase test and independent review. Use
representative development scenarios and tune the
caller and runtime behavior from observed results. Demonstrate release
readiness in a controlled installed environment; real ongoing project work or
a particular live destination is not a completion gate.

### Reusing verification across workflows

Apply this policy from P17-16 onward. P17-14 and P17-15 are complete. Use
their evidence without reopening those Steps. P17-07 is committed with
[carried evidence](#carried-p17-07-evidence); reuse only what it recorded.
Qualify each shared behavior once through a representative implementation.
For each consuming entry point, use one installed scenario to show that
the caller passes its actual inputs and settings to that implementation,
consumes the outcome and reaches its own expected transition. One trace can
cover several Steps. Test distinct caller rules such as commit, return,
authorization and failure handling where they are implemented.

For each checklist item cite the existing test or execution record, the
implementation and settings it covered, and the observed result. Reuse it
across Steps and merges when the relevant code, contract and effective
settings still apply. A changed caller needs a check of its changed connection.
A changed shared path needs the affected common cases and any affected
connections. Run only missing or invalidated cases. Keep candidate-specific
receipts tied to their actual candidate and retain unresolved failures.

### X10 — Model defaults and development updates (P17-14/15)

Textus AI owns a versioned profile mapping roles to families and effort.
Resolve new assignments once across GoalPhase, Task, FIX, delegation and
RepositorySync. Use the operator's `~/.textus/config.conf` keys under
`textus.ai.model-families` first, then the same Home JSON keys, then
packaged defaults, independently per family. Keep operator files read-only.
Ship sol = `gpt-6.2-sol`, astra = `gpt-6.3-astra`, terra = `gpt-6.1-terra`
and luna = `gpt-6-luna`. Preserve task-specific effort. Diagnose invalid
settings and unavailable routes. Enforce the adopted Sol and Astra versions
for new launches and evaluate provider eligibility and allowance separately.

At development start and before release, compare explicit Home family IDs
with packaged defaults. Report available upgrades separately. A deliberate
update selects families, checks representative launches and effort, and
versions the adopted defaults in textus-ai-core. Load a stable resource name
with an internal revision. Generate or verify current mappings and agent TOMLs
in development-workstation and packaged skills against that published version.
Ordinary builds and CI use pinned inputs independently of Home and flag drift.
Record resolution source, revision, model and effort at issue. Read old
decisions against their original policy. Preserve existing results and use
formal reselection for pending launches requiring a version change.

### X6 — Shared routing

P17-07 follows P17-15. Deliver one runtime path for implementation, testing,
repair and independent review across GoalPhase, GoalTask, DelegateTask,
RepositorySync and Standalone Fix. Start with a connected case and migrate
all five normal entry points before X11. Expose one optional, language-neutral
evidence input for residual compiler failures. P17-11–13 consume the same
input across all five workflows. Retain the diagnostic, build target,
candidate and available source references when enrichment is unavailable.
Phase 36 supplies semantic evidence through this interface after Phase 17.

Resolve typed properties from each caller's existing plan and settings.
Capture the entry stage, allowed files, formatting policy, required checks,
test scope, review obligations and repair limit with the candidate.
GoalPhase and Task can start with implementation. RepositorySync can enter
with a merge candidate and Standalone Fix with an existing failure or
finding. Keep authorization, final acceptance, commit, publication and
return with the owning workflow. Properties cannot widen its authority.

Run the Phase 34 formatting step on changed Scala files after initial
implementation and every edit. Compile and run the selected checks before
review. Use focused tests for a Step and full testing at Phase closure.
After failure, repair and rerun the failed check first. Expand the rerun
when impact warrants it, preserving applicable successes and completing
outstanding required checks. Route blocking review findings through the
same edit, validation and independent re-review cycle.

Share progress detection, repair accounting and same-Session recovery.
At exhaustion, support an explicit Human decision to open a new window
of the configured size (normally ten), including after a blocking review.
Keep cumulative counts, prior decisions, failures and candidate evidence.
Resume the pending repair once. Preserve existing recorded allowances
and distinguish validation setup from changes to source or tests.

Use the [Phase 32 dispatcher](phase-32.md#p32-03--include-claude-code-in-the-ai-opportunity-route-order)
and the existing Textus AI settings and ledger at the execution owner,
including the delegate destination. After applicable deterministic work,
evaluate eligible local inference, verified daily OpenAI, Claude Code CLI
and authorized Codex in order. Honor caller permissions, review independence
and each route's limits. Record exclusions, actual executor, usage when
available, reservation and settlement, and validation. An existing grant
covers only its stated scope. With no eligible route, return the reason and
remaining work. Never infer paid API or Codex authority from exhaustion.

Include RepositorySync triage, integration review, repair and re-review in
P17-07. Distinguish missing runner, classification, eligibility and independence
at preflight. Carry a typed resolved role through the installed adapter, ahead
of inherited launch preferences. Preserve genuine inheritance. Avoid matching
diagnostic prose or falling back to a hard-coded reviewer.

Treat a WorkOrder and its launch attempts as distinct identities. Deliver
the entire generated instruction through a lossless handoff, including the
read-only inspection directive. Bind each actual launch to its own attempt
and preserve the issued role, model, effort and work scope across retries.
Keep the first launch and its observed outcome even when arguments differ.

For GoalPhase implementation, repair, review and re-review, have the adapter
pass the generated launch arguments directly to the executor. The AI must
never retype the handoff path or reconstruct the message. Check the actual
arguments against the issued attempt before dispatch. Reject a substituted
path or a lost read-only directive and retain the discrepancy. Distinguish
worker startup from successful delivery of the assignment.

#### Work start acknowledgement

Use one attempt protocol for implementation, repair, review and re-review.
Keep the WorkOrder stable across attempts. Record the following observations
through the existing controller and expose them to the installed adapter.

| State | Evidence required |
| --- | --- |
| Prepared | The owner has issued an assignment for the current candidate and prepared its exact arguments. |
| Launched | The executor returned an actual worker identity for this attempt. |
| WorkStarted | The worker has loaded and validated the complete assignment and the owner has accepted its acknowledgement before substantive work. |
| Completed | The attributed worker returned a result for this assignment and attempt. |
| Accepted | The owning workflow validated and accepted that result exactly once. |

Bind the acknowledgement to Session, WorkOrder, attempt, worker and candidate
revision. Accept an identical duplicate idempotently. Reject a mismatched or
superseded acknowledgement before work. If the acknowledgement response is
lost, query the owner's recorded decision before proceeding. A missing
acknowledgement alone cannot establish that the worker did nothing. Preserve
the distinction for historical attempts without this protocol.

#### Reviewer result delivery (P17-07)

Use Cozy Phase 98 P98-03-views as the return-path regression. The independent
re-review reported a pass, but the submitted result carried the implementation
outcome `completed`. Submission returned HTTP 409. After automatic permission
review denied a parent-side rewrite, the reviewer supplied `accept` for the
same candidate. This worker had completed the review, unlike the P98-01-model
handoff failure in X7.

Select the result contract from the issued work kind and supply it to the
worker at dispatch. For reviews and re-reviews, forward the reviewer's
structured verdict, findings, summary and evidence references through the
installed adapter using the original result or its retained reference.
Bind delivery to the issued Session, WorkOrder, attempt, reviewer and candidate.
Keep worker completion separate from the review verdict and workflow acceptance.
The parent AI must neither transcribe the verdict nor infer it from prose,
empty findings or a successful process exit.

If the result has the wrong form, report the expected contract to the issuing
reviewer. Preserve the original submission and use the reviewer's corrected
result under [P22-20](phase-22.md#p22-20--workflow-state-integrity) while
the assignment remains current. A format error alone requires no new review.
Respect execution permission decisions throughout.

### X11 — Bounded validation evidence (P17-16)

Start with RepositorySync merge validation and share the storage path with
GoalPhase and DelegateTask. Keep candidate, check and attempt IDs, termination,
duration, counts, verdict, bounded failure summary and output references in
evidence. Stream stdout, stderr, reports and detailed diagnostics once to
managed files. Reuse existing artifacts and CommonEvidence range reads.
Track kind, ID, revision, byte length, digest and capture completeness.
Keep files reachable through resume and review across workspace cleanup.
Fetch only relevant ranges for repair and review. Keep legacy inline readers.

Persist the files and execution outcome before saving the transition. Retry
the save by execution ID when complete evidence matches the candidate.
Distinguish tool failure, missing capture and oversized encoding. Measure the
effective bound and encoded history/output contributions. Keep the 16 MiB
sm-workflow default and honor explicit limits. Coordinate any required receipt
diagnostics with CNCF.

Run the output-size, boundary, failure and recovery cases in P17-16 once
against shared capture, storage and retrieval. Use one representative
workflow for the sequence from cleanup through range read, failed-test
selection and review. Reuse CNCF producer results for the behavior they
cover and verify sm-workflow's own transition size and verdict separately.

For GoalPhase, RepositorySync and DelegateTask, retain one connected case
each. Lose the acknowledgement after completion, resume by execution ID
and observe one result, no second SBT launch and the caller's next state.
Use applicable GoalPhase and RepositorySync records first. If only the
merged DelegateTask connection lacks evidence, run its focused
`BoundedWorkDurableSbtOperationSpec` case. A passing connection covers
that caller only. Track any outstanding shared cases once under X11.

### X12 — RepositorySync validation and external completion (P17-17/18)

Separate Python environment discovery from validation selection. Use declared
checks, changed paths and registered environments. A pyproject.toml alone
cannot establish unittest discovery coverage. Support distributed skill tests
and mixed Scala/Python repositories. Use default discovery only for matching
layouts. Record the reason when checks are unnecessary. Return actionable
planning outcomes for missing, ambiguous or mismatched bindings before launch.

Use one public same-Session operation to resolve initial inputs or register
additional checks requested during review. Bind check identity, targets,
environment, workspace and rationale to the candidate and request. Preserve
applicable successes, run only missing checks and return typed results to the
pending review. Reassess coverage on candidate change. Keep environment
recovery distinct from source repair. Manual Git requires explicit direction.

After an external sync, ordinary Advance can close the original sync objective
with a distinct externally reconciled outcome. Verify the intended repository,
branches, live local and remote tips, and inclusion of the requested changes
using retained source and integration evidence. Account for outstanding Git
effects, required checks and review obligations. Record the observed commit,
tree and basis for closure. Preserve the old candidate and unresolved review
as history without manufacturing acceptance. Report any remaining uncertainty.
An already fulfilled objective requires no repeated approval, push or test.

### X7 — Reliable delegation

The delegation path verifies authorized dispatch, selected checks, local
commit, required `publishLocal`, result return and requester adoption/re-entry
without repeating committed effects. Standalone FIX remains uncommitted;
GoalTask and delegation retain their own completion rules. Real cross-chat
operational confirmation transferred from Phase 6.8 belongs to
[P22-14](phase-22.md#phase-68-delegation-operational-qualification); reuse
attributable Phase 17 or ordinary-use receipts there, without double testing
or marking unobserved outcomes passed.

Use the [P34 handoff failures](../journal/2026/12/2026-12-11-force-closure-bug-fixes.md#open-bug-2026-12-12--p34-delegatetask-handoff-and-waiting)
as regression cases. Resolve the destination's registered component separately
from its repository name. Check the requested paths, validation profile and
publication target together before dispatch. Resolve missing information with
the destination and report any actual grant gap to its owner.

Send the adopted destination input or a readable reference, request ID,
original authority, return chat and permitted reply fields in the first
message. Recover missing material under the same request. In normal wait
mode the requester follows the destination cursor across timeouts, even
without a Start notification. Relay actionable blockers with the next owner
within the agreed scope. Honor explicit notification-only mode.

At ReturnReady, send the authorized return directly. Reconcile delivery and
adoption on resume before retrying any effect. Apply existing authority to
covered repairs and returns. Use supported scope and retry operations for
routine additions and retries. Escalate only a real unresolved choice or
missing authority, with its impact and options.

Use the P17-14 interrupted implementation as a regression case. Resume in
the owning chat under the same Session and WorkOrder once the previous
worker is confirmed stopped with no outstanding effects or result. Allocate
a fresh worker name without consuming a source repair or asking again for
existing authority. Reconcile live, uncertain or partially applied work
before another launch. Keep supplier delivery and consumer verification
independent when a continuation explicitly authorizes a local artifact.

Include the Cozy Phase 98 P98-01-model independent re-review as a second
regression case. The worker started with a nonexistent handoff path, failed
its only read and exited before review. The corrected launch was refused
because the worker name was occupied. Use the same recovery policy for this
ReviewStep and the interrupted implementation. Verify the original assignment,
current candidate, terminal worker activity, absence of effects and absence
of a submitted or pending result. A failed read alone is insufficient.

For that confirmed stop, issue one successor attempt with a fresh name
and the original generated instructions. Keep the Session, WorkOrder,
review independence, read-only scope, accepted compile and test results
and repair counts. Retain both the misdirected launch and the name refusal.
Do not mark the review complete until the independent result is accepted.
Repeated or concurrent requests must converge on the same attempt.

Base reassignment on the recorded start state, worker termination, pending
results and outstanding effects. A confirmed pre-work stop permits a fresh
attempt. Reconcile started or uncertain work first. Keep the failed read as
a fixture only. The decision must also handle a missing input or rejected
handoff without depending on a path, read count or diagnostic string.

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

P17-11 through P17-13 extend the X6 runtime path with cause grouping and
targeted compiler repair for all five workflows, including DelegateTask
and RepositorySync when their selected checks report a compiler failure.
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

1. Reuse [Phase 34](phase-34.md#runtime-order) for deterministic fixes,
   Metals QuickFix and matching Scalafix rules. Carry unresolved diagnostics
   and ambiguous actions into AI repair. End escalation when errors clear.
2. Use X6 for residual failures. Prefer local inference for bounded work.
   For a proven cross-file cause, record why local is unsuitable before
   proceeding directly to eligible verified daily OpenAI. Evaluate Claude
   and authorized Codex under the same policy if earlier routes decline.
3. On a precise missing-evidence request, obtain only the needed evidence
   within the same work scope. Do not repeat identical input without new
   evidence or a materially different approach. Apply the [Phase 30](phase-30.md)
   per-request limits to final serialized UTF-8 input, including instructions
   and follow-ups: local 100,000 bytes, OpenAI API 524,288 bytes (512 KiB),
   or a stricter configured cap. If evidence cannot fit, record the route
   refusal and evaluate the next eligible route under its own limits. Bind proposed edits to the
   authorized candidate and reject stale or out-of-scope proposals.
4. Use the shared Phase 34 post-edit step for initial implementation and
   each applied tool or AI fix. Format eligible changed Scala files once
   before Compile or TestCompile. Skip formatting on unchanged retries and
   diagnostic-only work. If parsing fails, retain the failure, obtain
   compiler diagnostics and return after syntax repair. Scalafmt is excluded
   from repair selection and repair counts. Run the original checks and any
   required review on the same formatted candidate. Discard
   diagnostics absent from the new compile instead of repairing their old
   locations, and retain actual remaining findings. Stop the ordinary loop
   on repeated nonprogress, spreading/regressing diagnostics, scope expansion
   beyond existing authority or exhausted budget. Preserve the reason and evidence; do not
   reset attempt counters. The Astra-only strategic recovery in
   [Phase 23 P23-05](phase-23.md#bounded-divergence-recovery-p23-05) remains
   a later integration, not a Phase 17 requirement or editing route.

Qualify one real or representative independent single-file compiler error
and one shared-definition failure with multiple downstream diagnostics
through `sm-test-fix` as the first complete trials. Also prove that
`sm-review-fix`, `sm-goal-phase`, `sm-goal-task`, `sm-delegate-task` and
`sm-repository-sync` reach the same shared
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

Execute X10 → X6 → X11 → X12 → X7 → X9 → X8 → X1/X2 → X3/X4 → X5. Preserve the
original IDs, Sessions, accepted results, history and counters.

| Unit | Scope | Outcome |
| --- | --- | --- |
| X10 | Model defaults | Versioned Textus AI profile, Home overrides and reproducible distribution |
| X6 | Shared implementation, testing and AI routing | One configurable repair and review cycle across five workflows, with Phase 32 routes, attributable usage and safe refusal |
| X11 | Bounded evidence | Managed output, range reads and recoverable transition saves |
| X12 | RepositorySync continuity | Initial and supplemental validation, reconciliation after manual sync |
| X7 | Delegation readiness | Controlled installed end-to-end delivery and requester re-entry under the Phase 6.8 contract |
| X9 | Cause-scoped compiler repair | Qualify Phase 34 cleanup, X6 repair selection, recompilation and bounded stops across all five workflows, including DelegateTask and RepositorySync |
| X8 | Standalone commit of existing changes | Explicit `sm-review-commit` and `sm-commit` routes for an authorized uncommitted diff; no Goal Phase/GoalTask required |
| X1 | GTASK-3 wider sources | Referenced specification/Issue/review and combined inputs use existing provenance and explicit adopted requirements; later edits do not silently expand scope |
| X2 | SFIX-3 selection options | Dirty/focused/full options use existing metadata, explicit user scope and preserved unrelated changes; no extra repair engines |
| X3 | GTASK-3 composition | Several coherent dependent units in one Task share history/counts and one integrated Task closure; internal repair does not create new Sessions |
| X4 | GTASK-3 / SFIX-3 integrations | An authorized investigation proposal can enter Task/fix; related-repository selection consumes Phase 7 where needed, with honest partial outcomes |
| X5 | GTASK-4 / SFIX-4 extended adoption | Publish matching extended caller contracts and prove representative use with preserved 6.7 results and active Sessions |

X5 aligns installed skills and runtime contracts, then verifies the combined
flow using the preceding units' evidence. [Phase 37](phase-37.md) then
extends the shared controller with automatic Session reconstruction.
[Phase 38](phase-38.md) builds runtime-managed chat delivery on P17-08.
[Phase 36](phase-36.md) subsequently
compares baseline and enriched compiler diagnostics. [Phase 35](phase-35.md)
uses those measurements and matched Phase 34 cases to optimize input
selection, follow-ups, typed admission and accepted work per route.
Phase 17 owns functional routing and reliable delivery. Phase 25.6 retains
broader provider stabilization and comparative qualification.

Use one representative connected scenario per new capability before expanding
breadth. Journal/direct-input Task, basic test/review fix, conditional assessment,
integrated Task review and ordinary commit were allocated to 6.7 and must not be
rebuilt or held back for this Phase.

## Evidence and open conditions

This table reconciles the checklist with the retained records and names what
they do not show. Specification
names refer to `src/test/scala`. A *packaged trace* starts the candidate
package through the installed `cncf` launcher in an isolated Home. It does
not replace the `sm-workflow` command installed on the development machine.
Except in the P17-07 records, which include a real Claude Code CLI run,
all providers were controlled. No real project or real two-repository
delivery was used outside the records of P17-07, 14 and 15.

The NativePhase17EntryPointsCliSpec traces in this table are observations on
the earlier tree `b155e71f`. All 4 cases passed there, in a run that reached
its time limit and was not accepted. They are not confirmed on the committed
candidate of P17-06. The accepted Steps keep their completion at the named
commits.

| Item | Commit | Shared evidence | Packaged trace | Not shown |
| --- | --- | --- | --- | --- |
| P17-07 | `2fdfb544` | Committed with five open review issues (issue-10, 13, 14, 22 and 23), moved to [P22-25](phase-22.md#p22-25--carried-p17-07-qualification) | As recorded by that Step | See [carried P17-07 evidence](#carried-p17-07-evidence) |
| P17-14, 15 | `a3aab891`, `9b985280` | Completed before this table; their records are reused, not repeated | As recorded by those Steps | — |
| P17-01 | `a7840073` | RequirementAdoptionSpec, RequirementAdoptionWorkflowSpec | NativePhase17EntryPointsCliSpec: Task from a specification and an Issue | The FIX caller case checks only the response message, not the issued context |
| P17-04 | `a7840073` | RequirementAdoptionSpec, RequirementAdoptionWorkflowSpec, BoundedWorkCompilerRepairOperationSpec | None with an approved proposal; it uses the adoption path of P17-01 | A packaged request from an approved investigation proposal; the live producer is owned by Phase 14 |
| P17-02, 10 | `75731257` | StandaloneFixWorkflowSpec, CommitExistingWorkflowSpec | NativePhase17EntryPointsCliSpec: direct commit beside unrelated changes | By reading only: the second policy check before the commit, an unconfirmed Git process and a rename that changes only letter case |
| P17-03, 05 | `f6463d79` | TaskCompositionSpec, GoalTaskCompositionWorkflowSpec, BoundedWorkCompilerRepairOperationSpec | NativePhase17EntryPointsCliSpec: two dependent units, one review and one commit; the related delivery stays `not-observed` | An exhausted repair limit across units; interruption inside a later unit; the public Advance that combines a supplemental check with two different workers |
| P17-08 | `bbfa711c` | DelegateTaskWorkflowSpec, DelegateTaskRequesterRoutingSpec, DelegateTaskScopeCorrectionSpec, DelegateTaskBlockerSpec; launch recovery in Phase610InstalledProfilesSpec | NativeDelegateTaskTwoChatCliSpec, NativeDelegateTaskDeliveryCliSpec | The publication check during preparation has a specification only, see [corrected functional gaps](#corrected-functional-gaps); real projects, owned by P22-14 |
| P17-09 | `75731257` | CommitExistingWorkflowSpec, GoalPhaseNativeReviewRoutingSpec | NativePhase17EntryPointsCliSpec: reviewed commit | The points of P17-02, 10. Also by reading only: an empty new file in the reviewed route and the refusal of repair renewal for a commit request. The archived outcome `failed` has a case only for a review rejected through a provider |
| P17-11 | `91507f86` | BoundedWorkCompilerRepairOperationSpec, P34BoundedRepairNativeSpec | NativePhase17EntryPointsCliSpec: compiler failure in a standalone FIX, repaired by the caller | Packaged local, OpenAI and no-route paths; these ran in process with controlled replies |
| P17-12 | `91507f86` | The P17-11 suites | None | Size refusal with a compiler-cause packet; observed usage and timing. Moved to [P22-26](phase-22.md#p22-26--unconfirmed-phase-17-cases) |
| P17-13 | `91507f86` | The P17-11 suites, RepositorySyncNativeMergeRepairContinuationSpec, DeterministicRepairSpec | NativePhase17EntryPointsCliSpec: standalone FIX and Task | An accepted run of DeterministicRepairSpec: its last report, on tree `b155e71f`, has 8 failures in 43 cases, and its rerun moved to [P22-24](phase-22.md#p22-24--heavy-specification-qualification). A packaged compiler failure through `sm-review-fix`, `sm-delegate-task`, `sm-goal-phase` and `sm-repository-sync`, moved to [P22-26](phase-22.md#p22-26--unconfirmed-phase-17-cases). The two packaged DeterministicRepairSpec cases that apply a Scalafix correction and restore the file are reported as ignored unless `SM_WORKFLOW_SPEC_FORMATTER_PROGRAMS` names a registered build-target discovery. Syntax recovery, unchanged formatting retries and identical validated and reviewed bytes rely on Phase 34 results |
| P17-16 | `4c5878b6`, a merge that contains the change `9caf7b52`; boundary cases added by P17-06 | WorkflowSbtOutputBoundarySpec, WorkflowSbtCaptureSpec, BoundedWorkDurableSbtOperationSpec, RepositorySyncDurableSbtOperationSpec, GoalPhaseDurableSbtCompletionOperationSpec, GoalPhaseDurableSbtFailureOperationSpec. The recovery cases passed in the retained validation of `4c5878b6`; WorkflowSbtCompletion.scala has changed since then | Not required by the open condition | An accepted run of the size, exact-limit and damaged-record cases in WorkflowSbtOutputBoundarySpec, moved to [P22-24](phase-22.md#p22-24--heavy-specification-qualification); one connected case for clean-up, range read, failed-test selection and review, moved to [P22-26](phase-22.md#p22-26--unconfirmed-phase-17-cases) |
| P17-17 | `a31075e1` | RepositorySyncReviewInputContinuationSpec, WorkflowValidationInitializationSpec, RepositorySyncPostReviewValidationSpec; `scripts/tests/test_live_ai_profile.py` | NativeRepositoryReviewInputContinuationCliSpec | Packaged runs of a failing test, zero tests, duplicate registration, an interruption and a changed candidate; these have specifications only. By reading only: the refusal of a crossed or missing SBT intent |
| P17-18 | `2f94d09e` | RepositorySyncExternalReconciliationSpec, RepositorySyncExternalReconciliationOperationSpec, RepositorySyncExternalReconciliationCheckSpec, RepositorySyncRequiredLintContinuationSpec | None | One packaged trace, moved to [P22-26](phase-22.md#p22-26--unconfirmed-phase-17-cases). The rule for a Session whose own push is uncertain was checked by reading and by its lifecycle case, not by a full run |

The review of P17-06 selected eight suites as its test-only check:
WorkflowSbtCompletionSpec, IncrementalSbtFailureDiagnosisSpec,
RepositorySyncRequiredLintContinuationSpec,
RepositorySyncNativeMergeRepairContinuationSpec,
GoalPhaseDurableSbtAdmissionRecoveryOperationSpec,
WorkflowSbtOutputBoundarySpec, NativePhase17EntryPointsCliSpec and
DeterministicRepairSpec. The run on tree `148d6163` was interrupted and has
no accepted result. On 2026-12-24 the user moved these heavy runs to
[P22-24](phase-22.md#p22-24--heavy-specification-qualification) and closed
the check as deferred. It is not passing evidence for this Phase. That
decision covers only these runs. Two outdated specifications were assigned to
P22-24 with them because they belong to the same work. The recovery cases
accepted on `4c5878b6` remain evidence for that commit.

The packaged traces
call component operations directly. For the new routes, a run through the
installed skills, the installed `sm-workflow` command and MCP is unconfirmed.
On 2026-12-24 the user moved that run and the unconfirmed cases of P17-12, 13,
16 and 18 to [P22-26](phase-22.md#p22-26--unconfirmed-phase-17-cases). The items stay
unchecked, because the move is not passing evidence.

### Corrected functional gaps

These gaps were found by reading the code. On 2026-12-24 the user decided that
they are corrected in this Phase. The whole-Phase repair corrects them, and its
specifications cover each one. No packaged run covers them.

- P17-08: a host with fixed configuration now also checks the publication
  target, program, grant and workspace access before a delegate dispatch
  (DelegateTaskBlockerSpec).
- P17-16: the explicit DelegateTask recovery of a managed check no longer needs
  the `textus.subsystem.process-execution.plan` setting. Recovery of a captured
  artifact still needs it (DelegateTaskValidationRecoveryOperationSpec).
- P17-16: a repair worker's request for the saved lines of a failed check reads
  them from the managed record (IncrementalSbtDiagnosisInformationSpec,
  WorkflowSbtOutputBoundarySpec).
- P17-16: recognized errors are extracted from a failed check that prints up to
  16 MiB, the packaged output limit of one check. The earlier limit was 1 MiB
  (WorkflowSbtOutputBoundarySpec, which runs with the whole-Phase test).

### Carried P17-07 evidence

P17-07 was committed under a recorded operator decision that carried its
missing evidence to the Phase review. On 2026-12-24 the user moved these five
issues to [P22-25](phase-22.md#p22-25--carried-p17-07-qualification).
The evidence is not supplied, and the move is not passing evidence for this
Phase.

- Routing and settlement (issue-10, 22): evidence bound to one candidate,
  including reservation and settlement of the daily OpenAI allowance, the
  admission of a Claude proposal through a normal workflow, and the route,
  executor and usage contrasts for Review FIX and DelegateTask.
- Common controller across the five callers (issue-14, 23): an otherwise
  equal comparison with and without compiler evidence, single property
  variations, validation and re-review cycles, and comparisons of renewal,
  restart, duplicate decisions and Defer.
- Issue-13 records only that this missing evidence prevented acceptance.

Later Steps have not been mapped to these points, so none is claimed here.

## Boundaries and dependencies

The three dependency modes, assigned-chat FIFO, required commit/publishLocal
delivery and best-effort synchronization of larger deliveries are owned by
[Phase 7](phase-7.md#dependency-development-delivery-priority--2026-10-26).
X4 consumes that owner for optional Task/FIX integrations; it does not delay or
duplicate the initial Phase 7 route.

Phase 7 remains the owner of multi-repository/workspace/artifact operations;
only X4's related-repository scenario depends on those available capabilities.
For X4, use an existing attributable investigation result or a controlled
equivalent to test both read-only handling and authorized execution.
[Phase 14](phase-14.md) owns later live confirmation with its own output.
Phase 17 can close before that producer ships. Phase 9 retains provider routing/model comparison, and
Phase 16 retains development experimentation. These are not moved here.

Review-only and broader validated-commit capabilities are not silently added
beyond the two X8 intents. sm-review-fix is already in 6.7.
Dirty/focused variants are options, not mandatory separate skills.

Preserve distinct Task and fix completion policies, runtime-owned convergence,
existing authorization, all counters and evidence. Reuse qualified 6.7 behavior,
not repeat its full acceptance for every extension. No existing Phase Session
is migrated to a new Task; no source edit, implementation start or acceptance
claim follows from this planning update.
