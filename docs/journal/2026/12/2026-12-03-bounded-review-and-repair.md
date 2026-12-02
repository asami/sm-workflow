# Reduce model input and output for ordinary review and repair

Date: 2026-12-03 (Asia/Tokyo)

Schedule [Phase 30](../../../phase/phase-30.md) between Phase 7.2 and Phase 18.
P254-06 capture 364 recorded a 606,012-byte lower bound. A maintenance replay
retaining the full diff and 29 path entries measured 522,277 bytes against a
524,288-byte ceiling. A packet passing that check can still exceed a local
model's context or an API allowance. General repair also sends failed stdout,
stderr, the diff and replaceable files, then asks for complete replacements.

## Implementation

1. In sm-workflow, retain the original evidence once and bind each request to
   its base, candidate tree, WorkOrder and acceptance criteria. Select a
   diagnostic, failing assertion, relevant declaration and callers from
   structured compiler/test results and available symbol information. Resolve
   source ranges from the pinned tree. Treat lexical matches as retrieval
   hints. Preserve complete declarations or expand scope when dependencies
   cannot be established. Keep raw logs available by evidence identity.
2. Extend the general repair contract with a versioned edit result. Reuse the
   compiler repair's expected-source/range checks. Carry path, candidate blob,
   range, expected text and replacement. Validate every edit against the same
   tree and owned paths, then use the existing guarded application and
   validation path for the whole set. Keep the existing decoder for issued
   whole-file requests. Report failed assertions and needed context explicitly.
3. For re-review bind the original finding, prior reviewed tree, new tree and
   test receipt. Inspect the entire intervening diff for new impact before
   selecting excerpts. Reopen dependent criteria and widen to integrated
   review when impact is unknown. For initial review build a criterion/path
   ledger, including shared contracts, callers and cross-file tests. Keep
   interacting changes together. A final independent review reconciles the
   ledger, conflicting findings and missing evidence into the issued verdict.
4. Through shared dispatch, encode actual source text for local/API inference
   and revision-pinned references for a checkout-capable Codex reviewer.
   Count the final instructions, schema and material with the selected model's
   counter. Include the enforced output cap when checking the context window
   and any applicable provider reservation. Measure the encoded UTF-8 input on each round.
   Read the local model's maxInputBytes (100,000 bytes for the packaged
   gpt-oss:20b review/repair profile). The common request cap is the smaller
   of the configured request limit and 524,288 bytes (512 KiB), including
   on the API path. Record measured and allowed bytes per route. Treat 100,000 bytes as the first preparation target. On initial overflow,
   deduplicate and regroup the evidence by diagnostic or review criterion,
   retaining cross-file dependencies. Remeasure the complete local input
   after each change. Run independent questions locally when their results can
   be reconciled within the task budget. If sufficient context still cannot
   fit, record what must be judged together and assess the next eligible
   route under existing policy. Preserve needed evidence even when neither route fits.
   On insufficient context, resolve the named declaration, caller or evidence
   range from the same candidate and remeasure. Bound additional rounds and
   cumulative tokens under existing task limits. Exhaustion returns the
   specific gap to normal routing; partial coverage cannot imply success.
5. Pair old and new measurements on the same retained cases, including
   P254-06 and an oversized repair. Separate eligibility from actual dispatch
   and acceptance. Compare total tokens across retrieval rounds, retries,
   latency, review misses and false findings, and validated repair outcomes.
   Reuse the resulting evidence in P256-05 and P256-06 where applicable.

## Decision on the local input ceiling

Keep 100,000 bytes in production. For each distinct real request still at
100,001–131,072 UTF-8 bytes inclusive after deduplication, evidence selection
and applicable splitting, retain the candidate, final input and reason the
remaining evidence is needed. Count retries of one request only once.

If such cases recur, replay the same cases under the current 100,000-byte
policy and an isolated 128 KiB policy. Verify the trial profile accepts the
larger byte cap and record any separate character or token limit that blocks
execution. Hold the model, host, criteria and validation constant. Report
accepted local completions against the full replay cohort, missed and false
review findings, validated repairs and end-to-end time including fallback.
Use that comparison to decide whether to raise the operational ceiling.
