# Phase 34: Project-aware Scala repair and Scalafmt before review

Status: planned, execution not started
Planned: 2026-12-10 (Asia/Tokyo)
Scheduled: immediately after [Phase 33](phase-33.md) and immediately before [Phase 17](phase-17.md) in the [roadmap](README.md#adopted-development-priority--2026-11-24)
Checklist: [Phase 34 acceptance](phase-34-checklist.md)
Rationale: [Worktree diagnosis and repair handoff](../journal/2026/12/2026-12-10-worktree-scala-repair.md)

## Goal

Use the active development worktree's build context to correct Scala
compiler failures before AI repair. Carry diagnostic evidence into later
repair even when a tool cannot produce an applicable edit. Extend the
[existing repair path](../spec/deterministic-diagnostic-repair.md).

## Runtime order

1. After initial implementation or any applied repair, use one common
   formatting step on eligible, owned Scala files changed by that edit.
   Scalafmt is a post-edit formatter. Exclude it from diagnostic repair
   selection. Skip formatting for diagnosis alone, zero-edit attempts and
   retries on unchanged source.
2. Run Compile or TestCompile on the resulting candidate. If syntax blocks
   formatting, retain the parse failure and obtain compiler diagnostics;
   after syntax repair, return to the common formatting step.
3. On compiler failure, try deterministic repair, Metals QuickFix and
   matching Scalafix rules against current diagnostics. After each applied
   edit, return to step 1. For residual errors, use the eligible
   [Phase 32](phase-32.md) AI repair routes in order. Every applied AI edit
   follows the same return path.
4. Once compilation succeeds, run the required tests and independent review
   on that candidate. Any source fix from testing or review re-enters step 1.

## Delivery

### P34-01 — Resolve the active build target

Bind the failed Compile or TestCompile receipt to the Session worktree,
candidate, module, source set, Scala version, compiler options and classpath.
Establish a runtime-owned BSP connection and verify target readiness.
Capture baseline failures and update the affected host and repair contracts.

### P34-02 — Obtain and classify Metals QuickFix actions

After existing deterministic fixes, request code actions against the actual
source URI and matching diagnostic. Qualify project-dependent suggestions
such as missing imports. Distinguish applicable edits, advisory alternatives,
empty responses, unavailable context and execution failures.

### P34-03 — Select Scalafix rules by diagnostic

Match remaining diagnostics to applicable configured rules and dialects.
Use project-aware previews and matching semantic data where required.
Remove the first-diagnostic fallback. Record skipped rules and reasons.

### P34-04 — Apply and verify bounded edits

Let sm-workflow inspect each proposed diff, apply only authorized edits and
return through common formatting to the failing compiler check. Recompute residual diagnostics after
progress. Revert ineffective edits without disturbing concurrent work.

### P34-05 — Normalize changed Scala files before review

Use the same managed Scalafmt step after initial implementation and each
source repair, following any source-history updates and before compilation.
Ship a versioned default Scalafmt configuration in the sm-workflow CAR.
Use the active build target for dialect defaults and merge explicit project
settings over the defaults in memory. Respect path overrides, exclusions
and explicit disablement. Limit edits to owned changed files and measure
formatting churn. Bind validation and review to the same formatted candidate.

Follow the [Scala 3 structural layout policy](../spec/scala-lint-profiles.md#structural-layout-braces-outside-expression-leaves).
Default to explicit braces for structure and complex bodies. Permit indentation
for short terminal expressions. Preserve valid leaf styles and check structural
boundaries separately from formatting.

Qualify actual application through installed sm-workflow and ordinary
Advance in goldenport-cncf. Check the effective engine version, source
filters and brace rewrites against CNCF's checked-in configuration. Trace
an owned, visibly unformatted change from preview to the applied diff and
staged candidate used by validation and review. If project policy prevents
the positive case, coordinate a correction with the CNCF owner and repeat
the ordinary run. Require this evidence for Phase closure.

### P34-06 — Carry evidence into subsequent repair

Project tool observations into the ordinary repair request. Include relevant
diagnostics, suggestions, uncertainty and reasons for non-adoption even on
zero-edit paths. Verify delivery in the final API inputs and CLI messages.
Reuse [Phase 30](phase-30.md) evidence retrieval and integrate with the
prompt selection and strategy of Phases 32 and 33 where available.

### P34-07 — Qualify real work and measure benefit

Replay known failures and exercise positive cases through ordinary Advance
with installed tools. Compare matched failures with the earlier path.
Measure verified automatic resolution, AI requests avoided, residual repair
quality, total tokens and elapsed time. Obtain independent review.

The P34-07 qualification results and limits are recorded in the
[worktree repair journal](../journal/2026/12/2026-12-10-worktree-scala-repair.md#p34-07-qualification-results).
The controlled comparison found no reduction in calls or improvement in
measured repair quality.
