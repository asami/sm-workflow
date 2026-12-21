# GoalPhase ordered progression

## Plan checks in Phase and Step design

The selected Plan supplies the registered Step checks and Phase closure checks.
Phase design returns scope, dependencies, condition coverage and design
guidance. Its `validationNotes` and `closureNotes` describe the existing
checks. Step design can provide similar guidance in `testNotes`. The native
adoption operation sets `validation`, `closureChecks` and `testTargets` from
the Plan. The executable check inventory comes from the selected Plan even
when an older caller returns values in those fields.

A caller report distinguishes an unconfirmed terminal result, an observed
attribution mismatch, and a completed, attributable result with an invalid
design. Invalid designs identify the offending field or Step. A completed
invalid design may be followed by a new native design intent under the same
Session when the retained caller capture establishes completion and
attribution. Unconfirmed execution and attribution mismatch hold the pending
frontier.

Ordinary Advance can reassess the earlier combined refusal using its retained
claim-bound caller capture. An adopted result uses the registered Plan checks
and continues through the ordinary Step strategy and implementation issuance.
The prior receipt, the exact reported bytes, and the Session history stay
available. The reassessment performs no provider call. An unmatched or
unconfirmed result leaves the original hold in place.

## Current C18 ordered Phase contract — 2026-10-12

This section and the linked [normal host contract](normal-three-workflow-host.md)
govern current behavior. The execution revision is
`goal-phase-minimal-operation-v5`. Exactly four normal public Operations are
`startGoalPhase`, `advanceGoalPhase`, `submitGoalPhaseWorkResult` and
`submitGoalPhaseOrderedDecision`. Start/results require JSON string `arg1`;
advance normally needs none, with only a genuinely necessary session/instance
selector when context is ambiguous. There is no old Command `INPUT` carrier
or Provided `inputType`. Start takes phaseIdentity/repositoryIdentity; the
owning host resolves actual selected plan, participant and allocation.

The current composite retains phase and orderedDecision roles, with thirteen
real configurations. Pending is phase.Idle; whole closure is PhaseClosed.
The old Step-close and closure-Human constituents/lifecycles/public operations,
exclusive receipt/artifact/Command families and dedicated ABI copies are removed
without a compatibility reader. A Step terminal is never whole-Phase completion.

Normal advance issues implementation, inspects the owned candidate, performs
selected managed checks, requests independent Step review, handles assigned
repair/Human direction and commits the accepted Step. After all Steps it
performs whole-Phase inspection/checks/review and calls the installed
RepositorySync Operations for observed repository convergence before closing.
The AI returns only its requested business outcome/summary/findings or Human
choice/rationale, not a stage, command, saved Plan or execution-control echo.
ResumeAssignedWork, Defer and Cancel do not replace the original Plan or refund
its repair allowance.

Five genuine Required capabilities cover implementation, repair, ordered Step
review, whole-Phase review and ordered Human work. ReviewOrderedStep is the
semantic Judgment with accept/repair/decision-needed alternatives.
AdmitOrderedStepReview represents the EXISTING native result admission through
internal GoalPhaseSemanticAdmissionService, not a new public verifier or
additional runtime check.

Work/Human result submission binds through CNCF's existing public work/Decision
completion Operations with actual business codecs, ClosingPrograms and issued
work/question readers. CNCF invokes its internal `completeC`; sm-workflow does
not. The actual participant/target/effect scope and independent Human/reviewer
evidence are consumed by their owning boundaries. Common state/CAS/grants/
atomic writes are not copied into another gate. No source-line, origin,
whole-declaration/history equality or unchanged-input certificate is required.

Duplicate or competing answers are user errors, not a unique-winner, exact
replay-response or complete-history guarantee. Intermediate restoration and
acknowledgement-loss recovery are not current acceptance requirements. Avoid
fatal file destruction and allow a NEW Start from the initial boundary;
unsupported old executions keep historical records without silent migration.
Direct public Operation executable specs cover normal behavior; command/skill
wiring belongs to Phase 6 and does not require another CLI round trip here.

C18 implementation/fixture migration is in progress and uncompiled/untested.
The actual corrected CNCF public-binder dependency is required for its connected
validation. Earlier counts below do not establish current Step/Phase acceptance;
connected independent reviews and owned commits/final release remain open.

## Current P61-COMMAND-B failed-check repair route — 2026-10-17

The authored normal Step route now distinguishes a known terminated typed check
failure from an unknown effect. A nonempty ordered receipt prefix must match
the selected identities and Compile, Test or TestOnly kinds. Every receipt must
have valid typed facts; every prefix receipt before the final one must pass the
product gate. Only a final `exited` receipt with actual nonzero exit and matching
typed `failed` outcome can select `repair-required`, and only at Step Validation
with a remaining lifetime repair allowance. No following check runs after the
first negative receipt. Whole-Phase failure, legacy facts, timeout, incomplete
or unverified tests and unknown intents do not assign repair. Saved `failed`
outcomes remain Decision without promotion or replay.

The owning validation adapter uses one outcome transition for new results,
retained admission and contiguous-history reconstruction. A qualified failure
consumes one allowance and generation and clears candidate/check/review/closure
acceptance before assigning RepairStep. The original Plan, base, closed Steps
and lifetime count remain intact. Independent-review repair retains its own
separate source and meaning.

Repair work carries exactly one source: retained independent review or optional
`checkFailure`. The latter contains actual changed paths, diff and complete
native validation context, including failed candidate, selected kinds and raw
typed receipts. It carries no host review context. The existing Request schema
keeps absent `checkFailure` omitted; explicit null or malformed new context is
rejected. Reconstruction compares issued context with its actual retained
candidate/validation predecessor, never current source files or AI-supplied
receipts. Pending assignments retain their captured input.

The repair provider returns only semantic completion or an explicit decision,
with the existing bounded result and acceptance-report obligations. Completion
returns to fresh native candidate inspection, selected checks and independent
review; Submit executes no commands. CNCF continues to own execution permission,
argv, cwd, lifecycle and typed result interpretation.

Parent qualified B focused pure scenarios (2 suites/47 tests), B2 managed public
Operations (1 suite/1 test) and B3 normal CLI (2 suites/3 tests). B4 preparation
plus the accumulator passed 3 suites/4 tests; genuine selected medium semantic
repair then passed the actual normal consumer (1 suite/1 test), through failed
Test, repair and fresh Test to pending independent Review. See the current
[SBT repair qualification](normal-typed-sbt-validation.md#p61-command-b-selected-failed-check-repair-pure-managed-runtime-and-b3b4-cli-qualification).
B5 preparation passed 2 suites/2 tests; a genuine selected medium conflict
provider supplied a proposal, then the normal consumer passed 1 suite/1 test
through runtime materialization, typed Git stage, structural checks and fresh
Test to pending independent merge Review. See the current
[Git conflict qualification](normal-typed-git-workflow.md#p61-command-b5--qualified-provider-conflict-continuation).
All qualifying SBT/wrapper exits were 0 and the shared development lock was
released. Requested provider configuration and parent-observed completion are
distinct evidence, without runtime/model attestation; semantic providers ran no
SBT, Git or process commands.

A-2 and A2-RUNTIME-1 retain their own focused consumer/codec and normal
Compile/source-generation scope. COMMAND is connected and focused validated;
its protected independent Step review and local acceptance commit remain pending.
Installed-host acceptance, real review/CAM Admission/local commit and whole-Phase
acceptance remain unfinished. No actual CommitPending, Push, final-fetch or
convergence acceptance or new remote authority is established. These results
do not close P6-EX02, COMMAND, the Step or the Phase.

## Historical chronology — nonnormative

All following dated candidates, requirements and results describe their original
inputs and cutoffs. They are retained as history, not current compatibility,
source/provenance comparison, replay, intermediate-recovery or extra acceptance
obligations. Their wording does not override the current contract above.

## C10 legacy route retirement — 44 focused tests PASS

The normal factory uses ThreeWorkflowHostParameters and the native three-service
assembly. The unused GoalPhaseLauncherAssembly/managed Goal review, repair,
registration, artifact and full-question Human graph and its dedicated fixtures
are removed. Required test-only composition uses the existing common factory,
not a compatibility adapter. Current normal Operation/ordered Human behavior
remains on the [normal host contract](normal-three-workflow-host.md).
The dated launcher/fixture observations below describe historical inputs and
outcomes, not a currently supported entry or restoration/replay guarantee.
No historical result is rewritten or promoted to current acceptance. Fresh C10
registered request01 passed 44 tests in seven suites, SBT/wrapper zero and shared
lock released; the parent admitted the current typed result and consumed permission.
This bounded result is not full acceptance; remaining Phase 5.2 migration/review/release
obligations stay open.

### C8 focused validation — 57 PASS

Fresh registered request01 completed eight suites,57 tests succeeded, zero
failures/aborts/canceled/ignored/pending; SBT/wrapper exit0 and shared lock
released. Parent admitted the current typed result and consumed permission.
Actual current codec/semantic consumers and the existing normal Goal/Repository/
Direct Operation programs passed. No product input changed during execution;
only documentation/evidence was updated after terminal completion.
[Terminal evidence](../../.codex-workflow/phases/PHASE-5.2/result-consumers-validation-01-terminal.md).
This supersedes the authored UNVERIFIED status above only for bounded C8
validation, not connected Step/full Phase acceptance. Remaining migration,
independent review, owned commits and final release/closure remain mandatory.

## Current Phase 5.2 precedence — 2026-10-11

Normal direct Operations, not the historical native CLI/Receiver fixture, own
current acceptance. C6's47 passing focused/normal examples include two complete
ordered Phase programs with actual installed RepositorySync child convergence;
the separate old native example failed before child Start and the overall
invocation failed. Raw evidence/history/consumed permission remain unchanged.
C7 retires GoalPhaseNativeRunSpec and moves its required classification meaning
into those existing normal programs. No compatibility route, replay/duplicate/
lost-ack/intermediate-restoration guarantee or extra scenario is added.
Current codecs and sole permission-owner contract are specified in
[native retention](goal-phase-native-retention-applicability.md) and
[WorkClassification](goal-phase-work-classification.md). C7 passes all52 tests
in seven suites through fresh request01; typed result/consumed permission admitted,
SBT/wrapper0 and lock released. [Terminal evidence](../../.codex-workflow/phases/PHASE-5.2/goal-native-contract-validation-01-terminal.md).
Complete Phase migration/review/release stays
OPEN. All dated results and stronger old claims below are historical, not
current acceptance conditions.

### C8 actual result consumption — authored, UNVERIFIED

Owning completion uses the actual issued WorkOrder business input and controller,
not a regenerated assignment certificate. Review uses the controller's actual
candidate/check references and the new semantic disposition/findings; it no
longer compares copied Request targets. Ordered Human completion consumes the
actual saved question without regenerated-question or work/result-copy checks.
Existing normal two-Step programs submit minimal business answers with inert
diagnostics and continue through real review, commit and installed child closure.
Their C8 eight-suite validation is pending. No replay/restoration guarantee,
new acceptance condition or bounded-slice completion is introduced.

## Historical result —1036 Human acknowledgement-loss recovery verified

Fresh1036 passed260/260 tests in31 completed GoalPhase/common-guard suites,
zero failures/aborts/canceled/ignored/pending. Normal compilation dependencies
passed. Parent admitted the complete current typed result, consumed permission,
actual SBT0/wrapper0/released shared lock and readable original log/summary.
[Original1036 log](/private/tmp/skill.cncf.d/a-326bdd47-09e2-4f99-8372-3e55d4c6e1d5/94515-20261006T113529Z.log).
Validation: `.codex-workflow/phases/PHASE-2/three-workflow-command-1036-validation.json`.

Both new connected acknowledgement-loss groups passed. A saved genuine Human
question survives failed publication acknowledgement and physical pool reopen
without reissue or conflict capture. ProvideResolution/Defer/Cancel answers
survive failed post-commit response; an empty independent fixture Human channel
can observe the same answer without another verifier grant or acknowledgement.
Replacement rationale is refused and the adjacent native successor is retained.
Only later owning advance materializes the resolution (capture0/observe2/apply1),
validates, independently fixture-reviews and converges; repeated Terminal has no
duplicate check/commit/push. Defer/Cancel retain stable child WAIT without files,
abort or Goal closure. The argument-specific correction changes no product/CML
contract or no-replay expectation.1035's259PASS/1FAIL remains unchanged history.

Registered cncf_command_runner configured gpt-6-luna/medium,
registered-custom-role, `/root/sbt_receipt_c3de415ef81e4f1bb9a1`; session26436
terminal0 recorded a result, not itself SBT success. The parent admitted actual
serial/permission evidence. Native originating-message absence was honestly
admitted by standing authorization, not claimed delivered. Full690 through1036
preserves every prior result and consumed request; no old intake/runner replay.

Same full Goal ACTIVE; original9/all bases/history/R5/A7/null/limit3/closed
consumed3 untouched. No reset/new repair frame/partial Step/Phase/Goal acceptance.
This is fixture Human/review ingress and physical shared SQLite pool reopen,
not production independent evidence or separate Workflow JVM recovery.
Production/shared factory/other-family inputs stayed unchanged during this slice.
Standard all-three installation, real managed product SBT, necessary separate
Workflow JVM recovery, remaining Human/review-direction work, integrated readonly
acceptance/help/docs/release and every original full Goal requirement remain open.

Next integration basis: actual impl/ComponentFactory still selects
GoalPhaseLauncherAssembly.factory, which binds the older Goal managed service
with unavailableCommit; its normal factory does not yet install the native
ordered GoalPhase service or native RepositorySync child profile. This is an
observed unfinished public-entry requirement, not an accepted standard assembly.
Continue the planned normal three-profile/shared Subsystem-pool integration and
managed product validation, retaining current native recovery/consent contracts.

## Previous result —1035 failure retained; argument-specific effect counts awaited1036

Actual1035 compiled and ran260 tests in31 completed suites:259 passed/1 failed,
zero abort/cancel/ignore/pending. Parent admitted actual current typed failure,
consumed permission and SBT1/wrapper1/released shared lock; full689 through1035
retains every prior outcome. [Original log](/private/tmp/skill.cncf.d/a-196ed39e-bf07-436c-9619-916a1e61df90/68196-20261006T112402Z.log).
Validation: `.codex-workflow/phases/PHASE-2/three-workflow-command-1035-validation.json`.

Native Human issue acknowledgement-loss recovery passed. The completion group
reached successful ProvideResolution convergence but failed at its aggregate
conflict-file program count (3 versus1, GoalPhaseNativeRunSpec:1697). One actual
capability serves capture/observe/apply; materialization observes twice then
applies once. Parent corrects test accounting by actual resolved request argv:
capture0/observe2/apply1. Consent, acknowledgement, revision, retained-answer,
replacement refusal, check/commit/push and complete-Phase assertions stay intact.
Defer/Cancel iterations were not reached after this assertion, so1035 does not
verify them. No production/CML change or weakened no-replay contract.

Fresh1036 repeats the complete GoalPhase/common-guard family and normal compile
dependencies, not just the failed case. Candidate correction is unverified.
Registered1035 runner: gpt-6-luna/medium, registered-custom-role,
`/root/sbt_receipt_3bb6b76cc9754115a612`; session1801 exit0 recorded a result,
not SBT success. Actual origin absence was admitted by standing authorization.
Original9/all bases/history/R5/A7/null/limit3/closed consumed3/same ACTIVE full
Goal remain unchanged. No new repair frame, reset, replay or partial acceptance.
Fixture Human/review ingress and physical pool reopen do not establish normal
production evidence or separate Workflow JVM recovery. Product SBT, standard
all-three assembly, integrated readonly acceptance/help/docs/release and all
original full Goal requirements remain open.

## Previous candidate —Human acknowledgement-loss recovery spec; awaited1035

Parent changes only GoalPhaseNativeRunSpec: two connected GWT groups and a count
of actual independent fixture Human-verifier calls. Genuine native issue loses
its acknowledgement; same-call observation and physical shared SQLite pool reopen
must retain the exact original question without reissue/Plan/new grant/effects.
ProvideResolution/Defer/Cancel completion loses its post-commit response. Reopen
with no Human evidence enrollment must observe the identical saved answer without
another verifier grant or acknowledgement, reject replacement rationale and retain
the adjacent native successor. Only later owning advance can materialize/check/
independently review/converge resolution; Defer/Cancel retain stable child WAIT.

New spec is uncompiled/unverified.1034 actual PASS258/31/full688 remains evidence
for prior inputs, not these additions. Product/CML/other families are unchanged;
fresh1035 covers complete affected GoalPhase/common-guard family and normal
compile dependencies. Fixture enrollment is not production Human/review evidence;
physical pool reopen is not separate Workflow JVM proof. Source/spec/docs freeze
during registered-runner SBT through the shared lock/normal caches/scoped route.
Original9/all bases/history/R5/A7/null/limit3/closed consumed3/same ACTIVE full Goal
unchanged. No reset/new frame/replay/partial acceptance. All full Goal obligations,
ordinary all-three production/product SBT/separate JVM/integrated review/help/docs/
release remain open.

## Current result —1034 complete affected GoalPhase/common-guard PASS

Fresh1034 passed258/258 tests in31 completed suites with zero failures, aborts,
canceled, ignored or pending. Normal main/Test compilation dependencies passed.
The previously aborted runtime-parameters suite and all17 prior failed cases are
covered by this selection. Parent admitted the complete current typed result,
consumed permission, actual SBT0/wrapper0/released shared lock and readable
original log/summary, saved at
`.codex-workflow/phases/PHASE-2/three-workflow-command-1034-validation.json`.
[Original1034 log](/private/tmp/skill.cncf.d/a-94f6b63f-8c08-4a74-939a-e369171e44c8/41907-20261006T110445Z.log).

Two Goal fixture projections now retain actual generated source positions
without changing their semantic fields or dropping provenance checks. The common
guard retains the full exact transition table, the three native Human edges and
refusals for raw Human choices/deferred convergence. Both genuine child Human
resolution and Defer/Cancel connected GWT groups passed again. Human completion
alone executes no file/Git effect; later owning advance runs materialization,
validation, independent fixture review and authorized actual child convergence.
Fixture enrollment is not production Human-channel or independent acceptance.

1034 changes only test resources/guard expectations; product/CML and other-family
inputs are unchanged after1033. Actual1033 passed other-family cases remain
regression evidence, not overall1033 PASS or a new all-three full PASS. Its17
failures/1 aborted suite and1032 generation failure remain intact in full688
through1034. No omitted test, standalone compile, old request or runner replay.

Registered cncf_command_runner configured gpt-6-luna/medium,
registered-custom-role, `/root/sbt_receipt_8252885859bf49bfbce6`. Session31334
terminal0 recorded a result; the parent's serial/permission checks establish
validation, not that helper status alone. Actual originating-message absence
was admitted by standing authorization without claiming delivered native text.

Same full Goal ACTIVE. Original9/all bases/history/R5/A7/null/limit3/closed
consumed3 unchanged; no reset/new frame/partial Step/Phase/Goal acceptance.
No SBT is live after verified termination. Next connected proof is interruption
after Human issue/completion and recovery from actual native retained state,
without a fresh consent grant or repeated effects. Human review-direction,
ordinary shared all-three production assembly/product SBT, necessary separate
Workflow JVM recovery, integrated readonly acceptance/help/docs/release and
every original full Goal obligation remain open.

## Current result —1033 compiled/all-three failure retained; corrected fixtures await1034

Actual1033 generated158 Scala sources, compiled22+8 main and5 Test sources,
then ran1263 tests:1246 passed/17 failed,144 suites completed/1 aborted, no
canceled/ignored/pending. Parent admitted complete current typed failure,
consumed permission, SBT1/wrapper1/released shared lock and actual log/summary:
`.codex-workflow/phases/PHASE-2/three-workflow-command-1033-validation.json`.
[Original1033 log](/private/tmp/skill.cncf.d/a-ad9e6c4d-41f9-4433-89e5-f0cef026771d/97396-20261006T103341Z.log).
All new connected Human resolution/Defer/Cancel GWT cases passed, but this is
neither overall PASS nor production Human-channel/independent acceptance.

Sixteen GoalPhase failures and its runtime-parameters suite abort use stale
Goal fixture source positions. Selected actual Workflow/producer output differs
only by31 source lines; semantic fields match. Parent updates those two fixtures
without dropping provenance validation. One common-guard failure uses the old
exact table without the three new Human edges; parent adds those edges plus
refusals for raw choice events and deferred convergence. No product/CML or
other-family source changes after1033. Fresh1034 covers the complete GoalPhase
family/common guard, previously aborted suite and normal compile dependencies.
Passed unchanged other-family regressions remain evidence, not overall1033 PASS.
Candidate expectation corrections are unverified until1034 completes.

Registered1033 runner configured gpt-6-luna/medium, registered-custom-role,
`/root/sbt_receipt_c624195cb98347f6ad83`; session44372 terminal0 recorded a
result, not SBT success. Native originating-message absence was honestly admitted
by standing authorization. Full687 through1033 and every prior outcome retained.
Original9/all bases/history/R5/A7/null/limit3/closed consumed3/same ACTIVE full
Goal unchanged. No reset/new frame/replay/partial acceptance. All full Goal
obligations and integrated readonly acceptance/help/docs/release remain open.

## Current result —1032 generation failure; corrected candidate awaits1033

Actual1032 terminated SBT1/wrapper1 with the shared lock released during CML
generation: the new PresentRepositoryConflictDecision Action KIND DECISION is
not accepted by Cozy. Scala compilation and tests did not start. Parent changes
only this Action and its generated ABI expectations to OPERATION, matching the
existing Human Actions; the genuine native Decision and independent Human
admission contract remain unchanged. No generated-file verification is bypassed.
Failure, actual typed result/consumed permission and full686 through1032 are
retained. Fresh1033 selects all three Workflow families/common guard with normal
generation/main/Test compile. Candidate remains uncompiled/unverified.

Original9/all bases/history/R5/A7/null/limit3/closed consumed3/same ACTIVE full
Goal remain unchanged. No reset/new frame/replay/partial acceptance. Parent
implements; registered runner tests through shared serialization. All remaining
full Phase/Goal obligations, integrated readonly acceptance/help/docs/release
remain open.

Current unverified candidate connects actual child Human conflict Decision and
independently verified answer completion to later materialization/review/
convergence. Fresh1032 validates all three families/common guard with normal
generation/compile; no partial acceptance. Original9/history/closed3/3/full685/
same ACTIVE full Goal unchanged. Review-Human/normal assembly/product SBT/
separate JVM/integrated acceptance remain open. See [contract](repository-sync-human-conflict.md).

Current1031 passed256/256 GoalPhase/common-guard tests in31 suites, zero
failures/aborts/canceled/ignored/pending. Actual typed result/consumed permission/
SBT0/wrapper0/released lock/full685 admitted. Connected diverged/conflicted child
Operations, retained review reopen and Human-required WAIT passed. Actual Human
answers/ordinary production assembly/product SBT/separate JVM/integrated acceptance
remain open. Original9/history/closed3/3/same ACTIVE full Goal unchanged.
See [result](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

Current candidate adds connected diverged/conflicted child completion, retained
review reopen and Human-required WAIT specs; uncompiled/unverified, awaits fresh
1031 complete GoalPhase/common-guard validation. Production/other families are
unchanged. Original9/history/closed3/3/full684/same ACTIVE full Goal unchanged.
No Human-answer ingress, integrated acceptance or Phase completion is claimed.
See [candidate](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

Current1030 passed253/253 tests in31 GoalPhase/common-guard suites, zero
failures/aborts/skips; actual terminal/current result/consumed permission admitted.
The installed child Operations, genuine converged result, Active closed-result
preparation -> one native Completed append/readback and four interruption points
passed. Full684 preserves1029 failure; original9/history/closed3/3/same ACTIVE
full Goal unchanged. Linked conflict/Human/normal installation/separate JVM/
independent acceptance remain required; no Phase acceptance is inferred.
See [result](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

Current1029 ran1263 tests/145 suites:1261 passed,2 new Goal closure cases failed.
Actual terminal failure/full683 retained; Active-only mechanical storage cannot
append Completed. Corrected candidate saves Active phase.Closed/result, then
conditionally appends native Completed and reads back. Additional completion
acknowledgement recovery awaits fresh1030 complete Goal family/common guard.
Original9/history/closed3/3/same ACTIVE full Goal unchanged, no Phase acceptance.
See [failure and correction](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

Current candidate connects actual installed RepositorySync child Operations to
PhaseClosing with separately selected authority, canonical intent/result and
native convergence/ancestry checks. Shared factory/program changes and four
connected groups await fresh1029 all-three/common-guard validation. Not compiled
or accepted yet; original9/history/closed3/3/full682/same ACTIVE Goal unchanged.
See [candidate](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

Current1028 passed249/249 tests in31 GoalPhase/common-guard suites, zero
failure/abort/skip; actual terminal/current result/consumed permission admitted.
Whole original diff/separate Phase checks/assigned ReviewWholePhase/reopen and
interruption/refusal groups passed. PhaseClosing remains nonterminal pending
actual authorized RepositorySync closure, not a copied receipt or Step Terminal.
Full682 retains1027 failure; original9/history/closed3/3/same ACTIVE Goal unchanged.
Product installation/separate JVM/integrated acceptance are not established.
See [current result](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

Current1027 failed main compilation before tests; two initial for-enumerators
are corrected and the complete GoalPhase/common guard awaits fresh1028. Actual
terminal failure/full681 remain history; original9/closed3/3/same ACTIVE Goal
are unchanged. See [actual evidence](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

## Current candidate — native whole-Phase inspection/check/review

After all actual Step commits, whole-Phase inspection uses the original Git
base and complete committed chain, without staging the clean candidate. A
separate phaseValidationPolicy selects Plan.phaseChecks; Step receipts cannot
replace Phase checks. Passed checks issue ReviewWholePhase via its declared
Required Operation and paired semantic completion. Accepted review waits at
PhaseClosing for actual authorized repository closure. Repair/Human dispositions
remain at Decision without reopening committed Steps or refunding allowance.
Four connected groups await fresh1027 with the complete GoalPhase/common guard.
Original9/history/closed3/3/full680/same ACTIVE Goal remain unchanged; no Phase
or Goal acceptance. See [current candidate](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

## Next Step design after planning commits

Step design uses the accepted predecessor commit and the retained candidate
that was checked and closed. When a predecessor was closed on a descendant
parent, the next Step can use it if the retained lineage matches actual Git.
Each intervening commit must add or modify regular Phase planning documents
outside that predecessor's Step scope. A commit with such a planning change
may also add regular Markdown entries under
`docs/journal/YYYY/MM/YYYY-MM-DD-topic.md` outside that scope. Journal-only
commits and changes to existing journal entries remain outside this route.
The selected Plan and
accepted review or admission remain bound to their original records. A
different candidate tree, crossed parent, or intervening code change
prevents Step design from being issued. Once a design is issued, its claim and
result use the retained strategy and predecessor records.

## Current result —1026 native ordered commits and all-three regressions PASS

Fresh1026 passed1255/1255 tests in145 suites, zero failure/abort/skip, with
actual SBT0/wrapper0/released lock/current result/consumed permission admitted.
Original9/history/closed3/3/full680/same ACTIVE Goal remain unchanged. Native
two-Step commits, S2 repair/current-tip checks/review and unreplayed interrupted
effects are verified; all Step commits still end at nonterminal PhaseInspection.
Whole-Phase validation/ReviewWholePhase/repository closure, product installation
and separate Workflow JVM/independent acceptance remain required, not proven.
See [actual evidence and next connection](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

## Previous candidate — authorized native Step commits and ordered continuation

The parent connects actual accepted review to a separately host-authorized,
fixed zero-argument Step commit program. A canonical mechanical intent commits
before the external Git effect; actual clean branch, single native parent and
reviewed candidate tree establish the recorded ClosedStep. Unknown prepared or
executed effects remain nonterminal without automatic replay. Recorded effects
allow the next semantic implementation to be issued. All Step commits advance
to PhaseInspection, never a Step Terminal relabeled as whole-Phase closure.

Candidate, check and repair admission now use the actual current Step and prior
committed native tip reconstructed from retained history, retaining the original
complete Plan/base/completed Steps/consumed allowances. Four added connected
spec groups cover the two-Step path with S2 repair and physical host reopen,
missing/recorded authority, crossed/changed/unowned candidates and prepared/
executed/recorded commit interruptions. These are unverified until fresh1026.
The shared managed process/program assembly changed, so all three workflow
families/common guard are selected, not only Goal tests. Git mutations in these
specs are solely in owned target fixtures, never the user repository's index.

Actual same Goal ACTIVE; original9/all bases/history/R5/A7/null/limit3/closed
consumed3/full679 through1025 remain unchanged. No new repair frame or old
request reuse. Parent implements; fresh registered runner tests with shared SBT
serialization; integrated readonly acceptance remains for the usable boundary.
Whole-Phase inspection/checks/review/repository closure, product SBT, normal
shared Subsystem assembly, needed separate Workflow JVM recovery/help/docs/release
remain unfinished. No Step/Phase/Goal acceptance is claimed.

## Current result —1025 native repair/re-check/re-review PASS

Fresh1025 passed241/241 tests in31 completed affected GoalPhase/common-guard
suites, with zero failure/abort/cancel/ignore/pending. Parent verified actual
SBT0/wrapper0/released shared lock/current accepted typed result/consumed permission.
Full679 through1025 retains every previous execution and failure. The actual
preserved Goal remains ACTIVE; the earlier blocked observations remain history.
Original9/all bases/history/R5/A7/null/limit3/closed consumed3 stay unchanged.
No new repair frame or counter reset is created.

Registered cncf_command_runner, configured GPT-6 Luna/medium,
`/root/sbt_receipt_79dfdec37edb450284ac`, registered-custom-role. The exact
resumption instruction is native parent occurrence40; actual absence from the
child's native context was admitted honestly by the standing branch, not
fabricated as delivered. Executor66166 terminated0/recorded; only parent typed
result/permission/serial-summary verification established validation success.
[Actual1025 log](/private/tmp/skill.cncf.d/a-2f8463bd-ae73-4866-b9b3-e0621ab7aacd/42104-20261006T080401Z.log).
Evidence: `.codex-workflow/phases/PHASE-2/three-workflow-command-1025-validation.json`.

The five added connected groups and adapted disposition case passed: assigned
RepairOrderedStep; actual paired repair completion; fresh generation-specific
candidate staging/checks/independent review; one/two consumed rounds and exhausted
allowance across physical reopen; repaired acceptance; crossed/review-shaped/
out-of-Step refusal; explicit CML repair-to-Decision; interrupted repaired staging
observed without replay. Initial absent-review wire and existing exact ABI/CML/
common guards still pass. The runtime fixture's selected Plan allowance is not
a change to the original Phase repair accounting. Unchanged Split/Repository
retain actual1023 passing evidence, not a newly executed combined all-three PASS.
Cozy1019/1020 and prior1021..1024 causal evidence remain unchanged.

This establishes the native first-Step repair loop, not ordinary installation,
production independent reviewer proof, Step commit or whole-Phase acceptance.
Fixture host reopen is not separate Workflow JVM proof. Later ordered Steps,
required decisions/Step commit/Phase-level validation-review-repository closure,
product SBT bridge, normal shared Subsystem all-three assembly, necessary
separate-process recovery, integrated fresh readonly acceptance/help/docs/release
remain unfinished. Implementation stays with parent, tests with fresh registered
runner, independent acceptance with readonly agent. No live SBT or1026 request.
No Step/Phase/Goal completion is claimed.

## Previous candidate — native assigned repair and fresh review

The actual same Goal is observed ACTIVE for this continuation; the blocked
observations below are retained historical metadata, not rewritten. Original9,
all original bases/history, R5/A7/null, limit3/closed consumed3 and the full678
through1024 remain unchanged. This is ordinary resumed practical implementation,
not a fourth repair frame or acceptance of the original findings.

Owning advance now assigns the actual CML RepairOrderedStep Required Operation
with the independent review's findings, original complete Plan/base and next
semantic generation. AI returns only its assigned result. Native paired completion
moves to InspectCandidate or the explicit CML repair-decision-needed edge.
Subsequent advance performs newly keyed staging, candidate inspection, selected
checks and independent review. The controller is reconstructed from actual
retained completions, preserving consumed allowances across physical reopen;
old candidate/check/review acceptance is not reused. Only the selected current
review requires its live candidate, while repair completion checks original
branch/base/current-Step ownership. Unknown external intents remain unreplayed.

Five added connected spec groups cover one/two consumed rounds across physical
host reopen, accepted repaired review, crossed/review-shaped/out-of-Step repair
refusal, explicit repair decision and interrupted repaired staging. The earlier
repair disposition case now expects assigned semantic work. These were unverified
before fresh1025; the current result above records their actual PASS. Fixture reviewer enrollment is not
production independent review; physical host reopen is not separate Workflow
JVM proof. Parent implements; tests use a fresh registered cncf_command_runner
and the shared serial wrapper; integrated readonly review remains for the usable
all-three boundary. Later Steps, Step commits/whole closure, product SBT, ordinary
shared Subsystem assembly, required separate-process recovery, help/docs and
release acceptance remain unfinished. No Step/Phase/Goal completion is claimed.

Date: 2026-10-06 (Asia/Tokyo)
Status: native first-Step repair/re-check/re-review passed1025; whole closure unfinished

## Current connected boundary

### Native independent review —1024 PASS

Fresh1024 passed236/236 in31 complete affected GoalPhase/common-guard suites,
zero failure/abort/skip. Actual SBT0/wrapper0/released lock/current accepted typed
result/consumed permission verified, full678. Corrected exact ABI fixture/catalog/
parameters/managed suspension and native review/legacy-wire/presentation cases
passed. Cozy1019 passed28/28,1020 refreshed the unchanged installed SNAPSHOT;
consumer generation now succeeds with retained unrelated fixtures. Unchanged
Split/Repository retain passing1023 evidence, not a new combined all-three PASS.
All prior failures remain. Original9/bases/history/closed3/3/actual `blocked` Goal
metadata stay unchanged. Native review's fixture evidence is not actual independent
production review or ordinary assembly. Native repair/fresh checks/review/later
Steps/required decisions/whole closure/product SBT/integrated acceptance remain
unfinished. [Current result](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

### Previous all-three result —1023 fixture failures

Fresh1023 all-three validation compiled and ran1,241 tests:1,225PASS/16FAIL,
144 completed/1 aborted suite. All four native review groups and legacy-wire/
presentation cases passed; failures are exclusively old GoalPhase source-line
fixtures. SBT1/wrapper1/released lock/current failure/consumed permission verified,
full677. Parent updates two checked-in fixtures only by line+25 with complete
comparisons intact. Fresh1024 affected GoalPhase family/common guard pending;
unchanged Split/Repository retain passing1023 evidence. Fixture enrollment is
not independent production AI proof. Original9/history/closed3/3/actual `blocked`
Goal metadata remain; no Step/Phase closure or integrated acceptance is claimed.

### Previous compilation attempts

Fresh1022 passed generation/main compile but failed two new test references to
nonexistent WorkflowHandle.revision; no tests ran. Parent verified SBT1/wrapper1/
released lock/current failure/consumed permission, full676. After terminal release
assertions use public WAIT.expectedRevision, keeping13/11. Fresh1023 same all-three
validation pending; original9/history/closed3/3/actual `blocked` Goal metadata
unchanged. This correction does not change a production contract or acceptance.

Cozy1019 passed28/28 and1020 refreshed the installed local SNAPSHOT. Fresh1021
then generated155 sources successfully but failed whole-request JSON derivation
at the nested actual review receipt vector; no consumer tests ran. Actual
SBT1/wrapper1/released lock/current typed failure/consumed permission are retained,
full675. Parent derives existing receipt/context codecs bottom-up without changing
fields, legacy wire or admission predicates. Fresh1022 all-three validation is
pending;1021 will not be replayed. Original9/history/closed3of3 and actual `blocked`
Goal metadata remain unchanged. See [current result](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

After actual passed first-Step checks, owning advance now issues the CML
ReviewOrderedStep Required Operation through the same public completion service.
The assigned typed request includes actual candidate paths/diff/check receipts,
review policy, whole selected plan and original base. The host's independent
evidence verifier is separate from worker-provided identity and disposition.
Canonical suspension/completion owns paired persistence and Closing/Repair/
Decision successors. Accept does not execute commit; repair requires findings
and the selected bounded plan policy. Missing/crossed evidence, changed candidate
or changed/removed review policy refuses. Duplicate/reopen observes actual work
and committed result without stage/check replay. Four new groups are authored,
not yet compiled/executed. Test enrollment is explicitly fixture ingress, not
actual independent AI review or normal installation. Product SBT, repair effects,
later Steps, required decisions and whole-Phase closure remain unfinished.

Fresh1018 failed Cozy aggregate output inventory before compilation/tests;
the inventory incorrectly includes retained target Git fixtures. SBT1/wrapper1/
released lock/current typed failure/consumed permission are retained, full672.
An external two-file Cozy patch was rejected before application; no fixture
cleanup or validation bypass occurred. Parent subsequently preserved the original
implementation causation and absent optional-review V1 wire, adding readback/
undeclared-field assertions. All new review/compatibility changes are unverified.
No1019 request exists. See [current failure and prerequisite](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).
Saved-result presentation now distinguishes retained accepted review at Closing
from required repair/fresh checks/review and a Decision boundary, without claiming
Step/Phase closure or granting a command. Existing connected cases assert the
distinction; these presentation/spec changes also remain unverified.

### Native selected checks — 1017 PASS

Owning advance now maps the saved first Step's required check identities to an
explicit host policy of fixed zero-argument ProcessPrograms. It persists intent
before each check and admits only actual bounded process receipts. Actual passing
checks lead to nonterminal Review; failed checks lead to nonterminal Decision.
Unknown intent is observed without automatic replay. Branch, original base,
candidate index tree and fully staged owned paths are checked before effects and
outcome persistence. Missing bindings, changed candidate or crossed host policy
are refused. Four added groups cover pass/fail, duplicate/physical host reopen,
interruption and invalid binding/candidate/policy. Fresh1017 compiled the current
inputs and passed241/241 in32 completed suites with no failure/abort/skip. Actual
SBT0/wrapper0/released lock/current complete result/consumed permission were
parent-verified; full671 preserves all history and original closed3/3 accounting.
The fixture checks are actual owned Git commands, not product SBT or independent
review. No normal installation, native review, later Step or whole-Phase closure
is claimed. See [current result](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).

### Native candidate implementation — 1016 PASS

Parent adds Workflow-owned first-Step inspection after admitted implementation
completion. An explicit host path mapping selects fixed zero-argument literal
Git path staging programs. Advance refuses changed HEAD/branch, pending merge,
next-Step or unowned changes before staging; it saves a mechanical intent before
each selected path effect, records actual success, and observes index tree,
changed paths and diff before the existing CML candidate-observed edge to
Validation. Internal intent preparations leave logical InspectCandidate unchanged.
Completion itself does not stage or select commands. Unknown effect results
retain their intent without replay; recorded effects allow later observation.

Three added connected groups cover candidate success/duplicate/physical host
reopen, out-of-Step refusal and four interruption boundaries. Fresh1016 passed
237/237 in32 completed suites, no failure/abort/cancel/ignore/pending, covering
the full GoalPhase family/common guard and existing real managed Git observation
spec. Actual SBT/wrapper0/released shared lock/current typed result/consumed
permission were parent-verified; full670 retains all prior outcomes, original9/
R5/A7/null/original bases/limit3/closed consumed3 and the same ACTIVE Goal.
The candidate changes were validated by1016, not retroactively by1015.
[Actual1016 log](/private/tmp/skill.cncf.d/a-d539b0d0-ef2c-44ac-a9e6-602f26227694/56297-20261006T060839Z.log).

Hosts without the mapping retain the earlier WAIT boundary. No CML/ABI/default
installation changes are made. Other Split/Repository semantic inputs retain
their scoped1014 evidence; this affected validation is not a new overall all-three
run. Native checks/review/repair/later Steps/whole closure still remain unfinished.

### Validated first implementation boundary — 1015

The current `goal-phase-ordered-run-v4` CML adds a distinct Phase lifecycle,
four assigned semantic Required Operations and public owning advance/work-result
operations. Old Step-close/Human operations remain compatible. The actual CML
producer covers all 78 reachable constituent combinations: 60 mixed combinations
derive nonterminal PhaseDecision, and only the supported whole-Phase closed
combination derives PhaseClosed. No reachability check is disabled.

`GoalPhaseNativeServiceAssembly` is an additive host assembly, not the normal
ComponentFactory installation. Start saves the independently host-selected whole
ordered plan and actual managed Git HEAD/tree on the common Subsystem store.
Advance atomically issues the first implementation work; duplicate advance retains
the same work without selecting a new plan or recapturing the original base.
The AI returns only its assigned semantic outcome/summary/findings through the
canonical native continuation envelope. Completion saves InspectCandidate or a
nonterminal Decision; it does not run Git/SBT, accept a Step or close the Phase.
Subsequent advance currently returns retained WAIT, not candidate validation or
another Step. No direct Workflow SQL, second pool or AI-supplied authority is added.

Four connected Executable Specification groups exercise real CLI, owned Git
fixtures and physical SQLite-host reopen, plus crossed-result/foreign-actor/plan
refusal. The reopen is within the same process, not a separate Workflow JVM.
Fixture host selection/admission is not normal installation or independent review.

Actual1014 compiled CML/main/Test and ran the three Workflow families/common guard:
1,205/1,235 passed; 30 failed in four legacy GoalPhase suites. All new native groups,
the actual 78-combination producer spec and selected SplitPhase/RepositorySync
tests passed. The failures were two stale exact generated-vector assertions and
28 setup failures from the old five-operation fixture vector. Parent aligned
those exact vectors with the generated declarations, without weakening admission
or advertising unbound fixture operations. Fresh1015 rechecked the full affected
GoalPhase family/common guard: 225/225 passed, 31 completed suites, no abort/skip.
SplitPhase/RepositorySync inputs and shared CML were unchanged after1014; their
actual1014 passing evidence remains scoped to those inputs. There is no new
all-three overall PASS claim. Both terminal executions/consumed permissions and
released shared locks are retained; original repair accounting remains closed3/3.
[Actual1015 log](/private/tmp/skill.cncf.d/a-2c9f4e83-aa5d-41ba-9bf0-2d9813c680ea/39109-20261006T055628Z.log).

## Historical pure-controller boundary — 1009/1010

Actual1009 passed49/49 in five suites, including all eight ordered-controller
scenarios and existing repair-loop/ABI/catalog/common-guard regressions. Parent
verified SBT/wrapper0/sharedlockreleased/current complete result/consumed
permission, full663 through1009. Evidence remains scoped to the1009 inputs.
Fresh1010 also passed49/49 in five suites after the semantic-context addition.
Parent verified SBT/wrapper0/releasedlock/current complete result/consumed
permission; full664 preserves both actual validations and all prior history.
The semantic-context addition includes the whole selected plan,
original base, actual candidate/check reference and explicit review repair
directive in assigned work; repair without an actual directive is refused.
Those added assertions passed1010, not retroactively covered by1009 PASS.
[Actual1010 log](/private/tmp/skill.cncf.d/a-dca696af-77df-44ff-92b1-aaed08fcf3e9/91461-20261006T050946Z.log).

`GoalPhaseOrderedProgression` is a pure internal deterministic controller for
the complete selected ordered Step plan. It is not yet a provided Operation,
native storage binding or normally installed route. Existing Step-close/Human
operations remain unchanged and compatible. No Step Terminal is promoted to
Phase completion.

The controller selects implementation, candidate inspection, required native
checks, independent review and closure in that order. A semantic reply identifies
only its assigned work and reports completion; it cannot select a Step, stage,
command, native receipt or permission. Repair clears candidate/check/review
evidence and requires fresh inspection, validation and review. Its explicitly
selected finite automatic-repair policy is consumed across the whole run, not
reset at each Step. It does not modify the development Goal's original nine
findings, closed repair accounting 3/3 or repair frame.

Step closure requires a saved intent and an observed one-parent Git commit with
the selected native parent/tree. Unknown effect results retain the same intent:
the next action is observation, not another command. After the last Step the
controller still requires whole-Phase inspection against the original base,
whole-Phase checks/review and repository closure covering the ordered commit
chain. Failed checks, exhausted repair policy and Human-required review retain
nonterminal decisions.

The internal event inputs are stage-specific values, **not proofs of admission**.
Future owning native adapters must load the actual selected plan/current actor,
persist instances and paired work/results on the common Subsystem store, run
fixed managed commands, verify independent evidence and admit actual command
receipts. The controller does not implement those effects, issue permission,
provide an AI-supplied receipt decoder or create a second pool. Git OIDs are
ordinary repository facts; no management hash/copy seal is added.

`GoalPhaseOrderedProgressionSpec` checks the two-Step-to-whole-Phase sequence,
crossed work rejection, repair/fresh review/budget retention, uncertain closure
observation, nonterminal failures/Human decisions and bounded plan validation.
These are pure controller scenarios with fixture values, not native Git/SBT,
storage reopen, normal CLI success or integrated independent acceptance.

## Remaining connected delivery

Native first-Step inspection and selected fixed checks are connected additively.
Independent review/repair, later ordered Steps, required decisions and whole-Phase
repository closure remain unfinished, as do product SBT and normal installation.
Their CML declarations and pure controller scenarios do not establish
actual effects. Normal all-three installation, required product SBT bridge,
separate-Workflow-JVM recovery, integrated read-only acceptance, usage docs and
release remain open. This boundary is not Step, Phase or Goal completion.
