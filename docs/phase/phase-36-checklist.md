# Phase 36 acceptance checklist

[Phase 36 plan](phase-36.md) · [Phase 17 handoff](phase-17-checklist.md) · [Phase 37 recovery](phase-37-checklist.md) · [Phase 38 delegated work](phase-38-checklist.md)

The [suitable work](phase-36.md#suitable-work) table sets the scope of every item.
Recorded rates and comparisons inform tuning and do not decide acceptance.
Items P36-07 to P36-11 were P35-01 to P35-05 before the 2026-12-25 merge.

## P36-06 — Shared evidence form before P36-01

- [x] Exercise the five provider roles with a synthetic non-Scala adapter.
  Confirm that build, diagnostics, semantic queries, actions and rewrites
  can be enabled independently. Test unsupported, partial, stale and unknown
  values without requiring Scala types, BSP or LSP.

## P36-01 — Establish the baselines and diagnostic parity

- [x] Freeze the 78 reviews and 27 repairs stopped by size from December 18
  to 25 with their inputs. List unavailable cases. Report bytes by diff,
  changed files, unchanged owned files, contract and check output.
- [x] Establish from retained output why the 26 test failures fell back to
  complete files. Resolve a failed test from a structured report and from
  output that names only a file. Report an ambiguous file name as such.
- [x] Freeze the P17-13 baseline and paired case IDs before enrichment.
  Cover Compile and TestCompile, main and test targets, a local cause and
  one shared definition producing multiple diagnostics.
- [x] Compare sbt and BSP verdicts, locations and diagnostic identities.
  Exercise reset, late notifications, timeout, target changes and concurrent
  checkouts. Show that a missing BSP diagnostic cannot turn failure into success.
- [x] Reproduce P17-15 with app and model modules, a 65 MiB unrelated file,
  nested Git and links. Compare bytes and metadata on the six recorded
  module stream paths. Accept verified timestamp-only refreshes. Reject
  actual input drift, including edits to tracked `target/application.conf`
  and `src/main/scala/target/Other.scala`. Verify failed-compile/BSP binding.

## P36-02 — Obtain only missing facts

- [x] For a real oversized review, trace every condition to its hunks,
  enclosing declarations, definitions, callers, contract text and test
  results. Verify that unchanged owned files appear as declaration lists and
  that name-only matches are marked unconfirmed.
- [x] For a real failed test, supply the assertion, expected and actual
  values, test body, fixtures and methods under test without complete files.
- [x] Cover all five diagnostic families in the plan on Scala 2.12 and
  Scala 3 with version-appropriate cases. Verify provenance, exact signatures
  and missing facts. Exercise `classes` and `meta` output locations, failed
  compilation and stale SemanticDB.
- [x] Show one lookup per shared fact and cause on unchanged input. Verify
  no extra compiler or Metals launch when retained evidence suffices.
  Bound lookups and elapsed time. Record actual tool calls and skip reasons.

## P36-03 — Verify context and budget boundaries

- [x] Check that the manifest accounts for every changed path and condition
  and for all omitted material.
- [x] Accept a decision on excerpts from a file larger than 512 KiB when its
  required evidence is present. Refuse one with a gap that affects the
  condition. Require complete files for a file-wide condition, an unparsable
  source and unbounded impact. Seed a defect in an unchanged caller and show
  that it is supplied or reported as a gap.
- [x] Apply the reduction order to inputs of 100,635 and 110,325 bytes and
  to an input that enrichment pushes over the limit. Verify that hunks,
  assertions, diagnostics, conditions and contract text are retained.
- [x] Round-trip the codec and read a legacy request. Check non-ASCII
  ranges and line endings. Change source, target, compiler options or
  classpath independently and reject stale facts and proposals.
- [x] Test the exact local and API byte ceilings and one byte over each,
  lower and higher configured caps, token limits and output reservation. Include
  carried context in every round. Permit combined API traffic over the limit
  when each round fits. Reject unauthorized excerpts and cross-candidate reuse.

- [x] Change the free-route limit in configuration alone and verify that
  preparation, dispatch, follow-up and splitting use the same value. Verify
  that an unsupported value is refused with its reason.
- [x] For a real case, send the small first input with a manifest of the
  remaining evidence and keep the reserved room for a follow-up.

## P36-04 — Exercise the installed shared path

- [ ] Trace GoalPhase, GoalTask, DelegateTask, RepositorySync and both
  Standalone Fix entry points through the same P17-07/P17-13 hook.
  Verify caller-specific scope, checks, review, counters and closure.
- [ ] On the real multi-module fixture verify BSP, an exact Metals
  `AtomicInteger` import, applicable Scalafix and post-edit Scalafmt,
  recompilation and required tests. A cleared cause incurs no AI request.
- [ ] Replay a Java-only `Future` suggestion for a Scala import, missing
  diagnostics, a prelaunch refusal and a confirmed timeout with no effects.
  Verify no incorrect edit. Forward the original failure and gaps once,
  then exercise AI repair through independent acceptance.
- [ ] Interrupt after collection and after an edit. Verify ordinary Advance
  reuses matching evidence, reconciles uncertain effects and avoids duplicate
  execution, charging or repair counts. Verify disabled enrichment follows
  the Phase 17 path.

## P36-05 — Checkpoint 1: size and accepted repairs

- [x] Report the size before and after selection for every frozen case.
  Classify each as suitable for local, suitable for the free route, a
  candidate for splitting or outside the scope with a reason. Report the gain
  from selection, follow-up, splitting and each limit step. Show real
  reviews and failed-test repairs that fit each route.
  Open: classes and gains are [reported](../spec/bounded-ai-evidence.md#replay-with-real-inputs). No review and no
  failed test fits the local model before P36-08 and P36-09.
- [ ] Adjudicate a sample independently. Known findings remain detectable
  from the selected evidence.
  Open: the sample found five of 11 known findings and had no accepted
  review. Unchanged consumers are often missing. Moved to P256-17.
- [ ] Use the same cases and acceptance criteria in both arms, including
  failed acquisition, stale data, large files and multiple modules.
  Record per-case outcomes, missing measurements and sample counts by
  route and cause. Exclude deterministic successes from both AI cohorts.
  Open: sizes are paired, answers are not measured. Moved to P256-17.
- [ ] Report accepted first proposals and eventual acceptances over all
  eligible cases, plus escalations and regressions. Sum input and output
  tokens across attempts including follow-ups and fallback. Include retrieval,
  validation, review and failed runs in elapsed time and cost per accepted
  repair. Show zero-acceptance cohorts and separate measured and simulated data.
  Open: no request was sent for these cases. Moved to P256-17.
- [x] Record the retain, enable or investigate decision for each cohort.
  Hand paired evidence and limitations to P36-08. Preserve the baseline
  when quality drops or the comparison is inconclusive.

## P36-06 — Retained evidence and deferred languages

- [x] Retain regression evidence and independent acceptance for the Scala
  path and the shared form. Record any unqualified routes explicitly.
- [x] Confirm that the [deferred language support](phase-36.md#deferred-language-support)
  remains listed with no claim that a non-Scala route is operational.

## P36-07 to P36-11 — Phase 34 cohort

- [x] P36-07 — Reconcile the Phase 34 baseline by distinct request and by
  attempt. Match 25 reviews and 29 repairs through closure. Reconcile 14
  unclassified repair WorkOrders and two extra validation-level events.
  Cross-check the separate 24 CNCF reference failures against X6/X7 with
  one resolvable and one unavailable reference for both Review and Repair. Verify a new unknown cause retains its
  stage, stable code and diagnostic reference through readback.
- [ ] P36-08 — Account for all 21 oversized reviews and 14 repair exclusions.
  Split missing scope from observed size refusal. Explain all 56 Claude
  non-evaluations by attempt, including reissues. Exercise a
  real eligible Claude review beyond the API ceiling with no OpenAI send, or
  record its removal as a route for size.
  Verify a separately ineligible Claude route records its own reason and
  ordinary fallback works. Reject stale candidates and dependent reviewers.
- [x] P36-09 — Replay eight local size skips across seven request keys. Test
  exact limits and one byte over, including UTF-8 and follow-up overhead.
  Verify full condition coverage, interacting changes and conflicting results.
- [x] P36-09 — Exercise missing context, invalid ranges, missing first-round
  usage, budget exhaustion and candidate change. Verify one successful
  same-candidate follow-up, bounded termination and no duplicate on resume.
- [x] P36-10 — Reconcile four rejected daily review attempts across two
  original/reissue pairs and two other reviews missing follow-up evidence.
  Verify conversion and public-outcome failures independently. Test correct,
  missing, extra and duplicate condition IDs, contradictory evidence requests,
  and persistence round trips. Reject invalid verdicts with specific reasons.
- [x] P36-10 — Distinguish an admitted review asking for repair from candidate
  acceptance. Trace the three local and four daily repair completions,
  including two rejected proposals, two invalid range requests and three
  local follow-up stops. Require application and successful validation.
  Reconcile local timeout and failed-return evidence across both logs.
  Verify a failed or uncertain launch never counts as a completed answer.
- [x] P36-11 — Show real local and verified daily completions on ordinary
  work, trace actual executors through admission and reconcile all attempts
  with usage records. Match the ten daily settlements by attempt ID,
  separating reservations, actual tokens, retries and unresolved cost.
  Separate controlled CLI runs, offline replays and unavailable measurements.
- [ ] P36-11 — Compare local or daily work on matched inputs where available.
  Record accepted work, coverage, missed defects and false findings. Report Codex fallback, rework, tokens, allowance, paid cost and
  elapsed time per accepted task and overall. Obtain independent review.

## Size and adoption — December 18–25 cohort

- [x] P36-07 — Match the 78 size-stopped reviews, 27 size-stopped repairs
  and 22 sent repairs to the cases frozen in P36-01. Keep unavailable
  cases visible and outside the replay denominator.
- [ ] P36-08 — Record the selected Claude input form with its measured input
  limit and deadline. Complete one real review above 524,288 bytes through
  it, or show that size no longer routes work to Claude.
- [x] P36-09 — Admit a verdict on excerpts that satisfies the P36-03
  contract although unrelated lines stay omitted. Reject one with an unknown
  evidence ID or a gap that affects a condition.
- [x] P36-09 — Split a real oversized review into more than two groups. Show
  that each input is smaller than the original and fits its route, every
  hunk and condition is covered, and the diff itself can be divided for the
  local limit. Seed a defect across two groups and detect it in integration.
  Withhold one group result and verify that no accepting verdict is produced.
- [x] P36-09 — Report total tokens across groups, integration and follow-ups
  against the preset budget and a single-input baseline where one can run.
  Verify that an estimate over budget sends nothing on that route.
- [x] P36-08 — Show with a fixture that a further route needs only its own
  properties and adapter, with evidence selection and admission unchanged.
- [x] P36-09 — Request several manifest IDs at once for a review and a repair.
  Correct one malformed request without using up the evidence round. Show that
  an unusable local request reaches the free route and that the free route can
  make its own request. Supply read-only evidence from an unowned file.
- [x] P36-09 — Report tokens per round and the cases left incomplete after a
  valid first round. Record the decision on a second round with its cost.
- [x] P36-09 — Report local completion time by input size and the selected
  deadline. Qualify it with the delivered textus-ai-core version.
- [x] P36-10 — Reproduce the five missing, six invalid and two unavailable
  evidence requests. Reject insufficient-context without a range before
  admission and complete a corrected request. Give each of the eight
  unadopted proposals a named reason.
## Mini follow-up qualification

- [x] P36-07 — Reproduce the December 12–18 counts in the journal. Join
  repeated events once per opportunity and keep retries distinct. Detect a
  missing event interval using retained work and report unknown usage.
- [x] P36-08 — Classify 57 DelegateTask reference gaps across four
  repositories as absent, unreadable, stale or out of scope and hand them to
  P38-06. Classify 25 unsupported jobs and 20 retained constraints by
  capability and owner.
- [ ] P36-08 — Explain all 105 Claude non-evaluations, including the 47 size
  exits. Exercise an eligible CLI repair, a missing recipe and an oversized
  review through ordinary Advance. Verify actual launch, admission or exact
  fallback reason, reviewer independence and no unauthorized paid calls.
- [x] P36-09 — Replay the four incomplete local repairs and 13 size skips,
  accounting for overlap with Phase 34. Demonstrate at least one applied,
  revalidated local repair within the per-round budget.
- [ ] P36-10 — Trace eight daily reviews and six repairs. Reproduce four
  typed refusals, accept corrected valid records and reject malformed ones.
  Resolve the 29 unclassified repair exits to a stage and cause or record
  the missing historical evidence and verify new diagnostics.
- [ ] P36-11 — Compare matched ordinary workloads by workflow and work kind.
  Record avoidable Codex fallbacks and quality. Reconcile
  provider and workflow logs with settlements by host, pool and allowance
  day, including retries and unmatched records. Test 50% share and 10%
  margin once each, exhausted daily allowance and disabled credit fallback.

## Checkpoint 2 — both routes work

- [x] On the installed build, record an adopted result on the local route and
  on the verified free route. Trace each to its request, evidence and admission.
- [x] Replay the frozen size-stopped cases. Every suitable case can be sent,
  whole or split. List the cases outside the scope with their reasons.

## Closure — suitable work is adopted

Definitions: [closure condition](phase-36.md#closure--suitable-work-is-adopted).

- [x] Local LLM: an adopted review.
- [ ] Local LLM: an adopted repair after a failed test.
- [x] Local LLM: an adopted repair after a compiler error.
- [x] Verified free OpenAI: an adopted review.
- [x] Verified free OpenAI: an adopted repair after a failed test.
- [x] Verified free OpenAI: an adopted repair after a compiler error.
- [x] An adopted free-route result used evidence supplied on the AI's request.
- [x] For each result above, record the input size, model, request, admission
  and validation. State whether it came from ordinary work or a retained case.
- [x] Show that full-file input, the 30-second local deadline, evidence-range
  errors and unexplained stops no longer stop suitable work.
- [ ] Independently check the adopted reviews used above. Unauthorized paid
  use is zero.
- [ ] Record the tuning items: free-route limit, deadlines, follow-up reserve
  and number of evidence rounds. Record the tuning data by route and kind of work, including work outside
  the scope and its reasons. Obtain the user's decision for any cell that
  cannot work.

## Evidence and open items of P36-11

The evidence of the checked items is in the [specification](../spec/bounded-ai-evidence.md): the
[replay](../spec/bounded-ai-evidence.md#replay-with-real-inputs), the
[joined records](../spec/bounded-ai-evidence.md#joined-records) and the results of
[ordinary operation](../spec/bounded-ai-evidence.md#ordinary-operation-on-the-installed-command).
Sizes of a replay are calculated. Cases of a disposable clone are retained cases and no ordinary work.

One check of this Step failed by chance on December 29, 2026. A case of
`WorkflowEvidenceSplitSpec` expects more than five divisions among 20 random sizes, and that run had two.
The Step does not own this specification and does not change what it tests. The correction
`0f5bcada` is on the maintained `main` and comes into `development` after this Phase closes.

The following 16 items stay open and leave this Phase. On December 29, 2026 the user agreed to
their transfer and to the closure of this Phase without them. Plan revision 2 made their
conditions optional. The final review kept them as unmet. [Phase 25.6](phase-25.6.md#qualification-carried-forward-from-phase-36)
and [Phase 22](phase-22.md#p22-29--installed-repair-path-of-phase-36) hold them now.

| Open item | What is missing | New Phase |
| --- | --- | --- |
| P36-04, path of every entry point | Controlled specifications only. No installed run of each entry | 22 |
| P36-04, real multi-module fixture | No Metals import, Scalafix rewrite and recompilation in one real run | 22 |
| P36-04, replay of refused suggestions and timeouts | The refused `Future` import is specified. The complete chain was not run | 22 |
| P36-04, interruption | The rule is specified. No interruption after a collection and after an edit was run | 22 |
| P36-10, 29 unclassified exits of December 12 to 18 | Their count was reproduced, but not every single cause | 22 |
| P36-08, three items on Claude for oversized reviews | Measured outside the workflow only. No host registers the large program, and its bridge stops at 524,288 bytes | 25.6 |
| P36-05, three items, and P36-11, two items on matched comparisons | No case was answered with and without the selection. Quality and cost per accepted task are therefore not compared | 25.6 |
| Closure, failed test on the local model | No adopted result in about 19 answers | 25.6 |
| Closure, independent check | One adopted review missed four known defects | 25.6 |
| Closure, tuning items | Recorded with the decision of the user. Tuning itself follows in ordinary operation | 25.6 |

## Post-closure formatting verification

Added on December 31, 2026, outside the Phase 36 closure tally.

- [ ] With `validation.scalafmt.enabled` omitted, verify formatting of new
  and changed Scala files before the first compile and after repairs. Check
  zero launches on unchanged retry, selection on re-edit, untouched unrelated
  files and explicit false, independently of Scalafix selection.
