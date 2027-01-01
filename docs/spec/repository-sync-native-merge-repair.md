# Native pending-merge repair text contract

This contract defines the typed business layer and installed native repair
connection for the bounded Phase 6 driver. The original execution retains an
issued repair input that remains unqualified. Source implementation and
specification-owned examples do not deliver that actual repair or complete that execution.
Its already issued input cannot be amended or blindly materialized after a
source correction. Later actual work follows the existing ordinary NEW execution
rule in [native Goal command task](native-goal-command-task.md), with its own
actual ID/task and independently admitted prerequisites. The original execution,
issued input and history remain as observed; the full Phase obligations remain open.

## Rules

**R1 — Selected repair meaning and explicit text policy.** The native repair
owner obtains the genuine retained review with its repair findings. The
request carries that review, meaningful nonempty findings and actual affected
file texts. Finding identities use `[A-Za-z0-9][A-Za-z0-9_.-]{0,127}`, are unique,
and the collection is bounded to 128 findings. Each finding has nonempty distinct
ordinary relative affected paths in both the review's changed paths and the
explicit `RepositorySyncNativeConflictInput.Policy.semanticPaths`. The selected
policy validates the selected relative paths without a conflict or file-count ceiling. There is
no permissive policy fallback. This primitive consumes affected business facts;
it does not recertify complete review state, history, OIDs, policy markers or
copied-body equality, and cannot authenticate the review's provenance.

**R2 — Exact result meanings.** `repaired` supplies complete ordered replacement
texts and changes at least one assigned file's actual text. Other assigned files
may remain unchanged. `decision-needed` supplies meaningful rationale and no
replacements. Every other decision fails. Admission does not translate
decision-needed into Human consent, BLOCKED, DECLINED, acceptance or execution.
An empty replacement text denotes an empty ordinary file, not file deletion.

**R3 — Complete ordered affected-file coverage.** Request files cover exactly
the distinct sorted union of all finding affected paths, without omitted,
duplicate, reordered or foreign files. Check-origin repair instead carries the
complete selected failed-candidate inventory, including only explicitly qualified
unchanged additions. Neither path has an application file-count ceiling.
Repaired replacements cover exactly the request file paths in the same order.
Paths satisfy the existing ordinary relative-path rule; absolute paths, empty
segments, dot/dot-dot segments, `.git` segments and NUL are refused.

**R4 — Complete ordinary text and required values.** Every consumed object and
collection is present. File and replacement texts are nonnull, contain no NUL
and are valid UTF-8; empty file text is valid. Finding and result rationale is
nonnull, nonblank, contains no NUL and is valid UTF-8. There is no duplicate
application byte ceiling. Actual File capture returns typed complete text, preserving exact Unicode,
newlines and literal path characters without a process JSON/stdout envelope.
CNCF applies its configured acquisition budgets; the consumer requires complete
ordinary text. Normal preparation and workflow
Operations return structured business Values; ordinary current-context reads
use the typed File/resource contracts. All nine original product mains and
their executable launch routes are absent from source and the current packaged
JAR; no NativeHost JVM stdout executor remains.

**R5 — Pure typed intake and admission.** The CML business values are
`RepositorySyncNativeMergeRepairFile`, `RepositorySyncNativeMergeRepairRequest`
and `RepositorySyncNativeMergeRepairResult`. Normal generated Record readers
consume named business fields, including ordinary camel/snake formatter output.
The semantic codecs use type identities `RepositorySyncNativeMergeRepairRequest`
and `RepositorySyncNativeMergeRepairResult`, with schemas
`sm-workflow.repository-native-merge-repair-request.v1` and
`sm-workflow.repository-native-merge-repair-result.v1`. Current typed decoding
retains consumed fields, ignores inert root/nested annotations and refuses
missing or mistyped consumed fields and unsupported schemas. There is no exact
key-set, whole-body canonicality, reencoding certificate, management hash or
legacy adapter. Semantic failures return `Consequence.stateConflict`.

The pure decoder/admission grants no execution, file permission, independent
reviewer evidence, validation, convergence or native task issuance. E1–E7
specification-owned normal DTO and semantic fixtures exercise only those intake
and admission behaviors. The installed connection below owns native issuance
and effects through the existing managed APIs and explicit host policies.

**R6 — Installed native ownership and changed candidate.** In the existing
`repository-sync-business-operation-v12` definition, the normal required
`MergeRepairService.repairNativePendingMerge` and provided
`RepositorySyncService.submitNativeMergeRepair` form the repair pair. Installation
requires the existing nonempty explicit conflict text policy, validation policy
and native independent review port. There is no permissive policy fallback or
new host configuration. Only the actual current paired review completion with
decision `repair` and native `ReviewRepairRequired` can issue work. The owner
validates the exact sorted finding union against changed paths and policy before
capturing actual complete texts through `RepositorySyncFileEffect.captureC` in
the current owning UoW with the selected semantic policy.

The assigned Request retains the genuine review, findings and texts. Its
continuation is `<instance>:native-repair:<actual review completion revision>`;
pending Advance consumes that saved issue. Normal typed Submit admits the
proposal against the actual assigned input and closes by managed current-revision
CAS to `RepairProposalAdmitted` or `RepairDecisionRequired`. Submit executes no
file, Git or check action and does not Advance. `decision-needed` remains a
nonterminal Wait requiring separate actual Human handling; it is no consent or
acceptance. Repair uses implementation mode; the later full review remains
independent.

Only later explicit Advance records the materialization intent, applies the
actual proposal through typed `RepositorySyncFileEffect.observeC/applyC` and
stages assigned paths through the existing typed Git policy ordinals. File and
Git share the trusted `sm-workflow-repository` workspace binding. The application
retains exact assigned paths, ordinary-text validation and expected-current values;
CNCF owns current Component authority, root/grant/cap, complete acquisition and
per-file installation. No File `.git` directory/linked-worktree metadata lookup,
backlink discovery or metadata lock remains. Reads need no writable file.

Apply preflights all assigned texts before writes, refuses conflicts and refuses
replay of changed replacements already applied. Unchanged assigned files remain
in ordered result coverage and need no write. Each remaining changed file uses
one `UpdateExisting(expectedText)` and consumes actual Updated. Missing/Changed
stops without creating files; an error after attempted write is transaction-
indeterminate. Partial application or an uncertain stage intent stops without
retry, replay or rollback; per-file replacement does not promise arbitrary-editor
CAS or multi-file/Git/storage atomicity. Native intent/result keys, acknowledge
ordering, candidate selection and remote scope remain unchanged.

Candidate receipts use namespace `repair-<actual review completion revision>`.
The last actual repaired pending-candidate transition in current native history
selects its namespaced pending receipt; missing or malformed selected data fails
without original-candidate fallback. Original keys and schema v3 are unchanged.
Fresh namespace-specific check intents/results and `merge-validated` carry the
new candidate's source revision. Retained results are consumed first; a failed
or indeterminate result or intent without result stops without check replay.
Fresh complete parent diffs/index/receipts feed a new independent review under
`<instance>:native-review:<actual new validated revision>`. Original issued work,
results, checks and history remain readable. Historical completion comes from
its actual committed revision, without reappend or regenerated certificates.
Only that current candidate's genuine paired acceptance can proceed toward
separately granted current commit/push/final convergence. Review acceptance grants
none of those effects. There is no reset or scanner. The explicit finite Human
allowance below preserves the original cumulative repair accounting.

The original whole Phase objective and its actual task/mode/provider completion,
protected Step acceptance, full Phase review and local release remain open.
[Phase 6](../phase/phase-6.md) owns the driver and applicable Slice boundary;
6.1 owns Step evidence and scoped quality, 6.2 owns FIX/recording/dependencies,
and 6.3 owns cross-Step/Final assessment and the sole aggregate full-suite
validation. The adopted operational route uses existing commands, with one
lightweight normal FQN client Start connection qualification. Existing skill
procedures and Operation/business parameter semantics are retained.

## Failed-check assignment scope and explicit correction

For the standard FULL_STATE owner, a fresh check-origin repair captures the
actual retained candidate's changed paths after its preconditions hold. It
does not retain a call-entry conflict-only selection. All files must be present
ordinary UTF-8 text. There is no default 32-conflict gate, 128-file gate or
replacement application file-count cap. Unsupported paths or content still
refuse explicitly. Restricted host policies and
review-origin findings retain their existing scope.

## Automatic existing-file inventory (AUTO-FILE-RS-01)

`prepareRepositorySyncRepairScopeCorrection` accepts exactly `input` or
`inputResource` with `{sessionId, paths, rationale}`. The caller supplies the
complete sorted desired assignment and its causal connection to the actual
retained failed check. Runtime qualification reads only these concrete paths
through typed Git `TreeEntries`/`BlobContent` and managed File operations.
File qualification and repair use the same admitted participant workspace,
including the canonical local-main checkout during a local-first merge.
The remote hop qualifies its own pending merge paths. Earlier local-hop reviews
retain their evidence but cannot supply paths for that remote repair.
Existing unchanged tracked regular UTF-8 files are eligible within the same
FULL_STATE repository, Component, purpose, acceptance and current capabilities.
Missing, untracked, outside-root, symlink, tree, binary, crossed or stale files
refuse. CNCF acquisition budgets remain; qualification adds no application
file-count or text-size threshold, truncation, batch splitting or full-repository scan.

New observations use correctionPolicy
`sm-workflow.repository-sync-repair-scope-correction.v3`. The exact v3 target
preserves factual `changedPaths` and stores optional typed
`inventory`: the qualified assignment, causal rationale, actual source and
failed-check reference, immutable candidate facts and mode/blob facts for
additions outside the diff. The native repair Request carries that explicit
`admittedInventory`. Capture, Submit, materialization and history restoration
validate it against the owning failed candidate; no general path check is
removed. `maximumFiles` is absent in v3. Description without prepared inventory
returns `preparation-required`, empty choices and the existing preparation
operation as its next operation. This stage admits no direction, including
Defer, and grants no Human file selection. Preparation attaches the verified
inventory and returns `adoption-required` with the existing lifecycle choices.
File materialization and typed Git staging use the same full sorted
invocation selection and ordinals. Review-origin findings and restricted manual
host compositions retain their original scope; manual hosts do not advertise
automatic preparation.

File eligibility is automatic and requires no Human file grant. An existing
available unclaimed old WorkOrder nevertheless has a separate lifecycle
concern: absence of a claim or completion cannot prove nonexecution. The prepared v3
Human answer `ContinueAfterPriorWorkerEndedAcceptingUnknown` supplies only actual
independent prior-worker-ended and UNKNOWN acceptance evidence. Its `paths`
must be empty; runtime derives the exact assignment from the prepared inventory.
The target binds that evidence to the same Session, source and candidate rather
than asking the Human to select files. `Defer` remains passive. Preparation
does not manufacture the answer or issue, supersede, validate or mutate files.
The existing atomic supersession retains the original UNKNOWN issue, receipts,
history and repair budget. Separate ordinary Advance captures and issues the
qualified assignment. Ordinary new failed-check issuance already selects its
eligible actual changed text inventory without a per-file Human grant.

Historical correctionPolicy v1 and v2 targets retain their actual required
`maximumFiles` value, originally positive and no greater than 128, and their
original per-target assignment restrictions. V1 retains its explicit bounded
Human path subset; v2 retains its bounded prepared inventory and lifecycle-only
answer. Their canonical encodings, signed targets, retained directions and
UNKNOWN checkpoints are not converted to v3 or silently relaxed. V3 requires
the field to be absent; old versions require its actual integer. Explicit null,
unknown and cross-version fields refuse. Pending legacy adoption reconstructs
live facts under the actual evidence-bound historical version and cap before
exact equality. V3 adoption reconstructs the matching prepared inventory and
checks exact target equality before capture and again before supersession.
There is no historical changed-path rewrite. The following describes the
retained v1 correction contract.

An already issued narrow failed-check repair can be corrected through
`describeRepositorySyncRepairScopeCorrection --sessionId` and the separate
`adoptRepositorySyncRepairScopeCorrection`. Description binds the component,
retained Start context/participant, FULL_STATE root/endpoint, actual current
revision, original WorkOrder identity/expected revision/entity revision,
formal failure receipt, candidate references/revisions, HEAD/tracking,
MERGE_HEAD/index and the complete permissible changed text path set. Deleted
or binary paths are outside the ordinary text capability. The target contains
no complete file contents. Only an active available unclaimed incomplete
check-origin issue with omitted permissible paths is eligible.

Adoption accepts exactly `input` or `inputResource`. The exact structured input
contains `sessionId`, `target`, `choice`, `paths`, `rationale`, `reference`,
`priorExecutionEnded`, `acceptOriginalUncertainty` and `executionEvidence`.
`AdoptCurrentIntegrationRepairScope` selects an explicit nonempty sorted
distinct subset within the target and the existing assignment count. `Defer`
uses empty paths and writes nothing. The retained participant must match the
execution worker. Independent actual Human evidence must cover the exact
target, paths, choice, rationale, reference and both true lifecycle assertions.
No native claim/completion found is not proof of nonexecution: the Human must
attest that the original semantic worker stopped or ended and accept its
UNKNOWN external proposal effects. Development approval cannot supply this
Session-specific consent.

Passive `NativeWorkflowPreparationService.prepareEvidence` uses dedicated
family `RepositorySyncRepairScopeCorrection` and kind `adoption` with the actual
description, supplied answer, reference, execution, participant, issuer and
time. It only encodes supplied facts in the existing evidence format. It
neither verifies termination nor manufactures Human consent or provisions it.

The existing native atomic WorkOrder supersession stores one typed direction
and retains the original issue, failed checks, receipts and history. Adoption
executes no source/Git effect, check, result acceptance, commit or push.
Repeated identical direction is passive; contradiction, stale or crossed
scope, known execution and completion refuse. A separate ordinary Advance
captures the chosen files and issues one corrected continuation. Its
`:scope:<adoption-revision>` suffix normalizes to the original repair attempt
for budget accounting. A later failed candidate has a different source and
cannot reuse the correction. The result still covers exactly its actual issued
files, in order, with at least one text change. Materialization stages using
the full invocation's Git selection ordering. A genuinely new candidate must
pass its own checks and independent review; old successful Compile and failed
Test receipts remain historical.

The focused `AUTO-FILE-RS` executable specifications cover generated deferred
registration, unchanged regression admission, exact v1 history, v2 lifecycle
separation and an isolated installed normal CLI same-Session continuation. The
CLI case starts with a baseline unchanged regression, retains a real native
Compile success and Test failure caused by changed product input, automatically
qualifies the regression, receives fixture-authored lifecycle evidence, and
uses actual native issue/Submit/Advance/File/Git operations before fresh checks
and separately supplied independent review. These isolated supplied answers
are specification facts and make no claim about any real consumer worker.

## Compiler failure context for included repair

When the failed selected check is a compiler failure, the included provider
receives the [shared compiler cause](runtime-owned-repair-control.md#shared-compiler-cause-repair)
instead of every complete candidate file. The provider returns `decision`,
`rationale` and line-bound `edits`. The runtime converts them to the complete
ordered `replacements` of this contract, then applies the existing admission,
materialization, fresh checks and independent review. A review finding, an
executed test failure or an incomplete diagnosis keeps the ordinary request.
A retained compiler cause makes the first repair eligible without a prior
independent review. The corrected candidate still requires the original check
and a fresh independent review.
Retained attempts with complete replacements remain readable. A reply of
`insufficient-context` does not extend the request. The existing ordinary repair
work, which contains every complete candidate file, is issued instead.

## Finite repair budget continuation (ID10)

The current selected assessment's `repairLimit` remains the original finite
limit. Native `:native-repair:` suspension identities are counted cumulatively
and distinctly; a `:scope:<revision>` administrative suffix normalizes to its
original repair identity. Earlier issues, failed checks, successful checks,
Purpose commits and native history remain literal. No grant resets, refunds,
overwrites or replays them, and no absent assessment becomes an unlimited
continuation grant.

`describeRepositorySyncRepairBudgetContinuation --sessionId` observes only an
Active, unsuspended, formally failed current repair source whose actual finite
allowance is exhausted. The exact source must have no old available, claimed
or completed repair to consume. A resultless intent, missing execution or
unknown termination is not a known formal failure. Description qualifies the
actual candidate through the existing typed File/Git reads and fixed repair
policy without creating work or archiving another diff.

The strict canonical target binds the actual Component instance, Session,
retained Start context and participant, root and endpoint, frontier revision
and cause, original failed repair source and reference, exact review/check
selection, optional actual Purpose snapshot, original limit, previous effective
limit, cumulative normalized used identities and count, and policy
`sm-workflow.repository-sync-repair-budget-continuation.v1`. The answer contains
exactly `choice`, `additionalRepairs` and `rationale`. `ContinueRepairs` requires
a positive finite Int and checked addition:
`effectiveLimit = target.usedRepairs + additionalRepairs`. There is no arbitrary
numerical ceiling; overflow refuses. `Defer` requires zero and writes nothing.
Null, missing, extra, nonintegral, stale, contradictory or crossed fields refuse.

`adoptRepositorySyncRepairBudgetContinuation` accepts exactly `input` or
`inputResource`. Its typed input contains `sessionId`, `target`, `choice`,
`additionalRepairs`, `rationale`, `directionReference` and `executionEvidence`.
Independent actual Human evidence must cover that exact described target,
answer, artifact reference and retained participant; a caller's approval claim
or this maintenance authorization supplies none of that evidence. Passive
`NativeWorkflowPreparationService.prepareEvidence` supports family
`RepositorySync`, kind `repair-budget-continuation`, encoding the supplied public
description, typed answer, participant, reference, execution, issuer and time
for the normal host import.

Adoption appends only the existing managed mechanical transition at key
`repair-budget-<frontierRevision>-adopted`, event `repair-budget-continuation`,
stage `RepairBudgetContinuationAdmitted`. Its optional `repairBudget` direction
preserves all original failed payload and Purpose fields. The field is absent
on old schema-v3 rows and omitted when absent; explicit null is refused.
A local-first hop qualifies the key through its existing native history namespace.
Readback uses the grant for the current hop and counts issued repairs across the
whole Session, including earlier hops.
Public readback after the ordinary scope is empty uses the same retained
current-hop adoption to recover its review paths.
A separate ordinary `advanceRepositorySync` authenticates that frontier and may
issue one new paired repair under the fixed source identity. Paired completion
accepts that marker only for its actual issued assignment. Adoption changes no
file selection, test/check selection, source content, result acceptance,
commit/push grant or unknown-execution interpretation.

Budget restoration loads only actual adoption references from this instance's
native history. Each direction must match its original context, root, endpoint,
limit, previous effective allowance and cumulative used-identity prefix. The
historical frontier must be the exact failed source immediately preceding the
saved adoption receipt, with its original failed payload. Check sources match
actual retained settled failure and selection; review sources match the actual
paired retained repair review. Multiple finite grants form that authenticated
chain. A scope supersession can retain the same
`RepairBudgetContinuationAdmitted` progression without creating a new grant.
Budget restoration authenticates every such entry through the existing typed
native WorkOrder supersession adapter and its canonical `UNKNOWN` checkpoint.
The actual latest native instance must match the current retained history;
the exact original suspension, frontier cause and adjacent source/next
revisions must match the saved direction. The original issued repair
WorkOrder must bind the same continuation, expected revision, completion,
failed check and assigned paths. Component, context, root and endpoint remain
bound, and the target's source, candidate and failure references must select
their exact immutable native prefixes and retained typed receipts. Historical
targets are checked against their own candidate and original input after
later repairs too. An authenticated scope entry leaves the finite allowance
unchanged; its replacement identity still normalizes to the same used repair.
Unknown causes, forged directions, missing receipts, crossed candidates and
nonadjacent transitions refuse; a scope-shaped cause alone confers no authority.
Ordinary Advance admits only that authenticated scope frontier or its immediate
qualified replacement suspension for the same original repair source, while
retaining the exact original grant and failed-source binding.

A persisted identical adoption recollects `already-adopted` after later
progression without another write or issue; a contradictory or crossed repeat
refuses. A new grant is available only at another actual exhausted formal
failure with no existing issue to replay.

`RepositorySyncRepairBudgetContinuationSpec` supplies pure exact-target,
answer/binding, overflow, cumulative-chain accounting, no-refund,
scope-normalization, historical scope authentication, crossed/forged checkpoint
and adjacency refusal, exact replacement frontier and old-row provenance cases.
The pure history predicates supply no stored WorkOrder or lifecycle authority;
the actual adapter remains mandatory on the runtime path. The dedicated installed CLI
fixture owns actual same-Session budget exhaustion, passive evidence/adoption,
separate Advance, new repair and fresh qualification through the normal
runtime. Fixture-authored Human/review answers are specification evidence and
make no claim about actual consumer approval.

## Exact failed preparation continuation

`describeRepositorySyncPurposePreparationContinuation` and the separate typed
adoption operation can qualify a known exited nonzero preparation failure of
the current accepted-repair Purpose, including a later ordered Purpose. Its
cursor must select an existing planned group; the complete retained commit
prefix must contain exactly one ordinary Git object ID per completed Purpose.
The current HEAD must be the last completed commit for a later Purpose, or
the original captured request parent for the first Purpose. For a later
Purpose, the expected index comes from that completed candidate's retained
`projectedIndex`: the exact native `PurposeInstalled` receipt and immediately
preceding `PurposeInstalling` commit intent must match adjacent immutable
history prefixes, the same original request, cursor and complete commit prefix.
Both description and pre-execution authentication use that same retained pair;
no repository-wide discovery supplies it. The original captured index remains
the first Purpose's expected index. Branch, root expected-before text and
projected worktree checks still apply.
The exact progress must also retain a positive repair attempt, baseline,
accepted plan and valid ownership state, with no prepared candidate. Ownership
may be absent when there are no supplied later-owner projections; explicit
later-owner disagreements still refuse. Resultless, unknown,
incomplete, materialization and commit failures remain ineligible.

The existing historical paired intent/result, failed process observation,
source snapshot, exact target and independent Human evidence checks remain
required. Adoption changes only `preparationNamespace` to
`prepare-continuation-<actual failed frontier revision>`; separate ordinary
Advance owns that new preparation. The original captured request, expected
root contents, earlier commits, failed effects, baseline and repair counters
remain unchanged. No accepted repair is resubmitted and no old effect is
replayed. `RepositorySyncPurposePreparationContinuationSpec` covers both first
and later current-Purpose eligibility, malformed cursor/commit-prefix refusal
and the exact namespace-only transition.

## Complete repair result Resource transport

`submitNativeMergeRepair` accepts exactly `result` or `resultResource`. The
Resource selector is one absolute local authorized file URI containing the
complete `RepositorySyncNativeMergeRepairResult` JSON. The executing owner
acquires and decodes it through normal bounded Resource/UoW access. Reference,
completion facts, execution evidence, current assignment and semantic admission
retain their existing meaning. No split payload, size fallback or transport
threshold is introduced.

The finite `submit-repository-repair` caller forwards only the URI and unchanged
completion metadata; it never reads the complete result file. Only conflict and
repair Submit select that Resource mode. Other caller actions retain their
existing inline transport contract.

## Executable examples

`RepositorySyncNativeMergeRepairSpec` exercises observable decoder/admission
behavior. Each group has adjacent Given/When/Then and should assertions.

| Example | Rules | Observable behavior |
| --- | --- | --- |
| E1 | R1,R2,R3,R5 | Generated normal RecordDecoder/createC preserves nested review, receipts, findings, files and replacements from camel/snake business JSON. |
| E2 | R1,R2,R3,R4,R5 | Complete in-policy changed proposals, including empty file texts, succeed without recertifying review state/history. |
| E3 | R2,R5 | Decision-needed with rationale and no replacement succeeds; proposals and unknown decisions fail. |
| E4 | R1,R3,R4 | Foreign/out-of-policy/traversal paths, incomplete findings, duplicate IDs and incomplete/reordered/foreign file coverage fail. |
| E5 | R2,R3 | Incomplete/reordered/duplicate/foreign replacements and all-no-op repair fail; one changed file with another unchanged succeeds. |
| E6 | R1,R4 | Missing consumed values, blank/NUL/invalid-UTF8 rationale and null/NUL/invalid-UTF8 texts fail; complete large Unicode text remains exact without an application byte ceiling. |
| E7 | R1,R2,R3,R4,R5 | Current codecs preserve actual semantic fields with inert annotations and refuse missing/mistyped fields or unsupported schemas. |

The installed connection has separately authored executable examples:

| Example | Rules | Observable behavior |
| --- | --- | --- |
| C1 | R1,R2,R3,R5,R6 | Normal production Operations, SQLite and real owned Git issue from an actual paired repair review, Submit without effects, then apply/stage/check a new candidate and issue its full independent review; original records remain separately readable. |
| C2 | R1,R2,R3,R4,R6 | Unissued/crossed/duplicate/foreign/incomplete/no-op results, absent or disallowed capture and changed expected text fail; decision-needed stays nonterminal. |
| C3 | R1,R6 | Old or missing independent evidence cannot accept the new review; fresh acceptance still requires separate current convergence grants. |
| C4 | R6 | Actual ordinary SBT failure (exit 1) and managed timeout (indeterminate/no exit) prevent new review and check replay. A check that exits 0 with complete managed streams passes even when its output contains NUL, and issues the new review once. |
| F1 | R3,R4,R5,R6 | Actual typed capture/observe/apply preserves literal paths, Unicode, assigned unchanged-file coverage, complete preflight and no replay under current coarse workspace authority. |
| F2 | R4,R6 | Typed complete capture distinguishes absent from empty and preserves exact non-ASCII text; semantic NUL/UTF-8 checks remain enforced after CNCF bounded acquisition. |
| P1 | R5,R6 | The finite normal-command caller preserves opaque Unicode rationale/replacements and a Unicode acknowledgement only on the actual assigned child route, refuses crossed routes and leaves outer routing unchanged; its subprocess is mocked. |

`RepositorySyncNativeMergeRepairContinuationSpec` owns C1–C4,
`RepositorySyncFileEffectSpec` owns the replacement typed F1–F2 behaviors, and
`scripts/tests/test_native_repository_repair_command.py` owns P1. C1–C4 evidence
and inputs are explicitly specification-owned; P1 mocks only the subprocess and
supplies no native runtime proof. C1–C4 now use a real tracked SBT 1.9.7 /
Scala 2.12.18 ProductCheck prepared before the original initial commit. The
resolved shared text passes the original validation. Connected repaired text
passes a new check; closed failed/indeterminate modes select real assertion
failure or a 180000 ms sleep under a 90000 ms managed timeout. The intent-only
mode prints actual NUL output, exits 0 and passes. Negative branches record
the external PID with exclusive creation; later Advance preserves that marker,
the SBT invocation count and the saved result or intent without replay.
The generic repair JVM probe is removed. Actual193 qualified this common-fixture
transition with 139 passing checks across all 18 concrete shared-fixture
consumers (9 direct, 8 via `NativeHostPreparationManagedFixture`, 1 via
`NativeHostPreparationOperationFixture`) plus 3 generated ABI/completion/retention
guards: 21 selected suites. The scoped188B normal SBT and completion-read
results retain their historical scope alongside that current qualification.
Historical linked-metadata and ASCII-stdout
JVM mechanisms are removed with the File process route; they supply no evidence
for the replacement. The two public typed File conflict scenarios retain actual
capture, Submit without effects, separate Advance apply/stage, pending merge and
physical reopen, while a deliberately missing required typed SBT capability stays
denied/Wait. They establish no full conflict/repair/Goal acceptance and do not
repair the original malformed captured issued task input. The selected installed
host's residual generic definitions are replaced by typed Git V3 configuration,
but that correction does not rewrite the saved issue or bypass typed File
UpdateExisting's exact expected-text refusal. Its empty SBT declarations leave
required validation outstanding. Parent-selected validation and independent
Step review remain required. The original retained issued input, independent
review and effect authority still govern the actual task; fixture modes do not
deliver that repair or establish AI/operator acceptance or Phase closure.
