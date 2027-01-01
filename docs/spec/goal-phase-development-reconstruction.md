# GoalPhase current development reconstruction

`GoalPhaseService.reconstructGoalPhaseDevelopment` selects current development in
an existing native Session. The current Phase/checklist documents and source
determine remaining development; native history retains accepted results and
supports their reuse. Reconstruction does not start another Goal or Session.

This is an ordinary execution route under the Human-directed
[management-data reconstruction contract](../notes/workflow-management-data-reconstruction.md).
Use current source and retained business/execution facts to rebuild derived
stage, candidate and validation data when possible. Legitimate source changes,
including a later main merge, are not contradictions merely because they differ
from an older execution base. Preserve accepted requirements, scope, real
results/effects, history and counters. Failure to reconstruct or genuinely
conflicting facts require an explanatory error, not an indefinite unusable Wait
or another incident-specific recovery mechanism. The qualified cases and
eligibility limits below describe delivered coverage separately from this
normal-behavior requirement.

Standard runtime binding also reconstructs the finite candidate inventory from
a genuinely retained Human RemainingPlan inventory adoption through the existing
native history walker. It authenticates the Human supersession, actual target,
Plan and native revisions before projecting paths for the same Component.
Recorded and current literal unique candidate vectors must preserve a complete
ordered prefix; the longer vector survives intact, including unused capabilities
and their path ordinals. The projection lives only in the current invocation and
does not introduce another serialized runtime cache or management controller.
Fixed host declarations retain their explicit path restrictions. Current source
and Git observations, selected checks, independent evidence and normal typed
Git/UoW closure still determine acceptance; existing files alone grant no scope.
Pending review findings retain their existing exactly-once recording frontier
after the actual committed Step. `GoalPhaseCurrentInventoryContinuationSpec`
and `NativeGoalHumanInventoryCliSpec` specify this boundary.

## Assessment of unreadable history

When Advance cannot replay a later retained record, its refusal also carries a
read-only assessment of the remaining obligations. See
[Session reconstruction](session-reconstruction.md).

## Shared management reconstruction policy

GoalPhase and unstarted DelegateTask requester correction use the same
`WorkflowManagementReconstruction` assessment, admission and logical resume
selection. Their native owners supply family-specific immutable facts and
independently admitted actual direction references. Contradictions and unknown
effects cannot become permission or a new executable restart through a Human
choice. New mutations refuse those facts with an explanation.

GoalPhase retains its existing serialized Assessment and reconstruction records.
The shared projection preserves historical selection behavior, including
unresolved reasons, retained evidence and the original fresh-capture predicate.
The existing GoalPhase controller still chooses its native development stage
and persists its own reconstruction. DelegateTask resumes only at its existing
unstarted requester boundary; it adds no GoalPhase Plan or new execution owner.
See [requester policy reconstruction](delegate-task.md#reconstruction-of-derived-requester-validation-policy)
for the distinct intake and corrected dispatch contract.

`WorkflowManagementReconstructionSpec` specifies shared ambiguity, uncertainty
and historical resume behavior. `GoalPhaseDevelopmentReconstructionSpec` retains
the direct native-family selection and old-wire evidence.

## Acceptance of existing committed Step work

For P611-CHECKPOINT-A-01, actual existing committed Step work is accepted only
after current required checks and independent review in the same Session. The
ordinary Advance owns qualification at the existing unchecked Validation
frontier. Reconstruction and read-only Describe/history paths do not append a
qualification or treat a checkpoint as acceptance.

The original candidate's pending paths/diff remain literal. A separate adjacent
candidate v6 supplement retains complete owned work from the immutable accepted
tip to the current clean checkpoint, the original native candidate reference,
and actual ancestry metadata: linear, or the two-parent
[merge checkpoint](goal-phase-dependency-source-revision.md#merge-checkpoint). It preserves the selected Plan, Step,
accepted prefix, generation and repair accounting. It does not replay work or
candidate capture. The complete work supplies current validation assessment,
triage, Review/Repair and whole-Phase evidence, and qualification requires an
independent ReviewStep even under conditional admission.

Native Closing verifies the exact supplemented candidate, current successful
checks, independent review, existing host authority, actual clean selected
checkpoint and complete ancestry/work. Pending/UNKNOWN commit attempts and
competing closure records refuse. Configured Step completion records must
already require no additional file delta. The distinct v5 accepted-existing
receipt closes the Step with its real checkpoint Commit and qualifiedCheckpoint
proof; it creates no new Git commit or commit intent/execution result.

The original accepted tip remains the ancestry anchor even when several real
checkpoint commits intervene. The checkpoint Commit keeps its actual immediate
parent. ClosedStep, public projection, whole-Phase StepEvidence and
FindingRecording preserve the qualification proof. Later history traversal
verifies immutable retained commit/tree facts without requiring later HEAD/index
to equal an old checkpoint; recording-only traversal uses retained native facts
without live Git. Source, artifact, local publication and synchronization
authority remain separate from this Step acceptance.

## Intervening source commits before an accepted Step

When a Step closed on a descendant of the preceding accepted tip, the next
Step design uses that Step's actual committed tree. Native history binds the
accepted candidate, its validation and review, and the commit that closed it.
Before issuing a new design, the runtime verifies the retained candidate
ancestry against Git. It checks each intervening commit's full tree delta
against its first parent, including the result of a merge. The first-parent
chain must reach the preceding accepted tip. If the retained candidate proof
reached that tip through a secondary parent, the runtime separately observes
the bounded first-parent chain. Disjoint regular-file changes qualify.
An intervening modification of a gitlink or an executable file also qualifies
when the path is disjoint from protected inputs, both Git object IDs are present
and distinct, and the mode stays `160000` or `100755` respectively. The runtime
uses the recorded object IDs for gitlinks without traversing their targets.
The runtime assesses the complete interval before permitting advisory design
for readable history with protected changes. Advisory design requires a clean
accepted base or a qualified linear descendant. Each affected commit binds the actual first
parent, changed paths and old and new blobs to the accepted closing commit.
The normal Advance checks the protected history again before dispatching the
adopted design. A refusal reports the first affected commit and the full number
of affected paths and commits, including paths changed more than once.
A separate commit can also record a document-backed Plan revision that the same
Session formally adopted before capturing the accepted candidate. The commit
must modify only its selected Phase document. The parent and child Plan blocks
must match the previous and adopted Plans, retaining the same checklist
selection and bindings. Text outside the block must match, including its
opening and closing lines. The runtime obtains both texts from the verified
Git delta and consumes an adoption at most once along that lineage.

A separate commit can also edit the prose of one `docs/phase/phase-*.md` document,
even when a completed Step owns that document. The commit must modify only that
regular file, and its Plan block must stay as it was, or stay absent. The Session
retains its own Plan, so such an edit changes no requirement of the running
Session. The Phase checklist stays protected.

Other changes to a completed Step's owned paths or the selected documents
still stop implementation and renewed validation or repair. Unsupported Git
changes and contradictions in the lineage also stop advisory design.

Describe the outstanding effects with `describeGoalPhaseProtectedHistoryReview`
after adopting the advisory design. The runtime selects the clean committed
checkout at the accepted base or a linear descendant on the selected branch.
For a descendant it checks every intervening commit and requires regular-file
changes disjoint from the accepted Steps, the current Step and the protected
documents. It returns the original affected first-parent deltas, the exact
protected paths and a StandaloneFix review input linked to the native Phase
Session and frontier revision. The request identity identifies the selected
commit. The review uses registered Compile and focused TestOnly on that exact
commit and independently evaluates all returned conditions. Adoption checks the
selected checkout again before recording the qualification.

`adoptGoalPhaseProtectedHistoryReview` accepts the Phase Session and completed native review Session identifiers.
It uses the review’s native source reference, participant, scope, actual
reviewed commit and tree, required successful checks and accepted conditions. An external report
cannot replace that result. The runtime retains the qualification in the Phase
history without reopening accepted Steps. Ordinary Advance compares actual
current effects against the recorded qualification before dispatch; any
additional effects or changed requirements require a new review.
The same qualification covers an exact current-Step file inventory append
when the adopted Plan preserves every other value and the protected effects
still match. Later edits to that file follow the current Step's ordinary
validation and review.
Replay uses the admitted qualification in the native Phase history. Existing
qualifications read through the same native references and ignore the older
result digest. A completed review prepared under the earlier format retains
its native Phase frontier reference and can be adopted through the same route.

### Review with a compatibility prerequisite

When the original protected-history review stopped after a terminal check
failure, the owning caller can propose a clean compatibility commit on the
same repository and branch. Use the optional `compatibility` value on both
`describeGoalPhaseProtectedHistoryReview` and
`adoptGoalPhaseProtectedHistoryReview`. Supply the original stopped native
review Session and revision (`priorReviewSessionId`, `priorReviewRevision`),
the actual `successorHead` and `successorTree`, and the literal changed
`paths`. The compatibility commit must be an immediate single-parent
successor of the original protected-history base, with a clean index and
worktree. Its exact regular-file delta must be disjoint from the protected
predecessor inputs, documents and current Step ownership.

The description retains the original history target and returns the exact
`compatibility-review` input for a separately approved native StandaloneFix
review. Its typed binding fixes the successor commit and selected checks
before Start. The stopped earlier review must retain a completed TestOnly failure
with complete output and the literal selected suites. The reviewer evaluates
the original protected effects and the exact prerequisite delta on the clean
successor. When every changed path is under `src/test/`, select only the
original TestOnly binding and require actual nonempty test evidence. A
successful original Compile remains attached to the original tree. Other
eligible paths require the original Compile and TestOnly bindings on the
successor. A failed compatibility check leaves its actual outcome for Human
direction and incomplete evidence waits. The new independent review must
accept all selected conditions before adoption.

Adopt the exact description with the completed `reviewSessionId` and the same
`compatibility` value. Adoption retains the original accepted predecessor
tip, Phase base, Plan and counters. The next ordinary Advance verifies the
qualified successor is still clean, then requests the current Step design
against that source if its binding changed. Implementation submission and
candidate capture retain that commit as the Step parent. Normal Step issuance,
validation, independent review and closure continue on the same Phase Session.

Earlier results remain attached to the candidates they actually qualified.
The next Step receives the current accepted base and uses its own required
checks and review. Whole-Phase validation and review still apply. The
planning-only rule still applies when carrying diagnostics into an unfinished
repair, where the successor candidate has yet to be validated and accepted.

## Reuse of a reassessed Step ADMISSION capture

Ordinary Advance can re-evaluate the retained ADMISSION process output for its
original Step and candidate after the corrected report interpreter is
available. The runtime authenticates the original Compile and ADMISSION
attempts and retains the original report, including `InvalidReport`. The
reassessment is a new interpretation of saved output. It requires no current
HEAD or index match and adds no process execution to the runtime log or
completion metrics.

An older `InvalidReport` may omit the case list. If the corrected CNCF reader
verifies a nonempty selection and its matching successes from the complete
original process capture, the runtime records the recovered cases on the
new verdict. The old receipt keeps the omitted field. Any recorded case
list must match the recovered list exactly.

The next ordinary Advance independently checks that the retained validation
applies to the current Step candidate. If HEAD has advanced, the runtime
requires typed proof of the later planning-only commits, unchanged effective
requirements for the issued Step, and the same staged product and test
content. It records that association at the current Validation frontier,
with both the original source and the current candidate. Product, test,
configuration, and acceptance changes or unavailable proof stop reuse.

The same Advance dispatches the remaining selected checks after it saves the
association. Each check retains its own intent, receipt and runtime log
entries. If the call stops after saving the association, the next ordinary
Advance resumes from that record and applies the normal rules for checks with
retained or unresolved effects.
Independent ReviewStep and normal local closure use the verified current
candidate and recheck its applicability before acting. The original candidate,
timed executions, Plan, accepted prefix and repair counts remain in history.
Read-only traversal authenticates the retained association without consulting
later workspace state.

When a legacy ADMISSION report cannot be reinterpreted and the repository has
the structured SBT result producer, ordinary Advance may select a fresh
ADMISSION attempt for the unchanged candidate. This requires a complete zero-exit
legacy capture recorded as InvalidReport, the exact prior check intent and
result, and the same current staged selection and host bindings. The new
validation starts with the earlier successful checks. A zero exit requires a
structured event capture, and the selected Step source must still match before
a successful result is recorded. If that source check fails, the intent
remains unresolved. The original invalid report stays in its validation
history. A failed structured execution is outside this one-time legacy
transition. The new check and any subsequent independent review use their
normal native admissions.

An ordinary managed ADMISSION result adopts the typed report that CNCF sealed
with its completion, because the retained console cannot reproduce structured
events. The managed record does not show whether events were collected, so a
managed InvalidReport does not select this rerun. The rerun itself keeps its
event capture in the validation record.

## Business input

`GoalPhaseDevelopmentReconstructionInput` contains exactly these required fields:

| Field | Meaning |
| --- | --- |
| `sessionId` | The existing native GoalPhase Session. |
| `phasePath` | Literal workspace-relative current Phase file. |
| `checklistPath` | A different literal workspace-relative checklist file. |
| `proposal` | Complete raw `GoalPhasePlanRevision.Proposal` semantic projection. |
| `rationale` | Why this current selection is needed. |

Supply exactly one `input` or `inputResource`. The latter uses an absolute local
`file:` URI without authority, query or fragment, through the existing CNCF
Resource owner, configured roots, finite acquisition limits and UTF-8 decoding.
Both transports use the same business decoder. Caller-selected stages, historical
frontier IDs, effect receipts, `planSelection`, effective acceptance and claimed
Human approval are not input authority.

The native owner reads both actual nonempty documents through typed File UoW.
Reconstruction can select a read-only Phase and checklist outside the Step's
owned paths and host candidate paths. The optional progress projection requires
its existing literal write scope when the checklist opts in at top level or the
Session has a retained successful progress write. The same rule applies when
Advance reads a retained reconstruction.
When the Phase has a selected `sm-workflow-plan` block, its owning decoder must
produce exactly the proposed raw Plan. A plain prose Phase is supported: actual
paths/text are retained as business evidence and the caller supplies the semantic
projection. This does not claim that runtime parsed prose or established success.

The existing checklist parser extracts actual identities and acceptance text.
For a different proposed Plan, every proposed adopted checklist condition must
match an actual identity/text in that checklist. The native owner first captures
the Project acceptance and compares the complete effective proposed Plan with
its authenticated retained controller Plan. If they are exactly equal, the
retained accepted conditions remain authoritative even when their source text
resides across multiple actual documents. The selected checklist need not
duplicate all of them. Both actual documents are still read and retained, and
any supplied embedded `sm-workflow-plan` must still match the complete raw
proposal through its existing decoder. A changed Plan or effective Project
condition receives the ordinary strict document validation and requirements
assessment. A caller-supplied Plan alone establishes no retained authority.
Checked marks remain document data; they establish no native completion, passed
check, accepted review or commit. The existing Project owner captures effective
acceptance. A same-Plan projection may keep the existing revision.

## Native selection and history

The existing history-only walker locates the actual current controller. A pending
actual WorkOrder, Human question or recording request is recollected first. Its
result must be collected before another selection can replace remaining work.
Reconstruction never supersedes a potentially active worker.

The bounded technical normalization reassessment below is the sole exception
for an unanswered reconstruction question. It uses native DecisionSupersession;
the issued question remains unanswered with its original body and history.

An unissued selection preserves Session, participant, Component, definition,
repository/root/branch, original base, actual completed Step identity/order and
accepted commits. Remaining paths must fit admitted host candidate coverage;
checks must fit the declared selected policies. Original required acceptance,
validation, independent review and closure obligations remain owed. Compatible
unaccepted remaining purpose/document changes may be selected within that
boundary. Actual protected meaning changes receive concrete Human reasons.

An insertion or reorder at the current boundary may be adopted when no repair
scope is reserved. A pending or stopped repair, a charged repair, or retained
repair observations protect their original Step or Release boundary. Assessment
marks a move of that boundary incompatible and does not offer adoption; the
native operation returns an explanatory error before saving a reconstruction
or creating a Human question. The controller enforces the same rule on
application. Plan revisions within the
same protected boundary retain its original convergence scope and accounting.
A pending or stopped repair reservation cannot be amended, even when its current
boundary remains the same; assessment withholds adoption for that revision.

One managed mechanical transition uses
`session:ordered-development-reconstruction:<actualFromRevision>@1` with
causation `ordered-development-reconstructed`. Its record contains current
document selection/text, raw proposal/captured Plan, current Git/index
observation, relevant retained native references, concrete assessment and any
actual preceding selection/Human-answer references. It contains no second
Cursor, dependency-chain cache, copied native history, source tree, log archive,
new digest or content seal.

Traversal authenticates the managed record and its adjacent actual predecessor.
It first walks the genuine history prefix ending at that predecessor, retaining
any Paused/UNKNOWN state, then applies the stored selection. Reconstruction from
history does not consult later current files or project defaults. All older
records, failures and accepted Directions retain their original meaning.

The reconstruction codec omits only its own optional members. Nested business
values retain their owning canonical codecs, including a Git dirty entry's
nullable `renamedFrom` member. The existing Human-context boundary restores that
member when public Record presentation omits it; stored reconstruction decoding
remains exact. Malformed historical records are not silently rewritten or
converted into accepted transitions.

## Current capture and applicable evidence

When an existing candidate is affected, reconstruction prepares ordinary
`InspectCandidate`, or whole-Phase `PhaseInspection` only after every real Step
has closed. Only current candidate/check/review/closure projections that became
obsolete are cleared. Original results remain attached to their original subject.
The generation advances once; an initial-source special generation moves to the
ordinary later-generation capture rather than weakening its historical guards.

An unstarted reconstructed capture has no candidate/check/closure/effect intent.
When standard runtime composition reads a retained Closing record, it derives
the Step commit ordinal from the authenticated Plan at that history cursor. An
inserted Step can therefore retain a failed precheck and resume preparation in
the same Session. The projection reads history and preserves the installed
authority port. Actual commit still requires ordinary Closing admission.
When replay finds an incomplete but resumable Step closure, live document
selection waits until the closure owner has finished using its original
accepted frontier. Document selection then resumes at the current frontier.
Repeating the same effective document projection retains that record/generation;
further unstaged edits before capture begins need no additional reconstruction.
This makes no unchanged-worktree-byte claim. Normal candidate capture observes
the then-current contents.

Actual saved candidate/check/review evidence is applicable only when typed
observed HEAD and index tree match the actual candidate and every covered
selected worktree entry is clean. Changed contents prepare fresh capture and
affected checks. A changed candidate running the same check is ordinary work.

A selected Step check that ended with a confirmed timeout stops at Decision and
has no failure to repair. When the selected source has changed since that check,
reconstruction records the termination, returns the Step to `InspectCandidate`
and leaves the timed-out result in history. The next ordinary Advance captures
the new candidate and runs the selected checks. Repair counts are unchanged.
Cancelled, unconfirmed and output-limited checks, unchanged source and an
unresolved effect keep the Decision. A reconstruction saved without the recorded
termination keeps its original Decision when history is read.

Normal candidate construction owns source-history selection and normalization.
An unchanged source comment requires no File write. Current typed status proving
already indexed identical selected content records a fresh observation instead
of executing `StageSelectedAll` again; a correctly staged deletion qualifies.
Actual unstaged/untracked changes still require normal selected staging. Missing
results never become permission to replay an effect intent. A first primary
stage proven to have stopped before launch uses the existing native
[candidate recovery operations](goal-phase-candidate-recovery.md#r5--first-primary-stage-rejected-before-launch).
They bind the proven refusal and current scoped repository observations to one
new ordinary candidate attempt in the same Session.

### Unclaimed Step design after Plan revision

When the same Session adopts a different Plan revision and selects a different
Step design, ordinary Advance may issue the new design if the earlier Step
request is still at native caller-ready selection, with no Claim or execution
observation. Replay checks the same predicate. The earlier request remains in
history and cannot be claimed from the new frontier. A claimed, uncertain, or
otherwise observed attempt keeps its reconciliation requirement.

### Strategy adoption after current candidate capture

When an adopted reconstruction changes a Plan with an existing design and
ordinary candidate capture reaches unchecked Step Validation, Advance issues
the current Phase design and any affected Step design through the ordinary
strategy Claim and Report operations. The strategy transitions stay at
Validation. They preserve the captured index, accepted predecessors, check and
review history, and repair accounting. Re-entry recollects the same pending
design. A changed candidate or an unresolved prior design can stop this path
before another assignment is issued. Validation and independent review use the
current Plan and strategy after adoption.

Complete the current strategy before selecting supplemental qualification for
the reconstructed candidate. The strategy refresh does not replace an already
selected validation source or a before-check prerequisite publication source.

For an unchanged candidate at the same Step, ordinary Advance can associate
the previous successful ordinary Compile and Test receipts after the current
strategies are adopted. It checks the original Session history, exact candidate
HEAD and tree, ordered check descriptors, workspace, and recorded program
identity. An older receipt can omit resolved executable or environment details.
Known differences in the check or executable binding prevent reuse. A new check
after the retained prefix runs through the normal validation path. The original
receipts and review remain in history, and the current Plan gets a fresh
independent review.

### Completed primary staging before dependency capture

If that authorized attempt completes every primary stage and stops before any
dependency or candidate intent, common reconstruction may retain the already
staged primary index with the same Plan. It reads the actual staging direction,
inspection and ordered intent/result pairs. The selected files must still
match the bytes authorized for staging, with no unstaged changes in that
selection. A missing result, later intent, different parent, replaced staged
content or changes outside the staged path selection refuse this route.
Compare the two inventories by unique literal path. Git may reorder its
status entries after staging. The recorded staging order remains intact.
The frontier uses reconstruction schema
`sm-workflow.goal-phase-development-reconstruction.v3` and retains the selected
paths and current primary observation. Older records retain their encodings.

Select the current committed dependency through the existing canonical source
description and adoption operations. The normal binding, dependency ancestry,
approvals, committed source, publication provenance and independent source
selection apply. Reusing completed primary staging does not qualify an artifact
or change which checks are required. A separate ordinary Advance uses the
retained primary index, captures the chosen committed dependency, then enters
normal validation. It records no new primary stages and does not reissue the
accepted implementation. The original failure, history, completed Steps and
repair accounting remain. Drift or an unresolved effect after the new selection
pauses instead of re-executing it.

## Retained dependency source authority

Original source dependency Direction, consumption, approvals, native lineage,
source guards, checks and freshness remain required. A current primary is not
forced back to obsolete historical primary bytes. Ordinary later-generation
capture performs current source qualification with those retained obligations.

An unchanged dependency approval can follow an authenticated common selection
to a later fresh capture in the same Session, Plan, Step and original primary
base. The native selection must follow the original approval completion, advance
its generation, and precede the new capture at an admitted generation. Existing
admission, prefix and current-controller capture checks remain required. Older
check results remain historical and cannot qualify the changed current bytes.

If a common selection changes the captured Plan, source Capture v9 adds optional
`planSelection`, linking the actual managed common reconstruction. Its ephemeral
native chain proof binds the actual selected Plan, Session, base, Step,
generation and chronology. Shape-valid JSON alone supplies no native authority.
Fresh capture derives this reference from the native chain; callers cannot
provide it. The original Direction is unchanged.

An exact clean dependency source advance may be selected through the existing
`describeGoalPhaseDependencySourceRevision` / `adoptGoalPhaseDependencySourceRevision`
operations while the current reconstructed Step is still unstarted
`InspectCandidate`. This does not return to Implementation or Repair. The native
walker must authenticate the immediately preceding common reconstruction,
its literal selected controller and original semantic result, and the absence of
candidate, validation, recording, source-history work or unresolved worker intent.
The reconstruction assessment must contain no incompatible meaning, unanswered
question or uncertain effect. A stopped repair reservation is not eligible.

The canonical target's optional `inspectionFrontier` retains the exact native
record reference and opaque owner-encoded reconstruction Payload. It binds the
current Session/frontier, Component/participant, Plan, original requesting result
and selected primary checkpoint. Describe and adopt compare actual typed primary
HEAD, committed tree, index tree and clean status with that saved observation;
the index tree must equal the committed tree. A nonacceptance checkpoint does
not become a completed Step, change the original base/tip or reset repair counts.
Changing that primary observation requires the normal reconstruction owner,
not a forged source proof or an implicit latest-source substitution.

The actual independent source Human choice appends the usual single native
Direction and advances its generation once. Separate ordinary Advance performs
remaining candidate capture, required checks, independent review and closure.
Accepted implementation/Repair results are not reissued or resubmitted. Old
guards, source Directions, failed and UNKNOWN results remain literal history;
artifact adoption and publication require their own applicable actual authority.
An existing pending WorkOrder, active candidate or uncertainty remains with its
owning continuation rather than using this unstarted connection.

Capture v1-v8 omit `planSelection` and keep their existing exact Plan meaning.
Explicit null, unknown fields, crossed references and version/metadata mismatch
refuse. V9 is a common provenance variant, with no incident-specific operation or
target. Check/review/closure freshness authenticates the actual native selection.

## Genuine Human decisions and uncertainty

The existing ordered Human purpose, independent issuer/time/reference and typed
CNCF suspension/completion remain the sole Human owner. The optional
`developmentReconstruction` context is omitted on legacy questions and carried
through public Human output, canonical source projection, preparation and
independent evidence binding. Native input retains the real preceding semantic
work/result; runtime fabricates no decision-needed Submit.

The presentation names actual document paths, current/proposed Plan
identity/revision, observed source/index, changed fields/conditions with old/new
meaning and the exact remaining observation/owner action. Complete typed business
values remain in the context; presentation does not repeat complete Plans.

Only applicable choices are offered:

- `AdoptDevelopmentReconstruction` selects a resolvable semantic/document
  ambiguity within existing Component and host authority. It is unavailable for
  crossed identity, divergent accepted completion, removed required obligations,
  altered repair allowance, completed Phase or unresolved external effects.
- `KeepCurrentRequirements` retains the original requirements/provenance and
  actual current source, resolving only the document-projection choice. It rolls
  back no source and clears no uncertainty.
- `Defer` and `Cancel` preserve all records and produce no automatic work/effects.

For a new reconstruction, incompatible facts and unresolved external effects
produce concrete errors naming the contradiction or the original owning action.
They append no reconstruction, Decision or effect. Genuine semantic requirements
questions retain the existing Human choice route. Previously stored payloads,
including historical uncertainty and choices, retain their original codec and
replay meaning.

An actual adopted answer is retained by the existing Human completion and then
appended through the same common managed reconstruction. A separate ordinary
Advance owns subsequent work. Maintenance prose is not a runtime Human answer.
Passive evidence preparation requires the actual reconstruction context for
Adopt and Keep and checks the context's applicable choices. Existing ordinary
and recovery questions retain their own direction contracts.

Unknown writer, commit, publication or push outcomes retain their original
UNKNOWN records. Existing supported observation/reconciliation remains the only
way to determine the outcome. Unresolved effects have concrete owner/action
reasons and return an error when they prevent a new reconstruction. Historical UNKNOWN already
explicitly accepted by a retained genuine continuation is not a fresh ambiguity.

Repair stage, actual failure, reservation, counters, pending allowance,
convergence control and observations remain. Exhaustion stays at its existing
Human boundary. Reconstruction grants no refund, new window, free implementation
restart or closed-Phase reopening.

A common Plan revision retains the actual predecessor's current repair-scope
identity through an ephemeral controller override. Every same-Step transition
carries it; no observation or count is rewritten. Actual normal Step closure
clears it for the next semantic scope. Legacy states without a common selection
keep their original revision-sensitive scope calculation. The override is
derived from native common-record traversal and is never caller input or another
persisted registry.

## Current-source completed-prefix selection

A formally failed source-history normalization can have a completed prefix
whose old rule/date postcondition no longer applies to legitimate current
source. This is applicability of a new subject, not evidence that the original
UNKNOWN succeeded, never started, or may be replayed. The normalization
Direction must retain its admitted `priorExecutionEnded` evidence, and its
actual adjacent reconciliation result must have `outcome=failed`. A resultless
reconciliation remains an unresolved writer and is ineligible.

The existing reconstruct Operation reads current prefix files through File/UoW
under the unchanged complete selected goldenport rule and workspace ownership.
It partitions the full original prefix, in order, into reusable paths satisfying
the saved rule/date and fresh paths requiring current preparation. A missing
file is known absence for ordinary candidate deletion. Read, policy or semantic
uncertainty is not classified as applicability or nonexecution. Existing
full-prefix and candidate-prefix verifiers remain strict for their old callers.

Selection requires at least one fresh prefix path, determinate actual documents
and proposal, the same selected Step/Plan/base/ownership, and no other unresolved
candidate, Git, closure, publication intent or repair reservation. Required
checks, independent review and original acceptance obligations remain. A new
candidate generation preserves completed Steps, semantic results, base, ordinary
and cumulative repairs, repair-control observations and reservations. It neither
resets a counter nor creates or refunds an allowance.

The common record uses a v2 envelope only when `prefixSelection` is present.
Its small versioned proof names the actual retained normalization Direction and
formal failed result, ordered reusable/fresh paths, old/new generations, and
optionally the exact superseded question identity/pending revision. The full
recovery target comes from the authenticated retained normalization owner; it
is not copied into the common record. Missing, null, unknown, crossed or wrong
version proof refuses. Legacy v1 records omit the field and retain their exact
bytes and original replay meaning.

An already issued question is eligible only when its genuinely saved context
is the previous common reconstruction directly after that same failed result,
with no incompatibilities or semantic questions and only that normalization
owner's technical uncertainty. Current documents must also be determinate.
Native DecisionSupersession retains the original prompt and body, records the
distinct selection and leaves `humanAnswer` absent. It fabricates no Human
answer or completion. Unrelated and meaningful Human questions stay pending.

Native traversal authenticates the selection and exact predecessor, retained
Direction/result, complete ordered partition, generations and optional question
supersession. Replay of the new selection's classification uses saved facts.
Existing ancestor normalization/recovery loaders retain their selected-policy
resolution guards; this does not make that preexisting chain independent of
configuration. Eligibility requires the same installed rule/provider.
The transient reuse context is derived from native history for exactly the
selected new generation, Step and base; it is not another persisted controller
or permission. Before fresh candidate persistence, only selected reusable
entries are reverified against their old rule/date and excluded from new
history effects. Fresh prefix paths and the old affected UNKNOWN path enter
ordinary current-date preparation with new references. No old receipt is
trimmed or relabelled.

The original recovery target retains its historical management paths, which are
authenticated against its original cursor. A new common selection can bind the
same actual documents to the current document-progress policy; those literal
paths must be owned by every selected Step and admitted by the current fixed
host. New candidate reuse does not require the historical management-path
vector to equal that current policy. Normal current document/recording ownership
preflight remains required, and legacy recovery reuse retains its exact old
management-path comparison.

An unchanged unstarted selection retains its generation only while selected
reusable postconditions still hold. A changed reusable path refuses before
fresh effects. Successful candidate capture ends the transient reuse; later
ordinary Repair cannot inherit indefinite skips. Fresh candidate staging,
dependencies, byte/index freshness, checks, independent review and closure use
their existing owners. Recollecting the pending Review repeats no success.

## A later current-candidate history obligation

Consumed source-history authority is scoped to its actual native inspection
subject: Session identity and source revision. The existing Boolean and native
records retain their meaning. Native traversal additionally derives a set of
consumed subjects from authenticated normalization/recovery targets and actual
source-history Human completions. The derived set survives current-source
selection, Step changes and repair; it is not persisted as another controller.
A matching subject remains consumed even if a later legacy Boolean is false.
A legacy true without reconstructible subject, crossed Session, null or invalid
noncanonical revision fails closed.

A different genuine current inspection can seek its own existing public
description or Human admission. This grants no retry, effect, consent, new
generation or semantic repair allowance. Current native intent, Step/Plan/base,
ownership, participant and evidence checks remain. The old consumed target
cannot be submitted again. Current normalization requires its own exact target
and newly admitted prior-execution-ended judgment/evidence; a missing old result
remains UNKNOWN.

At that same selected generation, candidate preparation composes the original
reconstruction's verified reusable subset with the authenticated CURRENT
recovery's successful prefix and separately qualified affected normalization.
The current source revision must be later than the original frontier. Its full
legacy target/ownership/rule/date verifier is unchanged. Duplicate claims between
old reusable and current prefix paths refuse, as does a changed old reusable
postcondition. Only the verified union is skipped. Old receipts remain intact;
normal staging, current ownership, dependency, check and independent review
requirements continue unchanged.

## Paired executable evidence

`GoalPhaseDevelopmentReconstructionSpec` describes pure evidence reuse, retained
prefix/base/repair state, unstarted capture recollection, compatible projection,
concrete applicable choices, checklist semantics and already indexed deletion.
`GoalPhaseDependencySourceRevisionSpec` describes legacy/v9 wire boundaries.

`GoalPhaseDevelopmentReconstructionSpec` additionally covers exact v1/v2 codec
boundaries, fresh technical generations, unchanged default controller behavior,
retained repair accounting and refusal of business/closure Decisions.
`GoalPhaseSourceHistoryNormalizationSpec` covers the complete ordered prefix
partition, known absence, strict old verifier, stale reusable paths and refusal
of resultless or crossed normalization facts.

`NativeGoalSourceHistoryPrefixReconstructionCliSpec` is one explicitly selected
`@DoNotDiscover` Runtime leaf. It reuses the tiny Resource normalization support
and normal host. Set `smworkflow.spec.prefixReconstructionMode` to `capture-old`
or `continue-new`, and `smworkflow.spec.prefixReconstructionEpisode` to one
explicit absolute caller-owned locator. `smworkflow.spec.installedCommand`
selects the normal installed launcher and the same host's actual assembly.
Capture runs before parent-owned publication and retains a real first-Step
commit, four Nov5 prefix successes, UNKNOWN, actual failed normalization and
technical Defer/Cancel question. Fixture-local `textus.clock.virtual-start-at`
sets Nov5 before preparation/Start, then Nov6 after legitimate source changes;
machine time is unchanged. Continue passively reopens the same physical host
with unused log indices, supersedes only that stale question, and separately
Advances through current preparation and actual checks to independent Review.
It asserts preserved original records, source bytes/mtime for reusable entries,
new current qualifications, counters and no repeated effects on recollection.
These authored scenarios require parent-owned validation, independent review,
normal LocalPublication and both installed stages before any qualification claim.

`GoalPhaseCurrentHistoryRecoverySubjectSpec`, in the existing reconstruction spec
file, separately covers same/different native subjects, legacy provenance gaps,
crossed/malformed contexts and unchanged accounting. It also applies the actual
goldenport rule to the complete multi-class installed-spec source, whose extra
class descriptions use ordinary `Created:`/`Last revised:` labels instead of a
second managed source header.

`NativeGoalCurrentSourceHistoryStopCliSpec` is one constant `@DoNotDiscover`
Runtime leaf. Its explicit `smworkflow.spec.currentCandidateStopMode` is
`capture-stop` or `continue-stop`; `smworkflow.spec.currentCandidateStopEpisode`
names one absolute existing seed/locator. It passively reopens the retained
partial tiny fixture, actual task and logs with its first Step/check/commit and
four dated prefixes already complete. It never repeats Start, setup or Submit.
Capture retains an actual current-source v2 selection, then demonstrates a
distinct current intent stopped by a second managed block comment. Ordinary
source conformance removes only that extra comment. The old installed runtime
retains Wait and refuses normalization description. Caller checkpoints retain
the actual successful selection before later calls and the stopped call/record
before later assertions; they only add observations/routing to the locator.
After parent-owned publication, continue uses that exact subject's public Human
and normalization evidence to reach a fresh native check and independent Review.
Both UNKNOWNs, formal failure, accepted selection, base, completed Step,
generation, counters and successful prefix File facts remain. Review recollection
repeats no successful effects. Execution and qualification remain parent-owned.

`NativeGoalDevelopmentReconstructionCliSpec` and
`NativeGoalDevelopmentReconstructionAdoptionCliSpec` are independently selected
`DoNotDiscover` runtime leaves for Keep and Adopt. The adoption leaf's tiny
primary/dependency fixture retains an actual accepted old source
Direction and old UNKNOWN, accepts later source, encounters the former historical
guard refusal, invokes the common route with actual current documents, admits
independent specification-owned Human evidence, then separately advances through
a real failing check, normal RepairStep, actual correction, affected checks,
independent review and local Step commit. A further same-Step source edit uses
the same common route. Public Human context/evidence tampering and pending worker
supersession are refused. Fixture authority is never consumer authority.
