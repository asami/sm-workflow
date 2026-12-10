# NICT priority and deferred sm-workflow repairs

Date: 2026-12-06 (Asia/Tokyo)

Prioritize NICT work while the weekly allowance is constrained. Defer the
sm-workflow repairs in this journal until the allowance recovers. Append
further confirmed defects here as design records, with their cause, proposed
correction and acceptance conditions.

See [Maintenance follow-up](#maintenance-follow-up) for the current state
and validation results.

## GoalTask source references in provider review and repair

**Status** Deferred until the weekly allowance recovers.

A GoalTask can start with a local scope document such as `scope.md` as a
`file:` URI in `sourceReferences`. During provider preparation, the workflow
combines those references with `evidenceReferences` and requires each
reference to be present in the retained execution evidence. A scope document
recorded only as a source reference therefore stops preparation with
`reference-context-unavailable`. The ordinary caller route can still be
selected, allowing the defect to recur even with a valid OpenAI daily
allowance. [Reference resolution](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/BoundedWorkIncludedAi.scala#L327)

Resolve the admitted scope document through the existing authorized resource
reader. Retain the selected content and its source revision with the owning
Session so review and repair can build their provider input from the same
material. Apply the existing size and source checks. Keep the execution
evidence checks for test and semantic-result receipts. An unavailable or
unreadable source should produce a specific preparation reason and use the
ordinary fallback.

When work resumes, qualify this with an isolated GoalTask that starts with a
`file:` source reference. Use an offline provider fixture to verify that both
review and repair receive the retained scope text and return results through
ordinary admission. Check that an inaccessible source blocks dispatch and
that stale execution evidence is still refused. Preserve existing Sessions,
history and accepted results during rollout.

## OpenAI review result admission in CNCF Phase 117

**Status** Deferred until the weekly allowance recovers.

OpenAI returned review responses that sm-workflow rejected with
`typed-result-not-admitted`. The preserved rejection summaries identify
`canonical-result`, the stage that checks the typed result's round trip and
the identity of the applicable acceptance criteria. The original records
examined for Phase 117 leave the exact failed predicate unresolved. A later
review passed through the same OpenAI route, making the response contract
and the specific issued review the relevant boundary. [Canonical result
checks](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseNativeReviewAttempt.scala#L1407)

Build on `a8286c56` for continuation after repeated rejection and `1f6b3ba6`
for retention of rejected output and precise reasons. Reuse any available
saved response and the exact issued criteria for offline reproduction.
Carry the Phase 18 compatibility handling for reviews with zero applicable
criteria into the shared response contract work in [Phase 31](../../../phase/phase-31.md).
Qualify ordinary admission for a valid response, including both supported
zero-criteria representations. Verify that missing or extra required
criteria produce specific reasons and preserve the received result for
diagnosis. Keep the candidate and independent review requirements in force.

## Metals and Scalafix compiler repair in CNCF Phase 117

**Status** Deferred until the weekly allowance recovers.

The C2 compiler error was E172 on a comparison between `WorkspaceId` and
`null`. Metals returned `no-action`, and Scalafix returned
`formal-failure` after invoking `ProcedureSyntax` for that diagnostic.
The existing automatic import correction does not cover this type error.
The Scalafix selection can fall back to the first compiler diagnostic when
no diagnostic matches its procedure-syntax recipe. That can launch the
wrong rule and obscure the applicability gap. [Tool
selection](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/ScalaMetalsProcess.scala#L137)

Reuse the configured repair and diagnostic changes in `b9eaeebc`. Bind the
Scalafix recipe to a matching diagnostic, record why no rule applies, and
consider whether a bounded repair for the E172 case is safe. Qualify with an
E172 case and positive fixtures for the supported tools. A proposed edit
must match the pinned candidate and pass recompilation before it counts as
a successful repair. An unsupported diagnostic proceeds through the
ordinary AI route with its actual reason.

## RepositorySync automatic commit and execution approval

**Status** Deferred until the weekly allowance recovers.

The ordinary directory sync was requested with only `syncMode=FULL_STATE`.
The applicable default was `auto-commit`. The execution approval layer
rejected the launch because uncommitted content could reach GitHub, so
the native workflow did not evaluate the working tree on that invocation.
A later invocation explicitly selecting `confirm` started and returned
`PolicyDecisionRequired`. The caller's proposed journal-file exclusion
was never adopted. [Policy
selection](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/RepositorySyncPolicies.scala#L65)

Keep the `auto-commit` default. When that policy applies, the native
workflow owns purpose grouping, validation, review, commits and
synchronization of the intended changes. The skill follows the work and
decisions the workflow issues. If the workflow retained `confirm`, the
skill presents its Human decision and returns the operator's answer to the
same Session. Execution approval failures are reported with their actual
reason and do not select a different synchronization policy.

When work resumes, verify the ordinary directory and single-repository
entries with an isolated dirty checkout and the default policy. Confirm
that intended changes are committed and the configured remote converges
without an additional dirty-work approval. Verify that explicit `confirm`
waits for an answer, `error` stops before mutation, and existing Sessions
retain their selected policy. Investigate the launch refusal separately
from native policy execution.

The installed `sm-repository-sync` skill and the sm-workflow source copy
now describe the same policy. An offline walkthrough covered automatic
synchronization, an already supplied Human answer, and a launch refusal.
Keep the standing automatic-sync policy and its scope in sm-workflow
configuration. The skill invokes the ordinary entry and follows the
decisions it returns.

After the runtime work, begin the end-to-end check at the installed skill
entry with an isolated dirty checkout and test remote. Verify that a standing authorization for
that repository and destination allows an ordinary sync to reach the
expected remote tip without a caller-generated approval prompt. Verify
that `confirm` presents the native Human question and returns the real
answer to the same Session. Exercise a launch refusal and verify that the
skill reports it without changing policy or using a different push route.

## RepositorySync host initialization source inventory

**Status** Deferred until the weekly allowance recovers.

During a directory sync, adding the declared checkouts for `textus-ai-core`
and `development-workstation` left `workspaceInitializations.sources` incomplete.
CNCF rejected host initialization before Git started. The caller then inspected
the process plan and patched the two IDs into the list by hand. The same
aggregate Session completed after the correction. Preparing this redundant
list through an AI caller incurs cost for work that can be deterministic.
[Current host initialization contract](../../../spec/repository-sync-directory-list.md#packaged-ordinary-candidate-binding)

Make sm-workflow's host preparation derive the source inventory from the
workspace declarations already admitted for the selected host and supply it
before CNCF initialization. Keep CNCF's authority and root-separation checks
in force. A missing workspace or grant should identify the missing host
binding. The sync skill supplies the selected directories and follows the
public Session result.

For a directory sync, the skill forwards the selected checkout directories
and any explicit policy choice. sm-workflow's `RepositorySync` asks CNCF's
typed Git operations for each selected checkout's status and builds the
change inventory from the returned paths. RepositorySync applies the
configured uncommitted-change policy, with any explicit override retained
in the Session. `auto-commit` groups the intended changes by purpose and
commits them after the applicable checks. `confirm` returns a Human decision,
and `error` stops with the changes preserved. When staging, RepositorySync
passes the selected paths to CNCF. The mechanical path inventory and policy
selection run without an AI call.
[Ordinary sync responsibilities](../../../spec/repository-sync-directory-list.md#ordinary-entry-and-responsibility)

When work resumes, verify that adding an already authorized checkout lets the
ordinary installed directory-sync entry proceed without caller edits to the
process plan or an AI action for configuration bookkeeping. Use an isolated
fixture to verify a missing grant and overlapping roots still fail before Git
effects. Exercise continuation from an existing configuration wait and confirm
that earlier results and completed effects are preserved under the same Session.

## Returning workflow-owned decision targets through the skill

**Status** Deferred until the weekly allowance recovers. Source and caller
contract inspection identified three additional round trips. Their runtime
frequency and token cost have not been measured.

- [GoalPhase completion policy](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseCompletionPolicyAdoption.scala#L104). Describe constructs the target from the closing Session, including the candidate, review and completed Steps. The skill supplies the described target for adoption and the runtime resolves the current target again.
- [GoalPhase legacy release repair](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseReleaseRepairContinuation.scala#L249). Recover requires the complete target returned by Describe, reconstructs it and tests equality. The operator supplies the actual choice and rationale.
- [DelegateTask validation recovery](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/DelegateTaskValidationRecovery.scala#L216). The runtime loads the Session and observes the recovery target before comparing it with the caller's copy. Independent host observations about an uncertain process can still supply facts absent from the Session.

Use the compact target in [DelegateTask review continuation](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/DelegateTaskReviewContinuation.scala) as a design precedent. Return an immutable, revision-bound decision reference from Describe. Give the operator a readable summary of the scope. On submission, accept the reference, actual choice and attributable external evidence applicable to that operation. Resolve the full target internally and bind the decision and evidence to that same target. An intervening Session change must never redirect an earlier decision to newer work.

Qualify the installed skill with an unchanged target, a stale revision, a foreign Session and a repeated accepted submission. Verify the ordinary caller transports no full target and preserves the existing authorization, evidence and replay checks. Cover outstanding legacy descriptions and existing Sessions. Use offline fixtures after the reset.

A separate optimization candidate is the [semantic result projection](../../../spec/semantic-result-submission.md). The complete caller projects a worker result to public JSON and writes it to an intermediate artifact for submission. Check whether projection and submission can share the validated resource internally. The worker's new result and actual execution attribution are inputs. Measure intermediate I/O and model-visible tokens separately because the documented helper already transfers JSON mechanically.

## GoalPhase review submission throws None.get

The Curator HC4-REST submission in Session
`3e52e34422f7acc7ae1e412f9d806649` retained a projected independent
ReviewStep result with outcome `accept`. Eight retained XML reports contain
38 tests with zero failures, errors or skips. The completion command emitted
HTTP 500 and `java.util.NoSuchElementException: None.get` in
`complete-review-step-01/stderr.log`. The diagnostic has no application stack
frame. The issued work contains both a candidate and a checks receipt. The
exact failing expression and the persisted admission outcome require confirmation.

Identify the throwing expression from an application stack frame or an isolated
reproduction with the same runtime, configuration and retained review input.
Check the persisted admission outcome before continuing the existing Session.
Regression coverage should exercise the actual positive ReviewStep and the
specific absent field once identified. Verify a typed response, unchanged
history on rejected admission, and idempotent collection after an already
accepted submission. Resume the existing Session from its observed state with
the retained tests and independent review. The scan itself ran no Workflow
operation.

## GoalPhase design corrections for optional values

The December 6 static scan of 131 production Scala files named GoalPhase*.scala
found 519 bare-get text matches in 85 files. The following design changes are
tracked independently of the unresolved HC4-REST exception.

1. **External review route construction.** The general Phase declaration permits
   an absent review installation. When constructing the external review route,
   resolve and validate the installation once. Return a configuration error naming
   the missing installation at that point. Pass the validated installation as a
   required value to evidence admission. See the [declaration validation](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseNativeRun.scala#L326)
   and the [external review Submit path](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseNativeWorkContinuation.scala#L7752).
2. **Review work construction and restoration.** Require the candidate and checks
   receipt when creating a ReviewStep or ReviewPhase work value. Use the same
   validated constructor when decoding retained work. Report which field is
   absent and give admission a typed review value containing both fields.
   See [work construction](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseOrderedProgression.scala#L531)
   and [review admission](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseNativeReview.scala#L280).
3. **Test report recovery source selection.** Selection already verifies that
   the failure reason is either `InvalidReport` or `SuiteMismatch`. Capture that
   validated reason as a required member of the recovery `Source` when selecting
   it. Use the captured value for both the repair directive and the message
   emitted after persistence. Cover both accepted reasons and verify that a
   missing or unrelated reason remains ineligible. See the [existing selection
   check](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseStepTestReportRepair.scala#L263),
   [directive](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseStepTestReportRepair.scala#L398)
   and [post-save message](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseNativeWorkContinuation.scala#L5372).

## GoalPhase uses an implicit caller route despite configured AI routing

**Status** Deferred until the weekly allowance recovers.

Air had a configured OpenAI provider and provider-routing policy. In Curator
HC4-REST Session `3e52e34422f7acc7ae1e412f9d806649`, the issued work captured
the default `standard` operating profile without a dispatch decision or a work
scope for the API route. `sm-workflow.goal-phase.dispatch-policy` was absent
from the inspected host and checkout configurations. The opportunity log
records six repairs with `runtime-scope-or-policy-unavailable` and two reviews
with `runtime-api-route-not-selected`. All eight continued on the caller side
before any OpenAI request or allowance reservation. [Profile capture](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseOperatingProfiles.scala#L260)

Resolve the configured operating profile and AI routing policy together when
issuing eligible work. Retain the selected route, its policy source, and the
applicable work scope with the issued work. If a required routing setting is
missing, return a specific configuration condition before issuing work to
another executor. Use a different route only when the effective policy admits
that fallback, and expose the selected route and reason before dispatch.

After the allowance recovers, reproduce the Curator setup with offline
providers. Verify that eligible repairs and independent reviews use the
configured route, an incomplete configuration stops before any alternate AI
dispatch, and an explicitly configured fallback records its reason and route.
Keep prior work, accepted reviews, and the original Session history during
rollout. Apply changes to newly issued work.

### Recurrence in Mac mini Phase 33

Phase 33 again issued review and repair work with the default `standard`
profile and no dispatch decision or provider work scope. The dispatch policy
was absent from the inspected home, checkout, and retained phase host
configuration. The public Start selected the Phase without a routing
override. The opportunity records gave `runtime-api-route-not-selected` and
`runtime-scope-or-policy-unavailable` before falling through to the caller.
Those reasons locate the stop but cannot distinguish a missing policy, a
missing caller context, a missing scope, or a deliberate policy exclusion.
Providers shared that preflight and were never individually evaluated.
Claude Code review and repair selection also depend on earlier preparation.

Treat missing or invalid routing prerequisites as a configuration error when
provider routing is enabled. Report the setting or prerequisite, the
effective configuration source, and the specific resolution failure in both
the public response and the workflow opportunity event. For routes blocked
by a common preflight, retain `not-evaluated` with a reference to that cause
for local inference, OpenAI daily, OpenAI credit and Claude Code. For routes
actually evaluated, retain their own selection or refusal reason. Preserve
explicitly configured caller fallback and separate it from configuration
failure. Record no launch for either preflight refusal or policy exclusion.

Reproduce the ordinary Mac mini startup with an isolated home and offline
providers. Test a missing policy, missing caller origin, missing work scope,
and an explicitly excluded route separately. Verify a valid home configuration
reaches provider selection and that only actual provider evaluation can report
an unavailable executable, exhausted allowance or credit ineligibility.
Verify that preflight failures record the precise cause before caller handoff.

### Shared GoalPhase configuration

Record the absence of `sm-workflow.goal-phase.dispatch-policy` as a defect when
it prevents eligible GoalPhase repairs and reviews from using the configured
shared AI route. The common home AI configuration should work across projects
without repeating the policy in each checkout.

The current implementation also requires a genuine caller context when logical
dispatch is selected. With only `standard-2026-11-01` set and no admitted
`origin-context` or concrete execution origin, fresh work fails during profile
capture. The inspected home and project configurations supply neither origin.
Derive or carry the genuine origin at the host invocation boundary so the
common policy can be enabled once. Verify both work kinds from two checkouts
that inherit the home policy, with no project-local overrides, using offline
providers. Cover missing origin and a caller identity that disagrees with the
concrete origin. [Origin validation and fixture](../../../../src/test/scala/org/simplemodeling/textus/smworkflow/admission/Phase610OperatingProfilesSpec.scala#L234)

### GoalPhase requires manual caller context

**Status** Deferred until the weekly allowance recovers.

The installed launcher forwards the supplied arguments to CNCF and leaves
caller context unset. Requiring the operator to supply `origin-context` when
the normal invocation already has an attributable caller is a separate defect
from the missing dispatch policy. On Codex, bind the identity of the current
native thread at invocation time and retain it with the issued work. If the
host cannot establish the caller, return a specific error before issuing
independent review work.

Verify that two distinct callers inherit the same home dispatch policy, obtain
distinct origins without manual configuration, and retain independent-review
checks. Check that a conflicting origin is rejected before dispatch.

## Skill and sm-workflow disagree on operation parameters

**Status** Deferred until the weekly allowance recovers. Added 2026-12-10.

In P9-R1, the skill put the reason for adding two files in both
`planRevision.reason` and `findings`. The submission left the automatic
inventory path, and the manual continuation encountered a candidate-path
registration conflict (`409 Conflict`). In P32-02, both file additions
continued automatically after the caller reassembled the submission payload.
These cases show how the placement of explanatory text and caller-side payload
construction can change continuation even when the intended work is the same.
The [inventory continuation contract](../../../spec/goal-phase-current-inventory-continuation.md#goal-phase-current-inventory-continuation)
already allows a same-purpose append under existing authority. The HC4-REST
`None.get` failure recorded above still has a separate, unconfirmed cause.

Use the sm-workflow public operation's typed input as the shared contract for
the skill and runtime. Have the normal caller serialize that input without
reconstructing workflow-owned data. Route decisions using the typed delta and
explicit decision fields. A file-only append within the existing purpose and
authority should continue automatically while retaining its reason and any
genuine findings. An invalid input should return a typed error naming the
field and the required correction. Ask the user when a valid proposal needs
a new decision about scope, requirements, permissions, or effects.

Qualify the actual skill-generated payload at the public operation with a
same-purpose append, a missing or malformed field, and a genuine scope or
permission change. Verify automatic continuation, a field-specific error, and
a Human decision respectively. Keep the original result, Session, history,
accepted validation and repair counts. Use an offline fixture and verify that
rejected input neither advances the Session nor repeats completed work.

## Scope of Phase completion review regression coverage

**Status** Deferred validation improvement. Added 2026-12-10.

[P32-02](../../../phase/phase-32.md#p32-02--add-phase-completion-and-merge-prompts)
changes prompt selection and the evidence delivered for the selected purpose.
The test added to the existing native Phase fixture checks issued work and
then constructs a review packet itself. That verifies prompt rendering for
the assembled packet while leaving the production packet construction
unobserved. Running a separate Phase from Start to closure would add cost
without resolving that gap by itself.

Cover the changed boundary through the ordinary review issuance path. Reuse
the existing fixture and observe the request the runtime actually prepares.
Check the Phase purpose, candidate, applicable conditions and validation
evidence, and verify that the typed reply reaches ordinary admission. Use a
controlled response. Add focused coverage for an identified gap that the
existing checks miss, keeping the Phase closure fixture as coverage for its
own workflow behavior.

## Maintenance follow-up

The local implementation and remaining qualification are tracked separately
from the original incidents above.

| Item | Current state |
| --- | --- |
| GoalTask source documents | The provider path reads admitted local `file:` sources through the resource reader and retains the exact text and revision as managed evidence for the Session. Execution evidence still requires its existing attribution. The retention and rejection paths are covered directly. Offline end-to-end qualification of GoalTask review and repair using that document remains open. |
| Phase 117 review result admission | The current review path retains rejected provider Records and bounded rejection reasons. Zero applicable conditions permit an omitted acceptance report or an explicit empty report. Existing checks still reject missing and extra condition IDs. The failed predicate for the discarded historical responses remains unresolved. Shared schema work stays with Phase 31. |
| Metals and Scalafix | The fallback checks the actual diagnostic before selecting the bounded `ProcedureSyntax` rewrite. An unrelated Scala E172 comparison skips the rewrite with `procedure-syntax-diagnostic-not-applicable`. The existing positive routing case still exercises an eligible rewrite. |
| GoalPhase review requirements and TestOnly recovery | Review work requires a candidate and a checks receipt at issuance, restoration and result admission. An absent independent-review installation produces a configuration error. TestOnly recovery carries the selected `InvalidReport` or `SuiteMismatch` through persistence. The separate Curator `None.get` incident still needs its failing stack frame or an isolated reproduction. |
| Same-purpose inventory | An explanatory finding can accompany a file-only Plan delta. The automatic route still checks the typed Plan delta, current authority, acceptance and structured concerns. The public proposal input reports a missing field such as `planRevision.reason`. Qualification of serialization by the actual installed skill remains open. |
| RepositorySync policy and execution approval | Native `auto-commit` remains the default. The reported launch refusal occurred before native policy evaluation. End-to-end qualification of the installed entry with a dirty checkout and a test remote remains open. |
| RepositorySync source initialization | CNCF admits `workspaceInitializations` while constructing the process plan. The remaining change needs a host preparation boundary that supplies the source inventory before that admission. |
| GoalPhase caller routing | The runtime reads the dispatch policy and caller context from configuration. Carrying the actual chat identity from the normal invocation boundary remains open. |
| Decision target return and Phase completion review coverage | Typed decision return through the skill and observation of the production Phase-completion provider packet remain separate pending work. |

The isolated TestOnly runs recorded 54 passes and one failure across seven
suites. The public same-purpose inventory case passed. A missing
`planRevision.reason` left the same WorkOrder pending. A valid Submit added
exactly the two selected paths, and repeated Advance returned the same
continued work. The existing interrupted-staging case expected `Wait` and
received a `ReviewStep` request. The current [staging recovery contract](../../../spec/goal-phase-candidate-recovery.md#continue-ordinary-local-staging-from-the-current-index)
allows continuation when the current index and worktree establish the remaining
work. The operator deferred further qualification and kept the existing test
expectation for now. If staging continuation fails in ordinary operation,
investigate from the retained intent, current index and worktree of that
Session. Keep the recorded test failure as evidence.
