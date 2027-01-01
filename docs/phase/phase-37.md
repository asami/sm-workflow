# Phase 37: Automatic Session Reconstruction and Recovery

Status: closed on 2026-12-25 at `aca6d58b`, with two exceptions that the user accepted.
The whole-Phase check passed (3,665 tests, 0 failures) and the independent review
accepted the result. [Phase 22](phase-22.md) and [Phase 40](phase-40.md) own the
exceptions; the results are under P37-05 below.
Planned: 2026-12-15 (Asia/Tokyo)
Schedule: Phase 37 → [Phase 36](phase-36.md) → [Phase 23](phase-23.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
Checklist: [Phase 37 acceptance](phase-37-checklist.md)
Design rationale: [Reconstructing the next action](../journal/2026/12/2026-12-15-session-reconstruction.md)

## Goal

Use best-effort reconstruction to resume the same Session automatically.
Partial information loss and limited rework are acceptable when the next
action is derivable, authorized, safe to repeat and proportionate in cost.
Preserve source edits and verified outcomes. Complete Session history is
unnecessary. If the Session itself is lost, still assess the work and return
that assessment for an explicit [Phase 40](phase-40.md) restart.

Build on [P17-07](phase-17.md#x6--shared-routing) and
[runtime-owned repair control](../spec/runtime-owned-repair-control.md).
Phase 17 supplies normal execution and its existing recovery paths. Phase 37
reconciles contradictory or incomplete progress across those paths. Keep
the Phase 17 compiler baseline for Phase 36.

## Delivery order

Deliver P37-01 through P37-03 on one GoalPhase case. Apply the same decisions
to the other owners in P37-04. Qualify the installed path in P37-05.
Each Step uses its matching section in the acceptance checklist.

### P37-01 — Reconstruct obligations from retained facts

When the latest state cannot be read or contradicts its prerequisites,
locate the last verifiable revision for the same work. Check its identity,
accepted transitions and required references. Use it as a starting point
for analysis. Preserve the damaged record and inspect later submissions,
worker acknowledgements, artifacts, Git changes and external outcomes before
selecting work. Never roll the active revision back to that point. If no
revision is usable, continue the assessment from the authoritative inputs.

For GoalPhase, use the selected Phase file and its matching Phase Checklist
as the authoritative pair. The Phase defines purpose, Step order, dependencies,
scope and acceptance conditions. The checklist records progress by item ID.
Resolve the repository, document revision and item bindings before comparing
progress. Distinguish unadopted edits from a selected change of requirements.

Start with that pair even if no Session data survives. Match each item to
Git history, HEAD, index, working tree, artifacts, tests, reviews and actual
external results. Include available Session facts such as issued work, claims,
accepted submissions, authority and cumulative repair history. Preserve local
edits as work in progress. A checked item records progress but cannot supply
a missing required test result. An unchecked item with a verified commit
needs reconciliation before another implementation is issued.

Return a per-item assessment with supporting references, conflicts, missing
facts and the earliest unmet prerequisite. Include completed effects that
must not be repeated. Keep missing evidence distinct from failed work.
When only validation is missing, run just the uncovered checks or review.
Do not infer permission, reset budgets or fabricate history from absent data.
Read supported legacy records with their original semantics. Identify
satisfied, outstanding, contradicted and unresolved obligations. Distinguish
a stale progress marker from a change in requirements or candidate.

### P37-02 — Reuse evidence and accept corrections

Classify gaps by their impact on the next action. Record the missing fact,
the substitute evidence or repeatable action and the resulting decision.

| Missing information | Automatic response within the same Session |
| --- | --- |
| Intermediate AI reasoning or optional metadata | Continue from observable results when the decision and its authority are established. |
| Temporary workspace or generated output | Regenerate from verified inputs in a fresh owned location. Preserve existing sources, index and uncommitted edits. |
| Step progress marker | Reconcile the selected Phase and checklist with Git and available acceptance records. |
| Test or review evidence | Repeat only uncovered checks or independent review. Keep known findings open until resolved. |
| Outcome of a commit, push, publication or other external action | Observe the destination through its owner. Reuse a verified result. Never infer non-execution from a missing receipt. |

Match each check to its candidate, actual purpose and coverage. Preserve a
matching success across plan revisions even when optional historical
settings are unavailable. Recheck only affected or missing coverage. Retain
valid reviews and open findings, including independent review obligations.

Allow an attributable correction to a rejected result through the owner's
public submission path. Link it to the original issue and result, validate
the actual work and current contract, and record one effective disposition.
An already accepted result remains authoritative until a permitted owner
transition supersedes it. A formatting correction costs no repair attempt.

### P37-03 — Resume atomically on ordinary Advance

Distinguish an invalid input rejected before a transition from an unreadable
state discovered after a write. In the first case, keep the current assignment
and accept a corrected submission. In the second, record the evidence used
to reconstruct progress and any unresolved interval. A later verified commit
or delivery still counts. A launch without proof of work start or termination
requires owner reconciliation before reassignment. If the current Session
cannot safely accept a successor, return the assessment for explicit restart.

Choose the earliest unmet prerequisite in the adopted dependency order.
Reuse completed effects, collect running work and reconcile uncertain
effects before retry. Persist the reconstruction and next action against
the observed revision. Recover across interruption and concurrent callers.
Reuse the existing claim and result mechanisms. Bound retries when the
same conflict recurs without new evidence.

Before repeating work, compare the remaining recovery effort with restarting
from the earliest verifiable point. Consider steps to repeat, time and AI
usage where observable, remaining budgets and progress since the last attempt.
Use existing limits. A missing estimate alone does not block a safe retry.
Recheck the observed inputs before acting.

Return a distinct recovery error if the Session is unusable, continuation
would overwrite source work or require guessing a material decision, an
effect remains unresolved after reconciliation, bounded recovery makes no
progress, or the evidence shows further recovery would be disproportionately
costly. Include the cost comparison and its basis when cost triggers the stop.
Identify the reason, preserved work, missing or conflicting facts, outstanding
effects and the earliest supportable next action. Indicate whether an explicit
restart is possible or what must first be settled. Stop automatic attempts.
Never cancel, create a successor or silently relax acceptance on this path.

Proceed automatically for derivable state, permitted checks and ordinary
repairs. Present a Human decision only for a material choice or required
authority that remains after investigation. Explain the evidence, impact,
options and recommendation. Preserve existing divergence and repair limits.

### P37-04 — Apply one policy across workflow owners

| Entry point | Owner-specific qualification |
| --- | --- |
| GoalPhase | Plan and strategy revision, Step scope, retained validations and independent review |
| GoalTask | Unit dependencies, completed prefix and integrated acceptance |
| DelegateTask | Corrected delivery, ReturnReady, requester adoption and separate destination history |
| RepositorySync | Candidate identity, actual Git effects, manual convergence and remaining checks |
| Standalone Fix | Test and review entry points, original failure, repair windows and completion rules |

Use the accepted task, delegation, sync request or finding and its owner’s
records for workflows without Phase documents. Use typed owner properties
for these differences. Keep admission, persistence,
effect execution and closure with the owner. Preserve the existing public
operations and supported historical Sessions.

### P37-05 — Qualify recovery on previously unseen combinations

Replay historical cases and independently prepared combinations of known
facts withheld from implementation. Require the same installed build to
handle recoverable combinations through normal calls without case-specific
patches, manual state edits or redundant Human decisions. Preserve a usable
Session. For a lost Session, qualify the reconstruction result independently
of Phase 40 successor creation. Compare
actual launches and outcomes against an independently specified set of
required actions. Reject false success as well as unnecessary replay.

#### Qualification record

- **Candidate:** the packaged Component runs through the installed CNCF command
  in isolated hosts and repositories. The shared installed `sm-workflow` command
  is not replaced.
- **Freeze:** the Git tree of `src/main` was
  `6c7212fb2ed3b461add4ccb452ff06088f55b4a3` before the independent reviewer wrote
  the held-out cases. The candidate of the first run had the tree
  `790ed316799db8fb368e822c02ebef39b64f0b6c`. It differs only in two `@version`
  dates that sm-workflow normalized.
- **First run:** 27 of 47 cases passed: all cases of GoalTask, DelegateTask and
  both Standalone Fix entries. The other 20, for GoalPhase, its legacy record and
  RepositorySync, failed in the setup of their episodes, before any recovery. The
  setup did not answer the design request of a Phase, changed the wrong field for
  the legacy record, and passed an incomplete review request. These setups were
  corrected. The held-out rows and their required actions were not changed.
- **Corrected known cases:** two RepositorySync cases named the inspection of the
  merge instead of the test. One now names the test, and the other has a correct
  name and reason. Two cases were added after the first run: a started test is
  collected, and a merge commit is adopted after its saved intent.
- **Product change after the freeze:** the held-out case "adopt the commit that an
  older store copy does not know" showed a defect in manual trials. Advance refused
  although the specification promises the adoption. `GoalPhaseNativeWorkContinuation`
  now adopts the commit. The case is therefore not evidence for the frozen
  build, whatever the later runs show.
- **Cases:** [NativeSessionReconstructionCliSpec](../../src/test/scala/org/simplemodeling/textus/smworkflow/admission/NativeSessionReconstructionCliSpec.scala)
  lists each case with its required work and number of checks. The 32 known cases
  are 6 for GoalPhase and 1 for its legacy record, 9 for GoalTask, 3 for
  DelegateTask, 6 for RepositorySync, 4 for Standalone Fix and 3 for Standalone
  Review Fix. The reviewer added 17 held-out cases: 5 for GoalPhase and 2 for its
  legacy record with a corrected result, and 2 for each other workflow. The
  held-out case "stop at a damaged check receipt" names an inspection of the merge,
  not the test.
- **Held-out miss:** "close on a result that all refs already show" is not met. The
  prepared expectation was completion without work or checks. Advance refuses
  instead and changes nothing. The case keeps its expectation, and the report marks
  it as not met. At most 16 of the 17 held-out cases can be met.
- **Second run:** on the tree `0d7e20b4dd67503634a9deb96824daceeea76d71`, 45 of 49
  cases were met: 31 of 32 known cases and 14 of 17 held-out cases. No case that
  completed had a Human question, a duplicate commit or publication, or a false
  acceptance. Besides the held-out miss above, three GoalPhase cases failed:
  "assess an absent Session without an effect" (known), and "assess an absent
  Session after every Step commit" and "repeat only the lost check of the whole
  Phase" (held-out).
- **Corrections after the second run:** the three cases showed two product defects
  that the in-process fixture hid. In the installed command, `StandardWorkflowRuntime`
  read the retained Start before it selected the Advance handler, so an absent
  Session never reached the assessment. The shipped configuration declares a
  publication target, and any target blocked the repeat of a lost check of the
  whole Phase. Now only a target that must be published before the checks does.
  `GoalPhaseReconstructionAdvanceSpec` reproduces both through the same runtime
  selection and the same target. The cases and their required actions were not
  changed. Repeated by hand with a package that holds the corrected classes, the
  two absent cases report `AbsentSession` and change nothing, and the lost check
  runs once and leads to the review and the completion. They count as misses of
  the second run, and they are not held-out evidence for the corrected build. The
  complete suite was not repeated on the final build.
- **Standard configuration:** the review of the whole Phase found that GoalPhase
  recovery was never reached on a host without a runtime definition. That host
  reads its candidate paths from the Session history before it selects the Advance
  handler, and a damaged record refused this reading. Every packaged GoalPhase case
  had used a host with a definition. Advance now takes the paths from the last
  readable state, and its handler decides. `NativeStandardSessionReconstructionCliSpec`
  runs the GoalPhase cases on the standard configuration with the same required
  actions, and `GoalPhaseReconstructionAdvanceSpec` covers a lost review and a
  stopped recovery there. By hand with a package that holds the corrected classes,
  a lost check of each Step and of the whole Phase ran once, and a damaged commit
  receipt adopted its commit. Each Session then completed with the ordinary reviews.
  `NativeStandardSessionReconstructionCliSpec` itself has not been run, and a lost
  review on that host is covered only in-process. [P22-24](phase-22.md#p22-24--heavy-specification-qualification)
  owns the run.
- **Accepted exception:** on 2026-12-25 the user accepted that a synchronization
  which a person completes after the accepted review is outside P37-04-AC-03 and
  P37-05-AC-03. [P22-28](phase-22.md#p22-28--synchronization-completed-by-a-person-after-its-accepted-review)
  owns the correction. The held-out miss above is this case and stays not met.
- **Accepted exception:** on 2026-12-25 the user accepted that the assessment is
  not returned when the whole Session record is lost on a host without a runtime
  definition. Nothing names the Phase there, so only the original refusal is
  returned and nothing changes. The explicit restart of
  [P40-02](phase-40.md#p40-02--restart-from-current-state) handles this case.
- **Only in-process:** the adoption of a person's commit under the default grant
  of planned Step commits was not run through the packaged command.
- **Counts:** the run writes the required and actual work, the checks, Human
  questions, authority confirmations, duplicate commits, duplicate publications
  and false acceptances of each case to
  `target/sm-workflow/work/native-cli/session-reconstruction-qualification.json`.
  Human questions, duplicates and false acceptances must be zero.
- **Comparison of Session states:** `GoalPhaseReconstructionAdvanceSpec` compares
  an intact, a trailing and an absent Session with equivalent evidence.

These cases stay unresolved and stop with a stated reason:

| Case | Behavior |
| --- | --- |
| The launch record of a check, a formatter, work or a commit is lost | `UncertainEffect`; its owner settles the effect |
| A RepositorySync record cannot be decoded while the synchronization is in progress | The storage refusal; the storage owner restores the record |
| RepositorySync history ends at a started inspection of the merge without a result | The inspection is not repeated |
| The accepted synchronization is already in every ref, and the Session has no commit intent. A store copy from before the intent causes this, and so does a person who commits and pushes after the accepted review | Advance refuses and changes nothing. The message names no owner or next action. Closing this gap changes the synchronization lifecycle; [P22-28](phase-22.md#p22-28--synchronization-completed-by-a-person-after-its-accepted-review) owns it |
| The Session record is lost on a host without a runtime definition, which is the standard configuration | Only the original refusal, because nothing names the Phase. [Phase 40](phase-40.md) owns the restart |
| A commit was selected and Git does not show it | The answer is `Incomplete`; nothing is committed again |
| A store copy from before the accepted review is restored after the commit was made | Checks and review are assigned again; completion after that review is not exercised |
| Files that formatting actually changed, with a lost capture record | Not exercised with a real formatter |
| A damaged record followed by readable later records, a repeated loss, an unrelated synchronization tip | Covered in-process by the P37-03 and P37-04 specifications, not through the command |
| A lowered receipt limit in the workflows other than GoalPhase | Not exercised |

## Handoff

The cases above, the case table of `NativeSessionReconstructionCliSpec` and the
[specification](../spec/session-reconstruction.md) are the references for these
handoffs.

Supply the rejected-input, unreadable-state and interrupted-effect cases
to [P22-20](phase-22.md#p22-20--workflow-state-integrity) for cross-workflow
qualification. Supply the synchronization exception to
[P22-28](phase-22.md#p22-28--synchronization-completed-by-a-person-after-its-accepted-review). Phase 37 can qualify with existing observations and isolated
fixtures before Phase 22 runs.

Provide [P40-02](phase-40.md#p40-02--restart-from-current-state) with the
same assessment and lost-Session fixtures. Phase 37 determines what remains.
Phase 40 owns explicit cancellation, new identity and admission.

Pass the reconstruction contract and interruption cases to
[Phase 36](phase-36.md) for semantic evidence reuse. [Phase 38](phase-38.md)
later uses the same contract for delegated delivery. Keep provider selection
and diagnostic enrichment in their owning Phases. Close only against the
[acceptance checklist](phase-37-checklist.md).
