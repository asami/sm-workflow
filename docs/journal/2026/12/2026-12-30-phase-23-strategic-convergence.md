# Strategic convergence through the shared repair controller

[Phase 23](../../../phase/phase-23.md) · [Acceptance](../../../phase/phase-23-checklist.md)

## Where to connect

The four-observation detector in GoalPhaseRuntimeRepairControl.Context.stop
already distinguishes repeated findings, oscillation and sustained regression.
GoalPhaseOrderedProgression currently admits an ordinary repair only while the
trend is empty and budget remains. Otherwise it records a Decision. Trying to
submit another ordinary repair after this transition will hit the same guard.

Extract the decision about the next action into WorkflowDevelopmentController.
Keep the existing detector and pass its typed reason, comparable observations,
candidate, available authority and remaining allowance from the owning workflow.
For owners without equivalent observations, connect collection at the point
where the owner accepts a repair outcome. Missing history cannot prove divergence.
Do not parse user-facing reason strings. Keep the stored legacy Decision readable.

| Owner entry | Evidence and continuation to preserve |
| --- | --- |
| GoalPhase | Step or Phase finding, candidate, remaining checks and original Step |
| GoalTask | Task criteria, dependent units and integrated Task review |
| Standalone TestFix | Failing selection, actual test counts and post-edit rerun |
| Standalone ReviewFix | Finding identity, review scope and independent re-review |
| DelegateTask | Destination ownership, request scope, return and separate consumer adoption |
| RepositorySync | Merge candidate, validation references, Git effects and terminal readback |

A common decision must appear in each normal public trace. Compare the initial
and reopened response with its saved evidence. The RepositorySync case where
only the initial response attached validation references is a regression example.
A matching terminal status alone would have missed the absent reference.

## Decide from evidence

1. Build an inventory from the accepted plan revision, findings, checks, review
   and repair history. Use canonical finding IDs with owner and source references.
   Keep observations separately. Follow explicit prerequisite links from required
   criteria to a fixed point. A cycle with a required member stays blocking.
   Fetch missing links or evidence before classifying unresolved cases.
2. Apply deterministic dispositions first. Record routine Hygiene and future
   candidates with their original IDs. An out-of-scope improvement can remain
   open while the owner proceeds. A failed required check stays blocking even
   if a related issue was recorded elsewhere. Ask the user only for a specific
   unresolved choice, with consequences and supporting facts in Japanese.
3. Keep ordinary progress on the existing path. For a confirmed trend, stop
   ordinary repair before issuing more work. Check for an unresolved effect,
   an exhausted allowance, a competing Take Over or a change outside authority.
   Resolve those through the existing owner before considering a strategic retry.
   An advisory Fix Assessment alone cannot trigger that retry.
4. If eligible, evaluate one Astra replan before the ordinary stop becomes
   terminal. Use the existing decision owner for a retained, still actionable
   stop. Never reopen a terminal failure merely to run a new assessment.

## Route and execute

Reuse the [work-purpose contract](2026-12-29-work-purpose-model-routing.md).
sm-workflow supplies the purpose, difficulty and constraints. Textus AI selects
an eligible route. Routine strategy follows Phase 25.4. Divergence requires
Astra. Verify capability and budget before dispatch. An unavailable free
route permits a paid route only with actual separate authorization and budget.
Do not interpret an uncertain send as a refusal before dispatch.

Package the failing evidence, relevant source, prior approaches and why they
failed. Deduplicate shared excerpts. Use the selected route's byte and token
limits, reserving output. Allow bounded evidence retrieval for the same
assessment and candidate. Count every turn. If the provider cannot continue
the same assessment, retain an incomplete outcome. A missing fact never
authorizes a fresh strategic attempt.

Require a structured alternative containing cause, changed approach, affected
finding IDs, scope, evidence, verification and a progress criterion. Reject a
restatement of an attempted fix, stale candidate or a weakened check. The
runtime validates the criterion against the original obligations before editing.
For example, require the original failing test to execute and pass with no
new mandatory regression. A shorter diagnostic list from skipped tests fails.

Bind the adopted plan reference and actual instructions to the normal repair
request. Verify the rendered prompt contains the alternative and its checks.
Select execution through shared routing. Apply normal formatting, compile,
focused checks and independent review as applicable. A verified improvement
can resume ordinary work within the remaining allowance. Only the owner can
declare acceptance. A failed alternative returns the existing stop with evidence.

## Persist and reconstruct

Use the existing Session and repair sequence, scoped by owner and original
trigger. Persist the trigger once. A new candidate after editing, provider
change, process restart or new observation of that trigger cannot mint another
Astra opportunity. Bind each decision to the candidate and plan revision it
actually examined. Reassess applicability after change without replaying effects.

Persist intent before dispatch, observed response, admitted plan, charged
repair identity and validation references through existing owner transitions.
Use conditional writes on the owner revision. On a race, reload the accepted
transition. Reuse the Phase 37 assessment on ordinary Advance. Reconcile
uncertain effects before issuing work. Resume missing validation only. Count
the edit once through admitRepairC, including an unsuccessful attempt.
Assessment itself does not consume an edit. No automatic window renewal.

Use the canonical finding and destination reference for idempotent handoff.
After interruption, reconcile an existing destination before writing again.
Keep proposals, adopted transfers and verified resolutions distinct.

## Compare matched cases

Start with attributable incidents from Phase 17 repair loops, Phase 36
failed-test repairs and RepositorySync readback. Record which cases actually
contain divergence. Use controlled fixtures for missing branches and label
them separately. Never replay live pushes or mutate closed Sessions.

Match starting candidate, acceptance, checks, available models and budget.
Report by owner and case the number of repairs, repeated findings, Human
prompts, AI calls, total tokens across turns, elapsed time, observed cost,
remaining blockers and accepted outcomes per eligible case. Report unknown
cost as unavailable. Compare a real installed strategy-to-repair result with
the baseline. Independently check known defects and negative controls.
Retain evidence under the task's evidence store and link it from acceptance.

## S01 baseline at 88876bf93141f5553ebc678b8bbbb2adc307c024

This is a source trace, not an execution or acceptance record. Paths below are
relative to `src/main/scala/org/simplemodeling/textus/smworkflow/admission/` at
this revision. The issued retained work has no `retained_materials`. Subsequent read-only
anchors supplied for S01 are recorded below; they do not supply complete
six-owner Session traces or matched first/reopened observations. Missing values
are **unavailable**, not zero. The historical cases below identify only the runs, checks and closures their
retained records actually support; they do not establish current acceptance. The later planned behavior
elsewhere in this journal is a proposal, not an observation.

Common trace to complete for each real case: owner and Session/revision; original
trigger and plan revision; candidate head/tree and accepted criteria; finding IDs
and source; selected checks and receipt references; controller call and decision;
stop reason; counts before/after; persisted transition and effects; owner closure;
initial versus reopened references and revisions. Preserve an actual absence of
validation separately from a missing reference. Keep fixture traces distinct
from installed observations. No earlier effect should be replayed for this record.

### Shared control and Phase 9 boundary

* `WorkflowDevelopmentController.scala:28,43,53,79` defines work-entry,
  candidate-bound validation, review and finite repair admission. These calls
  return recommendations/admission; the owner still controls persistence,
  effects and closure. `GoalPhaseRuntimeRepairControl.scala:49-94` caps the
  effective selected limit at ten and retains at most four comparable,
  distinct-reference observations. Four nonempty equal sets mean recurrence;
  alternating sets mean oscillation; strictly growing sets mean sustained
  regression. Fewer than four or an empty set does not establish a trend.
* `GoalPhaseOrderedProgression.scala:511-531` observes eligible findings and
  reserves a repair through `admitBatchC` only when generation, allowance and
  trend allow it; otherwise it enters Decision with a trend or budget reason.
  Validation and review routes are at 1163-1215. Explicit continuation at
  1298-1308 renews the window under its admission guard; it is not evidence
  that an assessment or readback charged a repair. Actual counts are recorded only for the specific retained cases below.
* Phase 9's documented R2/R3 (`docs/phase/phase-9.md:138-144,183-204` and
  `docs/phase/phase-9-checklist.md:54-72`) preserves logical work, candidate,
  evidence and allowance through an admitted Takeover and applies the effective
  acceptance boundary before treating assurance as a blocker. The source has
  `GoalPhaseStrategicTaskDesign.scala:947,988-994` TakeOver decisions for
  missing mandatory context or no eligible route, and `:359-363` attaches the
  reason to the request. This is an existing branch, not proof that an actual
  provider Takeover occurred in this baseline. The connected isolated Phase 9 example and its counts are recorded below;
  individual first/reopened raw receipts remain unverified.

### Six owner traces and gaps

| Entry | Static failure → admission/stop → owner closure | Baseline still required |
| --- | --- | --- |
| GoalPhase | `GoalPhaseOrderedProgression.scala:1163-1215` binds selected failed checks or review to candidate/receipt and reserves repair or Decision; Step versus Phase review/closing remain distinct. `GoalPhaseNativeWorkContinuation.scala:9943-9947` validates work entry. Step commit has its own candidate/intent guard at `GoalPhaseOrderedProgression.scala:1217-1225`. | Retained Step and Phase failures, four comparable references where present, actual decision and counts, original Step, check and closure receipts, and two readbacks. |
| GoalTask | Shares `StandaloneFixNativeRun.scala:2532` work entry and `StandaloneFixExecution.scala:468,619,657` validation, review and batch accounting. `StandaloneFixExecution.scala:632-650` distinguishes integrated Task review and commit readiness. | An actual Task with dependent units, its integrated review, failure and admitted repair, count and final commit; dependency-specific path has not been traced to a retained execution. |
| TestFix | `StandaloneFixExecution.scala:455-500` classifies candidate-bound selected check evidence; failed/incomplete outcomes are distinct. Compilation-blocked tests are not reported executed. Trend/budget or validation-only authorization may route to Human. Repair completion charges through `:657`; post-edit selection and actual counts must be proven by receipts. | Failing selected tests, actual executed/skipped counts, post-edit rerun and closure, including a no-op/stop case. See the separate retained TestFix case below. |
| ReviewFix | `StandaloneFixExecution.scala:350-357` derives findings from original review and can stop on a trend; `:615-650` admits review against candidate and validation where present and requests repair or acceptance. An explicit historical fallback at `:623-626` maps review outcome without `reviewC` when candidate/receipt projection is absent: a confirmed shared-call bypass, not proof of invalid historical acceptance. | Original finding identities/scope, repair count, independent re-review and candidate-bound receipt, plus a historical fallback example and reopening. |
| DelegateTask | `StandaloneFixExecution.scala:330-341` applies destination-specific check selection; `:628-633` makes DeliveryAcceptance produce ReturnReady only after condition evaluation and says return is distinct. The common native work-entry and validation/review routes above apply where their guards hold. Requester verification/adoption is a separate owner gate; ReturnReady alone is not consumer acceptance. | Destination and requester Sessions/revisions, condition report, validation, return and separately accepted adoption, counts and readbacks. Exact requester transition has not been established by this static trace. |
| RepositorySync | `RepositorySyncNativeMergeRepairContinuation.scala:52-56,953-957` checks failed validation against the merge candidate and work entry; `RepositorySyncNativeMergeReviewContinuation.scala:756-769` binds review to candidate and validation. `RepositorySyncNativeProgression.scala:454,514` attaches retained validation to initial responses; completed readback now calls `RepositorySyncNativeConvergence.completedC` at `:322-324`. Inspect that function and actual retained result before classifying current readback. Git convergence and owner admission remain separate from review. | Initial and repeated completed responses with the exact adopted validation stage/reference/revision and effect counts; also legitimate no-validation/external cases and unavailable-checkout case. The previously reported lost-reference incident is historical, not evidence of a current defect at this revision. |

The `StandaloneFixExecution.scala:623-626` fallback is the only bypass asserted
above. For other owners, missing call-site or retained transition evidence is
**unverified**, not evidence that a route bypasses the controller. In particular,
shared budget admission alone does not establish common strategic trend routing.
The supplied incident anchors below provide bounded examples, not complete
six-owner attribution or a matched live comparison; those remain open. Compile and test-admission are issued owner checks, not
executed by this documentation worker; their eventual receipts and independent
review must be tied to the actual candidate separately.

### Attributable retained examples

These historical records qualify the source map; they do not claim that the
current candidate executed the old Sessions. Full installed six-entry and
reopened qualification belongs to S10; matched live comparison belongs to S11.

* **Phase 9, actual completion and connected Takeover.**
  `docs/phase/phase-9-checklist.md:17-37,54-73` records Session
  `1e38cd27b85901b813c8287578a48c2a`, plan revision 2, Terminal/completed,
  release `0303f73a42ffc49ff9a08fe4647625fc78986545`, reviewed tree
  `a0419fbfa6a23c68a8ed16ca1758566048c778d0`, and release repair count 2/10.
  It identifies `ordered-validation:724:validation` (Compile, FULL 3,086 and
  FixCheck) and accepted independent release review `ordered-review:731`.
  The connected editor Takeover and replacement validation/review are recorded
  there with a provider-integration handoff. Six HEAVY assertions failed in the
  containing suite, which FULL excludes. This is a documented historical
  result. The checklist alone does not give all first/reopened receipts.
  The separate connected isolated editor fixture in
  `docs/notes/phase-9-provider-integration.md:72-80` and the archived
  `~/backup/work.d/2026/12/23/sm-workflow/retired-worktrees/phase9-provider-routing/target/sm-workflow/tasks/phase9-main-20261121-01a0f928/p9-r2-live-editor-takeover-evidence.json`
  records Session `78a87041065ace4a01709f00807d4fec`, candidate head
  `06f0422b1c93f833cb0b6220a77a1b7c72c38521`, tree
  `0aa3c02852cd8b5175acdaa443a721dc8d40fa8c`, and Compile validation
  references `ordered-validation:8:validation` and `ordered-validation:17:validation`.
  Actual Compile failures preceded the ordinary-to-difficult Takeover; both
  repair counts went 0 → 1 → 2 with limit 3 and remained 2 at ReviewStep.
  Replacement was submitted, independent review admitted, and the departed
  continuation's stale Submit rejected. The evidence names individual artifacts
  at their former worktree paths; their individual first/reopened raw receipts
  have not been verified here. This fixture is separate from the release Session
  and does not establish a live deployment.
* **GoalPhase P17-07, Human stop.** The retained
  `target/sm-workflow/host/inputs/phase-17-01a26252/p17-07-resume-20261214/common-controller-adoption/p17-07-2471-review-after-advance/response.json`
  is an actual `Human` response in Session
  `454e285536125851f0c274d8a304fc03`, work `ordered-human:2472`, revision
  2473. It cites the independent review result and offers ResumeAssignedWork,
  Defer or Cancel; automatic and ordinary counts are each 8, selected and
  effective limit 10. It does not establish a four-observation divergence,
  its candidate, later decision or closure. Metrics declare partial coverage.
* **GoalTask, two separate cases.** The installed fixture record
  `target/sm-workflow/tasks/p17-07-qualification-2246/handoff-2465/p17-07-2946-goal-task-exhaustion-qualified.json`
  binds phase candidate `711f72cda2879a67facac408961b95c8570fbb1b` to
  Session `ffd0da13866b0713c2d6d9b579687992`, fixture trees
  `25f9605e17db56b8f94d4a2d575929664ea481c4` and
  `35f6c59fc0c75ea6e25fdec41247ad20d4b2ec05`. Compile succeeded and
  TestOnly failed both before and after one charged repair; limit and automatic
  count were one. At description revision 25 the choices were renewal or
  defer, unanswered; repeat had no events and identical response hash. Edits
  were fixture-authored, not a production Task closure. Separately,
  `target/sm-workflow/tasks/p17-07-qualification-2246/handoff-2465/goal-task-review-advance/response.json`
  records Session `9807029960c32316be1a44303b86212d`, candidate head
  `b062373cf457cd269d3cfd84624fb2be58cb2584`, tree
  `1572e58ec3854df417a9f66c5d0f967cff58f2ba`, terminal integrated review,
  selected validation and local commit. It is not the exhaustion Session.
* **TestFix, disposable repository.**
  `target/sm-workflow/tasks/p17-07-qualification-2246/handoff-2465/standalone-test-fix-real-evidence.json`
  records Session `2c0b80eb458215c95bf98b33dfd25759`, initial Compile
  Exited(1), followed by Compile and TestOnly Exited(0), one test with no
  failures, errors or skips, and Accepted generation 2, candidate tree
  `4dde1fea53eaab487581c139336f36c3ec3982ec`. No commit is recorded;
  development runtime classes, not a packaged CAR, were used. Counters and
  any production outcome are not established by this record.
* **ReviewFix, separate fixtures.**
  `target/sm-workflow/tasks/p17-07-qualification-2246/handoff-2465/standalone-review-fix-real-evidence.json`
  records Session `18df988ed1e0a2a865252cdd9d4522b7`, original head
  `e2d8c48cdb7ffd08d5b7942062abfc6e3ccb1492`, original tree
  `25f9605e17db56b8f94d4a2d575929664ea481c4`, accepted tree
  `0cba0f59a7884a470729cb42f5eb9d17077b0b00` and finding
  `minutes-divisor-uses-wrong-literal`. Compile and focused TestOnly passed;
  one test ran. This used development classes and did not commit. The separate
  `p17-07-2946-installed-review-fix-qualified.json` in the same directory
  records installed candidate CAR qualification, Session
  `2f1a3963cb23d3477c78e4f78e39e992`, original head
  `ee3a10701ed189d59f382e1e479f0b663930b9bc`, the same accepted tree,
  successful Compile and TestOnly, and an identical readback with zero checks
  and no new commit. Its semantic edit was test-owned; it is not proof of a
  production independent re-review or of the historical fallback occurring.
* **DelegateTask, isolated destination and actual stop.**
  `target/sm-workflow/tasks/p17-07-qualification-2246/handoff-2465/exact-car-delegate-task-return-evidence.json`
  records destination Session
  `delegate:sm-workflow:org.example.MinutesQualification:p17-07-exact-car-delegate-code:destination:p17-07-isolated-destination`,
  fixture commit `e72e156aa0b01d1253714ed05945dda508da40ae`, tree
  `0cba0f59a7884a470729cb42f5eb9d17077b0b00`, Compile and TestOnly
  Exited(0), one test, and ReturnReady recollected without SBT or commit.
  Requester adoption and publication were not performed. Separately,
  `~/backup/work.d/2026/12/sm-workflow/p17-delegate-repair-window/installed-proof.json`
  records the actual CNCF destination Session
  `delegate:goldenport-cncf:org.goldenport.cncf:P17-15-CNCF-SCALA-WORKSPACE-20261213:destination:01a10b3f-adfb-7083-8f38-02b79aee5ddb`,
  revision 134, generation 13, tree `b35ef229d7bd2b45d3fa98759b886d46508a76a7`,
  12 cumulative repairs and ContinueRepairs/Defer. The accompanying
  `delivery.md` reports successful Compile and 117 TestOnly cases, and no
  live resume or repair issuance. Neither record establishes requester adoption.
* **RepositorySync, isolated repair and separate live convergence.**
  `target/sm-workflow/tasks/p17-07-qualification-2246/handoff-2465/p17-07-3201-repository-review-repair-cycle.json`
  records isolated Session `035e6c75b0f1becfdc5a1978fa7a29fc`, original tree
  `2c3f43bc61575799483c7c635772552ce76ae414`, repaired tree
  `418f2b29d51ac22a8946f7b83caab099f9020f50`, finding
  `minutes-seconds-divisor`, successful Compile before and after repair, and
  local fixture convergence at `1c99331f34163468a10ba4ad66f54ca4d4eb2729`.
  Review and re-review used separate Codex callers; repair was caller-authored
  after provider preflight, and unchanged-candidate duplicate Compile was zero.
  Separately `~/backup/work.d/2026/12/sm-workflow/repository-sync-commit-recovery-20261216/sync-final-evidence.json`
  records resumed child Session `d2ee8eb0ec545c9b0bed677c05648a95:repository-1`,
  refreshed commit `0a7a47b620362cd4a6d8358c00567b9a527857da` and tree
  `289d0c9a2e7e5e217342cd4d797be95c0802c598`, Compile and 3,440 tests
  passed with independent review, then a different final Session
  `e32ab635a8dd9102bb4f555ec6870a9f:repository-1` converged at
  `d4040572149c4ece37d65dd9f9fa59163772ebaa`, tree
  `13dd709f3209f390fb47738ccce782561e02df27`. The earlier checks belong to
  the refreshed candidate; this record does not assert their execution on the
  final tree or supply all repair counters.
* **Phase 36, aggregate evidence selection.**
  `docs/phase/phase-36.md:550-604` and
  `docs/journal/2026/12/2026-12-25-bounded-review-evidence.md` describe the
  18–25 December population, not per-Session counter transitions: 0/82 reviews
  sent, 22/70 repairs sent and none adopted; eight of 17 local launches timed
  out. The journal identifies 78 reviews and 27 repairs stopped by size.
  Later closure records five of six route/work cells adopted, with the local
  failed-test cell removed by user decision after about 19 unusable answers;
  it also records a free-route review that missed four known defects. This is
  not a matched candidate comparison or evidence that all later outcomes were
  defect-free. The cited window's size estimates for 12 reviews and three
  repairs may use the wrong base.
* **RepositorySync readback, fixture-based qualification.** Historical FULL
  `~/backup/work.d/2026/12/sm-workflow/local-main-publication-ac98b89e/validation-summary.json`
  identifies candidate head `ac98b89e508c82d28bbeb752e8cb1aa5e89d4140`, tree
  `435acf2ac752cbad88c8f368c0c25629b7067ec5`, Session
  `0e8a1ea3c12140e96181baedbea17c98`, Human and exit 1: 3,959 passed and four
  failed. The failures are unavailable checkout and Equal/LocalAhead/RemoteAhead
  retained validation on reopen. The fixed selected qualification in
  `~/backup/work.d/2026/12/sm-workflow/repository-sync-converged-validation-20261230/validation-summary.json`
  has head `ac98b89e508c82d28bbeb752e8cb1aa5e89d4140`, different tree
  `1b76209b8bff7dff4c77be9b4b0bb0f7680817be`, Session
  `7bb68997034126609229faf7dce02f07`, retained `standalone-state:12` revision
  1 / instance revision 12, and two typed TestOnly Exited(0) receipts: nine
  plus five tests. This is fixture-based behavioral qualification, not a live
  GitHub synchronization and not the same candidate tree as the failed FULL.
  It does not by itself prove all six installed entry points or an S11 matched
  comparison. The receipt contains the actual selected checks and process IDs.

No extra tests or effects were run to produce this record. Other owner-specific
cases and exact counters stay explicitly unavailable until their retained
records are found; missing observations do not imply zero or successful closure.

### S02 source boundary observed

At the S02 base, `GoalPhaseNativeValidation.scala:3049-3067` turns an
admitted failed receipt into a display directive before calling
`RepairableChecksObserved`. Its own comment states that the failed check and
raw output are not a complete typed finding catalog. Likewise,
`GoalPhaseNativeReview.scala:315-318` passes review findings through a
string-valued directive. The ordered controller cannot recover authenticated
finding IDs or severity from those strings. Missing fields must stay incomplete;
message text and positions cannot supply identities. The structured ReviewFix
origin still has finding IDs at `StandaloneFixExecution.scala:350-357`, before
formatting them for the existing repair control.

A retained GoalPhase inventory also needs to survive the fixed state projection
in `GoalPhasePrerequisitePublicationRecovery.scala:424`, the corresponding
host recovery field list, and the repair-progress comparison. Those files and
the native GoalPhase producers are outside the issued S02 paths. This is a
source-scope dependency, not a completed implementation or validation result.

The adopted S02 inventory subsequently added the two native producer paths.
The current unvalidated candidate retains compact validation and admitted review
metadata in the replayed ordered state, alongside their original native
references; the full payload and result remain in their existing owner records.
No additional effect or issue record is written. Its
inventory projection treats check-only failures and missing review namespaces
as unidentified, references the full native input for inspection, and does not
infer severity or criterion links. The standalone ReviewFix projection uses
its original typed review reference, while RepositorySync's failed-validation
projection checks its retained candidate and receipt. These are source-level
changes and fixture specifications, not installed qualification. A legacy
request-free review has no authenticated Session namespace or report revision;
a structured empty result and unavailable observations remain distinguishable
by the retained metadata and source input. A purpose-driven RepositorySync failure requires its
own source-bound projection and has not yet been qualified here.

The publication recovery comparison, its host field list, and repair-progress
comparison still need coordinated treatment of the reconstructed evidence.
Any comparison representation must stay compact and refer back to authenticated
native source records rather than serialize complete payloads or requests into
a new recovery snapshot. No Compile, test, independent review or publication
has been executed for this S02 candidate.

The subsequent S02 source candidate adds compact owner-input comparison to the
publication recovery representation and its host shape check, and compares the
retained inputs at the repair-window successor. RepositorySync request capture
now consults the projected inventory for both ordinary and Purpose branches;
Purpose interrupted checks retain an interruption occurrence rather than a
failed-receipt claim. A producer-to-recovery fixture was added. These changes
have not been compiled or executed. Current reconstruction still lacks complete
attempt, diagnostic, criterion and dependency attribution, standalone owner
consumption and a full recovery/legacy round trip. An admitted empty review retains its own owner record and differs from an
older source with no record; its fixture and legacy recovery round trip remain
unexecuted and must not be treated as qualified compatibility.
The admitted review's issued revision is retained separately from the report
reference when available. Its category is not a severity and no per-finding
criterion or dependency is inferred from a general plan or selected check.
Remaining missing source bindings include actual validation attempt identity,
carried execution origins, typed lint finding IDs, per-finding criterion and
dependency links, amended standalone conditions and prior candidate attribution.
Standalone issued work now includes original review references selected through
the projected finding inventory; broader check and amended-condition owner
projection still remains incomplete. The
Purpose interruption has not been exercised by a retained end-to-end fixture.

The failed-check projection also carries the selected check dependency and the
latest retained new-attempt reference where supplied, together with compact
dependency-execution bindings. Those fields remain separate from per-finding
links; no missing attribution is manufactured. No runtime checks were run.
The standalone ReviewFix issue path now rejects a projection that omits an
admitted finding or original reference and issues those references from the
inventory. Applicable GoalPhase required criteria are captured separately from
per-finding links. Dependency executions are compact structured metadata.
Neither change has been executed or independently reviewed. The unimplemented
owner cases and richer attribution above remain open.

The later shared standalone Work projection carries the selected check objects,
receipt positions, any managed attempt or external capture association, its
original candidate when supplied, Task dependency labels, effective and due
conditions, and ordered amendment records. Issue consumes receipt-source and
amendment references from that projection after checking the selected-check
prefix and amendment chain. Earlier observations remain tied to their original
candidate; they do not acquire per-finding criterion or dependency links.
Prior review text lacking typed finding IDs stays unidentified. A shared Work
fixture now exercises a failed receipt, a historical external association,
amendment and task scope, and original ReviewFix identity. This is authored
source evidence, not an executed or installed qualification. Remaining limits
include unavailable stable IDs, severity and individual condition/dependency
bindings when the owner record does not supply them, and the unexecuted
Purpose and full recovery integration scenarios.

The S02 continuation now has authored changes to use one owner issue
accumulation for live completion and retained reconstruction, retain report
ordinals independently of ancillary observations, and scope compiler sidecar
locators to the failed check. Historical native and host recovery can compare a
saved controller without finding inputs only after the native saved-direction
boundary; fresh targets still require the current shape. These changes and the
new fixture have not been compiled, run, independently reviewed or admitted.
The earlier finding-input shape was candidate-only and was not installed or
published. Pure fixtures now cover owner-issued recurring and distinct new IDs,
repeated projection, ancillary separation and check-bound sidecar locators.
Full installed ordinary Submit plus two-reconstruction traces, actual tool
sidecar round trips and other public entry-point scenarios remain for S10. The previously retained 508
validation cases remain evidence for their original candidate only.


### S03 authored proposal (validation pending)

Added a pure, owner-supplied candidate/plan/occurrence-bound disposition assessment and a saved acceptance boundary projection. Required conditions without satisfied observations remain explicit; proposed classifications do not authorize transfers or closure. Active prerequisites, missing edges, cycles and conflicting evidence remain visible. The authored focused regression covers all five dispositions, a diamond with an anchored cycle and missing edge, an unanchored self-cycle, stale candidate, conflicting evidence, replay and input permutation. These are authored cases, not observed passing checks. Compile and test-admission remain to be run on the actual candidate. Existing producers must supply authenticated grounds and active occurrences; absent bindings remain undecided. Further owner-level and installed-operation qualification belongs to later steps.

S03 continuation adds an owner-authenticated acceptance/check evidence boundary tied to the saved Plan revision, candidate and receipt; missing or stale references remain not evaluated. The pure assessment excludes historical-only occurrences from current proposals, retains disputed edges separately and propagates only established edges. Authored regressions now include scoped required/optional conditions and Usage, rejection of incomplete acceptance, all mandatory ground types, unidentified evidence and disputed prerequisites. These assertions remain unexecuted. The callable boundary has no production grounds activation in this Step; later owner integration and installed qualification remain outstanding.


### S04 authored boundary (validation pending)

A deterministic selection primitive, an advisory bound context state and an exact GoalPhase validation read boundary are authored. The context records manifest availability, predecessor digests, reservations and unknown usage; an authored two-turn fixture covers successor, replay, stale candidate, changed evidence and limits. These are source changes and unexecuted fixtures, not a passing check or observed API activity. Retained readback currently supports the GoalPhase validation material only; candidate source and bounded output-range retrieval, complete owner-selected obligation projection, actual encoded route envelope and split/join qualification remain open. No provider was invoked. Compile, admission tests, independent review and connected installed qualification remain outstanding.

S04 continuation authors a range-only GoalPhase validation path: the exact reference, selected check, candidate, Step and validation source revision are checked before using the existing bounded capture reader. A strict UTF-8 and digest check precedes state advancement, and the initial limits remain fixed. The authored retained-validation fixture reads two selected bytes through this path; those assertions have not been run. Projection retains a failed check as supplied evidence and a separate unresolved obligation. Source snapshots, other owner families, installed behavior and live provider accounting remain unverified; refusal does not constitute a passing assessment.

The authored deterministic adapter now compares the authenticated owner head and tree with the selection, intersects route and assessment budgets, and measures the serialized assessment envelope. Its fixture exercises same-tree/different-head refusal and missing mandatory selection coverage. Per-turn input estimates and observed token counts are retained separately; the larger amount is reserved. These remain unexecuted fixture assertions. Split-union completeness and live provider dispatch remain outside this authored qualification.

### S05 authored advisory path (validation pending)

The source now separates deterministic disposition from an advisory proposal,
retains the existing trend stop and introduces a Decision-specific intent and
outcome history. The advisory is not an executable directive and does not admit
repair. Its producer request is classified as strategic design, constrained to
Astra and the registered verified-free route; the producer must still admit and
reserve the actual allowance. No paid execution or provider call was made here.
The authored codec and policy fixtures cover pending and unknown effects,
candidate crossing, scope and check preservation, typed preflight and Japanese
presentation alongside original evidence.

The new Decision entry is deliberately narrow: it requires a reconstructed
original opportunity, remaining repair allowance, candidate-bound complete
validation receipts, retained prior observations, applicable criteria, original
output and a bounded ready context. Missing or ambiguous material, unavailable
external captures, unknown individual findings and absent runner leave the
existing Decision without a send. The practical reachability of this branch
from real retained owner records has not been demonstrated. The source changes
and authored fixtures have not been compiled, tested or independently reviewed;
intent persistence, interruption recovery, quota settlement and installed
behavior require validation on the issued candidate. Later S06 and S09 retain
their separate repair and connected reconstruction responsibilities.

The subsequent authored continuation replaces the earlier check-only gate
with a Step-review recurrence branch. It requires each comparable observation
to match its retained review, owner occurrence and the same open issue IDs,
and retains the actual intervening repair requests. Selected Validation output
is read through the existing candidate-bound managed or external capture path;
partial, crossed, unavailable or over-limit material remains unavailable. An
existing retained managed-validation fixture now specifies selection, a crossed
head and a bounded complete read. These source assertions have not been run;
the full four-review owner-to-advisory route is not yet demonstrated.

The free-route receipt policy now records a settled measured total without
inventing a monetary charge or separate token counts. Earlier pre-dispatch
declines can coexist with the active Astra receipt; an earlier dispatch or
uncertain effect is not accepted as an unsent route. These are authored checks,
not observed provider activity or a passing validation result.

The authored ordinary strategic selector now accepts an explicit owner-supplied
finding-strategy purpose. A routine disposition takes the existing no-provider
path; justified ambiguity requires a reconstructed S04 selection and otherwise
returns a decision-needed state. When the exact prior ReviewStep resource was
confirmed during ordinary history replay, that resource can be reused for a
same-candidate, same-receipt RepairStep. The existing source does not yet
independently select this optional purpose, and a four-review installed
qualification remains unverified. The controlled ADMISSION specifications
cover the policy branches and reuse of a retained review selection; no test or
provider call has been run for this continuation.

### S05 owner selection continuation (authored, unvalidated)

The original S05 findings issue-18 through issue-22 remain OPEN in the issued
1760 work. Their original review is retained at
`target/sm-workflow/host/inputs/phase-23-20261230/s05-review-1720-result.json`.
No disposition or prior check is changed by this journal entry.

- issue-18: The authored owner path resolves selected Review ordinals to the
  existing canonical occurrences, checks the retained candidate, review and
  receipts, and takes a deterministic CURRENT path for an admitted repair. A
  bounded typed set of competing approaches can select the separate advisory
  path. The source and focused fixtures have not been compiled or executed;
  actual Repair-frontier dispatch, attestation and replay remain unverified.
- issue-19: The existing observation binder matches each historical review to
  its own occurrence IDs. The authored four-set fixture currently exercises
  that binder and trend stop only; a complete four-review native owner route
  to the advisory has not been demonstrated.
- issue-20: Existing bounded advisory transport binds original evidence while
  omitting it from the returned provider JSON; the retained candidate's size
  boundary has not been revalidated in this continuation.
- issue-21: The existing proposal validator binds the progress baseline and
  required checks, and the new candidate branch requires an exact offered
  action and paths. Whether all prohibited instructions are rejected remains
  subject to candidate-bound review and tests.
- issue-22: Existing outcome retention distinguishes observed non-dispatch,
  unavailable, declined, invalid and unknown, retaining the no-replay boundary.
  The new Repair-frontier path has authored pending and unknown codec cases;
  actual live frontier and provider accounting have not been exercised.

The previous candidate's Compile and admission receipts remain historical
and are not evidence for these edits. Compile, test-admission, independent
review, actual free-route accounting and the complete owner/replay regression
are unrun. Original BSP UNKNOWN remains unchanged. No provider call, effect,
Submit, publication or additional repair charge is asserted here.

### S07 review boundary (authored, unvalidated)

The GoalPhase native review path checks the issued request, candidate, check
receipt and saved Plan before admission. The authored transition carries the
issued identity, revision and effective acceptance observations to the existing
review action. An unsatisfied required observation remains an obligation that
can support an independently admitted repair; an absent or not-evaluated
required observation does not establish coverage. The authored fixtures cover
the GoalPhase ordered transition and native request admission, including a
crossed request and a decision-needed outcome. These are source-level fixtures;
no execution or reopened-session result has been observed for this candidate.

Purpose, authority and acceptance changes remain with their existing decision
owners. In the standalone work-entry source, `findingApplicabilityC` consumes
the admitted task, current amendments and receipts before the work bundle is
issued; the ReviewFix inventory is checked against original findings and
references. Candidate capture separately checks the adopted paths and current
checkout before staging. In RepositorySync, `selectedC` reads the admitted
direction against the retained candidate and validation intent; adoption
rechecks the target and participant, admits evidence and re-observes before
storing a direction. Its `Defer` branch stores no direction. These are source
observations, not proof of an installed or reopened owner route. The authored
answer fixture checks the explicit prior-effect and uncertainty gates and
Defer without claiming an adoption or effect. Existing standalone applicability
fixtures retain amended conditions and historical receipt references.

The complete authority-difference classifier, denial through every owner and
reopened runtime behavior have not been established by this entry. No accepted
result, new authority, review, check, effect or closed obligation is asserted.


### S07 issue-25 owner fixture (authored, unvalidated)

The selected admission suite now calls a focused isolated native Plan revision
scenario. It submits a changed-purpose proposal, preserves the captured question
across repeated reads, and uses independently prepared specification-owned
answers for rejection and adoption in separate scenarios. It also specifies
refusal of an unoffered choice and an answer without imported evidence, along
with unchanged source bytes and no SBT executions during the decision interval.
The existing native review fixture exercises the covered repair and rejects
crossed or absent observations. Inventory recognition remains separate from
permission to execute. These are authored fixtures, not observed test results
or real Human directions. Issue-25 remains OPEN pending candidate validation
and independent review; no check, adoption or closure is claimed here.

### S09 reconstruction scope and authored coverage

The issued S09 work retains P23-05, P23-09 and P23-12. The recorded
structural-deferral input transfers S08 and S10–S12 to the follow-on scope at
`target/sm-workflow/tasks/phase-23-20261230/scala-3.3.8-close/followup-scope.json`
(revision `b38c2c38f0fc988bb99ce93e5842756a728a17f3749b87da20a6b2a565ca0253`).
S08 transfers P23-10 and P23-13–15; S11 transfers P23-11. The destination
document describes a proposed follow-up with no assigned Phase identity. The
S08 implementation and separate CML delta are preserved references, not
accepted checks or a closed Step. The existing S05 issue-18 remains OPEN.

The admission suite already describes native double reopenings for retained
review findings, completed and uncertain advisory dispatch, selected repair,
and a failed TestCompile with its managed evidence. The authored S09 additions
compare the candidate, plan and repair state on reopening and reject a crossed
candidate tree or check. RepositorySync's authored additions reopen a stored
successful, failed or timed-out validation twice and check its receipt,
frontier and SBT execution markers. These are executable specifications, not
observed results. Compile, test-admission, full boundary coverage and
independent review for the S09 candidate remain unverified.

The Standalone and GoalTask owner specifications now include two additional
fresh runtime reads over each retained store after recovery. They compare the
issued work or Human decision, stored payload, revision, history and checkout.
A separate fixture seeds nine or ten spent repairs, records a passed Compile
receipt followed by a failed focused receipt, and specifies the last available
repair or exhausted Human decision across two fresh reads. Those receipts and
the seeded counts are fixture inputs; neither an actual SBT execution nor an
actual tenth repair is claimed. Boundary coverage beyond these cases remains
open until separately established by candidate validation and review.
