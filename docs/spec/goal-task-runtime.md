# GoalTask public runtime contract

`GoalTaskService.describeGoalTaskMalformedIssuedWorkRecovery` reads an exact
active native WorkOrder and its original business checkpoint. Its input is the
Session and old continuation identity. Eligibility requires both missing
`reasoningClass` and missing `disposition`; valid and partially classified issues
are refused. The description freezes the complete original native frontier,
immutable issue, participant, business input, base, checks, evidence, counters,
current corrected requirement and mapping/origin. The concrete DTO carries this
target as opaque JSON text so property-name conversion cannot rewrite native
fields or arbitrary profile-control keys.

`recoverGoalTaskMalformedIssuedWork` re-reads that target and requires independently
provisioned evidence under `goal-task-malformed-issued-work-recovery`. The Human choices are `AuthorizeOneNewAttemptAcceptingUnresolvedEffects` and `Defer`.
`ContinueWithCoveringNonexecution` instead requires the independently admitted
`goal-task-malformed-issued-work-nonexecution` observation for the exact old issue
and its original caller source locators; it does not infer nonexecution from status.
Authentication, a source locator, passive preparation, issuer configuration,
Available/unclaimed state and missing logs provide no Human consent or
nonexecution proof. The evidence Reader binds the exact target, participant,
Human source/reference, answer and occurrence time. Known native claimed or
completed work is refused even with Human evidence. A covering nonexecution observation retains effects as NOT_EXECUTED; the Human
new-attempt path retains effects as UNKNOWN. The host must actually provide the
corresponding independent admission; caller JSON is not that evidence.

Recovery uses the CNCF managed WorkOrder supersession transaction to retain a
typed checkpoint while marking the immutable old issue Superseded and appending
an unsuspended native frontier. The exact entity revision from the compared
inspection is a mandatory transaction precondition, so a concurrent claim/release
cycle is refused even if the continuation returns to Available. It executes no Git, SBT, implementation, review,
Submit or commit. Defer changes no native state. Only a verified transaction is
success; conditional refusal and transaction uncertainty propagate from CNCF.
After any failed or interrupted response, collect the same target's retained
disposition before deciding whether another operation is needed; a failed
response is never proof of rollback.

Ordinary `advanceGoalTask` collects the checkpoint, saves unchanged business
state and issues once through the existing corrected issue path. A changed
mapping/origin is refused. The replacement's retained context references the
actual predecessor at issuance; no future ID is returned as an issued successor.
Repeated Advance redisplays the actual suspended request. Repeated recovery
collects the committed disposition, including after replacement completion, and
reports a successor only after reading its actual retained issue. Native
completion rejects late old results. Start, accepted Submit replay, counter
reset and successful-effect replay are not recovery mechanisms.

Task review evidence preparation accepts family `GoalTask`, kind `review`, an
actual `GoalTaskView` and a `GoalTaskWorkResult`. It uses the existing independent
StandaloneReview port semantics while requiring Task business input and the
exact Task completion identity. Runtime completion still excludes all
implementation workers and requires independently provisioned review evidence.

Task Submit accepts optional typed `issuedWorkContext`. Any supplied context must
match the actual current issue's complete identity, revision, Session, contracts,
context and execution requirement. Once durable native history contains a
verified committed WorkOrder recovery, this parameter is required on every
subsequent Task Submit, including after completion, later progression and physical
reopen. The original Request's context must accompany its result; callers must
never renew a delayed result's target. Legacy Tasks without recovery history may
omit it. This is request correlation, not worker authentication or review evidence.
The finite caller helper forwards the actual Task Request's context automatically;
submission metadata cannot supply or replace it.

Date: 2026-10-27 (Asia/Tokyo)
Status: P67-T2 source implementation; native validation, actual Task commit episode and installed acceptance pending

`GoalTaskService.startGoalTask`, `advanceGoalTask`,
`submitGoalTaskWorkResult` and `resolveGoalTaskDiagnosticInformation` are ordinary
business operations. `NativeWorkflowPreparationService.prepareGoalTaskStart`
passively prepares the selected input import. Neither preparation nor a pasted
result supplies Human provenance or execution authority.

A `GoalTaskInput` adopts repository/request identity, objective, owned paths,
selected checks, ordered condition identities, source references, review policy,
code/documentation kind, Scala lint policy, repair limit, `sourceKind`,
dependency references and an optional
[`requirementAdoption`](#requirement-sources-and-approved-proposals). The adopted values are frozen
by complete-input selection admission. Later journal edits and suggestions do not
silently change them. Source prose is a semantic requirement input; it is not
executed as a command or used as private runtime storage. No Phase number, Plan
or Phase-management file is required. A Task has one
coherent work unit unless its optional
[`composition`](#ordered-work-units-and-related-repositories) names several.

Included review and repair acquire an adopted `file:` source document through
the authorized, bounded Resource reader. The first successful observation keeps
the original reference, revision and text as managed evidence for that Session.
Later provider preparation for the same source reuses the observation. An
unreadable source or unavailable observation yields `source-reference-unavailable`
before dispatch. A source without a `file:` reference, such as an Issue URL, is
not read by the included provider, so that work goes to the caller. Test and semantic result references still require matching
retained execution evidence.

The Task has its own derived `GoalTaskWorkflow` definition and codecs. It uses
`BoundedWorkNativeRun`, the same native progression owner used by standalone FIX,
and `StandaloneFixExecution` for retained candidate/check/diagnostic/repair policy.
An initial `Implement` WorkOrder needs no prior failure and consumes no repair
allowance. Native Advance captures the candidate and runs the selected typed
checks. Actual failures issue the existing bounded `Repair` WorkOrder; incomplete
or unknown results wait without fabricated test success. Empty focused execution
and compile-only results cannot establish code success.

After checks, one independent integrated `Review` WorkOrder covers the adopted
objective, conditions and actual candidate. Its evidence uses the common scoped
independent-review admission, binding this actual Task input and continuation.
All recorded implementation/repair workers are excluded as Task reviewers. Review
findings stay in the same request and repair counter window. Affected review uses
retained prior findings/candidate and applicable validation; it adds no second
Phase or Release review. An unchanged candidate reuses applicable checks.

Task review acceptance reaches `CommitReady`, whereas standalone FIX acceptance
remains `Accepted` and uncommitted. The owning native call requires the host's
registered typed Git `goal-task` selection for `CheckSelectedIndex`,
`SelectedIndexChanges` and `CommitSelected`, with actual scoped physical paths,
message and commit identity. It never substitutes `goal-step-N`. Staging uses the
existing host-bound `goal-path-N` selections. The normal authority registration
route must admit these bindings; missing bindings remain an actual capability
gap. Source implementation does not install them into an active Phase host.

Start normally requires clean selected ownership. An unstarted DelegateTask
destination can adopt its existing changes by supplying `existingChanges` to
`prepareDelegateTaskStart` and `startDelegateTask`. The selected value names
the exact dirty paths and the attributable Human authorization reference.
The host-recorded explicit selection binds both the unchanged task input and
this destination-only choice. Every selected path must belong to the original
permitted inventory and still be dirty at Start. Staged and unstaged versions
remain in Git as observed, and ordinary Advance owns implementation and
validation. Requester dispatch and result matching keep the original task input.

The runtime retains unrelated unstaged/untracked status
and preserves that work throughout. Unrelated staged changes are refused before
staging or commit; this route does not unstage or silently include them. Candidate
capture also refuses unrelated staged paths and ownership-crossing renames. It
stages only existing host-bound selections; necessary additions use that same
ordinary registration boundary, and real scope/effect expansion retains Human
admission.

Ordinary Advance constructs execution data from the current source and retained
purpose, conditions and completed work. Main advancing or unrelated unstaged
documents appearing do not require a new Session or scope correction. Original
bases and results remain historical observations. Before new semantic work or
candidate capture, the current repository supplies the execution base and outside
inventory. At reentry to validation, assessment, review or an unstarted commit,
a changed candidate returns to candidate capture and fresh selected checks rather
than proving the applicability of old checks. Counts and adopted limits do not
change when execution data is reconstructed.

A resultless candidate-capture intent resumes through ordinary candidate capture.
A definitely ended incomplete validation resumes from that same stage, retaining
the earlier complete attempt in history and collecting new checks. No old partial
prefix is promoted to a successful result. A validation whose termination is not
confirmed cannot be rerun automatically: the call reports the missing execution
fact as an error, rather than an indefinitely nonprogressing Wait. A state that
cannot be reconstructed or contradicts a retained commit likewise reports an
error. Actual pending semantic work, Human decisions and running calls retain
their ordinary owners. Known committed effects are collected through the normal
commit owner and are never repeated by this reconstruction.

The native runtime persists commit intent before the typed effect and retains the
actual execution outcome, physical paths and process output afterward. Closure
requires observed single-parent commit metadata with the reviewed tree and the
original parent, plus clean selected ownership. It returns the actual commit in
retained Task state. `CommitFailed` stays incomplete; `CommitIntent` and
`CommitUnknown` observe a matching commit without replaying the effect. An
unmatched or missing commit never becomes success or permission to retry. A
reviewed empty delta is `NoChange` and creates no empty commit.

The existing common Evidence archive and Journal projection receive actual
check, semantic and terminal facts. Archive/projection failure cannot undo a commit or authorize replay. Task terminal
state retains `projectionWarning` when an archive, Journal projection or required
installation is unavailable, separately from actual commit completion. Projection
references may then be absent; no effect is repeated to obtain them.

`GoalTaskWorkflowSpec` contains bounded fixture-owned check/commit admission and
an isolated public Start/Advance episode using typed Git observations. These are
executable specifications, not evidence of an installed Task, an actually executed
Task behavioral check batch, independent review, or committed delivery. The
owning runtime performs selected validation. Phase 6.7 checklist conditions remain
open until their actual phase-scoped observations exist. Existing Phase/standalone
schemas and optional-field decoding retain old Sessions, counters and attribution;
no migration, restart or accepted Submit replay is introduced.


## Requirement sources and approved proposals

`sourceKind` is `journal`, `direct-instruction`, `specification`, `issue`,
`review` or `investigation-proposal`. It is `combined` when the listed sources
have different kinds. `journal` and `direct-instruction` can omit
`requirementAdoption`. Every other kind requires it.

`requirementAdoption` records where each adopted condition comes from:

| Field | Content |
| --- | --- |
| `sources` | Each source with its `kind` and `reference`. The references equal `sourceReferences` in the same order. |
| `requirements` | One entry for each adopted condition, in the original order, with the listed `sources` that state it. |
| `proposalApprovals` | One approval for each `investigation-proposal` source, in the order of the sources. |

A source that supports no adopted condition is refused. The field adds no
condition, path or authority. The selection of the complete input remains the
only start authority, and it covers this field.

An approval names the `proposal`, a separate `approval` reference, the
`approvedPaths` and the `approvedConditions`. Every owned path must be inside
the approved paths of the listed approvals. Every condition that names the
proposal as a source must be in its approved conditions. When an approval is
missing or narrower than the request, preparation and Start refuse it before a
Session exists, and the repository stays unchanged. The product records the
approval reference but does not authenticate it. The caller authenticates it
together with the Human selection.

The attribution stays unchanged through implementation, repair, review and
completion. A later change of a source document changes neither the adopted
conditions nor the paths. Provider requests and the work requests for a caller
contain the attribution and state that other source text is not a requirement. A later
[scope correction](#pending-goaltask-scope-correction) keeps its own Human
direction and does not rewrite the recorded approval.

`GoalTaskInput` and `StandaloneFixInput` share these rules. A FIX has no
`sourceKind`, so the runtime cannot detect an investigation proposal when its
`requirementAdoption` is omitted. The caller must supply it for a proposal. DelegateTask, review-origin FIX and commit requests do not accept
the field. Live production of investigation proposals belongs to Phase 14.

## Ordered work units and related repositories

`GoalTaskInput.composition` is optional. A request without it behaves as before.

| Field | Content |
| --- | --- |
| `units` | None, or 2 to 16 work units. Each unit has an `identity`, an `objective`, `ownedPaths`, `conditions` and optional `dependencies` on other units. |
| `relatedRepositories` | Up to 16 other repositories. Each entry has the `repositoryIdentity` and the `requestIdentity` of its DelegateTask request. |

Preparation and Start refuse the request before a Session exists in these cases:

- A unit path is outside the owned paths of the Task.
- An adopted condition belongs to no unit or to more than one unit.
- A dependency names the unit itself or an unknown unit, or the dependencies form a cycle.
- A related repository is the repository of the Task itself.
- Two related repositories have the same delivery request identity.

### Work units

The units run one after another in one Session. The runtime keeps the declared
order and moves a unit only behind its dependencies. For each unit it issues one
implementation request, captures the candidate and runs every selected check of
the Task. The next unit starts only after all these checks pass. A failed check
leads to the ordinary repair of the current unit.

All units share the history, the repair counts and the repair limit of the Task.
A new unit does not reset them. A person's decision, an exhausted limit or an
unknown check result stops the Task at the current unit. The later units stay
unstarted.

A unit result reports its own conditions and the conditions of the earlier units
as satisfied, and the later conditions as unsatisfied. The unit paths guide the
worker. The runtime enforces the owned paths of the whole Task, so a repair can
correct a use in another path of the same Task.

After the last unit there is one independent review of the whole Task and one
local commit. Units have no separate review, commit or Session.

### Related repositories

A related repository keeps its own [DelegateTask](task-fix-delivery.md) Session,
checks, commit, publication and synchronization. The field starts nothing in that
repository and grants no authority for it.

`GoalTaskService.describeGoalTaskRelatedDelivery` reports the current outcomes. Its
`input` has the Task `sessionId` and `deliveries`, which pair a named
`requestIdentity` with its DelegateTask destination `sessionId`. The operation reads
the managed store of this runtime and writes nothing. It refuses a Session whose
repository, request or role differs from the named entry.

| `status` | Meaning |
| --- | --- |
| `delivered` | The destination finished its required checks, commit and publication. |
| `committed` | The repository has its commit. For a related repository, a later delivery step is still open. |
| `no-change` | The Task finished without a change. |
| `in-progress` | Work continues. |
| `stopped` | A person's decision, a failed step or a closure stopped the work. |
| `unconfirmed` | The retained facts do not confirm the commit or the delivery, for example while a commit has started without a recorded result. |
| `not-observed` | The caller named no Session for this repository, or the store does not contain it. |

`outcome` is `complete` only when the Task is `committed` or `no-change` and every
related repository is `delivered`. It is `partial` when some repository has a commit
or a delivery, and `open` otherwise. Every entry names its own commit. There is no
common commit across repositories, and a finished commit stays when another
repository stops.

The report does not adopt a delivery. Adoption stays with the requester route.

Executable coverage: `TaskCompositionSpec`, `GoalTaskCompositionWorkflowSpec` and
`BoundedWorkCompilerRepairOperationSpec`.

## Same Task continuation after a repair-trend Human stop

`GoalTaskService.describeGoalTaskRepairContinuation` takes `sessionId` and returns
an opaque JSON-text `target`, `ContinueRepair` / `Defer`, and `resumeGoalTaskRepair`.
Only an active GoalTask with no pending WorkOrder, check or commit/effect intent,
a retained runtime repair-trend stop, its terminal failed selected-check receipt,
and remaining native allowance is eligible. Other Human reasons, DelegateTask,
Phase, standalone FIX, unknown Sessions, exhausted and terminal Tasks refuse.
The target contains the component instance, native definition and complete frontier,
participant, immutable business payload, source root/branch/base, candidate,
generation, selected checks, receipts, counters, repair-control observations,
policy and limit, and implementation-worker exclusions.

`resumeGoalTaskRepair` takes `sessionId`, the unchanged opaque `target`, `choice`,
`rationale`, `participant` and actual `reference`. Its independently admitted Human
source must bind all these values under `goal-task-repair-continuation` through
the existing evidence Reader. Authentication, describe output and passive JSON
preparation supply no consent. The trusted host separately observes and admits
covering actual user direction for this exact target. Passive
`NativeWorkflowPreparationService.prepareEvidence` uses family `GoalTask`, kind
`repair-continuation`, the actual description and answer, reference, matching
Human worker/participant, issuer, occurrence time and declared import collection.
It writes no storage and authorizes no operation.

Defer appends nothing. ContinueRepair uses the normal native mechanical transition
and its revision precondition to append exactly one Repair checkpoint with a typed
retained direction. The same Session and complete old history prefix remain;
only current stage and the optional retained direction change. The original stop
reason remains in the payload and original opaque target. Counters, observations,
limit, failed receipts, candidate, generation and frozen input remain unchanged.
When that Repair completes, a new trend uses fresh observations. The original
direction still retains the acknowledged trend and the cumulative repair
allowance is unchanged.
Before the append, ContinueRepair requires the current host repository/root/branch
to match the retained payload, then uses the existing native read-only Git/root,
HEAD, index and scoped working-tree observation (`freshC`) against the saved
candidate and unrelated-work boundary. A physically changed candidate or crossed
host refuses before any checkpoint append; history, receipts and counters remain
unchanged. This is read-only native Git observation, zero Git/source mutation:
resume performs no staging, source write, work, check, commit or publication.
Describe and retained collection read native storage; Defer writes nothing and
requires no source observation. A separate ordinary Advance issues the next
Repair, and normal completed Repair charges one existing batch.
Independent integrated review, all implementation-worker exclusions and actual
local commit obligations still apply. There is no reset, refund, new policy,
re-Start, forced closure, accepted Submit replay, controller or file ledger.

At each later eligible unsuspended Human stop, description returns the exact current
frontier and business, even when an earlier direction is retained. A later
ineligible or exhausted Human stop refuses description. Non-Human active progress
collects the latest retained continuation. Each new stop requires separate exact
Human evidence; prior evidence does not authorize its new target. Defer still
writes nothing and ContinueRepair still appends only one ordinary Repair checkpoint.

The compatible optional `Payload.repairContinuation` retains the latest Direction.
Its exact opaque pre-resume `target.business` already embeds any prior Direction;
the native history and that ancestry retain earlier episodes without another
record/controller/store. Loading validates canonical eligible targets, the same
component/Session/participant and frozen input, strictly decreasing frontier
revisions and a finite bound from the existing native repair limit. Malformed,
crossed, noncanonical and over-bound chains refuse without writes.

An explicit repeated resume collects any originally admitted target in that
ancestry only when its entire original direction matches: target, choice,
rationale, participant and reference. This includes the earliest and latest
episodes after ordinary Advance, Submit, later progress and physical reopen.
Collection appends nothing and issues no work. Changed answers/references and
stale targets that were never resumed refuse; terminal and forced-closed Tasks
remain closed. Old payloads omit the optional field and remain decodable.

Executable coverage: `GoalTaskRepairContinuationSpec` (managed public episode,
refusals including physical source and changed-host drift, historical decoding
and finite allowance properties),
`GoalTaskExternalEvidencePreparationSpec` (opaque passive preparation and exact
Human source), and `GoalTaskWorkflowSpec` (published public operations).
These test-owned facts are not installed deployment or real consumer acceptance.
Source readiness is separate from native compile, focused/full qualification,
independent integrated review, local acceptance commit, SNAPSHOT publication and
real stopped-Session continuation; those remain runtime/owner obligations.

## Later Advance after confirmed terminated validation

GoalTask and standalone Fix share the bounded continuation in
[normal typed validation](normal-typed-sbt-validation.md#confirmed-terminated-bounded-validation-continuation-november-6-2026).
It preserves the same Task/Session and original work input. The original Wait
checkpoint and raw incomplete capture remain readable in managed history; only
the affected check gets a fresh native attempt on a later Advance after candidate
freshness. No repair count, review exclusion or successful check is reset.
Unconfirmed termination and unresolved intents remain Wait. This internal
continuation adds no public operation or caller-supplied execution proof.

### Pending GoalTask scope correction

`GoalTaskService.describeGoalTaskScopeCorrection` describes an exact active,
unclaimed Implement or Repair issue and additive repository-relative owned
paths. It is passive. `NativeWorkflowPreparationService.prepareGoalTaskScopeCorrection`
prepares the complete input for the existing independent selection importer;
`GoalTaskService.correctGoalTaskScope` admits that exact selection and current
native target. A standing attributable Human direction may cover the same
purpose; a new per-file AI approval is not required. Preparation or a path
proposal alone grants no authority.

The correction retires the old issue through managed WorkOrder supersession and
retains its immutable history. A separate ordinary Advance issues the amended
same-Session work. Original objective, ordered conditions, condition timing,
checks, source references, participant, repository, base, branch, counters and
successful evidence remain in force. The correction does not execute work,
Git, SBT, commit or publication. Repeating the same correction collects its
retained result; changed, claimed, closed, foreign or unsupported targets are
refused. After correction, submissions must carry the actual current issued-work
context; a retired issue cannot submit to its successor.
