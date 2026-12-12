# Scala repair in the active development worktree — 2026-12-10

Proposed approach for [Phase 34](../../../phase/phase-34.md).

## Why use the project context

The isolated Main.scala transport loses the association between a source
and its module, dependencies and build target. Increasing the timeout alone
cannot restore that association. P18-W2 timed out and P117-C2 returned no
Metals action. These outcomes have different possible causes. Replay both
and add a positive missing-import case requiring a symbol from another
module. The [CNCF E172 observation](https://github.com/asami/sm-workflow/blob/867f735cddef637323b6d1896a735d064340e347/docs/journal/2026/12/2026-12-06-nict-priority-and-deferred-sm-workflow-repairs.md#metals-and-scalafix-compiler-repair-in-cncf-phase-117)
also motivates a separate correction to rule selection.

## Read project context, control edits in sm-workflow

Resolve the Session checkout and failed source against the current candidate,
including pending edits. Extend the existing CNCF process integration with
a runtime-owned BSP connection to that checkout. Match module, source set,
Scala version, compiler flags and resolved classpath to the failed check.
Use the actual document URI and current text for Metals. Refresh the target
after build changes and reject stale ranges after source edits. Observe
initialization, target readiness, codeAction and resolution separately.
Keep process lifecycle under the host and avoid implicit workspace writes.

After deterministic repair, query quickfix actions for concrete diagnostics.
Resolve returned edits and group alternatives by diagnostic. A unique,
supported, in-scope edit can enter the existing candidate transaction.
Keep ambiguous imports and unsupported edits as suggestions. For residual
errors select Scalafix rules by diagnostic and configured dialect. Require
current SemanticDB for semantic rules. If unavailable, record the gap.
An E172 comparison must never select ProcedureSyntax merely because it is
first. Keep compiler repair separate from optional FixCheck selection.

Preview changes, check the owned paths and ranges, then apply through
sm-workflow. Format the changed Scala files and repeat the failed compiler
check with the same target.
Keep partial progress only for a strict reduction of comparable diagnostics
with no new errors. Recompute actions against the new candidate. Undo only
the automatic change on regression or no progress. If a concurrent edit
overlaps, reconcile it before rollback. Resume from recorded attempts to
avoid duplicate edits. Preserve the existing repair budget.

## December 12 decision — one post-edit path for implementation and repairs

A source change triggers formatting. Initial implementation and every
applied fix, including fixes prompted by tests or review, enter the same
step: run Scalafmt on eligible changed Scala files, then Compile or
TestCompile on the resulting bytes. Successful compilation leads to the
required tests and independent review on that candidate. This gives repairs
current line numbers and avoids compiling the initial edit twice solely
for formatting. Diagnosis alone, zero-edit attempts and retries against
unchanged source skip the formatter.

Select deterministic repair, Metals QuickFix and applicable Scalafix rules
from compiler diagnostics. Keep Scalafmt out of the repair routes and their
success counts. Each applied edit returns to common formatting before the
next compile. Stop requesting repairs once the errors clear.

If compilation still fails, pass current evidence through the Phase 32
opportunity order of local LLM, verified free OpenAI API, Claude Code CLI
and Codex. Skip ineligible routes and stop on resolution. When a syntax
error prevents Scalafmt from parsing the file, retain that observation with
the compiler diagnostic and proceed to syntax repair.

Every applied AI edit returns to the same formatting and compilation path,
including a direct caller edit and a proposal applied by sm-workflow.
Retry deferred formatting, then repeat Compile or TestCompile for the
affected target. Associate the edit, formatting outcome, compiler receipt
and review input with the actual revisions. On failure refresh locations
and retain failed approaches within the existing Session and repair budget.
This keeps subsequent workers from reasoning about pre-format line numbers.

## Evidence has value even when the edit is declined

Carry a typed observation per diagnostic from Metals to Scalafix and into
the next repair request. Retain the candidate, check, module, source span,
compiler code and message, tool and version, action title or rule, relevant
proposed diff, applicability, rejection reason and recompile outcome.
Distinguish an empty response, timeout, missing context, unsupported rule,
conflicting choices and a reverted proposal. Preserve unresolved execution
through the existing recovery path.

For example, if Metals suggests two imports, pass both qualified names and
the unresolved symbol to the repair worker. If one was tried and failed,
include the new compiler error and rollback outcome. If neither tool offers
an edit, include the original compiler evidence and concise reasons.
Label suggestions as advisory. A tool recommendation grants no edit authority.

Render one compact English section per remaining issue in the final provider
request or CLI handoff. Deduplicate by diagnostic and action. Use Phase 30
references for larger evidence. Recheck candidate and span on retrieval.
After a change, retain old attempts as history and never present a stale
patch as current. Check the actual outgoing material against the observations.

## Consistent formatting for review

Package a versioned HOCON default as a sm-workflow CAR resource. Match
the installed formatter version and use `docstrings.style = keep` for
managed history. Choose the default dialect from the actual build target.
This makes the baseline reproducible on a project with no formatter file.

Extend `WorkflowScalaLintAction.formatterConfigurationC` to load that
resource and read the checkout's optional `.scalafmt.conf` through the
existing reader. Merge before resolving substitutions, using
`project.withFallback(targetDefaults).withFallback(bundledDefaults)`.
An absent file contributes an empty object. Nested objects inherit missing
keys and explicit lists replace default lists. For example, an override of
`maxColumn` alone preserves the inherited indentation and dialect. Honor
project exclusions and Scalafmt fileOverride using the real relative path.

Respect explicit disablement before selecting defaults. Retain the existing
environment isolation and size bound. Diagnose malformed configuration,
unsupported engine versions and ambiguous dialects before applying edits.
Pass the rendered effective configuration to the existing preview in memory.
Keep the project file untouched. Record configuration origin, effective
settings and formatter version. Recheck inputs before applying the preview.
Preserve managed history through the existing admission check.

Run on owned changed Scala files after code edits, Scalafix and managed
history updates. If the source cannot parse, first repair the syntax.
Inspect the formatting delta separately for unrelated churn. Validate and
review the same final tree, including the full diff. Recompute affected
checks if formatting changes the candidate. Verify idempotence and preserve
user edits. Consistent layout should reduce style-only comments, while broad
reformatting can obscure a small change.

## Proving Scalafmt application on CNCF

Phase 117 reported unavailable formatter coverage. A missing count leaves
execution uncertain. The observed goldenport-cncf configuration selects
Scalafmt 3.8.3, scala3, maxColumn 100, RedundantBraces, RedundantParens
and `project.excludeFilters = ["src/.*"]`. The documented preview bridge
uses 3.8.6. Recheck both versions at execution. Capture the selected
configuration and actual engine, and diagnose any incompatibility.

Exercise the installed GoalPhase path with the CNCF owner. Trace an owned
main source and test source using their repository-relative paths. Check
whether workflow selection or the formatter actually evaluates the filter
when a file is passed explicitly. Record the matching rule and outcome per
path. Check for both accidental exclusion and unintended filter bypass.
Exercise a structural block and an expression whose grouping matters.

Choose a parseable, visibly misformatted edit within an authorized CNCF
change. Capture the source after earlier cleanup, the formatter preview,
the applied diff and the staged result. Correlate the path and candidate
with successful checks and the review input. Repeat formatting to verify
idempotence. Keep an excluded path as a negative control. Record missing
capability, exclusion, failure, clean preview and applied change separately.
Only a verified write with a nonempty formatting delta demonstrates adoption.

If the real configuration excludes all intended sources or conflicts with
the supported engine or structural policy, identify the responsible setting.
Route project changes to the CNCF owner and bridge changes to sm-workflow.
Retest through ordinary Advance with the adopted settings. Keep the positive
acceptance item open until that path succeeds.

## Scala 3 structural boundaries

Follow the [shared rule](../../../../RULE.md) and
[structural lint plan](../../../spec/scala-lint-profiles.md#structural-layout-braces-outside-expression-leaves).
Use braces for declaration bodies, structural DSL blocks, evolving methods
and nested control flow. A short final computation such as a simple if or
closed match may use indentation. Existing braces on such expressions are
also valid. Decide by role and nesting rather than line count.

Avoid blanket brace removal and global indentation bans. Check the effective
configuration after project overrides and flag conflicts before applying a
rewrite. Use Scalafmt for layout and qualify the planned NoStructuralIndentation
check against parsed structure and original tokens. Verify that formatting
preserves scope and that a misplaced branch is caught by behavioral tests.

## Measure the effect

Count distinct eligible failures, tool launches, offered actions, applied
edits and successful recompilations separately. Report automatic resolution
before AI over eligible failures and compare actual AI calls with matched
baseline runs. For remaining cases vary only the advisory section and count
repeated mistakes, accepted repairs, all-round tokens and elapsed time.
For formatting compare review time, style findings, unrelated churn and
missed behavioral defects. Report real work separately from fixture runs.
