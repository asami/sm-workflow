# Phase 25.6: AI Processing Stabilization

Status: planned; execution not started
Planned: 2026-12-01 (Asia/Tokyo)
Scheduled: after [Phase 23](phase-23.md) and before [Phase 25.5](phase-25.5.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
Depends on: [Phase 25.4](phase-25.4.md) common AI dispatch
Checklist: [Phase 25.6 acceptance](phase-25.6-checklist.md)

## Goal

Stabilize the shared AI entry point based on observed behavior in ordinary
workflow use. Preserve the existing route selection, typed result and
continuation boundaries as issues are addressed.

## Delivery

### P256-01 — Publish the typed dispatch operation through SPI

Expose the Textus AI `dispatchTask` operation through the supported component
SPI. Carry the provider-neutral intent, lazy consequence-returning encoder,
typed outcome and chained Conclusion across the SPI. Verify that a
sm-workflow consumer reaches the same typed dispatch through the registered
binding and can retain the route decision and result evidence.

Phase 25.4 delivers the common AI routing and the named typed
`dispatchTask` method. P256-01 concerns the SPI boundary.

### Qualification carried forward from Phase 25.4

The Phase 25.4 Release reviews at revisions 6881 and 6887 reported these
conditions as not evaluated. Phase 25.4 adopted Plan
`10-p254-carry-ten-qualification-conditions` at Session revision 6890, making
these ten conditions optional. Phase 25.6 owns the listed follow-up
verification. Reuse retained results and distinguish a confirmed zero from a
missing observation.

| Step | Phase 25.4 conditions | Verification |
| --- | --- | --- |
| P256-02 | P254-AC-01, P254-AC-02, P254-AC-03 | Reconcile actual Requests with Metals, Scalafix and OpenAI opportunities, attempts, outcomes and fallback reasons. Link observed discrepancies to their diagnosed and installed versions, record any pending live confirmation, and use these observations when assessing Phase 25.5 readiness. |
| P256-03 | P254-AC-09, P254-AC-11 | Reconcile declared work purposes, completion routes, attempts and retries with the Phase total, root project and each dependency project. Include redelivery, resume, shared evidence and missing attribution. Distinguish requester adoption from dependency work. |
| P256-04 | P254-AC-17 | Compare design cost, quality, retries and latency on comparable work using controlled execution. Carry the evidence into Phase 25.5 planning. |
| P256-05 | P254-AC-23, P254-AC-24, P254-AC-25 | Reuse capture 364 and a bounded non-review Request to compare API and Codex input coverage, revision-pinned references, serialized bytes, exact input tokens and enforced output limits. Retain below-limit allowance refusals, inaccessible references and oversized refusal. Use the same work and avoid duplicate live inference for comparison. |
| P256-06 | P254-AC-26 | Replay the retained P254-06 and P254-07 repair-target refusals offline. Verify concrete reasons at initial and retained responses, valid scoped proposal admission and validation, and refusal before dispatch or writes for changed, unowned or wrong-checkout targets. |
| P256-07 | P254-AC-27 | Qualify the packaged workflow's routing order from eligible native Ollama to verified OpenAI daily allowance, verified monthly complimentary credit, and Codex. Verify host-local model eligibility, reservation and settlement, and routing when an allocation is absent, expired, mismatched or exhausted. Use controlled transports for edge cases and retain evidence from ordinary use. |
| P256-08 | P254-AC-28 | Verify timeout fallback within one WorkOrder, retention of attempt reasons and billing records, and fencing of result admission and patch application to the active attempt. Reconcile late results for accounting and uncertain file or workflow effects before replacement. |

The user approved moving AC-27 and AC-28 to this Phase on 2026-12-01.
Phase 25.4 adopted Plan `12-p254-carry-packaged-routing-and-timeout-qualification`
at Session revision 7365. Both packaged qualification items remain open.
Phase 25.4 retains P254-AC-10 for installed command output.

### Compatibility with earlier workflow history

On 2026-12-02, the user selected fresh Phase operation as the release scope
and deferred compatibility with existing workflow history. The published
candidate started a new Phase in an empty database, accepted its implementation,
passed its configured test and issued an independent review. The earlier
Session still records an unmet P254-AC-21 observation. Its installed continuation
returned HTTP 409 because the historical reconstruction at revision 3563 saved
`InspectCandidate` while the installed runtime derived `Decision` from the
validation failure at revision 3393. Preserve that observation and the original
history. Phase 25.4 adopted `14-p254-defer-legacy-history-compatibility` after
renewing the repair window at zero and holding the current repair. The accepted
adoption retains the checked candidate and the earlier review. Formal release
acceptance and closure belong to the Phase 25.4 Session.

P256-09 covers compatibility for earlier workflow history. Use an isolated copy
to qualify continuation across the historical reconstruction without replaying
old effects, rewriting their outcomes, or using old failed validation to judge
the current candidate. Verify the handling of genuinely crossed or unresolved
effects independently. Fresh Phase operation has its own verification evidence.

### Follow-up observations

Record subsequent AI processing issues here and add an acceptance item when
a repair is selected. Record the affected command or operation, work kind,
actual route and deployed version, attributable evidence, expected behavior
and the smallest verification needed. Keep provider failures, uncertain
outcomes and adoption or settlement issues distinct in each record.
