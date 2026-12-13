# Phase 34 acceptance checklist

Status: planned, all items open
Plan: [Phase 34](phase-34.md)

- [ ] P34-01 — Verify the actual source URI and BSP target for main and test
  sources in a multi-module worktree. Exercise Scala 2 and Scala 3, changed
  build inputs, missing targets and a second checkout of the same project.
- [ ] P34-02 — Obtain a real project-dependent QuickFix, apply it and
  recompile successfully. Record the action and diagnostic. Reproduce
  timeout, empty actions and ambiguous suggestions as distinct outcomes.
- [ ] P34-03 — Verify one real applicable Scalafix correction through
  recompilation. Replay CNCF P117-C2 E172 and prove ProcedureSyntax is
  skipped. Test mixed diagnostics and unavailable or stale semantic data.
- [ ] P34-04 — Exercise a complete fix, partial progress, regression,
  out-of-scope edit, conflicting user change and interrupted Advance.
  Check exact rollback, preservation of unrelated edits and single application.
- [ ] P34-05 — Trace initial implementation and deterministic, Metals,
  Scalafix and AI edits through the same post-edit step. Verify only eligible
  changed Scala files are formatted before the first Compile or TestCompile
  of each candidate. Run required tests and review on those same bytes.
  Include a change prompted by a test failure or review finding.
- [ ] P34-05 — Verify diagnosis, zero-edit attempts and unchanged validation
  retries produce no formatter invocation. Confirm Scalafmt is absent from
  repair-route selection and automatic-repair resolution counts.
- [ ] P34-05 — Start with a parse failure that prevents formatting. After
  AI syntax repair, verify Scalafmt runs again and Compile or TestCompile
  succeeds on the resulting candidate. A remaining compiler error must
  return to repair with fresh diagnostics before review can proceed.
- [ ] P34-05 — Load packaged defaults through the installed runtime with
  no project file. Check partial nested overrides, list replacement, Scala
  2/3 targets, per-path overrides and explicit disablement. Confirm the
  project configuration stays untouched. Report malformed settings and
  incompatible versions instead of silently using defaults.
- [ ] P34-05 — Verify the approved Scalafmt version and effective settings,
  exclusions and an unparseable source. Exercise
  implementation and repair. A second pass produces no diff. Preserve
  unrelated edits and verify validation and review see the same candidate.
- [ ] P34-05 — Test Scala 3 structural bodies, nested control flow and DSL
  composition alongside short terminal if and match expressions. Verify
  required braces survive formatting, indented structural violations are
  detected and both legal leaf styles remain valid under project overrides.
- [ ] P34-05 — On goldenport-cncf, record the checkout revision, effective
  configuration, registered preview capability and actual engine version.
  Test how `project.excludeFilters = ["src/.*"]` affects owned paths in
  both src/main/scala and src/test/scala through ordinary Advance. Verify
  RedundantBraces and RedundantParens preserve required structure and grouping.
- [ ] P34-05 — Require a nonempty Scalafmt diff applied to an owned CNCF
  source through installed sm-workflow. Match preview, worktree and staged
  content, successful validation and independent review to the same candidate.
  Verify a second pass is clean and an excluded control stays untouched.
  Count skipped, failed, already formatted and applied outcomes separately.
- [ ] P34-05 — Compare formatting-only churn, style findings and review
  time on matched changes. Confirm behavioral changes remain visible.
- [ ] P34-06 — Exercise local LLM → verified free OpenAI API → Claude Code
  CLI → Codex using controlled route outcomes. For each route trace an
  applied AI edit through Scalafmt and recompilation. Verify success ends
  escalation and no later provider receives the resolved problem.
- [ ] P34-06 — Trace a rejected suggestion, an empty action list, a skipped
  rule and a failed recompile into final local LLM, OpenAI and caller repair
  inputs. Check Claude Code when eligible. Retain original diagnostics and
  failed approaches even when neither tool offers a patch.
- [ ] P34-06 — Check stale evidence exclusion, duplicate suppression,
  bounded follow-up and unchanged edit authority. Verify an advisory edit
  cannot be applied directly or reported as an accepted fix.
- [ ] P34-07 — Compare matched cases with and without advisory evidence
  under the same model and effort. Record repeated failed fixes, correct
  repairs, AI calls, total tokens and time through acceptance.
- [ ] P34-07 — Report real-work denominators and results separately from
  controlled fixtures. Require successful installed Metals and Scalafix
  examples, actual CNCF Scalafmt application, ordinary repair handoff and
  independent review before closure.

Qualification evidence and measured limitations are recorded in the
[P34-07 journal report](../journal/2026/12/2026-12-10-worktree-scala-repair.md#p34-07-qualification-results).
The four matching corrections reached review readiness through one shared
replay.
