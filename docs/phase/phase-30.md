# Phase 30: Bounded AI inputs and edits for review and repair

Status: planned
Scheduled: after [Phase 7.2](phase-7.2.md) and immediately before [Phase 18](phase-18.md).
Checklist: [Phase 30 acceptance](phase-30-checklist.md)
Design: [implementation decision](../journal/2026/12/2026-12-03-bounded-review-and-repair.md)

## Goal

Make previously oversized ordinary review and repair work usable by local
LLMs and the OpenAI API while preserving review coverage and validation.
Use the Phase 25.4 shared AI entry point. Phase 25.6 can reuse these results
for its broader provider-routing qualification.

Size each encoded UTF-8 input for its intended route. The standard local
review/repair model allows 100,000 bytes (100 kB); the common ceiling for
the OpenAI API path is 524,288 bytes (512 KiB). Honor any smaller configured
limit. Prefer local execution for eligible review and repair work. If the first
encoding exceeds the local limit, remove duplicate material, select evidence
by criterion or diagnostic, and split independent questions when their
coverage can be reconciled. Keep interacting changes together. Consider the
API route only when the required judgment still exceeds local context or
capability under the existing task budget. Retain the specific reason. Apply the
same byte and token checks to each follow-up round.

## Delivery

- **P30-01 — Localized program repair.** Select the failing diagnostic, source
  and test context. Admit checked edits against the exact candidate and run
  the ordinary repair validation. Support bounded requests for missing context.
- **P30-02 — Finding-specific re-review.** Compare the previously reviewed
  candidate with the new tree, account for every intervening change, and reopen
  affected findings and criteria. Expand review when impact cannot be bounded.
- **P30-03 — Initial and integrated review.** Map criteria and changed paths to
  evidence, group dependent changes, and reconcile findings and gaps before
  returning one independent verdict. Qualify model-specific sizing and
  progressive evidence retrieval through the installed entry point.

### Additional evidence during review and repair

Aim to complete the assigned review or repair in the first turn. Select the
evidence needed for its acceptance criteria, including known dependencies
and relevant validation results. Remove duplicates and unrelated material,
and keep evidence that must be judged together in the same request.
For both local LLM and OpenAI API review and repair, let the model identify
the missing evidence and the finding, criterion or diagnostic it would resolve.
Continue the same WorkOrder against the same candidate tree. Supply only the
missing ranges or retained check evidence as new material. Preserve earlier
context through the route's supported continuation or bounded reconstruction.
For local inference, sm-workflow carries forward the context needed to decide
the original task. Before each call, measure the complete UTF-8 input, including
instructions, carried context and additional evidence, against the 100,000-byte
ceiling and any smaller configured limit.
For the OpenAI API route, the 512 KiB (524,288-byte) ceiling applies to each
encoded input separately. The initial input and subsequent evidence requests
may cumulatively exceed 512 KiB. Count any context resent in each input.
Compare the sum of actual input and output tokens over the entire exchange
with a single-request baseline on the same case, including repeated context.

## Qualification

Replay P254-06 capture 364 and attributable oversized program-repair and
re-review cases with identical base, candidate, criteria and validation.
Compare dispatch eligibility, cost and quality using the [checklist](phase-30-checklist.md).

Keep the operational local ceiling at 100,000 bytes. If distinct real requests
repeatedly remain within 100,001–131,072 UTF-8 bytes (inclusive) after
evidence selection, compare the current policy with a 128 KiB local ceiling
in an isolated replay of those cases. Base any increase on the number of
accepted local completions, review and repair quality, and elapsed time.
