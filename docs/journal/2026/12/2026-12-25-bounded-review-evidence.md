# Evidence that fits: review and repair inputs — 2026-12-25

[Phase 36](../../../phase/phase-36.md) prepares bounded evidence, routes it and
measures accepted work. This record explains its 2026-12-25 revision and the
merge of [Phase 35](../../../phase/phase-35.md) into it.

## Observed cases

Source: `target/sm-workflow/logs/ai-opportunities.jsonl` in sm-workflow-dev,
2026-12-18 00:00 to 2026-12-25 05:03 JST. Counts are distinct requests.

| Population | Observation |
| --- | --- |
| Reviews stopped by size | 78 (76 Step, 2 Phase). Lower bounds 611,475–3,854,217 bytes against 524,288. |
| Repairs stopped by size | 27 at 576,382–3,015,222 bytes. 26 followed an executed test failure. Only one other test-failure repair was issued in the window. |
| Repairs sent | 22 of the issued repairs. 13 stopped at the evidence follow-up, eight returned a proposal that was not adopted for an unclassified reason, one ended in a provider failure. |
| Local model | Eight of 17 launched requests timed out near 30 seconds. Two of the size skips were 100,635 and 110,325 bytes. |

The last review of each Phase 37 Step had an approximate diff of 80–123 KB
and a package lower bound of 1.10–1.71 MB. Most of the package was
complete source, including unchanged owned files.
`GoalPhaseNativeWorkContinuation.scala` alone is 824,454 bytes.

## What the current code does

- `GoalPhaseNativeReviewPackage` supplies every changed and owned file in
  full. It selects excerpts only for the 100,000-byte preparation target.
  At the common limit it returns to complete files.
- A verdict on excerpts is admitted only if one follow-up of at most 500
  lines fills every omitted line. A large file can never satisfy this.
- Grouped review makes two packets. Each carries the whole diff and all
  sources, so neither is smaller than the original.
- `ClaudeCode` has the same 524,288-byte input limit and receives the same
  package. A review refused for size on the API route is refused there too.
- When a failed check yields no source location in the candidate, repair
  falls back to complete files. ScalaTest usually reports a file name
  without its path. This is the suspected cause for test failures and is
  not yet confirmed.

## Decisions

1. One Phase owns evidence, routing, splitting and admission for reviews,
   failed tests and compiler errors. Evidence quality shows only in accepted
   results. Two checkpoints keep partial effects visible.
2. Completeness is judged per acceptance condition, not per file. Omitted
   material stays listed so a reviewer can request it.
3. A split must reduce each input. Shared context is counted once per part
   and the total across parts has a budget.
4. Claude Code needs its own measured limit and deadline.
5. Suitable work is what can be reduced to 100,000 bytes for the local LLM
   or the free-route limit, initially 512 KiB. Closure requires an adopted result for
   each kind of work on each route. Rates are recorded and tuned in ordinary
   operation because neither route has produced adopted work yet.
6. Work delegated to another chat moves to [Phase 38](../../../phase/phase-38.md),
   which now runs immediately before Phase 25.6.

7. Widening the scope is the central aim: select, send a small first input and
   supply the rest on request, split, then raise the free-route limit. The
   512 KiB limit is provisional and becomes a tuning item.
8. Each route gets one evidence request of its own. A second round is a tuning
   item because every round counts the earlier input again.

Raising the limit alone is insufficient. In the current form 768 KiB would
admit 8 of 78 stopped reviews and 1 MiB 19. With an approximation of selection,
512 KiB admits 59 and 768 KiB admits 66.

## Limits checked on 2026-12-25

- [GPT-5.6 Terra](https://developers.openai.com/api/docs/models/gpt-5.6-terra):
  1,050,000-token context and a higher price above 272,000 input tokens.
- [Complimentary daily tokens](https://help.openai.com/en/articles/10306912):
  Terra belongs to the larger daily group. Input and output both count.
- [Conversation state](https://developers.openai.com/api/docs/guides/conversation-state):
  earlier input in a response chain is charged again as input.

The size estimate compares each stopped candidate with the nearest earlier
commit. For 12 reviews and three repairs of P17-16 and P17-17 the base may be
wrong, which makes their diffs too large and the estimate conservative.
