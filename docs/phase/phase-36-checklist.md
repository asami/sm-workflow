# Phase 36 acceptance checklist

[Phase 36 plan](phase-36.md) · [Phase 17 handoff](phase-17-checklist.md) · [Phase 37 recovery](phase-37-checklist.md) · [Phase 38 handoff](phase-38-checklist.md) · [Phase 35 handoff](phase-35.md)

## P36-06 — Interface design before P36-01

- [ ] Exercise the five provider roles with a synthetic non-Scala adapter.
  Confirm that build, diagnostics, semantic queries, actions and rewrites
  can be enabled independently. Test unsupported, partial, stale and unknown
  values without requiring Scala types, BSP or LSP.

## P36-01 — Establish the baseline and diagnostic parity

- [ ] Freeze the P17-13 baseline and paired case IDs before enrichment.
  Cover Compile and TestCompile, main and test targets, a local cause and
  one shared definition producing multiple diagnostics.
- [ ] Compare sbt and BSP verdicts, locations and diagnostic identities.
  Exercise reset, late notifications, timeout, target changes and concurrent
  checkouts. Show that a missing BSP diagnostic cannot turn failure into success.
- [ ] Reproduce P17-15 with app and model modules, a 65 MiB unrelated file,
  nested Git and links. Compare bytes and metadata on the six recorded
  module stream paths. Accept verified timestamp-only refreshes. Reject
  actual input drift, including edits to tracked `target/application.conf`
  and `src/main/scala/target/Other.scala`. Verify failed-compile/BSP binding.

## P36-02 — Obtain only missing facts

- [ ] Cover all five diagnostic families in the plan on Scala 2.12 and
  Scala 3 with version-appropriate cases. Verify provenance, exact signatures
  and missing facts. Exercise `classes` and `meta` output locations, failed
  compilation and stale SemanticDB.
- [ ] Show one lookup per shared fact and cause on unchanged input. Verify
  no extra compiler or Metals launch when retained evidence suffices.
  Bound lookups and elapsed time. Record actual tool calls and skip reasons.

## P36-03 — Verify context and budget boundaries

- [ ] Round-trip the codec and read a legacy request. Check non-ASCII
  ranges and line endings. Change source, target, compiler options or
  classpath independently and reject stale facts and proposals.
- [ ] Test the exact local and API byte ceilings and one byte over each,
  lower configured caps, token limits and output reservation. Include
  carried context in every round. Permit combined API traffic over 512 KiB
  when each round fits. Reject unauthorized excerpts and cross-candidate reuse.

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

## P36-05 — Measure accepted repairs

- [ ] Use the same cases and acceptance criteria in both arms, including
  failed acquisition, stale data, large files and multiple modules.
  Record per-case outcomes, missing measurements and sample counts by
  route and cause. Exclude deterministic successes from both AI cohorts.
- [ ] Report accepted first proposals and eventual acceptances over all
  eligible cases, plus escalations and regressions. Sum input and output
  tokens across attempts including follow-ups and fallback. Include retrieval,
  validation, review and failed runs in elapsed time and cost per accepted
  repair. Show zero-acceptance cohorts and separate measured and simulated data.
- [ ] Record the retain, enable or investigate decision for each cohort.
  Hand paired evidence and limitations to Phase 35. Preserve the baseline
  when quality drops or the comparison is inconclusive.

## P36-06 — Final qualification after P36-05

- [ ] Run the same contract tests against Scala and synthetic TypeScript,
  Python and Java providers. Distinguish Python Any and Unknown from
  confirmed types, and static diagnostics from runtime failures.
- [ ] Document Takumi adapter and Toolchain plans, capability gaps, version
  compatibility, lifecycle, checkout isolation, disclosure and fallback.
  Defer production non-Scala integrations and images.
- [ ] Retain regression evidence and independent acceptance for the Scala
  path and shared contract. Record any unqualified routes explicitly.

- [ ] Align the optional TypeScript follow-up and the Python and Java plans
  with CNCF's multi-language CAR work. Verify compatible Java classpath
  and build settings, image credential isolation, and the shared toolchain
  lifecycle before claiming any language is operational.
