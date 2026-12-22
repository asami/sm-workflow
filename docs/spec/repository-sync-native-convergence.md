# RepositorySync native convergence

## Adopted effect recovery correction — 2026-10-26

[RS-GIT-1–5](repository-sync-git-continuation.md) supersedes the exclusion of
intermediate recovery and new-Start advice below. Collect/reconcile successful
commit, push and fetch effects before continuing unfinished work in the same
Session. Preserve old failures/uncertainty and all counters/results; the public
runtime owns adoption, without invented success or caller-side store edits.
Repeated continuation consumes completed stages without duplicate mutations.
The [delivery checklist](../phase/repository-sync-git-correction.md) remains open;
historical passes do not establish that this behavior is installed.

## External reconciliation after explicit manual Git

A user can choose to synchronize manually while a Session holds a merge
candidate for a decision. The Session can then close its original objective from
observed Git facts. This closure is not review acceptance or a check result.

The route applies to an Active, unsuspended Session at `ReviewDecisionRequired`,
`ReviewRepairRequired` or `RepairDecisionRequired` with a retained merge
candidate. While the branch, local tip and pending merge are still those of the
candidate, ordinary Advance keeps its existing route. Otherwise Advance observes
Git and never fetches, commits, merges, pushes or runs a check.

Closure requires all of the following:

- the original repository root and branch, no pending merge and a clean checkout
- one commit at the local branch, the tracking ref and the live remote branch
- both retained parents in the history of that commit
- every path that the retained candidate changed from its merge base has the
  candidate's content in the observed tree. Other paths may differ.

Matching tips alone are not enough. For example, a merge that kept only one side
reports the missing paths. A deliberate change to a candidate path is also
reported as a gap, because the retained evidence cannot prove that it includes
the requested change.

A Session that integrates through a local main checkout, validates a dependency
with its consumer, or requires a local publication or completion records first
reports that obligation as a gap. An unfinished or uncertain commit, push or
fetch is not an eligible state and keeps its existing recovery route.

A gap returns `Wait` with condition `ExternalReconciliationIncomplete` and names
the missing facts. It writes nothing, and a later Advance evaluates the current
facts again. History inspection above the retained parents is bounded. A parent
that is not found within the bound is reported as a gap.

Success appends one `external-reconciliation-observed` transition to `Converged`
and the native completion. The saved payload has an `external` value with the
held state, the candidate, the observed commit, tree and parents, the basis and
the unresolved obligations. The basis is `candidate-tree` when the trees are
equal and `included-changes` otherwise. The payload carries no validation or
assessment, because none was made for this closure. The result is `Terminal`
with outcome `externally-reconciled`. Its message lists the unresolved
obligations. Repeated Advance returns the same saved closure.

The unresolved obligations come from the records of the retained candidate, also
when the observed tree equals the candidate tree. They name the unanswered
decision, the required check that failed and the checks that did not run, and the
findings of a review that requested an uncompleted repair. They also state when no
review accepted the candidate, when nothing examined the observed tree and when
an earlier push was never confirmed.

An interruption after the transition leaves the saved closure. The next Advance
completes it from that record and does not observe Git again.

Directory lists, managed delivery and paired completion treat this outcome as a
completed synchronization. A directory list keeps the closure message as the
diagnostic of that member. The Session claim on the checkout is released, but a
temporary checkout is not removed.

`RepositorySyncExternalReconciliationSpec` covers the decisions and the public
Operations with controlled repositories. It is not evidence of an installed run.

## Current Phase 5.2 C18 contract

This section supersedes the historical v9/v10 requirements below. The current
declared execution revision is `repository-sync-minimal-operation-v11`.
The five normal public Operations are `startRepositorySync`,
`advanceRepositorySync`, `submitRepositorySyncWorkResult`,
`submitRepositoryConflictDecision` and `submitNativeMergeReview`.
Start and result submission require JSON string `arg1`; advance may omit it.
No full stage Command is a public `INPUT`, and Provided `inputType` is absent.
Start consumes only the genuine repository/branch/remote/sync-mode input;
selected invocation, participant and effect authority are host facts, not
caller echoes or an unused repository-policy-version certificate.

Normal advance owns managed fetch, preservation, integration, required checks,
conflict application and nonforce convergence. It returns assigned semantic
conflict/review work or Human questions when needed. Completion records the
business answer through CNCF's existing public work/Decision completion
binders, with actual codecs, ClosingPrograms and current-call readers. It
does not call internal `completeC`, run an AI execution platform, or accept
caller stage/argv hints as command authority. The actual conflict/review
Judgment admissions are internal to the owning route, not extra public stages.

Selected repository/file/command scope is checked at effects to avoid
wrong-repository mutation or unrelated-file overwrite. Actual Human/reviewer
evidence is consumed where it authorizes progression/effects. Common storage
owns its existing state/CAS/grant/atomic-write behavior; sm-workflow neither
duplicates those checks nor adds an unchanged-definition/history/postimage
certificate. Unused old BoundaryCaptured/RelationClassified/admitted-stage
declarations and obsolete review/Command DTOs are removed, not retained for
compatibility.

Normal convergence and preservation of owned content remain the functional
contract. Duplicate answers and races are user errors; unique-winner,
matching-retry-response, complete-history and intermediate-recovery guarantees
are not acceptance requirements. Avoid fatal file destruction and allow a
new execution from Start. Do not silently resume an unsupported old revision;
retain historical records without treating them as compatible current input.

C18 is not yet compiled or tested. Historical successful validations below
belong to their original inputs, not current Step/Phase acceptance. The selected
normal Operation specs will run after the connected migration and actual CNCF
public-binder dependency correction are available; no common-framework
guarantee suite or separate command/skill round trip is required here.

## Historical native convergence implementation and validation — nonnormative

Date: 2026-10-06. CML revision `repository-sync-native-convergence-v10`, validated1008.

Actual1008 passed346/346 tests in27 completed suites, zero failure/abort/skip.
All four new nonmerge groups and existing merge/conflict regressions passed.
The affected selection also covers common guard, shared document effects and
GoalPhase generated ABI/runtime catalog. Parent verified SBT0/wrapper0/released
sharedlock/current typed result/consumed permission. Full662 through1008 retains
all failure history and original9/counters3/3/frame. Production all-three
acceptance, separate-Workflow-JVM reopen and actual product SBT stay unfinished.
[Actual1008 log](/private/tmp/skill.cncf.d/a-a2bf7891-055f-48e8-aa14-279bd90012c8/63840-20261006T044733Z.log).

Earlier actual1007 compiled main/Test but failed host construction:136PASS/37FAIL,
18 completed and9 aborted suites. The selected binding's state vector omitted
the two declared nonmerge states. Parent corrected that vector without removing
the compatibility predicate and added direct generated-ABI binding coverage.
Four new spec setup/action markers are also clarified without behavior changes.
The correction was subsequently verified by1008 above. Full661 through1007 and original counters/frame
remain unchanged; SBT1/wrapper1/releasedlock/consumed permission are verified.
[Actual1007 log](/private/tmp/skill.cncf.d/a-182832ae-7ecc-46ab-a023-1267992a0824/60844-20261006T044307Z.log).
The earlier accepted-merge v9 was validated1006; practical all-three acceptance stays open.

Equal, local-ahead and fast-forward integrations now select an actual clean index
check and the explicit host validation policy. Canonical per-check intents/results
lead to `IntegrationValidationChecking -> IntegrationValidated`, not MergeValidated
or review acceptance. No semantic merge was introduced, so no merge reviewer or
extra commit is required. Required checks cannot be skipped. An explicit fixture
structural-only policy does not establish product SBT coverage. Failed/unknown
checks remain nonterminal and are never replayed. Retained validation selects its
genuine saved integration, actual revision and current policy before convergence.

Separately authorized nonforce push (only when the remote needs it), final fetch
and clean equal native tips use the same durable effect/closure boundaries below.
Four additional connected groups passed for all three nonmerge routes with required
checks and completed host reopen; actual failure/policy mismatch; four push/fetch
interruptions; and intervening edits/revoked authority/changed policy. They do not
prove normal installation, real product SBT or separate Workflow-JVM recovery.

Historical v9 actual1006 passed1,218/1,218 in142 completed suites across the three selected
Workflow families/common guard, zero failure/abort/skip. All four new connected
groups and eight interruption boundaries below passed. Parent verified actual
SBT0/wrapper0/sharedlockreleased, current typed result and consumed permission.
Full660 through1006 retains1005's328PASS/3FAIL: a Completed entry was refused by
the mechanical API's unchanged Active-only predicate. Parent separated saved
convergence preparation from native closure/readback without weakened admission
or assertions. Original nine/history/counters3/3/frame stay unchanged.
[Actual1006 log](/private/tmp/skill.cncf.d/a-aa05a5f1-0b6e-426e-aa6d-1b43e10e4e67/36887-20261006T041711Z.log).

The owning public `advanceRepositorySync` consumes only the actual committed
paired `submitNativeMergeReview` acceptance. That completion saves its result
without Git effects. A separately installed trusted host authority reader must
admit each current commit/push/final-fetch effect for the original selected
command and fixed runtime target. Start or an AI review answer grants none of
those effects. Normal production installation remains unfinished.

Each effect has a canonical native conditional intent before managed ProcessExec:
`ReviewAccepted -> NativeCommitPreparing -> NativeCommitObserved ->
NativePushPreparing -> NativePushObserved -> NativeFinalFetching -> Converged`.
The fixed zero-argument pending-merge commit has hooks, signing and editing
disabled and a host-selected author. Its actual clean two-parent commit must
have the reviewed index tree and ordered original local/remote parents. Push is
fixed to the selected endpoint/branch, nonforce, with the saved native commit
OID. Final fetch uses the existing nonforce fixed tracking ref. A changed remote,
local branch/root/tip/tree, unreviewed edit or revoked effect grant stops that
stage. Git effects and the canonical Workflow store are not one transaction;
there is no promise to undo a successful Git command after interruption.

Retained intents are not replayable. Reopen may establish an actually committed
merge, pushed remote tip or fetched tracking postimage and record the next state.
Without that native postimage the result remains indeterminate; no automatic
retry, reset, force push or caller-supplied success receipt is accepted. Terminal
requires clean equal local/tracking/advertised remote tips and counts zero/zero.
The actual convergence result is first saved as an Active mechanical preparation;
the separate native instance append/readback closes it as Completed with no
active progression or suspension. Mechanical transition admission is not
weakened to accept terminal entries. Reopen handles both the saved preparation
and its actual completed successor without Git replay.
`RepositorySyncNativeConvergenceResult` carries native tip/tree identities, not
control hashes. Repeated Terminal observes the retained result without commands;
it reports the historical completed operation, not a live no-change certificate.

Executable scenarios in `RepositorySyncManagedFetchSpec` cover clean diverged
and resolved-conflict accepted merge completion, same-process physical SQLite
host reopen, eight intent/posteffect/closure interruptions, authority/native-edit
refusal and separately restored push authority. These are unique target-owned
Git fixtures, not user Git writes, independent AI review acceptance or a separate
Workflow JVM. Required product SBT execution, review repair/
Human dispositions and normal three-profile installation remain open, as do
GoalPhase/SplitPhase remaining acceptance conditions. Original nine findings,
full history and the closed 3/3 repair frame remain unchanged.
