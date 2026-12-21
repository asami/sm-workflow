# sm-workflow repair candidates — 2026-12-14

Air owns the immediate P1-07 investigation below. The separate Cozy startup
entry records the work originally proposed as P36-01 and P36-02. Mac mini
owns the remaining configuration isolation work under
[Phase 22, P22-15 and P22-16](../../../phase/phase-22.md#session-and-task-configuration-isolation).
Neither Air task depends on completion of Phase 22.

## Toolchain Runner P1-07 — revise requirements with an outstanding ImplementStep

**Design conclusion** The existing GoalPhase proposal and independent Human
decision flow covers the outstanding-work case. Keep broader redesign on Mac
mini. [Air isolation verification and owner handoff](/Users/asami/backup/work.d/2026/12/14/sm-workflow/p107-plan-revision/p107-verification.md).

The user selected authenticated host Codex with pinned Docker tools for the
demo and deferred qualification of Codex inside Docker. The original P1-07
work is still outstanding in Session `cbefdf1e04ff3105f75d015f7ed53dc2`,
revision 152, continuation `ordered-implementation:151`. Preserve P1-08
and all accepted work, validation obligations and history.

### Observed failure

- Commit `c06604e8` addressed document write scope during reconstruction.
  [Reconstruction](../../../spec/goal-phase-development-reconstruction.md)
  still recollects pending work first. Earlier scope failures alone do not
  explain the current stop.
- Remaining Plan adoption returned 409 because there was no unanswered
  Human question or held Phase repair. The delegated Codex route was
  prepared. The executor had not started.
- A caller-authored `decision-needed` proposal lacked execution evidence.
  Submit returned 500 with `execution observation is outside the retained
  logical candidate chain`. No decision was issued. The independent
  synthetic host probe cannot supply the issued worker's evidence.

### Minimum recovery and acceptance

1. Reproduce the same state offline with an issued, unstarted delegated
   ImplementStep. Trace the selected caller, worker return, evidence
   projection, Submit and Advance. Verify whether the assigned worker can
   return a requirement conflict without performing the superseded work.
2. If supported, document and use that route. Otherwise fix the smallest
   failing boundary. If a user change cannot be raised before execution,
   provide a separately authenticated change request bound to the current
   Session, revision and outstanding work. Keep worker evidence mandatory
   for worker results. Never invent execution or convert a proposal into consent.
3. Demonstrate one pending Human decision, explicit adoption and one resumed
   P1-07 under the revised Plan in the same Session. Verify rejection keeps
   the original Plan, stale or duplicate requests cannot issue duplicate
   work, and missing worker evidence cannot advance the Session.
4. Hand the verified procedure and any required qualified CAR to Toolchain
   Runner development. That owner resumes the live Session after checking
   its current revision. No new Start, direct datastore edits or external
   probe submission as part of this repair.

### Chosen recovery path

The still-unstarted assignment can be given to its captured delegated worker
for a proposal-only evaluation of the changed requirement. Its legitimate
result is `decision-needed` with a complete bounded `planRevision` and actual
execution evidence from that assignment. The caller projects and submits the
result, then ordinary Advance issues the independent Human decision. The
proposal creates no authority to perform the superseded implementation or to
adopt new requirements. A confirmed Human choice applies to the saved question
and its exact proposal. Adoption can refresh Phase and Step designs before the
same Step is issued under the revised Plan. Rejection retains the original Plan.

This route keeps the existing attribution guard. The missing-evidence failure
occurred at the worker result boundary. Remaining Plan adoption expects an
eligible Human frontier and does not create one from a caller-authored result.
The isolation check covered both decisions, stale-answer refusal and stable
work identity on repeated Advance. It used fixture-owned observations at the
equivalent delegated frontier. The packaged runtime already supports this
path, so the owner can continue with the qualified CAR after confirming the
live frontier and its actual evidence.

## Expired workspace bindings block Cozy Phase 97 startup

**Status** Verified locally on Air (2026-12-14, Asia/Tokyo). All 82 CNCF
tests passed. The isolated V7 fixture reached Start, first ImplementStep
issuance and retained work readback with the earlier Session preserved.
Cozy passed preparation and then encountered a separate clean-worktree
requirement at Start. Shared deployment is unconfirmed.

Cozy Phase 97 failed during Start preparation with HTTP 400,
`workspace.execution.root`, expected `unchanged admitted directory`,
actual `unavailable`. No new Session had started. The effective project
configuration registered 34 workspaces and still referenced the Phase 92
store. Five workspace directories were gone. A prior store reference alone
does not establish data loss.

The [November host configuration discussion](../11/2026-11-22-session-checkout-and-lint-policy.md)
describes a manual rollback after synchronization. The Cozy Phase 97 case
illustrates why this is unsuitable for routine operation. The project file
still matched a November 21 Phase 93 snapshot containing two temporary sync
roots and three temporary SmartDox return locations. The historical snapshots
show accumulation. They do not establish which executable wrote the live file
or that every operation performs a restore.

A backup cannot prevent another Session from reading temporary permissions.
Restoring a stale copy can discard unrelated changes made during execution.
Removing all missing directories from a plan is also unsafe because a required
workspace may be missing or replaced. The workflow should resolve only the
bindings belonging to the current operation, preserve durable authority and
validate the selected workspace identity before use.

### Reproduce and locate the failure

Use a synthetic checkout with a valid project root, inherited Home defaults,
an earlier Phase datastore, two retired RepositorySync roots (candidate
parent and alias) and three retired delegated artifact return roots.
Compare preparation with and without these five registrations. Trace the
installed caller, host assembly and CNCF workspace admission to identify
where unrelated roots become mandatory. Distinguish confirmed configuration
writers from readers. Historical attribution can continue independently.

### Proposed startup fix

Resolve an operation-specific view before CNCF binds workspace directories.
If the failure precedes workflow initialization, make the change at host
assembly. Use retained ownership and lifecycle evidence to isolate retired
workflow registrations and their dependent grants, programs, aliases and
capture references. A missing path, temporary prefix or naming convention
alone cannot prove retirement.

Keep validation of selected roots intact. Reject missing required bindings,
ambiguous ownership and any expansion of authority with a diagnostic that
identifies the affected operation. Preserve durable settings, inherited
defaults, historical store associations and evidence. Never recreate
expired directories or write, back up or restore Home or project settings
as part of startup. No Cozy-specific edits or user cleanup should be needed.

### Verification before handing back to Cozy

Use the packaged CLI on the fixture with read-only configuration. Confirm
preparation, Start and first work issuance in the same new Session. Verify
the intended datastore, previous Session readback and unchanged settings.
Exercise missing selected roots, ambiguous ownership and invalid grants as
negative cases. Provide Cozy development with the verified artifact identity,
invocation and results before retrying Phase 97.

[Phase 22](../../../phase/phase-22.md#session-and-task-configuration-isolation)
retains P22-15 for preventing persistent writes across workflows and P22-16
for extended qualification. Neither is a prerequisite for this bug fix.

## FixCheck latency during RepositorySync on Air

**Design conclusion** Reuse converted synthetics within one rule evaluation
of one document. Keep the timed-out sync candidate available for continuation.

### Observed behavior

The merge of Air `a339773b` and upstream `c1947f07` compiled successfully.
At 12:21 JST the log had shown `Running scalafix on 4 Scala sources` for
over 20 minutes. The SBT process was using roughly one CPU core. Two JVM
samples showed the same busy worker in `SafetySemantic._invocation` at
line 78. One captured SemanticDB synthetic conversion and symbol loading.
The other traced the call through `SafetyEquality.operation` to
`NoIncompatibleEquality.fix`. This is a performance lead. Neither a
deadlock nor an infinite loop has been established.

### Investigation and repair

1. Retain the final sync outcome and elapsed time. Reproduce the selected
   main sources on the merged revision with the same rules and classpath:
   `GoalPhaseStrategy`, `GoalPhaseStepStrategy`, `GoalPhaseOrderedProgression`
   and `GoalPhaseNativeWorkContinuation`. Separate compilation, SemanticDB
   preparation and rule execution. Record cold and repeated timings.
2. Measure synthetic traversals and symbol resolution per invocation.
   Check whether repeated scans of `doc.synthetics` dominate. If confirmed,
   reuse document-local analysis or index candidates by source position.
   Preserve lookup order and enclosing-range matches. Never reuse semantic
   data across documents or revisions. Keep all checks enabled.
3. Compare the same selected FixCheck before and after on Air. Record
   timings, fixture size, rule diagnostics and remaining costs here.

### Regression and acceptance

- Add a deterministic scaling test with many calls and unrelated synthetics.
  Increase both dimensions and assert a bounded traversal count or equivalent
  work metric that fails on the original implementation. Keep elapsed time
  as supporting evidence across comparable runs.
- Cover compatible and incompatible equality, membership, inferred factory
  calls, unresolved symbols and two distinct documents with overlapping
  positions. Preserve diagnostic identities, locations and messages.
- Run the focused rule tests and selected FixCheck to completion. Confirm
  reduced work and elapsed time without weakening checks or skipping files.

### Selected implementation and qualification

The retained samples identified repeated SemanticDB conversion during
invocation lookup. The rule now converts once for its document and indexes
enclosing original source ranges. Candidate selection retains original
synthetic order, full tree traversal and existing symbol and fallback rules.
The document-local lifetime prevents position reuse across documents.

The isolated candidate completed the four captured main-source lint inputs
in about eight seconds with the same observed diagnostics as the reference
lookup. The original RepositorySync validation timed out, so the pending
merge remains the synchronization boundary. [Verification and performance comparison](/Users/asami/backup/work.d/2026/12/14/sm-workflow/fixcheck-performance/fixcheck-verification.md).

### Qualifying a corrected merge candidate

Typed String and collection expressions give the analyzer the information it
needs to distinguish the original equality and key types. Optional-value
normalization preserves the former rejection of absent input, and direct
pattern matching removes the unsafe prior-state lookup. This preserves the
comparison rules, checks and retained design behavior.

The timeout continuation authenticates the original pending merge. A change
to the rule sources or the validated application source needs a fresh
candidate in the same Session, with the timeout and previous checks retained
as history. [Candidate qualification and exact continuation boundary](/Users/asami/backup/work.d/2026/12/14/sm-workflow/repository-sync-lint-qualification/qualification.md).

## Cozy P97-01 — review preparation and exact TestOnly coverage

The provider owns evidence of whether it sent a request. A generic dispatch
can fail during route preparation and return without ever invoking a provider.
Retaining that distinction lets the Workflow use an already admitted
independent alternate. An attempt with uncertain effects stays unresolved.
Diagnostic route logs can explain where processing stopped, while the recorded
producer outcome determines which recovery the Workflow may perform.

A successful check describes the selected program and the suites observed
in its report. The Step's later review can require a particular suite that the
original fixed TestOnly program omitted. Carry the original receipts forward and
select a registered program for the additional suite on the retained candidate.
Require positive evidence for that suite before issuing the next review. This
avoids rerunning Compile or interpreting a different suite's success as coverage.

[Provider result handling](../../../spec/native-host-execution.md#phase-and-step-design-caller)
and [focused review follow-up](../../../spec/goal-phase-precommit-step-review.md#incomplete-independent-review)
describe the operating contracts.
