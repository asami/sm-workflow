# Tailor review prompts to the review purpose

Recorded on 2026-12-08 (Asia/Tokyo).

Compiler repair benefited from a concise English prompt that put the original
diagnostic, complete method and stable source anchor together. Review can use
the same approach to evidence selection, but each review serves a different
decision. The current GoalPhase prompt shares most result instructions between
Step and Phase review. Tailoring the instructions can make the applicable
checks easier to follow and reduce the amount of context a model must sort
through. [Current GoalPhase prompt](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseApiReview.scala#L1344)

| Purpose | Evidence to prioritize | Judgment |
| --- | --- | --- |
| Step completion review | Issued Step conditions, candidate diff, complete changed methods and relevant contracts, and retained test results | Check whether the Step is ready for its commit. Look for behavioral regressions and missing verification. |
| Re-review after repair | Original finding IDs, previously reviewed candidate, repair diff, affected surrounding code and revalidation results | Reassess each finding and check for regressions introduced by the repair. Widen the review when the impact cannot be bounded. |
| Phase completion review | Phase conditions, accepted Steps, integrated diff and full-Phase validation evidence | Check interactions between Steps and identify Phase conditions that remain unevaluated. |
| RepositorySync merge review | Complete diffs against both parents for detailed review, overlaps, input classifications and candidate validation | Verify that both sides' intent survives integration. Use triage to decide whether a detailed review is needed under the existing policy. |

Select the prompt from the issued work and attributable prior review. The
initial Step review takes place after the selected checks and before the Step
commit. Re-review uses the prior findings and affected scope while retaining
the applicable Step or Phase conditions. Preserve the result schema and the
runtime's admission rules for each route. Keep evidence tied to the issued
candidate and use existing missing-evidence and review-scope handling when a
firm verdict requires more context.

## Compare before adopting

Start with Step completion and re-review cases on the local LLM and API
routes. Compare the current prompt with the purpose-specific English prompt
on the same candidate, with the same model, inference effort, validation
evidence and result format. Include a known material defect, a clean change
and a repair whose impact extends beyond the original finding. Count missed
material findings, false findings, results accepted by the runtime and total
observed tokens across all rounds, including retries and evidence requests.
Apply the same comparison to Phase completion and merge review with cases
that exercise cross-Step interactions and changes from both parents.

The templates and comparison are proposed. The review prompts have yet to be
changed or benchmarked. This proposal builds on the earlier
[bounded review and repair design](2026-12-03-bounded-review-and-repair.md).

## Spot work and strategy handoff — 2026-12-10

For [Phase 32](../../../phase/phase-32.md), Codex can retain responsibility
for one Session while Claude Code Pro handles a bounded review or repair.
After applicable deterministic fixes, try eligible local LLM, verified free
OpenAI API, Claude Code Pro and Codex in that order. Keep one opportunity ID
through selection, launch, return and admission. This gives the next Phase
a usable comparison baseline without waiting for independent CLI clients.
[Phase 33](../../../phase/phase-33.md) supplies strategy and capability
requirements to these same prompts and routes immediately after Phase 32.
