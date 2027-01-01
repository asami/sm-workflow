# Phase 25.6: AI Processing Stabilization

Status: planned; execution not started
Planned: 2026-12-01 (Asia/Tokyo)
Scheduled: after [Phase 31](phase-31.md) and before [Phase 25.5](phase-25.5.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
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

### Qualification carried forward from Phase 30

The user assigned four unevaluated [Phase 30](phase-30.md) conditions to this
Phase on 2026-12-04. The independent Phase 30 review `ordered-review:803@804`
recorded all four as `not-evaluated`. Phase 30 retains that review and its
passing automated checks. Its formal acceptance and closure are handled in the
original Phase 30 Session. Phase 25.6 owns the following operational verification.

| Step | Phase 30 condition | Verification |
| --- | --- | --- |
| P256-10 | P30-01-AC-01 | Use an ordinary repair from a real case with an initially oversized request. Retain the actual compiler diagnostic, exact candidate and sufficient pinned context. Verify scoped edits apply once and pass the normal checks. Use controlled inputs for stale, ambiguous, unowned and overlapping edit refusals before writes. |
| P256-11 | P30-03-AC-02 | Exercise initial and follow-up review and repair through the ordinary local and OpenAI routes. Use case-derived inputs and controlled boundary variants to verify final UTF-8 request sizes at 100,000/100,001 and 524,288/524,289 bytes, including multibyte text and stricter caps. Record local priority, token admission and allowance decisions. |
| P256-12 | P30-03-AC-03 | Use ordinary initially oversized review and repair cases to measure the effect of bounding their context. Record original and scoped eligibility, final bytes, tokens, output bound, elapsed time, retries, known and false findings, and validation outcomes. Retain a usable local result with no cloud dispatch and identify gaps in the comparison. |
| P256-13 | P30-03-AC-04 | Observe bounded evidence follow-ups for review and repair on the same WorkOrder, candidate and criteria through ordinary local and OpenAI paths. Retain prior context and check unavailable or crossed evidence. Verify the 100,000/100,001-byte local boundary and 300 KiB then 250 KiB OpenAI exchange with controlled inputs. Compare total actual input and output tokens against a comparable up-front request using attributable case evidence. |

Collect live results during ordinary work. Reuse attributable receipts and
qualify boundary and refusal cases with controlled inputs. Record an observation
as unavailable when no suitable real case or comparable measurement exists.

### Qualification carried forward from Phase 33

[Phase 33](phase-33.md) qualified ordinary ReviewStep through Ollama and the
verified OpenAI daily allowance with isolated Minutes.scala Sessions. It also
retained a separate successful Claude Code CLI receipt, a completed two-Step
baseline and a guided run ready for the next ordinary Advance. Reuse their
receipts and accepted work where the comparison conditions match.
[Qualification and resume evidence](../journal/2026/12/2026-12-11-phase-33-provider-routing.md#p33-05--compare-guidance-first-then-execution-routes)

| Step | Phase 33 item | Verification |
| --- | --- | --- |
| P256-14 | P33-04 and P33-05 | In ordinary multi-Step work, reconcile every applicable WorkOrder with its adopted strategy and final API or CLI input. Measure guidance coverage and include review, repair and re-review when issued. Observe a real Claude Code spot result admitted through the Codex parent in the same ongoing Session. Record any coverage or attribution gaps alongside the relevant receipts. |
| P256-15 | P33-05 | Hold the execution route fixed when comparing with and without guidance. Then hold guidance, work and acceptance conditions fixed when comparing routes. For each accepted Step and whole Phase, count all attempts, fallback, rework, elapsed time, allowance use and paid cost. Use independent review to assess missed defects and false findings. Report unfinished runs and unknown measurements. Require demonstrated savings at preserved quality before recommending a route. |

### P256-15 — Compare model and reasoning effort by work type

Use ordinary cases from [P283-05](phase-28.3.md#p283-05--collect-repair-cases-for-ai-tuning)
and P256-14. Group by work kind, purpose and effective execution class.
Treat the current defaults as hypotheses. Start with these paired comparisons.

| Work | Choice A | Choice B |
| --- | --- | --- |
| Routine repair | Sonnet medium | Sonnet high |
| Difficult repair | Sonnet high | Opus medium |
| Integration review | Sonnet high | Opus medium |
| Strategy design | Opus medium | Astra medium |
| Deep reasoning | Sol xhigh | Astra medium |
| Routine review | Sol medium | Sonnet medium |

Use multiple distinct cases per group. Match the starting candidate, issue,
instructions, template version, available evidence, tools, validation and
acceptance criteria. Reuse comparable receipts or run controlled trials on
independent copies. Keep cache conditions comparable. Record transport and
material differences between providers. A paired change of model and effort
measures the combination. Isolate effort with the same model where possible.

Record the requested model and effort, final API fields or CLI arguments,
observed model and effort when supplied, provider, allowance and attempt ID.
Separate ineligible routes, preflight refusals, actual calls, rejected answers
and verified outcomes. Record unavailable combinations and missing observations.
Respect eligibility and spending limits. Claude Opus high and max require
explicit selection even in trials.

Report sample sizes, first-attempt verified repair rate, retries, rework,
fallback rate and unfinished work. Independently check missed defects and
false findings against known cases. Verify repairs by recompilation and
applicable tests. Include evidence follow-ups, fallback, revalidation and
re-review through final acceptance. For each starting choice, divide total
paid cost across all cases, including failures, by accepted tasks. Report
elapsed time, allowance consumption and input, output and reasoning tokens
separately, avoiding double counting reasoning included in output. Show
unknown metrics as unavailable and leave unit cost undefined at zero accepts.

For repair trials, replay two decisions on each saved P283-05 attempt,
one using its explicit completion claim alone and one requiring the
applicable recheck as well. Freeze the diff and use the same independent
behavioral reference for both decisions. Use held-out paired equality
controls or independently adjudicated outcomes, separate from the checks
used by the decision under evaluation. If only the decision check exists,
report claim/check disagreement and leave the effect on precision unknown.
This replay requires zero model calls. Keep it separate from new model trials.

Group by provider, model, effort and diagnostic family. Report numerator,
denominator and exclusions for each measure.

- Count complete claims among explicit assessments and verified fixes among
  evaluable applied attempts. Also report final verified cases once per case.
- For each decision, count correct and false completions and missed fixes.
  Precision is correct completions divided by evaluable completions.
  Report false claims prevented over original false claims and correct
  claims lost over original correct claims, with counts and rates.
- Count newly failing controls among previously passing matched controls.
  Report missed invalid comparisons and false blockers on valid comparisons.
  Reconcile unchanged actual fix counts across the two decisions.
- Report missing claims, unapplied edits and unmatched outcomes separately.
  Use the common evaluable cohort and leave zero-denominator rates undefined.
  Report tokens and elapsed time per accepted task alongside paid cost,
  including all retries. Charge the original execution once across replay.

Hand [P255-03](phase-25.5.md#p255-03--template-specific-model-suitability)
the paired evidence, quality assessment, costs, limitations and recommendation
per group. Retain the baseline where evidence is insufficient or ambiguous.

### Qualification carried forward from Phase 36

[Phase 36](phase-36.md) closed on 2026-12-29 without these 11 items, with the agreement of the user.
The [measurements](../spec/bounded-ai-evidence.md) and the
[open items](phase-36-checklist.md#evidence-and-open-items-of-p36-11) are the starting point.
None of them is met by the transfer.

| Step | Phase 36 conditions | Verification |
| --- | --- | --- |
| P256-16 | P36-08-AC-01, 02 and 05 | Oversized reviews on Claude Code were measured outside the workflow only. Register the program for large inputs on a host, settle the 524,288-byte limit of its bridge, and account for the oversized reviews, the repair exclusions and the 105 non-evaluations with ordinary runs. |
| P256-17 | P36-05-AC-02 to 04, P36-11-AC-02 and 03 | Answer the same cases with and without evidence selection. Compare quality, tokens, elapsed time and cost per accepted task. Include known findings, so that missed defects are visible. |
| P256-18 | P36-11-AC-05 | About 19 answers of the local model gave no usable repair of a failed test. Decide from ordinary work whether the local model keeps this work or the free allowance takes it first. |
| P256-19 | P36-11-AC-13 | One adopted free review missed four known defects. Check adopted reviews independently against known findings. A difficult review never passes on the verdict of `gpt-5.6-terra` alone. |
| P256-20 | P36-11-AC-14 | Tune the free-route limit, the deadlines and the follow-up reserve with the records of ordinary operation. The failed-test repairs and local reviews of Phase 36 repeat one retained case on a changed build, so collect different cases with the ordinary checks. |

### Follow-up observations

Record subsequent AI processing issues here and add an acceptance item when
a repair is selected. Record the affected command or operation, work kind,
actual route and deployed version, attributable evidence, expected behavior
and the smallest verification needed. Keep provider failures, uncertain
outcomes and adoption or settlement issues distinct in each record.
