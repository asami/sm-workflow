# SmWorkflow reference manual

SmWorkflow is a Textus component for software-development workflows. Workflow
owns progression and deterministic processing. An AI client performs only the
semantic task in an issued WorkOrder and returns its typed result to Workflow.
The normal factory composes all three Workflow Operation implementations.
Phase 5 has its formal user-approved release; Phase 5.1 verifies normal direct
Operation use. Command/CLI skill wiring belongs to Phase 6. Duplicate answers
and competing submissions are caller misuse. Intermediate recovery, identical
replay responses and complete runtime-history preservation are not guarantees.
A failed execution can be abandoned and a NEW execution started from the beginning.

Start with the [user guide](user-guide.md). The
[SplitPhase scope contract](split-phase-scope.md) describes the separate handoff
scope task and its result boundary. The [Human direction contract](split-phase-human.md)
explains answer verification, retained observation and the current terminal limits.
These are authored manual sources; packaged
Help navigation and runtime routes still require verification.

## Component identity

The component name is `org.simplemodeling.textus.SmWorkflow`, JVM package
`org.simplemodeling.textus.smworkflow`, artifact `textus-sm-workflow`, and version
`1.0.1-SNAPSHOT`. Component discovery and operation dispatch
belong to the CNCF launcher; this project does not provide a second workflow CLI.

## Runtime availability

| Workflow | Current binding | Important limit |
| --- | --- | --- |
| GoalPhaseWorkflow | Normal factory composes ordered work/result/decision and whole-Phase closure, with managed validation, review, repair and Git effects. | Host policies, permissions and separately supplied evidence are required; a closed Step is not Phase completion. |
| SplitPhaseWorkflow | Normal factory binds Start, planning/scope/reasoning/Human completion, selected Preview and runtime-owned Apply. | File application preserves unrelated existing files. It does not resume a partial installation. |
| RepositorySyncWorkflow | Normal factory binds selected Start through managed Git integration/conflict/review/validation and non-force convergence. | Owned repository scope and actual command authority are required. Uncertain effects are not an intermediate recovery contract. |

A generated operation declaration alone does not install a handler. CLI and MCP
clients must use the operations actually published by their configured host,
not assume every operation in the CML is callable.

## Passive native host preparation

The normal configured NativeWorkflowPreparationService adds six COMMAND Operations:
prepareGoalStart, prepareRepositoryStart, prepareSplitStart, prepareRepositoryEffect,
prepareAuthority and prepareEvidence. Each consumes one distinct typed input with
explicit absolute local file: URI fields and returns the existing direct structured
datastore importer Record. Normal CNCF current-call readText owns resource reads,
limits and release. Preparation grants no provenance or effect and performs no
import/save/Start/Submit/Advance; trusted StartupImport provisioning is separate.
The existing workflow services, session behavior and semantic publication remain.

The repository-only canonical normal preparation contract,
`docs/spec/normal-host-preparation-operations.md`, provides all six exact command FQNs, JSON input schemas, output and ownership rules.
Preparation does not close installed-task or whole-workflow acceptance obligations.

## Workflow and AI responsibilities

Workflow retains the original input, current instance, issued work, typed result
and execution evidence. Its owning consumers enforce actual target/type relations,
state, authenticated actor, scope and update conflicts where the action needs them,
not a blanket unchanged-input proof. It must not turn a passive
stored planning snapshot into executable authority merely by decoding it.

The design assigns calibration, candidate enumeration, packing checks, identity
handling, document projection and managed external commands to Workflow.
`advance` is intended to absorb mechanical transitions and return only the next
semantic task. Reduced AI invocations and client round trips are explicit design
goals, not a measured performance claim for this incomplete runtime.

An AI skill may add only the unknown inputs requested by its issued task. It
must not choose the next operation or state, run Git/SBT, access runtime storage,
invent authority, overwrite known estimates, or substitute a human decision.
The distributed names are `sm-goal-phase`, `sm-split-phase` and
`sm-repository-sync`; their sources do not invoke legacy `cncf-*` workflows.
Production installation and current-contract end-to-end skill acceptance remain
separate unfinished work. Existing legacy skills are not replaced.

## Operations and results

The normal GoalPhaseService also publishes `describeGoalPhaseFailedPhaseRepair`
and `adoptGoalPhaseFailedPhaseRepair` for a separately evidenced corrective Plan
after one known failed whole-Phase check. Their choices are `AdoptRepairPlan`
and `Defer`; a later ordinary Advance issues the corrective Step.

StandaloneFixService also publishes `startReviewedCommit` and `startDirectCommit`
for changes that already exist in the repository. The first commits only the tree
that an independent review accepted. The second commits with the supplied message
and without AI review. Both keep unrelated work and never push. The host setting
`sm-workflow.commit.review=required` refuses the direct start.

Start requires a configured host's independently admitted user selection; JSON
input does not prove consent. A WorkOrder identifies the semantic request,
execution requirement, snapshot and completion operation. The client returns
the result through that assigned completion operation. Workflow supplies internal
controls from actual issued state; the client does not reproduce them as proof.
A Decision requires the host's independent human channel.

### Current business Operation loop

Phase5.3 replaces the former universal-string and ambiguous-session interface.
Implementation/validation is in progress, not Phase acceptance. Start takes
named `input` with its declared business type and an optional proposed
`sessionId`. It creates one execution and returns its actual sessionId.
Use that returned ID for every Advance and Submit; a chat is not an execution
selector. Two independent executions can share one authenticated chat.

Advance takes only the required sessionId and returns a declared business result
with kind Request, Human, Wait or Terminal. Request/Human supplies
submitOperation, submitSessionId and resultType, with the complete requested
business view. The parent Goal can display a child Repository request while
preserving the child's own submitSessionId. Do not select internal stages.

Submit takes sessionId, the declared `result` or `answer`, and genuine
completion/reference/evidence data. Three Split semantic completions obtain the
assigned result destination internally; the other eight completions require
resultReference. Workflow resolves native work/decision/revision from actual
issued state. No caller ambiguity selectors or native envelope echoes are used.

Every successful Submit returns actual accepted/outcome/message after commit,
without eager Advance or an additional model/readback proof. Next work requires
explicit Advance. A failed completion is an error, not an invented acceptance.

Current definitions are `goal-phase-business-operation-v7`,
`split-phase-business-operation-v14` and `repository-sync-business-operation-v12`.
CML, generated descriptors, installed request metadata and direct binders agree
on named business parameters. Outputs use existing RecordResponse with the
generated Values' business Records; typed callers use their ValueReader.
JSON formatting remains at existing protocol ingress/egress, not a String
business facade or native WorkOrder/Wait/Terminal response.

Current normal provided Operation sets are GoalPhase 5, SplitPhase 6 and
RepositorySync 6, for seventeen total. The additive required
`MergeRepairService.repairNativePendingMerge` and provided
`RepositorySyncService.submitNativeMergeRepair` retain Repository workflow v12.
Repair installs only with the existing explicit nonempty conflict text policy,
validation policy and native independent review port. Its issued implementation
Request contains actual paired review findings and bounded affected texts;
Goal forwards the actual child route. Submit admits only the assigned proposal
without effects or eager Advance. Later explicit Advance owns fixed no-overwrite
file/stage effects, new candidate checks and full independent review.
Decision-needed remains nonterminal, and acceptance grants no convergence effect
authority. See `docs/spec/repository-sync-native-merge-repair.md` for the bounded
contract. Source and fixtures do not deliver the original live task repair.

Start does not reuse a prior allocation/execution or guarantee intermediate
recovery. After abandonment use a NEW execution; uncertain previous effects
are not automatically restored. Existing permissions/actual effect scope remain
at their owners. This interface does not claim Phase6 CLI/skill/client wiring.

WAIT and a completion acknowledgement are nonterminal. A semantic completion
does not by itself prove document application, Git execution or whole-workflow
success. Interpret Terminal only under the corresponding implemented operation
and its verified effects. Do not turn an unavailable downstream handler into a
successful WAIT or Terminal.

For the current SplitPhase scope route, consult the
[operation and payload contract](split-phase-scope.md); it is distinct from
partition-estimate and boundary judgments.

## Host configuration

Storage is configured and owned by the host Subsystem. Workflow borrows its
canonical DataStoreSpace and initialized provider rather than opening another
SQLite pool. Store names, collection declarations and policies do not grant
actor authority or mean that all events are durable. Event persistence follows
the EventStore's event-kind policy.

The normal three-workflow factory requires trusted host definitions, the common
Workflow storage pair and each configured purpose-specific record destination.
The parameter groups below are part of that configuration, not a complete
definition or a recipe for the old Goal-only default factory:

- `sm-workflow.goal-phase.persistence.`: `store-name`, `store-identity`,
  `migration-policy`, `retention-policy`, `lease-policy`, `instance-collection`
  and `continuation-collection`. The two collections must be distinct.
- `sm-workflow.runtime.definition`: the closed typed three-workflow host definition
  containing the fixed repository target, Goal input/candidate/check/review/
  closure policies and RepositorySync input/check/conflict/review policies.
- `sm-workflow.external-evidence.`: declared logical store, evidence collection and
  trusted issuer for separately supplied evidence; the record codec does not
  issue consent or review acceptance.

These groups are not a complete host configuration example. Record readers,
artifact access, authentication and collection permissions also require the
host's admitted declarations. Do not guess missing policy values or use a
configuration string to claim human or command authority.
The normal connection also requires `sm-workflow.runtime.definition`, host evidence
and all selected SplitPhase/RepositorySync read/allocation/checkpoint settings.
See the repository's `docs/spec/normal-three-workflow-host.md` for the closed
host-definition and provided Operation input/response contracts.

## Accepted review finding recording

V7 adds `GoalPhaseFindingRecordingService.recordGoalFindings` as the sixth Goal
Required operation and `GoalPhaseService.submitGoalPhaseFindingRecording` as
the fifth Goal Provided operation. A normal Advance returns a Request with
`findingRecording.request`, the actual source references, selected Plan,
original base, completed Steps, issues and repair progress. Step observations
wait until their independently reviewed Step has an actual commit; Phase
observations wait until actual Phase review accepts. Empty observations issue
no recording work. Missing policy and batches exceeding 256 items return honest
Wait with every pending observation retained.

The optional Component parameter `sm-workflow.findings.recording` uses schema
`sm-workflow.finding-recording-policy.v1` and exact `hygiene` and
`developmentCandidate` paths. Each must be a literal repository-relative `.md`
entry in every selected Step and the host's fixed candidate paths. Categories
may share a file. A pending assignment keeps its captured destinations when
later host defaults change.

Recording is a file-edit-only semantic task. Read the selected current journal
or candidate document, preserve prior content, and append the assigned source
identity/revision, observation ID and rationale under meaningful sections.
Return the ordinary `GoalPhaseFindingRecordingResult` with honest per-item
`recorded`, `partial` or `failed` outcomes and exact saved file/section records.
Submit uses named `sessionId`, `result`, `resultReference`, `completionFacts`
and optional `executionEvidence`; its distinct
`GoalPhaseFindingRecordingSubmissionResult` reports committed acceptance.
Submit performs no File/Git/SBT work and issues no successor. The host's next
explicit Advance exposes retained outcomes; partial or failed batches are
terminal dispositions with no automatic retry, implementation adoption,
counter reset or recursive review.

Native candidate/check/closure owners permit only the exact retained recording
destinations alongside actual document-progress paths. After Phase review,
the native recording candidate owner stages only that Phase batch's actual
Markdown changes. Authority Wait exposes the original `reviewedCandidate`
separately from the final `candidate`; the child consumes the final actual
index. This clerical transition supplies no new source review or checks.
Unexpected edits fail visibly; an unknown stage intent waits without replay.
The repository-only source contract is `docs/spec/goal-phase-finding-recording.md`.

Use fresh isolated V7 Sessions. Existing V6 Sessions and their actual evidence
retain their original definition and scope; there is no migration, alias or
silent replay under V7. Declarations, generated metadata and specification-owned
file edits do not prove installed-skill AI execution or Step acceptance.

## Dependency decisions and bounded improvement

Ordinary public Usage Contract use and inspection need no dependency-change
question. To change another Component, including one in the same repository,
propose the exact scope: logical requester and dependency identities, repository
and workspace identities, the selected Usage Contract, reason, exact files
relative to the dependency workspace, acceptance conditions and dependent work.
Directories and prefixes do not expand the selected files. Report discovered
unapproved edits honestly; independent review reports their exact paths and
remains read-only, without silently undoing or approving them.

Submit the proposal with the matching assigned semantic result and outcome
`decision-needed`. The next explicit Advance exposes the saved Human question
with exactly `ApproveDependencyScope`, `RejectDependencyScope`, `Defer` and
`Cancel`. Have the developer answer through the independent Human channel;
actual admitted Human evidence and the saved answer/result reference determine
the direction. A proposal or self-asserted choice supplies no consent. Human
Submit and the following explicit Advance are separate actions; Defer and Cancel
retain the pause without automatically dispatching or changing work.

Use the saved answer for that single linked unit, including its exact scope,
acceptance and dependent work, without asking again for each selected file.
A new out-of-scope change requires another question. Continuation retains the
same Plan, original base, completed Steps, issues, execution history and repair
progress. Approval does not execute the work, grant File, Git, SBT or remote
effect authority, or make a reviewer an editor. Existing execution permissions,
independent review and acceptance gates still apply.

For improvement, first select a recorded warning as the developer. Ask the AI
for a bounded assessment of its cause, the proposed change or reason no change
is needed, and the expected impact. Then separately adopt or decline that
assessment. Additional change being unnecessary is a valid outcome. This is a
developer decision process within the existing workflow; there is no automatic
warning-selection or improvement-adoption operation.

A proposal does not automatically change the Plan, tests, code or repair
allowance. Retain the selected warning, assessment, decision, supporting evidence
and existing history. Expected impact is a proposal, not a measured effect;
claim improvement effects only after actual later measurement. Adopted work
still follows the normal workflow and acceptance requirements.

## Failure and recovery

The three public advance routes consume the explicit `sessionId` and resolve
current execution data internally. They accept no instance/context ambiguity
selectors and have no old prefixed Command decoder.
Unused diagnostics and extra stage, cursor,
argv, receipt or permission-looking fields are ignored, never accepted as
controls. Missing/wrongly typed required fields or incompatible schemas fail
conversion. Logical references stay exact without trimming or speculative
native-key admission; the owning Operation resolves the actual saved Start,
instance, context and participant before progressing. Formatting or ignored
diagnostics do not impose a separate application command-codec byte limit;
actual transport/runtime resource policy and physical storage-key bounds are
owned by their consuming boundaries, not waived by decoding data.

Each actual input or transition boundary admits the execution definition,
caller permission, target scope, possible state and update conflict once where
needed. Missing configuration, unresolved or incompatible executable targets,
foreign actors, crossed scope, impossible transitions and CAS conflicts must
fail at that boundary. A stored reference selects data; it is neither authority
nor proof that the data has remained unchanged. Diagnostic or presentation
changes do not require whole saved-body, declaration or regenerated-output
comparisons. Checks already completed at the owning boundary are not repeated
merely under an authority or state-verification label.

For an already issued scope task, normal advance consumes the issued work and
its result. It does not require a complete-history or copied-checkpoint
certificate. Duplicate answers and intermediate recovery remain outside the
component guarantee.
Older SplitPhase data, including `split-phase-public-advance-v5` and
`split-phase-human-terminal-v8` and `split-phase-reasoning-demand-v9`, is not silently rebound to the current
`split-phase-business-operation-v14` definition. The additive planning assembly
installs paired native reasoning issue/result/successor handlers. The normal
factory now selects the native three-workflow connection; declaration alone
still does not grant execution or prove a supported outcome.
The reasoning request carries the Workflow-assigned result identity/revision.
Normal result submission resolves it internally; no full-envelope client alternative
is supported. The client selects neither a destination nor a replacement
planning/demand reference. The application
request uses its closed v2 schema without a v1 fallback.

The separately assembled Human profile introduced in v7 has actual public answer completion,
not merely declarations. Fresh answers require an independent host verifier;
authentication alone is insufficient. Defer and Cancel have typed terminal
paths. ProvideResolution completion retains the independently verified answer;
subsequent paired-host advance observes the actual resolution and continues the
whole frontier through planning/reasoning to selected Preview. The acknowledgement
itself does not apply documents or complete the split. Selected APPLY has additive
public-host intent/effect/completion and reopen evidence, with runtime-owned
capability configuration. Normal factory composition includes the paired native
handlers. That does not claim arbitrary document-conflict semantic/Human recovery
or Phase acceptance; see the scope contract for supported behavior and limits. See the
[Human direction contract](split-phase-human.md) for these distinctions.

An indeterminate commit/readback is not rejection proof or success proof. Report
uncertainty; abandon unsuccessful work and start a NEW execution if needed.
This does not restore or clean up uncertain effects. Do not automatically
resubmit a completion or launch commands from the AI client.

## Help and transport status

The framework conventions include component Help/manual navigation,
`/openapi.json` and `/mcp`. The project's static Web form declaration is not
proof that those routes or a workflow handler work. Resolve selectors and
endpoints from the configured host. Help, manual links, OpenAPI and MCP must be
verified through their actual runtime transports before release; MCP is not
assumed to be an ordinary GET page.


## Correct a pending GoalTask scope

Use `GoalTaskService.describeGoalTaskScopeCorrection` with the Session, pending
continuation and additional owned paths. The description is passive. Prepare an
exact attributable Human selection with
`NativeWorkflowPreparationService.prepareGoalTaskScopeCorrection`, then call
`GoalTaskService.correctGoalTaskScope` using that selection and the unchanged
target. A correction retires the pending issue through managed supersession;
ordinary Advance issues the successor. It retains the original condition timing,
source references, history and successful evidence and performs no work itself.

## Start from a specification, an Issue, a review or an approved proposal

`GoalTaskInput` and `StandaloneFixInput` accept `requirementAdoption`. It names the
sources of each adopted condition. An investigation proposal also needs a separate
approval with its approved paths and conditions. A request without that approval,
or outside it, is refused before a Session exists. Later changes of a source
document do not change the request. See
[Requirement sources and approved proposals](../../../../docs/spec/goal-task-runtime.md#requirement-sources-and-approved-proposals).

## Use ordered work units and related repositories in a GoalTask

Set the optional `composition` of `GoalTaskInput` when one Task needs several
dependent work units. Each unit has its own objective, paths, conditions and
dependencies. The runtime issues one unit at a time and runs every selected check
before the next unit. The Task keeps one Session, one repair count, one independent
review and one local commit.

`composition.relatedRepositories` names deliveries that DelegateTask Sessions own
in other repositories. Call `GoalTaskService.describeGoalTaskRelatedDelivery` with
the Task `sessionId` and the known delivery Sessions. The report lists every
repository with its own outcome and commit. `partial` means that some repositories
are not finished. The operation changes nothing. See
[Ordered work units and related repositories](../../../../docs/spec/goal-task-runtime.md#ordered-work-units-and-related-repositories).

## Continue a GoalTask repair-trend stop

Call `GoalTaskService.describeGoalTaskRepairContinuation` with `sessionId`.
Retain its complete opaque `target`. A trusted host must separately admit the
actual Human direction for that target under `goal-task-repair-continuation`.
`NativeWorkflowPreparationService.prepareEvidence` with family `GoalTask` and
kind `repair-continuation` passively prepares the import from the actual description,
answer, Human participant/reference/worker, issuer and occurrence time; preparation
itself grants no authority.

Call `GoalTaskService.resumeGoalTaskRepair` with the same Session/target and
`ContinueRepair` or `Defer`, rationale, participant and actual Human reference.
Defer writes nothing. ContinueRepair appends one Repair checkpoint, preserving
history, original stop reason, failed checks, source/candidate, counts and repair
policy. Before saving, it compares the current host repository/root/branch and
uses the existing native read-only Git observation of root, HEAD, index and scoped
working tree against the retained source/candidate. Physical source drift or a
crossed host refuses without changing native history or counters. This is read-only
native Git observation, zero Git/source mutation; it performs no staging, work,
SBT check, commit or publication. Describe and repeated collection read storage;
Defer requires no source observation. A separate ordinary `advanceGoalTask` owns
the next Repair and normal completion charges its existing
allowance. A later eligible Human stop gets a fresh current target and requires
separate exact Human evidence. An ineligible or exhausted Human stop refuses
description even with an earlier retained direction. During non-Human active
progress, description collects the latest direction. Explicit repeated resume
collects any earlier or latest admitted direction after Advance, Submit, later
progress and restart only when the entire original target/choice/rationale/
participant/reference matches. Earlier directions remain inside the exact opaque
target ancestry and native history, bounded by the existing native repair limit
with decreasing frontier revisions and the same owner/Session/participant/input.
Changed answers, malformed/crossed ancestry, unresumed stale targets, pending new
work and terminal cases refuse. Review and local commit obligations remain.
See [GoalTask runtime contract](../../../../docs/spec/goal-task-runtime.md).

This is source capability documentation. Native qualification, independent review,
local acceptance commit, installed publication and actual consumer adoption are
separate evidence; no production or real stopped-Session acceptance is claimed.

## Managed development artifacts

The optional configured `ManagedDevelopmentService` exposes
`publishDevelopmentArtifact`, `selectDevelopmentArtifact`,
`compileDevelopmentConsumer`, `verifyDevelopmentArtifact`,
`detachDevelopmentArtifact`, `pruneDevelopmentArtifact` and
`readDevelopmentArtifactStatus` through the normal CLI/MCP path. Input selects
a declared edge, request, publication and immutable selection; optional
`publicationEdge` explicitly shares a matching declared producer with another
consumer. Publication and verification use CNCF typed SBT and granted workspaces.
An optional edge batch configures multiple literal producer projects and separate
consumer and Cozy/Modeler generator mappings. Actual completed batches, Compile
resolution and generation observations are required for verified use.

Update and rollback use explicit immutable selections and fresh invocations.
Detach compiles without scoped input and retains the prior selection; it clears
only that expected active selection after success and preserves a concurrent
switch. Select input `retain: true` explicitly pins its selection; `false`
unpins it, and omission creates no pin. Detach preserves pins. These operations
start fresh processes; they do not mutate an existing JVM.

Prune deletes only a new native publication's exact owned artifact files through
CNCF FileDelete. Owner Component records protect active, pinned and in-flight
dependency closures and reserve permanent unavailability before deletion.
`prune-unavailable` covers protected, legacy, malformed and unknown inventories;
partial/uncertain attempts retain their actual per-file outcomes and never replay.
Status includes current protection and bounded prune progress. Directories,
publication claims, source worktrees and shared caches remain intact. Unknown
effects never rerun automatically. The P7-B consumer source and
specifications require native validation and review; no Phase acceptance is
claimed. See [Development artifact overlay](../../../../docs/spec/development-artifact-overlay.md)
for configuration, opt-in and the remaining original obligations.

### Start intent and managed preparation

A new GoalPhase caller may pass `intent` to `startGoalPhase` with the selected
Plan's local file URI, selection ID, authenticated participant, `ExplicitHuman`
origin and idempotency key. The runtime prepares the selected input and Plan in
its configured managed collections before ordinary Start. `startGoalTask` accepts
an optional intent containing the explicit origin alongside its existing input,
selection ID, participant and idempotency key. Existing preprovisioned calls can
omit intent. A conflicting existing selection or Plan is an error and is never
replaced. Start itself does not Advance or grant Git, SBT or other effect authority.

### Managed dependency delivery and Phase permission source

The existing managed-development parameter accepts explicit `delivery` entries
for Fixed, AssignedChat and DevelopmentSubtree. See
`docs/spec/dependency-development-delivery.md` for the exact shape, native FIFO,
transport/admission distinction, original control grants and current composition
limits. A Fixed dependency produces a dependency-change-required consumer wait.
AssignedChat queues destination execution through the canonical native Workflow
store; it does not send an application message or certify dispatch.

A selected GoalPhase Plan accepts optional `allowDependencyRepair` and
`allowSharedCliUpdate` booleans, independently false when omitted. Genuine
mid-Phase enablement uses normal Human Plan adoption. Necessary in-purpose local
dependency proposals can receive a distinct native Phase-policy admission receipt
without a repeated Human dependency question. Concrete configured owners and
effect grants remain necessary; a managed producer does not implicitly authorize
shared CLI replacement. See `docs/spec/phase-development-permissions.md`.
These source additions still require native validation and independent review.


AssignedChat also admits genuine provider GoalPhase Starts to the same FIFO as
bounded destinations. The original Phase owner obtains the active execution
permit; only its accepted source and required immutable scoped publication
release the place. A queued Phase remains a native Wait. Its locator never
creates a bounded substitute lifecycle. Existing Sessions retain their captured
source/mode across configuration changes and redelivered Starts.

Queue controls additionally require `commandIdentity` on
`DelegateTaskObservationInput`. This names the immutable command, independently
of `sourceReference`, which remains the original authorization grant. A replay
cannot undo later hold/resume direction; a new command can reuse the grant.
Ordinary observations omit the command identity. See the dependency delivery
specification for exact input, replay, compatibility and qualification limits.
