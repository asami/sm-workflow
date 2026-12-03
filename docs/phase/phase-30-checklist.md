# Phase 30 acceptance checklist

See the [plan](phase-30.md) and [implementation decision](../journal/2026/12/2026-12-03-bounded-review-and-repair.md).

- [ ] P30-01 — A previously oversized ordinary repair fits a selected model
  and returns a scoped edit. Verify the original failing test and the usual
  validation. Reject stale source, ambiguous matches, unowned paths and
  overlapping edits before writing any file. Replaying a result applies it once.
- [ ] P30-02 — Replay a corrected finding and a recurring one. Include an
  intervening change outside the original finding and demonstrate that its
  impact is reviewed. Record uncovered work when required context is unavailable.
- [ ] P30-03 — Cover every required criterion and changed path in the review
  record, including a known defect spanning files. An incomplete group cannot
  produce an accepting verdict. Verify pinned Codex references and bounded
  source retrieval for local LLM and OpenAI inputs.
- [ ] P30-03 — Exercise ordinary local and OpenAI routes. For each replay
  record original and new eligibility, serialized bytes, model input tokens,
  enforced output limit, actual usage across all rounds, elapsed time, retries,
  known findings, false findings and repair validation. Label unavailable
  measurements. Demonstrate a previously oversized case becomes eligible,
  seeded or known blockers remain detectable, and exhaustion returns a gap.
- [ ] P30-03 — Exercise review and repair at 100,000 and 100,001 encoded
  UTF-8 bytes for the standard local model, and at 524,288 and 524,289 for
  the API path, including multibyte text. Check equality passes the byte
  gate, overflow prevents sending to that route, and a stricter configured
  cap takes precedence. Between the thresholds, verify independent API
  eligibility under the existing routing, token and allowance policies.
- [ ] P30-01–03 — Replay an initially over-100,000-byte repair and review
  through ordinary dispatch. For each, demonstrate at least one case where
  complete scoped evidence fits the local budget after preparation and the
  local model returns a usable result with zero API dispatches. For a case
  requiring inseparable context above the local limit, retain the uncovered
  criterion and route decision. Report local completions over eligible
  cases, total input across rounds, and quality against the original work.
- [ ] P30-03 — Record distinct real cases whose final scoped inputs still
  fall within 100,001–131,072 bytes inclusive. If they recur, compare
  100,000 bytes with 128 KiB on the same cases. Report accepted local
  completions out of all cases, missed and false findings, validated repair
  outcomes and end-to-end elapsed time. Record the decision on raising the
  ceiling. Otherwise retain 100,000 bytes and record that the trial was
  not triggered.
- [ ] P30-01–03 — Verify the first request omits duplicate and unrelated
  material while retaining the evidence expected to resolve the task. In a
  case whose outcome depends on a known caller and a failing test, include
  both up front and verify completion without an extra retrieval round.
- [ ] P30-01–03 — Exercise a missing-evidence round trip for both review and
  repair on each route (local LLM and OpenAI API). Verify the follow-up adds
  only the requested evidence from the pinned candidate, keeps the original
  WorkOrder and criteria, and yields a review verdict or a validated repair.
  For local review and repair, verify sm-workflow carries forward the necessary
  context. With multibyte evidence, exercise a follow-up whose entire encoded
  input totals 100,000 bytes and one totaling 100,001 bytes. Under the standard
  profile only the former passes the byte gate, even when the new excerpt alone fits.
  On the OpenAI route, exercise an initial 300 KiB input and a 250 KiB
  follow-up including additional evidence. With token and allowance checks
  satisfied, verify both pass the 512 KiB per-call byte gate even though the
  cumulative input is 550 KiB. Include resent context in each measured input.
  Exercise a changed candidate and an unavailable range; neither can satisfy
  the outstanding request. Compare total input plus output tokens for all
  calls, including repeated history and retries, with the same case supplied
  up front. Record quality and mark unavailable usage explicitly.
