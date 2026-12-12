# sm-workflow repair candidates after the December 11 maintenance pass

Collected on 2026-12-13 (Asia/Tokyo). These open cases were identified after
the [previous maintenance pass](2026-12-06-nict-priority-and-deferred-sm-workflow-repairs.md#maintenance-follow-up).
The earlier journal retains its original findings and qualification status.

## GoalPhase routing prerequisites — Mac mini Phase 33 recurrence (2026-12-11)

**Status** Implemented in `b0fb34e3` and `6fb596bc`. The retained
`GoalPhaseProviderPreflightSpec` result covers 11 passing cases, including
missing policy, missing origin, missing issued scope, policy exclusion and
actual local and daily route evaluation. `GoalPhaseProfileDefaultsSpec`
covers nine passing profile-default cases.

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

## DelegateTask rejects the first destination Start after accepting the request

**Status** Implemented and verified in the local working tree. The packaged
`NativeDelegateTaskStartReadinessCliSpec` passed. It covered three separate
binding refusals and confirmed that Start and redelivery retain one Session
after the host setup is corrected.

The P34 request `P34-CNCF-SCALA-TOOL-DSL` names the canonical
`goldenport-cncf` repository, 17 owned paths, and three checks. The
destination received the formal Dispatch and prepared its selection.
`Start` then returned HTTP 409 before creating a destination Session or
issuing implementation. Only one of the 17 paths was in the destination
host's registered path list. The [Start admission](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/StandaloneFixNativeRun.scala#L497)
requires every requested path to appear in that list. The requester and
destination have separate [binding requirements](../../../spec/native-delegate-task-caller.md#required-ordinary-host-capabilities),
and successful selection preparation did not establish destination readiness.

For the ordinary assigned-chat path, retain the authenticated Dispatch on
receipt and derive a destination execution binding for its exact repository,
branch, owned paths, and checks. Use the destination's existing repository
and operation grants to verify and bind that scope as part of preparation.
Where those grants cover the request, the recipient should start it without
duplicating the approved file list in persistent configuration. If the host
lacks a required capability, report the exact missing binding during
preparation and allow the same Dispatch to continue after setup is corrected.
Keep repository, path, check, commit, and publication admission in force.
An exact P34-specific host binding is a workaround for the current run.

Qualify the public prepare and Start path offline with the original request
shape. Verify that existing grants can bind 17 approved paths and the three
checks, that repeating the same Dispatch yields one destination Session, and
that an unauthorized path or missing execution capability is reported before
Start. Verify that fixing a reported setup gap preserves the original
requester history and creates at most one destination Session.

## Redundant Human approval for a returned daily review (2026-12-13)

**Status** Implemented and verified in the local working tree. The focused
receipt and routing suites passed 24 cases. They covered retry success,
authorized fallback, uncertainty, exhausted allowance, and repeated Advance.
Concurrent Advance and installed-process restart remain unqualified.

In sm-workflow-dev Phase 34, P34-07, the caller asked the user to name
`native-review-api:1220` explicitly to reissue an independent review.
The verified daily request had returned, but typed conversion failed.
Compile and ADMISSION had succeeded. The subsequent attempt `1225` also
returned, this time failing public-result validation with
`invalid-public-outcome`. The runtime then issued the retained independent
Codex assignment. That issuance alone establishes no review verdict.

The sm-goal-phase recovery instructions require authorization for the exact
attempt when a returned response fails decoding, conversion or canonical
validation. The caller interpreted that as a fresh Human decision despite
standing permission for verified daily review. The runtime can identify
the exact attempt from the current Session. Asking the user to repeat its
ID adds no decision about scope, cost or the candidate.

### Proposed repair

1. In ordinary GoalPhase Advance, distinguish a confirmed returned but
   unusable response from a pending send or missing provider attribution.
   Use the retained provider receipt and rejection stage. A generic UNKNOWN
   alone is insufficient for this rule. Leave other recovery paths intact.
2. Reuse the existing reissue eligibility check and attempt history. Under
   existing authority, allow one fresh independent review for the same
   candidate and review scope after checking current allowance, participant
   and independence. Persist the retry against the original review before
   dispatch. Reconcile concurrent or resumed calls against that record.
   Preserve both attempts, usage, rejection evidence, successful checks
   and repair counters. A changed candidate requires fresh validation of
   which results still apply.
3. After a second confirmed unusable response, continue to the next eligible
   authorized review route under the shared policy. If daily allowance is
   unavailable, evaluate authorized alternatives without incurring an
   implicit charge. Surface a Human decision only for a genuine unresolved
   choice, with the available options and consequences.
4. Align sm-goal-phase and the shared host contract with ordinary Advance.
   Keep explicit reissue for applicable exceptional recovery. The skill
   must never race the runtime by starting a second retry.

### Regression

Replay the two rejection stages through ordinary Advance. Verify one
automatic retry, one authorized fallback assignment, no Human prompt and
no repeated Compile or ADMISSION. Exercise a successful retry, repeated
Advance after restart, concurrent callers, stale candidate, exhausted
allowance and an unreturned intent. Verify no duplicate launch or settlement.
Use the retained P34-07 records `after-implementation-response.json` and
`reissue-review-1220-response.json` under the development checkout's
`target/sm-workflow/host/inputs/phase-34-01a26252/p34-07-qualification/`.
