# Precommit selected-Step review

P69-PRECOMMIT-REVIEW-01 adds an ordinary native route from conditional Step
Closing to independent review when an observation arrives before any closure
attempt. An external report motivates review; it is never installed as a native
review verdict. The selected Plan, accepted prefix and repair policy remain
unchanged. This contract grants no process, commit or remote authority.

## R1 — Passive description

`GoalPhaseService.describeGoalPhaseStepReview` accepts
`GoalPhaseStepReviewDescriptionInput(sessionId)` and returns
`GoalPhaseStepReviewDescriptionResult(sessionId,outcome,message,target,requestOperation)`.
The eligible outcome is `review-available` and requestOperation is
`requestGoalPhaseStepReview`.

The owner walks contiguous actual native history. Only the active unsuspended
selected Step at Closing, with valid conditional admission, complete passed
retained candidate/checks and no same-generation ReviewStep or previous request,
is eligible. Description performs reads only. It appends no history, issues no
work and reruns no successful check. Candidate and dependency freshness use the
existing typed observation and validation preconditions.

The typed target binds Session and definition, participant, exact source revision
and cause, complete Plan, Step and generation, original base and completed prefix,
candidate and its retained revisions, validation/check reference, conditional
admission and repair progress. Public Record naming is normalized before strict
decoding. Missing, null, extra, crossed or stale fields refuse.

## R2 — One native request

`GoalPhaseService.requestGoalPhaseStepReview` accepts
`GoalPhaseStepReviewRequestInput(sessionId,target,reason)` and returns
`GoalPhaseStepReviewRequestResult(sessionId,accepted,outcome,message)`.
Successful outcome is `review-requested`. Reason must contain non-whitespace
prose, use well-formed UTF-8, contain no control characters and occupy at most
16 KiB. It is retained in the native request and included as an observation-only
motivation in assigned ReviewStep WorkOrder context and the existing Advance
message. The selected Plan Step purpose remains immutable. No field is
interpreted as a command, result, approval or external evidence reference.

The operation repeats current eligibility and freshness checks, compares the
complete structured target and appends exactly one mechanical transition through
the existing atomic native owner. Its immutable cause is
`ordered-step-review-request:<original-source-revision>`; its reference prefixes
that cause with the Session identity and uses revision `1`. The CML edge is
Closing → Review on `step-review-requested`. Native CAS arbitrates concurrent
requests. A repeated request refuses without another append.

## R3 — Review and repair lifetime

`StepReviewRequested(candidate,checksReceipt)` clears current conditional
admission and establishes the internal `stepReviewRequired` obligation. It
preserves Plan, generation, base, completed prefix, candidate, successful checks,
all repair counts/control/observations and native history. It reserves no repair.

Ordinary Advance issues the existing independently assigned ReviewStep on that
same generation. Repeated Advance returns the same pending work. Reopening after
the mechanical request, including before issuance, reconstructs the obligation
and motivation from the retained request and exact historical candidate/checks.
Fresh and retained pending ReviewStep outputs carry the same motivation in their
Advance message; RepairStep messages do not inherit it.

Only a genuine independent repair verdict reserves a normal repair batch. The
existing ceiling of ten is unchanged: a Step with eight consumed batches moves
to nine only when its actual repair verdict is admitted. RepairStep completion
requires ordinary candidate capture and fresh successful qualification. The
obligation survives candidate clearing, policy adoption, repair and restart.
Even an unchanged conditional Plan must then receive a fresh independent
ReviewStep; the covered-review-completion shortcut cannot discharge this request.
Clean triage also retains the obligation. Decision, uncertainty and scope
judgments retain their existing stop semantics.

An actual independent accept verdict permits ordinary Closing. The separately
authorized ordinary Step commit resets `stepReviewRequired` for the next Step or
whole-Phase inspection. Unrelated conditional Steps keep their normal admission
behavior. Old successful validation receipts remain immutable historical facts.

For a fresh review, a host configured with `textus.ai.profile=codex-cli`,
`textus.ai.bounded-task.openai=false` and
`textus.ai.bounded-task.local-ollama=false` uses the existing independent Codex
assignment. A registered provider runner cannot select the included review or
Claude route under this configuration. The ordinary review receives the
retained candidate and check receipt. An earlier provider intent with an
unknown effect keeps its existing recovery rules.

A generic provider's caller recommendation must fit the retained independent
caller assignment. If it disagrees, the workflow retains the returned receipt
as unbound and does not issue work on that recommendation.

## R4 — Refusal boundary

PhaseClosing, Decision, current Human or Work suspensions, required-review
frontiers, missing/failed/incomplete checks, stale candidate/dependency facts and
already committed Steps refuse. Any actual closure check, intent, commit or
unknown effect must follow its existing owning recovery route. This request
cannot reopen or reinterpret such an attempt, manufacture Human work, alter Plan
policy, refund counters or create new effect authority.

## Executable evidence

- `GoalPhaseOrderedProgressionSpec`: preserving accepted state and eight consumed
  repairs, charging the genuine ninth repair once, refusing crossed/ineligible
  frontiers and closure intents, retaining review through fresh qualification,
  refusing covered completion and resetting on normal Step commit.
- `GoalPhaseStepReviewRequestSpec`: real public Start/work/Advance/checks in
  newly test-owned repositories, accepted prefix, passive description, exact and
  malformed requests, candidate drift, one append, restart before issuance,
  repeated Advance, actual independent repair, new checks/review and local
  closure with next-Step reset. No native records are fabricated.
- `NativeGoalStepReviewRequestCliSpec`: actual installed executable selected by
  `smworkflow.spec.installedCommand`; OLD installation root selected by
  `smworkflow.spec.legacyRuntimeRoot`, NEW root by `smworkflow.spec.runtimeRoot`.
  A new isolated host reaches conditional Closing with OLD, then NEW reopens the
  same Session, requests review and completes genuine repair, fresh checks,
  independent review and ordinary local Step closure. Both roots must already
  exist; the suite neither updates an image nor operates a real Session.
- Generated ABI and Help specifications cover the CML-declared business records
  and Operations. Generate products through normal Cozy generation.

These are executable coverage declarations. Their presence does not claim a
successful generation, compilation, test run or installation qualification.

## Incomplete independent review

An independent Step review can return `decision-needed` with one typed
`reviewFollowup`. Use `{"kind":"test-only","suites":["fully.qualified.Suite"]}`
for missing execution, `{"kind":"review-scope"}` for independent review of the
remaining issued scope, or `{"kind":"human-decision","question":"..."}` for
an actual question. Existing typed Plan and dependency decisions keep their
own routes. The first two variants cannot report acceptance or authorize a
repair, invent a program or change the Plan. Each action has a bounded use on
the same reviewed candidate. The next review receives the complete issued diff
and outstanding issue context, even if only a test was missing.

If a conclusively completed included-provider review asks for an action already
consumed on that candidate, ordinary Advance can issue one replacement review
using its retained independent caller assignment. The provider reply and
consumed action remain in history. The replacement uses the same check receipts
and requires a real independent result. A claimed WorkOrder or unresolved
provider effect cannot be superseded through this continuation.

The issued review lists the relevant issue IDs and highlights the `REVIEW`
issues that need a disposition. A verdict must use only these IDs and must
cover every required ID. `RECURRING` requires a unique ordinal for an actual
finding in that verdict. When a retained completed provider verdict fails
issue coverage, ordinary Advance records the specific refusal and uses the
same independent replacement route when its WorkOrder and caller qualify.
It retains the original verdict as execution history and requires a new
independent review of the same checked candidate.

TestOnly selection uses the host's CNCF grants, managed workspace at the exact
repository root, the `sm-workflow-repository-validation-N` workspace convention,
and fixed suite classes. Use an unoccupied ordinal and declare the exact suite
set. The ordinary current candidate and check selection must still match.
The current staged Step changes must stay within the selected staging paths.
A selected path covers itself and descendants separated by a path separator.
Both endpoints of an affected rename must be covered by the selected paths.
The native validation owner appends its separate selection, preserves the
authoritative successful prefix, and executes only the supplemental check(s).
Missing registration is a setup error. A missing native response remains
unknown. Failed supplemental validation uses the ordinary check/repair rules.
This continuation accepts an ordinary complete Step validation prefix and
does not broaden dependency, metadata-discovery or existing qualification scope.

Old generic `decision-needed` remains readable. After its actual
`ResumeAssignedWork` answer is accepted, the authenticated participant may
select one exact registered suite with `advanceGoalPhase --sessionId ID
--reviewFollowupSuite fully.qualified.Suite`, before any fresh reviewer is
issued. Then use ordinary `advanceGoalPhase --sessionId ID` with no special
argument. The existing answer and candidate/check references are verified.
The old rationale is not parsed as a test request or evidence of success.
This route also supports a completed successful opt-in TestOnly reselection.
The selected suite must be outside the original reselection inventory and use
an unoccupied registered check. The replacement cases and successful prefix
remain bound to their original results, with only the new suite executed.

Before a reviewer is issued, the same operation can select a registered suite
whose conventional Scala test source is in the checked Step candidate. A
passed TestOnly check for another suite does not cover this request. The runtime
retains the original receipts and selects only the missing suite. The
supplemental TestOnly must demonstrate actual execution of the selected suite.

Each Step candidate may use one scope correction and one TestOnly follow-up.
After a successful opt-in TestOnly reselection, the participant may still select
one new suite as described above. That suite ends the exception, and a later
TestOnly selection for the same candidate is refused.
A scope correction prompts a fresh independent review of the same candidate.
That review can request the separate validation action using typed TestOnly.
An already covered suite or repeated action cannot dispatch another check.

For a legacy report that resolves its recorded findings and has no decision
fields, the authenticated participant can select the missing test if the
immediately preceding review requested a scope correction for the same
candidate and checks. Use `advanceGoalPhase --sessionId ID --reviewFollowupSuite
fully.qualified.Suite`. This also continues an already issued, unanswered
legacy question for that exact report. The runtime retains the old question
and supersedes it without recording a Human answer. A genuine explicit
question, repair finding or business proposal retains its original route.
The native host must grant the exact fixed TestOnly program. The review prose
does not select a program. Successful checks remain in the validation prefix,
and independent re-review still owns all acceptance conditions.

The owner can also select that missing suite after the bounded provider call
has returned an explicitly retained unknown result without an issued review
worker. The old attempt remains unknown in history. The supplemental
validation creates a distinct check receipt, and only its success can lead
to a new review of the augmented evidence. An outstanding provider intent
with no returned outcome does not qualify.

### Read review check evidence

Ordinary issued and retained GoalPhase reviews carry the exact check identity,
termination, typed verdict, selection and available counts. Check stream
metadata names the Session, candidate tree, native validation receipt and
revision, and reports capture lengths and prefix status. The public review
body omits raw successful stream data. A bounded diagnostic excerpt on a
failed check is explanatory evidence. Native validation and review admission
continue to use their authoritative receipts.

New dependency-free GoalPhase reviews persist the check projection with the
exact typed validation receipt reference. RepositorySync review and destination
DelegateTask Review and DeliveryAcceptance use the corresponding native
validation checkpoint reference. The check projection retains facts, stream
lengths and digests (or the existing managed capture reference). Ordinary reads
can render the retained projection directly. Legacy body or excerpt requests
read the owning source checkpoint, with no latest-check substitution. Existing
inline WorkOrders are readable without migration. Source checkpoints belong to
the same retained Session history as their issued work. A missing checkpoint
or crossed capture cannot establish validation success. Claiming a pending review
for a registered Claude process or an explicit release compares the saved work
in this retained form, or inline when it was issued before receipt references.
A release keeps the API assignment of its unstarted attempt when a caller
fallback has since reissued the review for Codex. The provider result, its
retained outcome and completion use that assignment.

Use the exact issued `retained_work` reference with
`WorkflowRetainedWorkService.readWorkflowRetainedWork`, view
`review-check-excerpt`, and `range` with `check`, `stream`, `firstLine` and
`lastLine` as a JSON object. Include `validationReceipt` to select an exactly
bound dependency check. This reads only the requested retained stream
range under the original participant and candidate binding. Missing, crossed,
truncated and oversized ranges are unavailable. For a legacy client requiring
the original public fields, the explicit `legacy-review-body` view retains the
old representation. These views neither validate nor decide the work.

Before review, the same excerpt view accepts the exact issued GoalPhase
Step `RepairStep` reference for a terminal failed Compile. Select the failed
check identity in the repair's `check_failure.validation`, then request
`stdout` or `stderr`. The read uses the failed candidate and validation
source retained with that repair. An optional `validationReceipt` must
match that source. Requests for another check or missing output are
unavailable. Reading a historical repair neither changes the Session nor
launches Compile.

### Reselect an ended supplemental TestOnly

For a completed failed Step Decision where one fixed supplemental TestOnly
exited zero and the complete reporter output identifies one canceled opt-in
case and zero failed tests, the authenticated Phase participant can supply
`advanceGoalPhase --reviewTestReselection <json>`. Use the exact
`sourceRevision` of the failed validation, its `completedRevision`, the
retained candidate `head` and `tree`, the fully qualified `suite`, the
literal ScalaTest `excludedCase`, and the attributable `reason`. This selects
a successor and starts no process. The option is accepted once at that
Decision. Ordinary Advance then runs the replacement and independently
reviews the same candidate after its accepted completion.

The original failed result remains in history. The successful required
prefix is authenticated against the original check chain and reused. The
replacement uses a registered exact TestOnly selection for the other suites
and the original admitted program's literal case selector for the remaining
cases in the mixed suite. The reporter output determines the case names; it
supplies no new passing receipt. The initial supported reporter shape is one
flat named group in the affected suite, with a complete visible case count
matching the native report. An unresolved, incomplete, ambiguous or actually
failed selection cannot be narrowed by this operation.

### Carry Step evidence into Phase evaluation

Ordinary `advanceGoalPhase` adds `DeferStepEvidenceToPhase` to the exact unanswered
Step review decision when the retained independent review returned
`decision-needed` with no findings or separate work proposal, all applicable
required Step conditions are satisfied, and every unresolved issue belongs to
the current Step and is an open REVIEW issue explicitly marked `NOT_REVIEWED`.
The same candidate must have the complete successful selected checks. The
decision lists every affected issue and the original review reason for it.
The choice applies to the entire listed batch.

The operator must explicitly confirm that the listed items are evidence gaps.
Prepare and independently register the exact Human answer using ordinary
`prepareEvidence` with family `GoalPhase` and kind `human`, then submit the
answer with its rationale and evidence through `submitGoalPhaseOrderedDecision`.
Previously issued eligible questions keep the same Session, continuation,
revision and saved input. Submission rechecks the current candidate and
required qualification and records the Human direction. A separate ordinary
Advance uses the normal Step commit authority and closure checks.

The original review verdict and unresolved issue records are retained. The
ordinary Step commit uses the exact review reference and successful validation
without reissuing either. The Phase review receives each still-open issue,
its review reason and the Human direction. Existing Phase checks, acceptance
conditions and independent review remain applicable.
