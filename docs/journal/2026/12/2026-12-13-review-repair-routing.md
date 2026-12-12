# Recovering review and repair opportunities — 2026-12-13

NICT work is complete. [Phase 35](../../../phase/phase-35.md) follows Phase 17 directly. The
immediate question is how much ordinary work the installed providers can
finish with the current allowances. Phase 30 already defines bounded inputs
and Phase 32 defines route order. The Phase 34 experience shows where to
test those decisions together before considering larger limits or new models.

## Establish a reproducible comparison

Use the Mac mini Phase 34 Session `54ed68a73c952c76ae2b103afbf09289`
from December 12 00:00 through December 13 01:30 JST as the source cohort.
Retain the minimum replay material under the normal private evidence policy.
Join workflow opportunities, provider routing, native results and validation
receipts. Reconcile the allowance ledger by its UTC day separately from the
JST observation window. Preserve the build, model, configuration and candidate
for each comparison. Record missing historical inputs explicitly.

| Observation to investigate | First question |
| --- | --- |
| 15 distinct reviews stopped at the shared package limit | Which evidence required the space, and could another route handle the work? |
| 13 distinct repairs stopped before dispatch with an unclassified reason | Where did the original reason become unavailable? |
| Six local size skips across five requests | Would a smaller complete first input fit? |
| Five context-incomplete outcomes | Was the missing evidence available and was the next round admissible? |
| Two of four completed daily reviews failed typed admission | Which conversion, identity or persistence check rejected them? |

These groups overlap. Count a provider launch, a returned answer and a
workflow admission separately. The eight daily responses included four
compiler repairs. The lack of a Claude launch leaves its quality unmeasured.

## P35-01 — Preserve the first actionable reason

Start at the original decision in GoalPhaseNativeWorkContinuation or
NativeIncludedWorkAttempt. Compare it with GoalPhaseRepairExecutionLog's
reason mapping. Its allowlist can collapse an unfamiliar value to
`provider-reason-unclassified`. That label alone cannot identify the cause.
Carry a typed stage and reason through the shared dispatcher, file log and
inline CallTree. For new codes retain a bounded diagnostic reference and
safe category. Keep source, raw provider output and sensitive configuration
out of general telemetry. Separate a missing runner, invalid worktree,
unavailable evidence, size refusal, transport failure and rejected result.
Record whether sizes were measured or only lower bounds were available.

## P35-02 — Decide independently for each route

Split preparation into common facts and route-specific rendering. Common
facts include candidate identity, owned paths, acceptance IDs, dependencies,
review independence and references to evidence. Check these once. In
GoalPhaseNativeReviewAttempt and GoalPhaseNativeWorkContinuation, pass
those facts to each eligible renderer through WorkflowAiDispatch. A failed
OpenAI serialization must leave the facts available to the Claude renderer.

1. Try a local package first. Measure the final encoded input including
   instructions, schema and evidence against 100,000 bytes.
2. For verified daily OpenAI, measure actual input tokens plus the output
   reservation and check the remaining allowance. Apply 524,288 bytes to
   each send. Sum usage across all rounds even when cumulative bytes exceed
   that per-send ceiling. Honor lower configured limits.
3. When earlier routes decline for size, evaluate Claude Code using its
   own capability, allowance and input budget. Supply the required content
   inline for a no-tools invocation. Use references only when the selected
   executor can read them. Prove this path with a complete oversized case.
4. Retain Codex fallback for unresolved work. Record the first reason for
   each exclusion and the actual executor. Respect pending attempts and
   existing retry rules when a send is unconfirmed.

## P35-03 — Reduce the first input and recover missing evidence

For reviews, map each acceptance ID to changed hunks, callers, contracts
and relevant test results. Share identical excerpts once per input. Group
criteria that depend on the same invariant. Split only independent groups.
Before accepting, reconcile IDs and evidence against the original request.
Missing coverage or contradictory judgments require a focused joint review.

For repairs, begin with the failing diagnostic, source span, enclosing
method, relevant declarations, expected behavior and prior failed fixes.
Include useful Metals and Scalafix evidence even when no patch was applied.
Avoid repeating full build logs. Compare the resulting encoded size with
the original. Keep the local limit until repeated compact cases in the
100,001–131,072 byte range justify the Phase 30 experiment.

Offer stable excerpt IDs and valid ranges to the model. Validate additional
requests against the same candidate and authorized evidence, reject invalid
or stale ranges and deduplicate repeated requests. Send only missing material
plus necessary context. Rebuild the complete local input within 100,000
bytes each round. Trace missing first-round usage back to its receipt and
recover it where possible. If the budget cannot be established, record why
the round stopped and assess the next eligible route. Preserve the existing
round limit and stop when a request adds no information.

## P35-04 — Locate rejection before changing prompts

Use the retained response Record and the issued condition IDs to replay
GoalPhaseApiReview conversion, canonical encoding, readback and native
admission offline. Compare expected and returned IDs and distinguish absent
reports, duplicate IDs, mixed verdicts and evidence requests, stale bindings
and serialization failures. Correct the request schema or converter at the
first divergent stage. Preserve the original rejection. If a historical
response is missing, mark the cause unresolved and exercise the suspected
branch with a labeled fixture. Avoid resending a valid response solely to
diagnose a local conversion failure.

## P35-05 — Measure the result through acceptance

Replay the same candidate and criteria before and after each change, then
qualify real work through ordinary Advance. For reviews, count a valid
admitted verdict including a substantiated request for changes. For repairs,
require application and successful validation of the affected candidate.
Use distinct eligible requests as the denominator, retaining skipped and
unresolved cases. Report local, verified daily, Claude and Codex outcomes
separately. Compare final executor and fallback for each matched request.

Sum all attempts, follow-ups, retries, repairs and re-reviews through
acceptance. Report input and output tokens, elapsed time, allowance used
and paid cost, with unknowns visible. Compare missed defects, false findings
and rework by independent adjudication. Promote a change only when more
work completes locally or on the verified daily route at preserved quality.
Report the incremental cost of any extra rounds alongside the gain.
