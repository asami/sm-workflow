# Commit completion and recovery standardization

Status: adopted target specification; implementation and qualification pending.
Owner: sm-workflow development.

The standalone commit starts are defined in [commit of existing changes](commit-existing-changes.md).

### Qualified interrupted Phase record capture

An actual contiguous complete recording stage prefix can precede a failed
read-only completion-plan capture. Normal `advanceGoalPhase` now distinguishes
this bounded preparation gap from an unknown staging effect. It authenticates
the retained adjacent results and latest frontier, rechecks the current accepted
repository/index and exact record-only policy, captures and saves the missing
plan, and continues the existing File and release owners. It never reruns the
initial staging loop or accepted validation/review. See the exact v1 compatibility
limits in [native Goal execution](goal-phase-native-execution.md#complete-recording-staging-followed-by-interrupted-capture-preparation).
Incomplete/crossed staging, missing results, changed scope or index, and later
unknown effects do not qualify. Isolated installed regression coverage restores
only a genuinely missing typed read binding after an actual capture failure;
specification authority/review inputs are not production Human evidence.
Plan: [Phase 6.8](../phase/phase-6.8.md).
Acceptance: [P68 checklist](../phase/phase-6.8-checklist.md).

## Predecessor boundary and reuse

### Explicit Human-approved formal release consumption

An explicit Human decision may accept a FORMAL local release without additional
validation or review through an available authorized release contract. For the
typed local commit contract this is `Closure.human_approved_release`, retained
in the actual `cncf.closure-commit-receipt.v1` with `state=verified`, FORMAL
classification and validation/review `not-run-user-approved`. This disposition
does not establish unexecuted behavior or turn a historical failure into PASS.

Consumers accept that committed release as a valid predecessor. They do not
reopen it solely for the approved NOT RUN or require the same risk approval
again. Explicit successor carryovers remain unfinished at their assigned scope.
If the native Workflow still retains Human/unresolved issue state, preserve and
report it separately; reconcile it through its existing public owner when that
work is selected. Do not edit private state, manufacture Terminal, reset counts,
re-Start, or replay successful checks, accepted results or commits.

This is consumption of an actual verified release, not an automatic fallback
from a blocked Workflow or a general waiver for active work. The release must
have its own attributable Human authority and supported execution contract.
Ordinary releases retain their declared gates; a checkpoint or an unverified
claim is not this FORMAL release.

The bounded P67-T1 partial-commit repair is a predecessor delivery, not proof
that this entire contract is implemented. Do not delay active Phase 6.7
restoration or enlarge its acceptance. Reuse actual delivered selection checks,
partial-chain handling, tests and installed qualification.

Reuse [purpose-based authorization](goal-phase-dependency-scope.md),
[selected closure recovery](goal-phase-closure-recovery.md),
[typed Git](normal-typed-git-workflow.md),
[source-history recovery](goal-phase-source-history-recovery.md),
[repair control](runtime-owned-repair-control.md) and
[recovery observations](recovery-observations-and-cause-resolution.md).
Close remaining connections and contradictory gates rather than building
another authorization ledger, executor or repair controller.

## Runtime-owned authorization

Authorization covers Component, purpose, acceptance conditions and operations,
including actual effects and explicit user exclusions. Planned/actual files are
work inventories, not per-file approval gates. Admit necessary same-purpose
file additions through the existing runtime route; do not infer Component
membership solely from a directory prefix.

Saved approved documents and historical digest fields remain evidence.
Neither document-SHA equality nor unchanged file counts determine approval
validity or continuation. Do not replace them with another seal/certificate.
Native Git object IDs remain Git identities: actual parent/tree/content
relationships needed to identify an effect are not document-SHA approval gates.

AI answers only an issued unresolved semantic question. Skills relay runtime
decisions and do not invent consent or stop conditions. Changed boundaries,
new effects or explicit exclusions retain genuine Human decisions. Never
fabricate an answer to a pending Human record.

## Same-purpose inventory and Plan adoption — 2026-10-27

Runtime evaluates an inventory amendment against the existing attributed
authorization: Component, purpose, acceptance conditions and permitted operations
(including effects and explicit exclusions). When all four remain covered,
runtime carries that authorization forward and records the necessary inventory,
Plan revision, candidate/staging selection and commit-registration updates through
their existing owners. A missing registration is preparation work, not a new
Human decision merely because another file or staging ordinal is needed.
This also applies before commit preparation; do not defer it until closure.

Use existing typed scope and recorded work relationships for deterministic
decisions. AI supplies only unresolved semantic classification when requested;
neither the caller AI nor a path-prefix heuristic grants authority. Ask Human
only for a genuinely uncovered boundary/effect, an explicit exclusion, or an
unresolved authorization decision. Do not require an independent new Human
record for every Plan revision or same-Component inventory append.

An existing Human wait caused solely by the obsolete fixed-inventory gate is
resolved by the public runtime continuation/adoption owner under applicable
existing authorization. Append a reasoned supersession referencing that authority;
preserve the old unanswered question without inventing a user answer. Keep
completed Steps, original base, accepted conditions/results, effect history and
repair counters. Inventory adoption consumes no product FIX cycle and refunds
none. Duplicate adoption reuses the recorded outcome without duplicate effects.
An outstanding genuinely new decision must not be silently superseded.

In the representative P67-T4 ABI manifest incident, packaging the already
authorized Task/FIX routes required `src/main/car/abi-manifest.json` in the same
Component. The current project generates its ABI from CML. Qualify a
necessary analogous addition without new Human input,
including its actual selection/commit connection, and a contrasting uncovered
operation that still requests Human. The current bounded inventory-adoption
implementation requires fresh Human admission and is reuse material, not proof
of this permanent contract. No incident-specific exception or new approval
ledger is needed. See the [adoption handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-27-phase-6.8-authority-carry-forward-handoff.md).

## Mechanical commit hygiene


Public property: `sm-workflow.commit.hygiene.mode`.
Use ordinary sm-workspace configuration resolution and existing precedence.

| Mode | Behavior |
| --- | --- |
| omitted or `auto-fix` | Apply supported mechanical corrections, recheck and commit when clean. |
| `error` | Report the finding without hygiene edits or a commit. |
| unsupported value | Normal configuration error, not an implicit fallback. |

Start with removal of extra terminal LF blank lines, preserving the terminal
newline, other bytes and mode. Reuse the narrow existing EOF rule; Git whitespace
diagnostics alone do not authorize changing intentional data/test expectations.
Reported trailing whitespace is covered for Phase Step closing and DelegateTask
commits as described below. Other trailing-space, indentation, CRLF and formatter
changes are outside this scope.

In ordinary Advance: inspect selected candidate -> correct once if applicable
-> update selected staging -> recheck -> commit. If findings remain, return
their actual diagnostic without a repair loop. Use managed file and typed Git
operations, not a shell/Python repair subprocess. Preserve unrelated changes and
partial staging; never stage an entire file just to include a hygiene correction
when that would include unrelated edits.

Phase Step closing and DelegateTask commits also remove reported trailing
whitespace from any fully staged, selected regular text file with UTF-8 LF text.
Only the lines named by the check change. Files beneath directories named
fixtures, expected, golden or snapshots stay unchanged, and a check that reports
another kind of finding keeps its diagnostic. A blank last line in the same file
is removed too. When a reported file has CRLF line ends, is not complete UTF-8
text or belongs to a prepared completion record, nothing changes and the
findings remain diagnostic. At Step closing a prepared completion record also
refuses a hand correction, so keep such files free of trailing whitespace before
submission. The accepted checks and review are
not repeated. A trailing space inside a multi-line string literal is removed too;
the whole-Phase checks cover that content before the Phase closes. RepositorySync
merges and release preparation keep the EOF-only rule below.

Supported automatic EOF correction covers fully staged, selected `.cml` regular
files and Markdown `.md` documentation beneath `docs/`, with complete UTF-8 LF
text and an EOF-only typed finding. Test, fixture, expected-output, golden and snapshot directories are
excluded. Empty/all-newline files, CRLF, NUL content and other whitespace findings
remain diagnostic under this EOF rule. Mode `100644` or `100755` and every nonterminal byte survive.

The candidate registration may be an exact file or a segment-covering directory.
Prefer the exact registration, otherwise the first covering directory ordinal.
Narrow that existing `goal-path-N` selection to the singleton literal affected
file and admit it through ordinary typed Git preflight before preparation. On
application, re-admit every retained narrowed selection before any file write,
then stage only each exact corrected path through the existing selected Git
owner. Current host policy must independently admit this narrowing; no grant or
directory-wide staging is added. Persisted correction ordinals retain their
existing meaning as the covering registered selection, including older CML records.

When an affected file has a worktree version different from its index, the
current typed Git selection cannot repair only the index. Return the
specific partial-staging diagnostic without writing or staging anything; retain
both versions and unrelated paths. This is a supported no-write limitation,
not partial-index correction.

Closing applies that partial-staging guard to the exact accepted candidate and
prepared-record selection. A supported but unselected sibling beneath an owned
directory remains unrelated work, including a new unstaged Markdown document.

The selected Step owner retains the actual negative check and its original blob
plan before applying the bounded suffix pass within the same Advance. Exact
postconditions permit re-entry without rewriting, while changed third values
refuse. A clean input receives no write. One recheck either permits the ordinary
single commit or retains remaining findings without a product FIX. Release
preparation applies the same policy before capturing its candidate for checks
and review. Pending RepositorySync merges apply it before selected merge
validation, retaining the observed local and remote parents; the existing merge
commit owner remains responsible for convergence.

Reuse applicable compile/test/review results for this established correction,
retaining their original targets and the actual correction relationship.
Normalization alone requires no AI call, independent review, whole-suite test
or repeated business approval. It is preparation, not a product FIX batch:
integrate this distinction with existing RRC counting without refunding consumed
counts or exempting ordinary semantic/minor fixes generally.

## Outcome selection

| Observed state | Action |
| --- | --- |
| Clean authorized candidate | Existing selected commit path. |
| Supported hygiene finding | Apply effective mode and retain outcome. |
| Confirmed ended/no commit, correctable preparation | Correct and continue under existing applicable authority. |
| Successful effect with uncollected result | Collect/reconcile it without re-executing. |
| Known successful partial commit with exact accepted remainder | Qualified bounded completion when existing authority covers it. |
| Live or unknown execution | Observe/collect actual state; absent output grants no replay. |
| Actual failed effect | Retain failure and establish actual effects before selecting recovery. |
| Unresolved meaning or uncovered effect | Specific semantic or Human question. |

Use existing public continuation and durable intent/result records. A new
justified execution retains prior attempts. Repeated collection after success
creates no new commit. Do not generalize the two-commit case to arbitrary chains.
Preserve actual P -> C -> D parentage; never flatten D into a fictitious child
of P. Retain ordinary single-commit and RepositorySync merge-parent semantics.
Recording reconstruction, next Step, Phase evidence and Journal must agree.

## Completion records and Terminal scope — 2026-10-27

Runtime owns the selected work's completion records and local closure, including
necessary tracked English journal/checklist/handoff updates and their commit.
The ordinary route is accepted implementation/checks/review -> prepare completion
records -> apply and check the scoped record changes -> commit through the shared
owner -> persist actual closure/result -> return scoped Terminal. If the existing
Step route already committed implementation, reuse that commit and perform only
the outstanding scoped record commit; do not amend/rewrite or duplicate it.
Coalesce record edits into the existing closure commit when still possible.

Mechanical result projection needs no AI. When an English narrative requires
semantic authorship, runtime issues that work and receives its result through
the existing continuation before declaring closure complete. The caller may author
the text but must not start an unissued post-Terminal editing/commit workflow or
invoke cncf-commit-execution as a substitute for runtime closure. Do not add an
independent review or FULL solely for evidence-backed completion prose; reuse
applicable acceptance and perform only relevant record consistency/hygiene checks.
Actual changed business meaning uses the existing affected assessment path.

Tracked records describe established acceptance facts and outstanding effects
truthfully. The eventual commit identity, terminal event and delivery outcome
belong in runtime Journal/Evidence/result after the effect. Do not require a
tracked document to contain its own commit ID or final Terminal receipt, creating
an endless record/commit loop. Raw execution evidence remains outside Git.

`Terminal / completed` must identify its actual completion scope and identity,
parent relation when known, acceptance/record/commit results, and separate
publication/synchronization status. Use the existing typed result model and CML
projection; exact field names are an implementation choice. No artificial parent
Phase is required for a standalone Task. Nested completion is not outer completion.

| Scope | Meaning of completed |
| --- | --- |
| Selected Stage/Step local closure | Its admitted work, required completion records and local commit obligation are fulfilled; enclosing Phase may remain in progress |
| Phase local closure | All selected Phase obligations and its required records/commits are fulfilled; optional/best-effort remote sync is reported separately |
| Delegated delivery | Delegated acceptance, mandatory local commit, required publication and result-return obligations are fulfilled; requester adoption remains a separately attributed result |
| Existing standalone FIX or another explicitly uncommitted entry | Its unchanged contract is fulfilled and uncommitted status is explicit; this specification does not add a commit obligation to test-fix |

If records, required commit or closure-result persistence remain unfinished,
report the actual nonterminal closure state or failure through the existing owner;
do not emit overall completed merely because implementation was accepted. The
implementation/check/review acceptance remains valid. Commit success with an
uncollected closure result is reconciled, not retried. Stage completion never
marks the enclosing Phase completed. Optional sync failure/deferment neither
revokes local closure nor permits a false remote-success claim. Phase 6.9 owns
sync orchestration optimization, not this local closure correction.

For existing executions that already returned Terminal before record closure,
keep that historical event and its original scope. Reconcile remaining records
through a qualified public runtime closure continuation linked to the same owner
and Session, preserving bases, history, repair counts and successful results.
Do not overwrite Terminal history, re-Start development, replay accepted Submit
or perform an external skill commit. The public route must collect an already
completed external record commit if attributable, rather than recreating it.
Normal record preparation consumes no product FIX cycle and refunds none.

## Adoption and evidence

Record effective mode, findings, corrections, effect/result and continuation
reason through existing Journal/Evidence/Finding, without an AI call for recording.
Recovery success remains distinct from root-cause resolution.

Keep Goal, Session, original base, Plan, accepted results, failures/UNKNOWN,
repair counts and applicable checks. Use public adoption, not private state
edits, re-Start, accepted Submit replay or counter reset. Preserve historical
record meanings and state which runtime can consume new partial-chain records.

Current P67-T1 development approval explicitly excludes real consumer Session
operations and reserves a later real-target Human decision. This planning does
not remove that restriction or answer that question. Future normal recovery
must not universally inherit that extra confirmation requirement.

Step, release and RepositorySync share preparation/recovery policy with their
own acceptance boundaries. Phase 7 consumes this owner. Runtime-owned
publishLocal remains the publication owner, including necessity and result
collection; no AI publication runner is introduced.


## Explicit completion record destinations

`sm-workflow.completion.records` is an optional structured policy with `targets`.
Each target names an exact `family`, `scope`, and nonempty `paths` vector. Families
are `step`, `phase`, `goal-task`, `delegate-task`, and `repository-sync`. A Step
scope is its selected Step identity; a Phase scope is the selected Phase identity;
a bounded Task scope is its original request identity; a RepositorySync scope is
its original repository identity. Omission selects no additional destination.
The runtime does not infer a journal filename or promote Step completion to Phase
completion.

The current clerical projection requires existing tracked regular UTF-8 Markdown
files inside both the adopted ownership and host staging registrations. It
preserves the accepted file bytes/mode and appends the accepted scope and actual
validation/review references. A native owner checkpoint retains exact before and
after bytes before managed file application. Re-entry accepts only those bytes,
refuses concurrent edits, and admits only the exact projected tree delta. This
preparation reuses accepted checks/review and consumes no product FIX batch.
Final commit identities remain in runtime receipts rather than causing another
tracked document update. Optional semantic English narrative still belongs to
issued semantic work and its normal Submit; this clerical policy grants no
independent semantic authorship after Terminal.

Completion capture has its own invocation-local `completion-record-files`
selection containing only the selected policy's exact ordered Markdown paths
(at most 128, no duplicates). It passes typed `GitSelectionParameters` through
the existing Git/UoW route. CNCF derives the bounded `TreeEntries` execution
from the host's ordinary repository `Tree` read program and capability. The
host must independently grant that read, `BlobContent` and managed File reads.
These parameters grant no authority and permit no generic-process or fixed
selected-program fallback. Source directory ownership and existing
stage/check/commit declarations remain unchanged. The regular-only decoder
continues to reject directories, symlinks and gitlinks; this is not a request
to filter such rows from a broad release selection.

Step records coalesce with the selected implementation commit. Task/delegate
records use the existing selected commit owner and preserve the standalone FIX
uncommitted contract. Phase records use the explicitly registered `phase-release`
program. RepositorySync requires the host's selected Git operations named
`repository-completion-records`, with exact registered paths and each path in
`hygieneStagingPaths`; ordinary host parameter resolution currently supplies that
staging inventory from the selected Goal candidate paths. The runtime refuses a
missing selection. It never constructs a Git executable or grants a capability.
A clean RepositorySync creates a selected record commit when required; a pending
merge adds records to the existing native merge commit and preserves its two
ordered native parents. Actual push and final-fetch intents are collected on
re-entry, and an unresolved intent does not cause another effect.

## Older terminal record closure

`CompletionRecordClosureService.describeCompletionRecordClosure` is a passive
public description of a supported completed Phase/Task/delegate owner. It returns
the exact native terminal target and accepted source. The matching advance
operation requires that target, its original terminal revision, and an independently
admitted `completion-record-closure-continuation` evidence reference. Passive
preparation, target fields, and configuration are not authority.

The consumer uses CNCF's managed terminal closure continuation to append explicit
same-owner provenance and a checkpoint while retaining the historical Completed
event and accepted payload. Existing definition progression remains required.
Subsequent managed record writes and selected commits retain their intent/results;
unknown execution is collected rather than replayed. An attributable direct-child
record commit may be collected only after exact record-delta proof. Ordinary
Advance displays the retained closure state. A later native result, stale target,
crossed owner or missing independent authority refuses. The current consumer
supports the attributable local Phase completion format and existing committed
Task/delegate terminal payloads; a Phase completed through a different terminal
format must not be silently reconstructed or treated as qualified.

These are source contracts. Installed generation, focused managed execution,
independent review, artifact selection and activation remain separate evidence.

Phase 6.10's optional compact metrics summary uses this same Phase recording
plan and release-commit owner. A selected tracked Markdown destination receives
an English source/profile/cohort/coverage projection after actual whole-source
acceptance. The retained record describes local closure as pending; later
synchronization is separate. The end source endpoint is captured once before
clerical recording and passed unchanged into native close. Recollection reuses
both the exact text plan and endpoints. Historical missing observations stay
unavailable; summary length is bounded and missing metrics introduce no extra
check, AI task, approval or second close/commit loop. Existing unselected records
and legacy plans without a summary keep their original representation.

Phase completion-record preparation reads each literal tracked destination with
`TreeEntries` on that destination's existing `goal-path-N` staging identity. The
normal host must grant that exact bounded read in addition to staging; a containing
directory registration alone is insufficient. The phase-release `goal-step-N`
commit selection remains unchanged. Other record families retain their existing
selection contract. This avoids conflicting different read/commit scopes under
a single Git selection identity and requires no base-read widening.
