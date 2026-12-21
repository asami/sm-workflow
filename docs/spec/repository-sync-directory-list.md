# Runtime-Owned RepositorySync for a Directory List

Date: 2026-10-31
Status: accepted target specification; implementation and installed acceptance pending.
Delivery: [Phase 6.11](../phase/phase-6.11.md).
Foundation: [single-repository orchestration](repository-sync-runtime-orchestration.md).

## Ordinary entry and responsibility

The ordinary sm-repository-sync entry accepts a finite list of existing repository
checkout directories and the user's synchronization intent. One normal invocation
must resolve configuration, execute eligible synchronization and return aggregated
results without intermediate AI decisions in the configured, authorized, conflict-free
case. A caller transmits user intent and renders results; it does not inspect each
repository, assemble operation bindings, choose Git commands, or run an AI-owned
per-directory loop. Mechanical runtime progress may be displayed through the
existing presentation without additional AI calls or periodic caller monitoring.

The installed runtime registers the same public operations with or without
`sm-workflow.runtime.definition`. An explicit definition contributes its
workflow settings at operation binding. Directory synchronization still resolves
each directory through the process plan and uses the same native child
workflow. For an exactly matching root, branch, remote and endpoint, the
definition supplies the repository validation, semantic conflict scope and
review policy. It does not register a directory or grant Git access. Existing
children continue under their retained native Start and authority. A fixed
required policy with a whole-repository Test supplies the ordered FULL checks
when no narrower impact policy is configured. The runtime resolves each fixed
SBT check against its configured workspace, operation and access for the selected
repository. If a binding is missing or ambiguous, the pending merge remains
available and the result identifies the setup to correct. Ordinary child
Advance then selects validation for that same merge candidate.

Runtime normalizes directory identities and avoids executing the same selected
checkout twice. Different worktrees of one repository remain distinct selections;
shared Git resources use existing exclusion/ownership rules, not a blanket new
machine lock. Respect configured tracking targets, including non-main branches;
never assume origin/main. Resolve normal PATH Git and explicit overrides using the
existing CNCF typed Git route and ordinary authority. Missing/ambiguous settings
produce a concrete setup/question result; the skill does not invent grants.

Use declared ordering constraints when relevant. Otherwise preserve input order;
independent pushes do not require inferred dependency analysis. Do not discover or
add unrequested repositories, create worktrees, or introduce project-development
management merely to synchronize an explicit list. Logical request identities and
retained per-repository continuation reuse existing workflow facilities; no new
scheduler, consent ledger, cache protocol or generic retry controller is required.

## Reported entry gaps: target and validation resolution — 2026-10-31

The user reported App/Core/TFAF stopping with remote-tip exit 2 on work branches
without upstream, and CNCF stopping after fetch because a program-affecting merge
needed validation configuration. These are observed caller reports, not a confirmed
root-cause diagnosis or evidence of successful synchronization. B1/B2 must trace
actual operation inputs, typed results and configuration before changing producers.
The prohibition on direct caller Git is correct; runtime preparation must close
the gap rather than adding a skill-side Git workaround.

### Work branch without upstream

Resolve the selected integration/push destination before executing remote-tip.
For a new request, use the explicit authorized destination first, the ordinary
repository sync-target setting next, and the current branch's upstream when neither
is supplied. A retained Session keeps its captured target; new intent/config is
adopted through the supported public continuation, not silently substituted.
A configured default branch may supply a destination only under an existing explicit
project policy. Otherwise return one precise unresolved-target question. Never
assume origin/main from an absent upstream or silently push the work branch itself.

Keep source checkout/branch, integration branch, remote and remote ref distinct.
A work branch with no upstream must still support an explicitly selected or normally
configured origin/main destination. Observe/fetch that ref and use the existing
integration mechanism to preserve both histories, validate the resulting candidate,
and perform only an admitted non-force push. Do not reset/switch a dirty checkout,
force-push, or install an upstream merely to make observation work. Existing normal
workspace handling remains reusable; Phase 7 worktree lifecycle is not a prerequisite.

Do not classify exit 2 alone as missing upstream. Retain the actual command/result
and distinguish unresolved input, absent remote ref, authentication/network failure
and genuine execution error. When the existing CNCF typed operation cannot accept
a resolved destination without implicit upstream, include the smallest producer
correction and tests in B1 rather than inventing a second Git executor.

### Program-affecting merge validation setup

Before required validation dispatch, resolve effective check bindings from normal
project/workspace configuration and the existing validation metadata/discovery and
policy. Reuse the project's ordinary compile, focused/FULL selection, typed SBT
workspace/grants, JVM settings and estimate-derived execution limits. Runtime owns
this resolution; the AI must not reread build/config files and hand-assemble normal
validation programs for every repository or every sync invocation.

A configured ordinary validation route must be usable by RepositorySync without
a duplicate sync-only registration. Existing impact/coverage rules decide focused
versus FULL and applicability of prior results. A missing focused-specific binding
may use an already-authorized ordinary selection route where the policy covers it;
never skip required checks, invent test selectors or switch to blanket FULL merely
to conceal unresolved coverage. Distinguish missing configuration/capability from
a compile/test failure, which requires actual execution evidence.

If essential settings truly cannot be resolved, return a structured bounded setup
request naming the missing items and keep the captured merge/fetch and candidate
facts. Apply supplied configuration/covering authority through the normal public
route in the same Session, then continue unfinished validation/integration. Do not
re-Start, replay accepted work or repeat successful effects just to rebuild setup.
Reobserve changed inputs when actually required; retained observations are not
proof that a remote or candidate cannot have changed. A known normal binding needs
no extra AI gate; a genuinely new permission still uses its existing owner.

## Automatic main route and validation

| Observed relationship | Runtime action | Additional validation solely for synchronization |
| --- | --- | --- |
| Equal | Return already synchronized | None |
| Local ahead | Non-force push and convergence confirmation | None |
| Remote ahead | Fast-forward and convergence confirmation | None |
| Diverged, Git can merge automatically | Prepare merge, perform applicable validation, finalize commit, push and confirm | Required impact-selected validation; successful checks and deterministic acceptance return no AI work |
| Actual conflict or unresolved meaning | Retain candidate and issue bounded semantic work | Existing repair/validation route after the answer |

Program-affecting automatic merges use focused tests or FULL where the impact
requires it. A successful textual merge is not evidence of behavioral correctness.
Document-only changes use relevant lightweight structural/document checks, not
blanket product FULL. Determine actual consumed build/runtime inputs rather than
assuming that any docs path is harmless. Reuse applicable retained evidence under
the existing contract; represent reuse honestly, never as newly executed PASS.

Consume the qualified focused-selection/estimate route where available and keep
the source classifications and execution requirements. Use the existing
[sm-workflow selection contract](label-driven-test-selection.md) for ordinary FULL.
Include additional checks when the admitted repository impact requires them.
Runtime owns selected SBT execution, deadlines,
retained diagnostics, conditional review and correction. Tests passing alone do
not waive an already-required semantic review. Do not add a universal AI review.

## Dirty input and bounded semantic handback

Reuse Phase 6.9's purpose-based preparation. Inventory changes and reuse recorded
Task/Step/purpose and validation data. Request AI only for unknown purpose,
inseparable groups, actual conflicts or unresolved semantic impact. Aggregate
independent currently-known questions with stable repository/request attribution;
do not require all future questions to be known before the first handback.
Do not commit excluded ongoing work, discard changes, or silently stage everything.

The default dirty route is **group by change reason -> accept and commit each
coherent purpose -> synchronize the resulting committed history**. It is not an
optional special mode, a blanket checkpoint, one commit per file, or a dirty-tree
merge. One purpose may span files; several purposes may share a file. Use existing
content-aware selection to preserve excluded remainders. If a split would create
invalid intermediate states, keep the inseparable changes together and record why.

Reuse attributable Task/Step/Finding/Journal reasons and prior acceptance first;
known coherent purposes need no fresh AI classification. For each group, reuse the
structural checks, compilation for code and conditional review. Commit in dependency
order with a purpose-bearing message, then run one `ADMISSION` Test for the combined
code changes on the clean checkout. Reuse applicable compile evidence. Complete
the batch before merge, fast-forward or push. Read-only target resolution and
fetch may occur earlier. A commit or check
failure retains earlier successful commits and unfinished groups. A later sync
failure reports local preparation success separately; resume without recommitting.
If excluded work prevents normal integration, preserve it and return that specific
unfinished condition rather than stash/reset or include it without authorization.

An answer resumes only the outstanding work through its existing public context.
A normal configured batch with deterministically accepted work returns only the
final summary. A partial batch returns completed, waiting, failed, uncertain and
not-started entries accurately, together with the necessary semantic requests.
Independent ready repositories may proceed; a declared dependent waits when its
prerequisite has not completed. This is runtime policy, not caller AI scheduling.

## Retained results and partial completion

Record each selected directory/identity, local branch and tracking destination,
observed relationship, actual operations, commit/tip references, checks executed
or reused with reasons, and final convergence or remaining question/error.
Aggregate success requires every requested target to satisfy its admitted
completion condition. Local commit, publication and remote convergence remain
separate facts. Observe any generated in-scope difference before claiming local
closure; unrelated changes remain preserved and explicitly unfinished.

Use retained results and existing effect recovery after interruption or repeated
collection. Do not repush, remerge, rerun accepted checks or reset history to rebuild
a missing response. Unknown/live effects remain unknown/live until observed;
elapsed time is not permission to replay. There is no cross-repository rollback
or atomic remote transaction: completed repositories remain completed if another
fails. A new synchronization intent against later repository changes is distinct
from collecting a previous terminal result.

## Typed operation context — cutover contract

The ordinary directory-list entry takes an absolute checkout directory as its
business input. CNCF resolves the admitted workspace, checkout root, local
branch, remote, destination branch and endpoint from the relevant trusted
policy and Git observations. The workflow selects the ordinary sync and
validation policies for that context. Each operation uses its own trusted
permissions. A local publication setting applies to publication alone.

At cutover, remove the obsolete public
`textus.subsystem.process-execution.plan` property from CAR defaults and
operator settings. Use the new operation settings or ordinary defaults. Map
any intended restriction to the new trusted permissions before enabling its
affected operation. The launcher has one operation context path. Historical
Session records remain readable.

On continuation, compare the original Session's checkout, source and
destination with the currently admitted operation, and verify the retained
candidate and the checks applicable to the next action. Unrelated settings
are outside the comparison. A changed target or missing permission is a
specific setup or admission outcome before its effect. The workflow retains
the original Session, accepted results and history.

Acceptance exercises the installed directory-only entry using the NICT
KnowledgeHub settings shape after the one-time configuration change. Use an
isolated checkout with a local upstream and the equivalent trusted local
publication capability. Verify actual native child Start, and qualify the
unrelated-setting and crossed-target cases during ordinary continuation.
Keep the existing defaults for sync mode and uncommitted changes.

## B1 configured clean-batch entry — 2026-11-05

`RepositorySyncService.syncRepositoryDirectories` needs only the selected
directories. The runtime uses `FULL_STATE` when `input` or `syncMode` is omitted
and continues to accept explicit `FULL_STATE`. Policy overrides and the
aggregate `sessionId` remain optional.
The optional Component setting `sm-workflow.repository-sync.directories` is a
JSON array of absolute checkout paths. Normal configuration resolution owns its
selection; an absent setting is an explicit setup failure. Runtime resolves
each normalized distinct checkout against the already admitted host process
plan's workspace and Git repository declarations. Validation workspaces without
a Git destination do not create ambiguity. Missing or multiple destinations
fail before a native batch starts. Distinct worktrees remain separate entries.
Source `localBranch`, remote, `remoteBranch` and endpoint remain the configured
values, including no-upstream work branches and non-main destinations.

The batch invokes the existing native Start/Advance owner per selected binding;
each typed Git call still passes the current CNCF workspace, capability and
program admission. It creates no executables, grants or upstream writes.
Equal, local-ahead and fast-forward entries need no semantic call or product
test. Dirty or merge targets retain their existing native semantic/validation
owner and return concise unfinished summaries; B2–B4 own their expanded batch
continuation behavior.

Native mechanical retention stores the original participant, resolved members,
per-checkout Session relations, attempt frontier and concise actual results.
The typed `RepositoryDirectoryBatchResult` references its original native
identity/revision. `readRepositoryDirectoryResult(sessionId, revision)` reads
that exact revision with the original participant. Same-Session recollection
does not repeat completed or indeterminate native calls. An unfinished attempt
remains indeterminate; storage loss or a foreign Session fails explicitly.
Sources, native snapshots and child capture bodies are not rearchived into a
parallel store. Missing target configuration, an unobserved child result and
actual nonterminal work do not become aggregate success.

`refreshRepositoryDirectoryConfiguration(sessionId, revision)` requires the exact
outstanding aggregate revision and its original participant and captured members.
After normal host configuration correction, it may revisit an unchanged child
whose actual result is `Wait/ValidationSetupRequired`. It may also revisit the
exact `Wait/purpose-materialization-preflight` result only while the loaded native
child's current progression is `sync.PurposePrepared`, before any materialization
effect intent. The same child continues with its original accepted grouping and
prepared candidate; refresh creates no new Purpose or replacement Session.
Ordinary same-Session recollection keeps this unchanged setup wait retained.
Successful effects, live/materializing and UNKNOWN/indeterminate attempts remain
retained; arbitrary waits, check failures, Terminal, Human and Request results
gain no unchanged-revision re-entry from this setup correction. Earlier aggregate
wait revisions remain readable through `readRepositoryDirectoryResult`.

`RepositorySyncDirectoryListPurposeSpec` covers this pre-effect connection by
reopening the same isolated local-Git fixture with its complete legacy purpose
policy after retaining the prepared candidate without that policy. It verifies
one original grouping/preparation and installation of the same candidate, source
content preservation, historical wait reads and completed recollection without
SBT for the explicitly non-consumed documentation group. This legacy binding
fixture does not qualify normal-host candidate workspaces without fixed slots;
that upstream CNCF workspace delivery remains a separate dependency.

Executable contract: `RepositorySyncDirectoryListSpec`. It authors a mixed
clean batch, duplicate/path resolution, distinct worktrees, non-main/no-upstream
destinations, missing/ambiguous settings and fresh-runtime exact result reads.

### Session candidate resource admission

Without an explicit fixed Purpose slot, runtime uses the ordinary resolved v7
process plan's single `sessionCandidateWorkspaces` entry for its actual component.
The host supplies the admitted logical parent and eligible candidate alias,
workspace Manage grants and typed Git/SBT programs. CNCF owns physical bindings,
allocation, executable selection and authority. Callers provide synchronization
intent and authored semantic work, with no per-Purpose Slot/actionPolicy JSON or
host paths. This contract does not assert that an existing installed consumer
already has that v7 resource admission.

Actual prepared tree changes, declared document/consumed inputs and the ordinary
validation/assessment policy derive the candidate checks and action contract.
Consumed inputs take precedence over document classification. Declared coverage,
check identity, metadata, review and lint requirements retain their existing
meaning; an absent eligible typed program is a setup/admission failure. A
non-consumed documentation candidate runs its actual structural Git check and
claims no SBT success.

This managed Purpose route supports statically selected ordinary typed checks.
A selected check carrying `ordinaryDiscovery`, metadata or an expanded invocation
returns an explicit `ValidationSetupRequired` preflight diagnostic before managed
allocation. These selection fields are preserved and refused, never stripped to
run a kind-only substitute. Metadata/discovery and ordinary FULL-group execution
remain outside this route's supported scope.

When ordinary impact selection chooses FULL for a Session-owned Purpose,
the selected static Compile and Test checks can satisfy code assessment.
The actual Test receipt must include a complete report with at least one
executed successful test and no failures, cancellations or aborted suites.
Every selected check and any required lint or review still applies. Assessment
consumes the retained check receipts for the current candidate.

A selected native check batch uses its declared checks without allocating an
extra SBT Compile fallback. Leaving SBT batch admission therefore keeps the
candidate slot stable. A previously allocated native candidate with the old
unused fallback can reopen if its exact legacy slot is still derivable from
the current host policy. The fallback is not selected for execution.

Every known managed continuation independently derives its logical binding and
Slot from the current ordinary per-call validation and assessment policy. The
logical reference and complete derived Slot must equal the retained selection
before candidate observation, check execution or commit. Newly required checks,
review requirements, absent policy or any other mismatch fail closed while old
evidence remains retained. Reopening does not replace the original Slot or grant
approval for a changed policy.

Managed allocation has its own intent and result. The subsequent
`PurposeMaterializing` intent precedes Git materialization. Before allocation,
missing logical setup returns the concrete
`purpose-materialization-preflight` wait and preserves the prepared candidate.
After intent, refusal or uncertainty retains the actual observation and unresolved
effect. Ordinary Advance uses the existing candidate when it can verify it
read-only. The legacy Human direction for an empty fixed slot has its own scope.

Native Purpose progress retains the logical component/source/parent/alias/Session/
ordered-candidate reference, derived Slot and complete actual materialization
evidence. Known completed materialization reopens through CNCF's observation
context, actual typed Root/Head and materialized reacquisition. Only the eligible
candidate alias is scoped; source observations keep their original checkout.
For local-first synchronization, new candidate directories include the retained
source, local-main or remote hop namespace. Purpose ordinals can start again at
each hop in the same Session. Existing unprefixed references can reopen only
under the same source, Session, attempt and selected Slot. Allocation failures
retain and report the allocator's diagnostic without repeating the effect.
For a managed `PurposeMaterializing` intent without an actual Git result,
ordinary `advanceRepositorySync --sessionId` checks the adjacent allocation
and original candidate. CNCF observes the exact linked worktree, detached
commit, tree and clean index and worktree. The original Git result stays UNKNOWN.
The workflow appends a separate `purpose-materialization-observed` transition
and uses the existing worktree for checks still owed. It validates the
observation, rechecks source inputs and reacquires the workspace before using it.
A failed observation waits with the existing intent.

The source needs Root, RepositoryDirectories, Worktrees and CandidateIndexChanges
grants. The candidate alias needs Root, RepositoryDirectories, Head, Tree,
CandidateIndexLinks, CandidateIndexChanges, CandidateFilters and CandidateStatus.
Set `sm-workflow.repository-sync.observed-validation-output-roots` on the owning
host to exact repository-relative SBT output directories ending in `target`,
such as `["target","project/target"]`. The first observation requires a clean
worktree, including ignored files. An attributable validation exit on the same
candidate allows Git-ignored files within the declared output roots during
reacquisition. The host may add exact roots after such an exit, while retaining
all originally declared roots. The observation and validation receipts remain
unchanged.

Next Purpose or new repaired candidate resets clear the current binding while all
previous native rows remain immutable. Explicit fixed-slot policy and its
existing recovery contract remain supported.

Executable contract: `RepositorySyncSessionCandidateWorkspaceSpec` authors small
local repositories for managed materialization, actual structural Git, ordinary
Compile and nonempty ScalaTest Test or TestOnly candidate consumption, same-storage
reopening, current check/review-policy mismatch, unsupported selection preflight
and same-candidate setup correction. Its uncertainty case creates an occupied
candidate through a real CNCF allocation solely as fixture arrangement, then
requires normal native continuation to retain the actual exclusive-allocation
refusal after its intent and remain passive on later Advance/recollection. That
arrangement is never adopted as native materialization evidence.
`RepositorySyncObservedPurposeMaterializationSpec` exercises an actual
managed allocation and materialization with no saved Git result, refusal when
the worktree or source drifts, and same-Session Compile and final ADMISSION
without replay after extending the permitted output roots.
`RepositorySyncDirectoryListPurposeSpec` remains
the legacy fixed-slot compatibility control. Authored specifications are not a
claim that these checks or installed consumer qualification have run.
Authorship is not installed qualification or Phase acceptance.

## Workflow artifact acquisition budget — 2026-11-04

Public recovery targets and semantic/evidence artifacts may exceed ordinary
Resource defaults. sm-workflow selects a declared Workflow artifact acquisition
budget through `workflow.artifact.max-bytes`; CNCF owns bounded acquisition and
its enforcement. An absent property selects **67,108,864 bytes (64 MiB)**.
Explicit values use normal home/project and Component configuration resolution;
malformed or CNCF-unsupported values fail configuration without silent fallback.
The default is configurable rather than an immutable 64 MiB ceiling.

Bind the resolved immutable budget through the normal ExecutionContext-aware
Resource read contract. Extend that CNCF contract minimally where its current
read API cannot accept a purpose-specific budget. Retain provider selection,
authorization, permitted roots, strict UTF-8 decoding and ordinary observability.
Do not construct an application-owned file reader or reject an already acquired
complete artifact through a second application byte/character gate. This follows
the [application content admission](application-content-admission.md) boundary.

Apply the selected budget consistently to declared Workflow artifact reads:
public recovery targets, `inputResource`/`resultResource` payloads, referenced
evidence and retained artifact rereads. Classify the use at the owning operation;
artifact data cannot select its own limit or broaden read authority. Generic
Resource reads keep their ordinary policy. Git capture, SBT output and mechanical
receipt capacities retain their own settings and meanings.

Count the complete serialized UTF-8 artifact, including JSON framing and escaping,
with an inclusive byte boundary. An artifact within the selected budget must not
fail at an intermediate entry that silently uses the generic smaller budget.
An over-budget read returns a concrete acquisition failure, never truncated
semantic input or success. Preserve the Session, accepted results, prior
UNKNOWN/failures and repair counts; use the supported public continuation after
normal configuration correction, without replaying completed effects.

Qualify a recovery target of approximately 37.5 MB through preparation, adoption
and same-Session continuation with the 64 MiB artifact default and unchanged
generic reads. Also cover explicit home/project overrides, invalid settings,
exact/over-limit multibyte and escaped-JSON boundaries, and retained artifact
rereading. B1 supplies configuration binding, B4 owns continuation and B5 records
installed evidence. P611-18–21 remain pending until that evidence exists.

### Reference-based public results

Use the [common Workflow response reference contract](workflow-response-artifact-references.md)
for normal RepositorySync results, issued work and recovery targets. Return concise
actual outcomes and references to retained Evidence, snapshots and receipts through
their existing owners. The same retained revision is shared rather than embedded
at multiple target locations or recursively inside prior continuation targets.
Preparation/adoption consumes references through its managed public owner; the
caller does not expand the historical target and send it back as full JSON.

Qualify both compact new responses and the retained approximately 37.5 MB legacy
input. Explicit selected-content reads still use the artifact acquisition budget.
Preserve exact revision/owner/current-frontier admission, genuine independent
evidence, availability and retention, and existing Session/results/history/counters.
Inventory other Workflow response producers under the same B1/B4/B5 delivery;
P611-22–29 are common acceptance rather than a one-Operation optimization.
The installed CLI's ordinary text and `--json` stdout uses the same summary and
reference contract without expanding retained payloads. Keep progress and stderr
diagnostics compact while raw execution captures remain retained; qualify actual
emitted byte sizes, exit semantics and explicit authorized detail retrieval.

## Keep lower-level operations available

Retain the existing individually callable push-only, fast-forward-only and other
qualified synchronization operations. Inventory their exact supported public
names during implementation; this specification invents no new API names or
claims about installed availability. Explicit skill-level adjustment can use
these operations under the same authority, preconditions, observation, effect
recording and recovery rules. It must not fall back to shell Git or bypass checks
by selecting an operation inconsistent with the observed relationship.

The ordinary directory-list entry composes the same execution mechanisms. Keep
single-repository and lower-level callers working; do not duplicate Git execution
or remove these APIs when simplifying the skill. Low-level flexibility is not a
requirement for the AI to assemble ordinary synchronization on every invocation.

## Phase boundary and durable record

Phase 6.9 supplies single-repository clean/dirty integration; Phase 6.10 retains
its active AI-profile/metric work. Phase 6.11 supplies this finite directory-list
entry, native orchestration, result collection and thin skill. Phase 7 owns
project-local managed worktree/subtree development, dependency delivery/FIFO,
artifact selection and integration; it consumes this batch route as a component.
No Phase 7 workspace-management prerequisite is added to ordinary batch sync.

Preserve existing Session/Plan, histories, repair counters, accepted work and
successful verification. Adopt changes for active work only through supported
public paths; no re-Start, accepted Submit replay or storage rewrite. At completion
save an English Git-tracked summary of actual tested routes, source/installed
revisions, selected/reused checks, semantic-call counts and limitations. Disposable
Evidence links supplement rather than replace this record. This plan does not
execute Git operations, switch a runtime, or authorize completion claims.

## B3 native dirty-purpose connection — source authored 2026-11-08

The directory result's optional per-repository `work` is the actual existing
native purpose, conflict, review, repair or Human request, including its original
child Session and completion context. All currently known independent questions
are returned in input order. The aggregate retains only the issued continuation
identity, expected revision and owning completion operation; its native issued
owner retains the input. Exact aggregate rereads resolve that same work revision,
including after the child progresses. Missing native work is an explicit failure.
This introduces no second semantic result or source archive.

Submit an answer through its original paired native completion. Reinvoke the
ordinary directory entry with the aggregate Session to continue. The runtime
calls Advance only for an outstanding child whose native revision has changed;
it never restarts a child. Completed, unchanged and indeterminate attempts are
retained. The existing owner decides whether checks, a purpose commit or later
integration may execute. An interrupted aggregate attempt remains indeterminate;
B4 owns its broader public recovery and response-reference qualification.

Recorded native Task purposes can classify a complete known staged partition
without another AI call when the captured candidate HEAD, index tree and literal
selected paths exactly match the current inventory, each path has one owner,
and all declared dependencies name selected Tasks. Task dependency order takes
precedence over source order; independent groups retain source order. This is
intent reuse only: the ordinary native purpose owner still applies its existing
validation, applicable evidence reuse, assessment and conditional review before
committing. Broad ownership alone, a changed candidate, partial staging, unknown
paths, overlapping owners, cyclic/missing dependencies and live commit intents
retain semantic handling. Step/Finding/Journal sources remain available as
context where they do not establish an exact deterministic candidate partition.

The existing dirty-purpose policy may qualify each source and fixed candidate
slot with optional `repositoryIdentity`. Qualified sources are read only for
that selected repository and slots advance in that repository's order. Absent
qualification preserves the existing single-repository policy. All slots remain
explicitly configured and globally distinct; this does not allocate workspaces
or grant capabilities. Existing finite policy limits remain unchanged.

Typed purpose Git effects and original-worktree File reads, semantic conflict
writes and purpose repair/preparation observations honor the resolved native
workspace. A real conflict reached after purpose commits goes to the existing
bounded native conflict owner. Excluded staged/unstaged/untracked content remains
in the original checkout; a remainder preventing clean integration returns Wait
with earlier purpose commits preserved. No stash, reset or blanket stage is added.

Authored coverage: `RepositorySyncRecordedPurposeSpec` and
`RepositorySyncDirectoryListPurposeSpec`, alongside the existing dirty-purpose
shared-file, inseparable, failure and UNKNOWN specifications. The new public
cases author combined independent requests, original contexts, non-default
workspace selection, ordered shared-file commits, excluded remainders and
same-Session recollection. No compiler, test, lint, independent review, installed
qualification, acceptance or repository effect was run by this semantic author.
Compact public handbacks and the full retained-response inventory remain B4/B5.

## Packaged ordinary candidate binding

The Component's `src/main/car/assembly-descriptor.yaml` supplies a V8 ordinary
process plan with one `sessionCandidateWorkspaces` policy for
`org.simplemodeling.textus.SmWorkflow`. Its logical parent is
`sm-workflow-session-candidates` and its dormant alias is
`sm-workflow-session-candidate`. The source retains its existing
`sm-workflow-repository` binding. The owner has Manage authority for all three.

The parent root is `${runtime.parent}/.sm-workflow/session-candidates` and the
alias root is `${runtime.parent}/.sm-workflow/candidate-alias`.
The source and all sixteen ordinary validation bindings use `${repository.root}`.
The standard `runtime.parent` token is derived from the actual runtime root;
when running at the checkout root, it keeps these managed roots as separate
siblings outside the source checkout. An arbitrary subdirectory working
directory does not guarantee that separation. A different RuntimeRoot or layout
whose declared roots overlap the source requires explicit normal CNCF
configuration.
One matching `workspaceInitializations` declaration names the same owner,
parent and alias, anchors at `${runtime.parent}`, and declares the relative
`parentPath` `.sm-workflow/session-candidates` and `aliasPath`
`.sm-workflow/candidate-alias`. Its complete `sources` list contains the
source and all sixteen ordinary validation workspace IDs.

Parsing and round-tripping the registered process-plan declaration has no
filesystem effects. Normal initialization of the selected trusted plan checks
its ownership, complete source bindings and Manage authority, then creates the
explicit parent and alias roots when absent. Repeat initialization reuses these
roots and preserves their content. Missing parent Manage authority or a crossed
policy owner refuses initialization before managed directories are created.
Directory selection and semantic answers supply no allocation authority.

The alias uses the same ordinary `gitRepositories` declaration mechanism as
the source, with its own `sm-workflow-purpose-git` identity/capability and the
same configured Git destination, identity, executable, environment and finite
limits. CNCF expands the declaration into typed Git programs. One alias
`sbtPrograms` declaration per ordinary operation supplies compile, test,
fix-check and publish-local with `sm-workflow-purpose-<operation>`
identities/capabilities. The declarations neither select checks nor establish
successful validation or publication.

All original source declarations, the sixteen ordinary validation bindings,
Git destination, executable/environment placeholders and other packaged
settings remain present. User configuration overrides Component defaults
through normal resolution; a replacement process plan receives no extra
packaged authority.

`RepositorySyncPackagedWorkspaceSpec` loads the real assembly YAML through
the framework loader and round-trips the public registered declaration. Its
isolated fixture creates only the ordinary source and controlled descriptor/home
metadata before public `CncfRuntime.initializeForEmbedding` initializes the
same expanded plan. It covers first use, reuse with retained parent content,
bindings, grants, Git/SBT declarations and initialization refusals.
`RepositorySyncSessionCandidateWorkspaceSpec` separately covers native candidate
lifecycle with its explicit existing-root V7 fixture.

Host-root initialization, native Session candidate lifecycle and installed
consumer continuation are separate obligations. Existing Sessions retain their
accepted Plans, prepared candidates, successful checks, history and repair
counts. The supported same-Session continuation and pre-effect configuration
refresh remain their entry points; this declaration supplies no replay, reset,
or acceptance of a live or unknown effect.
