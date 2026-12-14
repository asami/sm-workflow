# Phase 35 acceptance checklist

Status: planned, all items open
Plan: [Phase 35](phase-35.md)

- [ ] P35-01 — Reconcile the Phase 34 baseline by distinct request and by
  attempt. Match 25 reviews and 29 repairs through closure. Reconcile 14
  unclassified repair WorkOrders and two extra validation-level events.
  Cross-check the separate 24 CNCF reference failures against X6/X7 with
  one resolvable and one unavailable reference for both Review and Repair. Verify a new unknown cause retains its
  stage, stable code and diagnostic reference through readback.
- [ ] P35-02 — Account for all 21 oversized reviews and 14 repair exclusions.
  Split missing scope from observed size refusal. Explain all 56 Claude
  non-evaluations by attempt, including reissues. Exercise a
  real eligible Claude review beyond the API ceiling with no OpenAI send.
  Verify a separately ineligible Claude route records its own reason and
  ordinary fallback works. Reject stale candidates and dependent reviewers.
- [ ] P35-03 — Replay eight local size skips across seven request keys. Test
  exact limits and one byte over, including UTF-8 and follow-up overhead.
  Verify full condition coverage, interacting changes and conflicting results.
- [ ] P35-03 — Exercise missing context, invalid ranges, missing first-round
  usage, budget exhaustion and candidate change. Verify one successful
  same-candidate follow-up, bounded termination and no duplicate on resume.
- [ ] P35-04 — Reconcile four rejected daily review attempts across two
  original/reissue pairs and two other reviews missing follow-up evidence.
  Verify conversion and public-outcome failures independently. Test correct,
  missing, extra and duplicate condition IDs, contradictory evidence requests,
  and persistence round trips. Reject invalid verdicts with specific reasons.
- [ ] P35-04 — Distinguish an admitted review asking for repair from candidate
  acceptance. Trace the three local and four daily repair completions,
  including two rejected proposals, two invalid range requests and three
  local follow-up stops. Require application and successful validation.
  Reconcile local timeout and failed-return evidence across both logs.
  Verify a failed or uncertain launch never counts as a completed answer.
- [ ] P35-05 — Show real local and verified daily completions on ordinary
  work, trace actual executors through admission and reconcile all attempts
  with usage records. Match the ten daily settlements by attempt ID,
  separating reservations, actual tokens, retries and unresolved cost.
  Separate controlled CLI runs, offline replays and unavailable measurements.
- [ ] P35-05 — Demonstrate more accepted local or daily work on matched
  inputs with complete coverage and no increase in missed defects or false
  findings. Report Codex fallback, rework, tokens, allowance, paid cost and
  elapsed time per accepted task and overall. Obtain independent review.
