# GoalPhase selected candidate recovery

For a failure of the separately authorized new observation, see
[candidate observation continuation](goal-phase-candidate-observation-continuation.md).
Both recovery boundaries keep their attempts separate.

Date: 2026-10-23 (Asia/Tokyo)

## R1 — Exact original frontier after completed staging

`GoalPhaseService.describeGoalPhaseCandidateRecovery(sessionId)` reads native
storage and current configuration only. Eligibility requires the original,
unsuspended selected-Step `InspectCandidate` source, its exact saved inspection,
all adjacent successful source-history pairs if present, and successful adjacent
staging intent/result pairs for every nonempty distinct selected path. The actual
current frontier must be the last staging result. Native references and actual
next history causes determine the chain; a client path list cannot select it.
Missing results, gaps, crossed payloads, unknown staging, candidate/Validation,
whole-Phase, suspension, previous recovery, observation intent and later frontiers
refuse. Completed history outcomes are conservatively limited to `updated` and
`unchanged`. No stored receipt is rewritten.

The target binds Session, full current Plan and controller snapshot (including
completed Steps, base/tip, generation, repair counters and pending repair state),
definition, participant, original source, frontier, inspection, every history and
staging reference/record revision/payload, host root/branch/path policy and resolved
source-history selection. The old observation is explicitly `UNKNOWN`, with
`termination-unconfirmed`. Neither outer CLI exit nor successful stage receipts
establish termination, cancellation, success or `NotExecuted`.

## R2 — Independent Human binding

Completed staging offers `AuthorizeNewObservation`, `ReviseWork` and `Defer`
when the current generation can advance. `AuthorizeNewObservation` retains its
unchanged-candidate meaning. `ReviseWork` selects the existing same-Step semantic
revision transition when current source or ownership needs correction, including
a binary diff rejected after staging. An exhausted generation offers no revision.
Incomplete dependency preparation retains its `ReviseWork`/`Defer` restriction.
Revision work does not itself change the selected Plan or remove paths from the
index. Any ownership change still needs its own supported Plan adoption and
actual Human direction; this recovery is not that authority.
`NativeHostPreparationService.prepareEvidence` with `family=GoalPhase` and
`kind=candidate-recovery` passively prepares the actual description and supplied
`GoalPhaseCandidateRecoveryAnswer`, reference, matching worker/participant, issuer
and time. Its dedicated `CandidateRecovery` evidence purpose binds component,
entire target, choice, rationale, reference and participant. The trusted host
independently provisions and attests genuine Human evidence. Preparation alone,
prior implementation Submit and support authorization grant no recovery consent.
Missing, foreign, crossed or stale evidence refuses.

## R3 — Durable direction only

`GoalPhaseService.recoverGoalPhaseCandidate(input)` rederives the target and admits
independent evidence. `Defer` authenticates and changes nothing. Authorization
appends exactly one pure managed mechanical/CAS direction at the final staging
result, in namespace `ordered-candidate-recovery:<original-source>`.
`AuthorizeNewObservation` retains `InspectCandidate` and its controller;
`ReviseWork` uses the existing `CandidateWorkRevisionAdmitted` transition to
`Implementation` with a new semantic generation. It retains the original base,
completed Steps and repair counters. A separate ordinary Advance issues fresh
same-Step work; it does not replay the accepted implementation Submit.
The complete-staging Describe and Recover read retained records and do not run
Git, File or SBT. Stale and duplicate directions refuse. Source-history,
validation and closure recovery retain their existing contracts.

Reading an already accepted canonical Direction may reconstruct its captured
candidate paths when the current declaration preserves that exact ordered
vector and appends only distinct safe relative paths. The reader loads and
decodes the actual retained receipt first; caller-supplied targets cannot supply
this historical policy. Reconstruction changes only the declaration's
candidate paths to the captured vector and requires complete target equality.
All other current fields remain exact, including root, branch, controller,
Plan, base, participant, source-history rule, management paths, provenance and
every retained prefix. Removing, replacing or reordering original paths
refuses. The actual original frontier and adjacent native successor remain
required. No stored Direction, UNKNOWN outcome, unconfirmed termination or
completed fact is rewritten.

This reconstruction is solely for reading accepted history. New targets,
independent Human admission and new observation effects continue to use the
complete current declaration. An accepted Direction whose observation has not
started cannot authorize effects under an expanded policy: the existing strict
observation guard refuses before recording an observation intent. No new gate,
effect path, API, schema or relaxed field comparison is introduced.

## R4 — One new remaining observation

A separate ordinary Advance reconstructs and consumes the exact retained direction.
It uses the direction record as the new candidate source, retaining the original
selected/staged payload and accepted parent. Before any new File/Git effect it
saves `ordered-candidate:<direction-source>:observation-intent`. It never enters
initial inspection, source-history preparation/normalization or staging loops.
It verifies the unchanged resolved history rule and each completed source's saved
history text through the File `readText` DSL, without normalization writes.

Fresh pinned repository/index checks bracket these reads and the shared remaining
candidate observation. Root, branch, HEAD, original continuation-parent, selected
ownership and index tree must remain stable. All Git uses the existing typed DSL
and owning UoW. `IndexTree`/`write-tree` may create Git objects; this new observation
is not described as read-only. No stage, restore/reset, commit, arbitrary argv or
generic Process execution is added.

The actual candidate is saved in the existing
`ordered-candidate:<direction-source>:candidate` namespace, then ordinary native
Validation/checks and independent review proceed. Missing candidate after the new
intent pauses without replay or another same-source authorization. A failed new
attempt preserves its own intent and the old uncertainty. Original history and
stage identities, receipts, accepted work, Plan/base and repair counters remain.

## R5 — Primary stage rejected before launch

Ordinary GoalPhase passes the registered selection ID and its exact admitted
path to typed Git. An explicit runtime definition can use its existing
repository Git family for that path when no fixed stage program exists. CNCF
still resolves the program and checks the selection against the repository
grant. A fixed selected program retains its existing scope.

The original proposed source must still be a selected-Step `InspectCandidate`
with its actual inspection and complete preceding source-history receipts.
The retained stages must form a completed ordered prefix followed by its next
primary staging intent. Candidate, dependency and observation effects must still
be absent. The exact typed
CNCF argument-policy refusal for `git.execution.program-definition` with
`actual=unavailable` records a separate negative fact. The failed operation
remains visible and the original stage result stays absent.

The candidate recovery Describe exposes `stagePrelaunch` on the existing
target when the frontier and observations are eligible. It uses typed Git to
read the actual root, branch, HEAD and index tree, and reads exact selected
worktree bytes through the managed File capability. The admitted parent's index
can differ only by the successfully staged prefix, whose paths must still match
the worktree. The remaining selected paths must still be unstaged. Unrelated ordinary unstaged changes do not become
part of the recovery. The Git IndexTree operation may update Git objects or its
index cache. A missing, unsupported or contradictory observation refuses
recovery.

For an older receipt with no typed negative fact, the independent evidence
issuer examines the original invocation and verifies the actual nonlaunch.
The target supplied for preparation and adoption adds the typed
`stagePrelaunch.historicalObservation` record. It carries `invocation`
(identity and revision), `intentIdentity`, `intentRecordRevision`, `selection`,
`operation=StageSelectedAll`, `policy=git.execution.program-definition`,
`gitChildStarted=false` and `stagingEffects=false` for that exact intent. The issuer supplies the
original invocation as a separate execution evidence reference. The existing
CandidateRecovery evidence port authenticates the complete adopted target with
this observation, the answer, and the matching participant. A clean index,
a generic failure or UNKNOWN, a prose diagnostic, and consent alone provide
no historical proof.

`AuthorizeStageAfterPrelaunchRejection` admits one new recovery direction in
the same Session. An ordinary Advance checks the admitted index and selected
worktree bytes again before entering normal primary candidate capture under the
direction's new native namespace. It carries the already staged prefix and starts
only the remaining paths. It uses the already retained source
history and continues through the normal dependency capture, validation and
review. The original intent, failure, source history, accepted implementation,
Plan, approvals and repair counters stay attached to their existing records.
Missing results after the new attempt leave a pause. Any changed byte,
contradictory launch outcome, partial effect or later frontier requires the
applicable ordinary resolution for that state. `Defer` saves no direction.

## Continue ordinary local staging from the current index

Ordinary `Advance` can reconcile an interrupted primary staging operation in
the same accepted Step. The retained inspection supplies the selected paths.
The workflow uses the current parent, exact selected paths, index and worktree
status to distinguish already indexed changes from remaining work. Managed Git
and File reads compare the index blob with the worktree bytes or confirm both
sides of an indexed deletion. A dirty
index outside the selected paths, inconsistent staged and unstaged changes,
an index writer holding Git's lock, or missing current staging authority stops
the continuation. Other preparation effects retain their existing recovery
rules. The normal Phase execution owner remains responsible for ending any
previous launcher before issuing the next invocation.

CNCF admits all remaining selected stage programs before a new effect intent.
For fresh ordinary staging the same preflight runs before native candidate
preparation. The workflow records the observed prefix on the current frontier
and uses new stage receipt identities for the remaining work. The ordinary
native transition guard and Git index locking apply. Already indexed selections
are observed without running Git add. Original receipts and unresolved intents
remain unchanged. Eligible continuation needs the existing Step authority and
does not issue another Human decision. Candidate capture and required new
validation follow the ordinary path.

## Executable evidence

`GoalPhaseCandidateRecoverySpec` covers target codec/provenance and passive Human
preparation. `NativeGoalCandidateRecoveryCliSpec` uses an isolated normal SQLite
host, actual typed Git and an existing normal-operation acknowledgement hook at
the final staging result. Native rows are observed read-only, never seeded or
mutated. It covers public pause/describe/prepare/recover, Defer, stale/duplicate
refusal, unchanged completed receipts, one new observation followed by ordinary
checks/review, and nonreplay after a new observation intent. Further examples
refuse changed history policy, changed saved history text and an
unrelated staged file without rewriting completed facts. The optional
`smworkflow.spec.installedCommand` scenario pins the external installed executable
for Goal and preparation operations. On a fresh explicit host, it traces actual
Git arguments for eight sparse paths in a fourteen-entry declaration through
the granted repository Git family, and observes ordinary Compile then Test.
It covers same-Session advance after a new exact negative fact. With
`smworkflow.spec.legacyInstalledCommand` set to a pinned pre-fix launcher, it
also observes that launcher's actual rejection before Git staging, rejects
changed selected bytes before admission, and proves continuation with the
historical evidence in the same fixture Session. The pure specification
rejects crossed intent, changed index and contradictory observations. All
repositories and state belong to the fixture. Test-owned Human responses are not production consent or real-Session
recovery authority. Parent validation and independent review remain required.

`P116-CONT-01-CANDIDATE` extends the existing completed-effects example. At the
Direction's pending frontier, appending an unused safe candidate path must
refuse through the existing strict observation guard without any observation
intent, native payload, source byte/timestamp, index or check change. The test
restores its original configuration before continuing the existing successful
observation. After candidate observation and one ordinary check reach pending
independent ReviewStep, the same append must reopen the identical review with
the complete native record and payloads unchanged. Moving the original first
candidate path behind the appended path must fail closed with the same retained
facts unchanged. These assertions retain the original Direction, UNKNOWN
outcome and completed prefixes; parent-owned focused validation and independent
review remain required.

## Dependency candidate interruption (CC51-S1)

Recovery binds the exact saved dependency admission, repository/workspace/root/branch,
base, selected paths, Plan/Step/generation and contiguous native effect prefix.
Legacy primary-only targets retain their historical encoding and claim no dependency.
Explicit nulls, foreign bindings, substituted payloads and gaps refuse admission.

### Public target omission and raw JSON admission

The public target and the durable direction have distinct decoding entrances.
Public Command output may omit declared optional members. Decode that omission
to the declared typed `None`; preserve the closed durable codecs and all existing
subject, provenance, prefix and ownership checks. Never supply a missing required
value or infer successful dependency work from an omission.

| Public member | Absent | Explicit null | Present | Wrong type |
| --- | --- | --- | --- | --- |
| Controller `candidate`, `candidateParent`, `phaseReviewedCandidate` | None | Refuse | Decode Snapshot | Refuse |
| Controller `checksReceipt`, `reviewEvidence`, `closureIntent`, `decision`, `repositoryReceipt`, `decisionSource` | None | Refuse | Decode String | Refuse |
| Controller `repairDirective`, `pendingRepair` | None | Refuse | Decode RepairDirective | Refuse |
| Other 11 Controller members | Refuse | Refuse | Decode required type | Refuse |
| Candidate payload `dependencyAdmission`, `dependency`, `dependencyOrigin`, `continuation`, `stepEvidence`, `candidate`, `diff` | None, subject to existing consistency checks | Refuse | Decode declared type and validate | Refuse |
| Candidate `dependencyStaged`; target `dependencyPrefix` | Existing legacy empty vector, never completed-work evidence | Refuse | Decode and validate exact ordered prefix | Refuse |
| Source-history payload `outcome` | None, subject to existing history checks | Refuse | Decode String and validate | Refuse |

The required Controller members are `plan`, `stage`, `cursor`, `generation`,
`repairs`, `base`, `tip`, `completed`, `documentDecision`, `ordinaryRepairs` and
`phaseRecordingPaths`. Unknown Controller members and property-name collisions
refuse. Apply candidate payload rules to inspection, stage intent/result and
dependency-fact payloads, retaining all nested dependency validators.

The existing `PrepareEvidenceOperation` reads the selected request once through
its existing file resource owner. For candidate recovery, validate the raw JSON
target with this same typed public owner before Record conversion and generated
description decoding. Record decoding discards object members with null values;
the later `targetC(Record)` therefore cannot determine whether a missing public
member was originally explicit null. It handles typed omissions but does not
claim to recover lost wire presence. The raw entrance must reject explicit null
and unknown members in closed shapes before that loss occurs. No global Record
policy, new reader, Operation or permission gate is introduced.

The internal Controller codec still requires all 22 keys and accepts its
canonical nulls for optional members. Internal candidate/history legacy Option
nulls retain their previous behavior. Existing dependency extension null
prohibitions stay unchanged. Public compatibility does not relax durable codecs.
Executable specifications must cover normal Command formatting, JSON decoding,
the generated description reader and the real preparation entrance, separately
from historical internal codec roundtrips. Fixture Human answers are not actual
Session consent.
The passive preparation owner derives choices from this decoded subject, never from
an editable caller choice list. The existing independent Human evidence port remains
required. Description and direction append in candidate recovery perform no Git,
File or SBT effects; the observation-continuation description alone retains its
existing explicit typed Git snapshot effects for each selected repository.

An unresolved dependency stage intent (or unfinished staging prefix) offers only
same-Step `ReviseWork` or `Defer`. Revision uses the existing controller event,
retains all receipts/index effects/unknowns/bases/counters and increments the semantic
generation; it never dispatches an old intent. Fully recorded staging permits one
separately authorized new remaining observation, with a distinct native intent.
Completed dependency capture retains its actual source and receipt provenance across
directions; only the remaining primary observation is authorized in that case.
An unknown dependency observation permits a distinct independently authorized
observation, never staging or history replay. A later unknown requires another
fresh observation-continuation target/answer. Every old unknown remains UNKNOWN with
termination-unconfirmed. No supplied snapshot, consent or source edit is validation.

At effect time the existing typed Git owner brackets primary and dependency freshness
and checks exact scope/grants/bases/index/diff. Completed captures are freshness
checked and referenced, not recaptured under the direction's source revision.
Ordinary separate Advance, selected validation, independent review and closure retain
their owners; no additional workflow or automatic replay is introduced.

## Complete Resource input

The existing `recoverGoalPhaseCandidate` Operation accepts exactly one of optional
`input` and optional `inputResource`. Inline input retains the same generated
`GoalPhaseCandidateRecoveryInput`. Resource input is an absolute local `file:` URL
containing that complete DTO, including its entire target. No argument-file
expansion, shortened target, separate Operation or new recovery controller is used.
Both/neither selectors, remote/relative URLs, authorities, queries and fragments
refuse; malformed inline input never falls back to Resource.

Binding selects the Source without I/O. The owning synchronous ProcedureActionCall
acquires Resource text in UTF-8 through `read_resource_text`, with existing file-root
admission, finite read limits and stream ownership. The shared transport acquires
a Record and rejects explicit JSON nulls. The owning Operation normalizes public
wire names with collision refusal, requires exactly `sessionId`, `target`, `choice`,
`rationale`, `reference` and exactly `identity`, `revision` within `reference`,
then uses the unchanged generated DTO reader and explicit choice/rationale/reference
checks. This business-key admission does not change the shared reader. Unknown,
aliased, explicit-null or malformed business fields refuse. Missing/denied files,
invalid UTF-8 and an input above the configured byte limit refuse before recovery.
A file is transport only: independent exact-target Human evidence is still required.
The default Resource ceiling is not changed; hosts select a compatible finite limit
through ordinary `textus.resource.read.max-bytes` and ordinary file roots.

The added `NativeWorkflowResourceInputSpec` scenarios specify exclusive binding
without I/O, complete DTO equality and one Resource read, plus a named property
matrix of malformed/nonobject/empty JSON, unknown keys, top-level and nested nulls,
and alias collisions. Each mutation must differ from the actual serialized valid
DTO and refuse through both inline and Resource transport plus the owning validator.
Physical cases invoke the actual recovery Operation with the ordinary configured
Resource actor: missing in-root file, existing outside-root file, malformed UTF-8,
business refusals and finite byte-cap overflow. A valid acquired target for an absent
Session must instead reach the existing missing-native-Start admission. These cases
neither replace the reader nor create native recovery authority.

The large native CLI scenario selects a dense enumerated business Plan through
public preparation before Start, then reaches an unresolved dependency stage using
ordinary Operations and typed Git. It asserts that the runtime-produced complete
target and complete input are at least 7,074,260 bytes, and that the complete input
remains below 16,777,216 bytes. It emits both actual byte sizes when executed. No
JSON whitespace padding, truncated target or fabricated stored Session supplies the
size. The scenario specifies byte-minus-one refusal and exact-byte admission,
specification-owned independent ReviseWork evidence, duplicate refusal, the next
semantic generation in the same Session, retained original Plan/base/completed prefix and repair
counts, both repositories' source/index bytes, and every old candidate receipt,
including UNKNOWN/unconfirmed dependency intent. An opt-in installed run selects
the same external executable for the public preparation and Goal operations.

The source scenarios are authored but remain uncompiled and unexecuted pending
parent-owned focused validation, independent integrated review and installed-image
qualification. The bounds and outcomes above are required assertions, not measured
qualification results. Fixture evidence is never real consumer consent.
