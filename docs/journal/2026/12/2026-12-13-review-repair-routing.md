# Recovering review and repair opportunities — 2026-12-13

NICT work is complete. [Phase 35](../../../phase/phase-35.md) follows Phase 17 directly. The
immediate question is how much ordinary work the installed providers can
finish with the current allowances. Phase 30 already defines bounded inputs
and Phase 32 defines route order. The Phase 34 experience shows where to
test those decisions together before considering larger limits or new models.

## Establish a reproducible comparison

Use the Mac mini Phase 34 Session `54ed68a73c952c76ae2b103afbf09289`
from December 12 00:00 through December 13 01:30 JST as the initial snapshot. The completed cohort below governs replay.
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

## Completed Phase 34 and concurrent delegation — December 13 update

Extend the initial window through December 13 06:20 JST. The Session
completed at revision 1481. Use the two checkout logs under
`target/sm-workflow/logs/ai-opportunities.jsonl`, the sm-workflow-dev
host workflow.sqlite continuations and instance history, the Home
provider-routing.jsonl and the UTC December 12 daily ledger. Filter by
Session and link work identity, request, candidate and attempt. The last
provider event, a fallback WorkOrder and a formal verdict represent
different stages. Keep the initial snapshot for comparison only.

| Population | Observed outcome |
| --- | --- |
| 25 review WorkOrders | 21 shared package refusals (19 Step, 2 Phase), reported lower bounds 678,381–2,662,035 bytes. Four reached daily inference across six attempts. |
| 29 repair WorkOrders | 14 review findings lacked a bounded scope, seven nonordinary shapes, one unavailable worktree scope, seven reached provider routing. |
| Local Ollama | 13 route entries, eight size skips across seven request keys. Three completed repair responses, one timeout and one failed return. No verified local repair completion. |
| Verified daily OpenAI | Six review and four repair responses. No admitted provider verdict or verified provider repair identified in these cases. |
| Claude Code CLI | 56 not-evaluated events, zero launches. 21 size refusals, 14 unclassified repairs, seven unsupported shapes, one workspace issue, seven prior repair outcomes, four prior review outcomes and two retained follow-ups. |
| CNCF DelegateTask (separate) | Five Sessions, 36 preflight exclusions. Missing reference context affected 16 repairs and eight reviews. Six implementations and five delivery acceptances had unsupported work kinds. One repair had unsupported scope. |

The 56 CLI events include two review reissues. The December 11 controlled
Minutes CLI acceptance proves the small path only. For 21 size refusals,
check where the shared package fails before a retained Claude binding is
available. For 14 repairs, GoalPhaseNativeProgramRepair uses one reason for
both absent scoped prompts and oversized prompts. Record which occurred,
then try an independently bounded package only when scope can be established.
Two other unclassified events on validations 342 and 422 are separate
from these 14 WorkOrders.

Match the ten settled attempt IDs to 850,454 input and 10,099 output tokens.
Reviews used 673,492 and repairs 187,061. The two reissues alone used
217,301 tokens. Group 1 settled 479,402 of 1,000,000 and group 2 settled
381,151 of 10,000,000. Preserve reservation and settlement separately.
The usage of a cohort with zero confirmed admissions is unresolved spend.
Leave cost per admitted task undefined for that cohort.

- Daily reviews 386 and 512 stopped at followup-evidence-unavailable.
  Pairs 466/471 and 1220/1225 failed typed admission. The final reasons
  identify typed conversion at 471 and invalid public outcome at 1225.
  Inspect the original attempts independently. Replay locally before
  repeating an expensive identical request where evidence permits.
- Daily repairs 70/80 requested invalid ranges. Proposals 353/433 were
  refused. Recover the precise proposal check. For local repairs 43/214/912,
  trace missing first-round usage and two unavailable runner outcomes.
  Preserve local attribution even when the final message mentions OpenAI.
  Repair 433 has a provider launch and failed return while the workflow
  calls the local launch unconfirmed. Repair 353 timed out after dispatch.
- Phase 17 X6/X7 regression cases for P17-07/08: reproduce CNCF DelegateTask
  review and repair with an authorized retained reference. In
  BoundedWorkIncludedAi trace reference kind, provenance, resolution,
  read failure, decoding and size separately. Several errors currently map
  to reference-context-unavailable. Determine the first failing stage before
  changing policy. Verify successful resolution reaches route selection,
  missing context reports a precise reason and legitimate caller-only work
  remains separate. Use P35-01/05 to compare the resulting eligible cohort.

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

## Mini follow-up 2026-12-18

Window: December 12 00:00 to December 18 12:00 JST on Mini. Read the checkout
logs at `target/sm-workflow/logs/ai-opportunities.jsonl` for sm-workflow-dev,
goldenport-cncf, simple-modeler, textus-ai-core and cozy. The latest event was
December 16 at 16:28 JST. The later interval has unknown coverage. This
window overlaps Phase 34. Join by Session, opportunity, candidate and attempt
before comparing cohorts. Count one exclusion per opportunity using
`included-ai/not-dispatched`. Candidate and skip events can repeat the reason.

| Observation | Change and evidence required |
|---|---|
| 57 missing references (34 repairs, 23 reviews) across CNCF 38, SimpleModeler 7, Textus AI 6 and Cozy 6 | Resolve retained references on the Phase 38 destination against the issued candidate and scope. Distinguish absent, unreadable, stale and out-of-scope inputs. Supply authorized excerpts to the same renderer used by GoalPhase. |
| 25 unsupported kinds (14 implementations, 11 delivery acceptances), 20 constrained CNCF repairs | Record capability and binding at selection. Preserve required actor and independence. Count intentional exclusions separately from preventable fallback. |
| 105 Claude non-evaluations, including 47 oversized reviews (45 Step, two Phase) and two missing repair recipes | Evaluate CLI capacity from common facts before serializing API input. Build a bounded repair request from the issued paths, diagnostics and expected checks. Trace CLI exit, parsed proposal, application and validation. Preserve an eligible fallback when CLI is unavailable. |
| Four Ollama repairs returned context-incomplete, 13 input-size skips | Compare the P36-03 evidence inventory with the rendered excerpts and requested ranges. Measure bytes and tokens for every round, including abandoned attempts. |
| Eight daily reviews, four typed refusals, two explicit admissions on P17-14. Six daily repairs. 29 unclassified repair exits across the workflow | Capture the first failed boundary and diagnostic reference before normalization. Join proposal, applied delta and check receipt. Separate an admitted request for repair from final acceptance. |
| 247 Codex admissions across work kinds | Compare eligible cases only. Attribute fallback to the preceding decision, count direct assignments separately and report quality, rework, elapsed time and all-round tokens per accepted task. |

Reconcile the Home provider-routing log with workflow receipts by attempt
and the daily ledger by settlement. The Home log includes probes and repeated
launch events. Two prepaid completions lack a corresponding confirmed project
launch in this sample. Keep unmatched records separate. Test share and margin
with a fixed allowance fixture and distinguish pre-change usage from the
50/50 configuration. Verify a missing log interval with a known issued job
and show coverage through the last attributable result after restart.
