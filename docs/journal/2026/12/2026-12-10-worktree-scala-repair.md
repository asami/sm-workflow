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

## P34-07 qualification results

The evidence filenames below are relative to
`~/backup/work.d/2026/12/p34-07-qualification-d01cc004` unless another
path is given.

### Matched local-model comparison

Two controlled E007 cases, empty Metals actions and a rejected suggestion,
were each run with and without advisory evidence. Within each case and round
only that evidence and its introductory sentence varied; the candidate tree
was `48eeac1dc378a8beae42d26e89edaa7b01dd5c48`, with the same schema per
pair. All calls used installed Ollama `gpt-oss:20b`, the pinned local target
and mini-full profile with effective think=low. The raw diagnostic does not
report reasoning effort; the fixed profile supplies that setting.

Round 1 replayed the ordinary-route materialized program-repair prompt through
the actual model diagnostic. All four responses were insufficient-context;
three included file entries that their outcome did not authorize as edits.
None were applied, so there were zero repeated failed applied edits. Round 2
used the same narrower compiler-repair request within each pair, with the
owned source and E007; all four returned exactly `42`, one correct candidate
correction per arm. Each arm made two local calls; two setup rejections before
model dispatch are excluded. No model charges were incurred.

| Case | Advisory | Tokens, two calls | Provider time | Command wall time |
| --- | --- | ---: | ---: | ---: |
| Empty | Without | 5,971 | 10,503 ms | 25.73 s |
| Empty | With | 8,265 | 13,224 ms | 28.40 s |
| Rejected | Without | 5,933 | 6,065 ms | 21.43 s |
| Rejected | With | 8,292 | 14,083 ms | 29.33 s |

Totals are 11,904 versus 16,557 tokens, an increase of 4,653 with advisory
evidence. This small sample shows no measured quality improvement or call
reduction. See `comparison-results.json` and `case-provenance.json`.

The four identical `42` replacements were checked using one shared ordinary
post-repair fixture replay with common Scalafmt, typed Compile of staged candidate
`285426fa28f38c2629dc66d3fe5e21b5b951cd39`, and one independent review
admitted by the native workflow. The accepted replay ran from proposal
materialization through admission in 78.172 s, including 11.556 s to review
readiness and 66.616 s for independent review and native admission. The independent
reviewer was `/root/p34_fixture_acceptance`; the native submission reported
`accept` and `accepted=true` for continuation
`68b84a042d43ee53acc3dc32b67b01a6:ordered-review:70`.

Adding that one measured common interval to each arm's separately measured
command wall time gives the following composed times through acceptance.

| Case | Advisory | Composed time |
| --- | --- | ---: |
| Empty | Without | 103.902 s |
| Empty | With | 106.572 s |
| Rejected | Without | 99.602 s |
| Rejected | With | 107.502 s |

The diagnostic commands and shared replay ran separately. These sums combine
the four command measurements with one observed independent admission; each
total is a composed estimate, and independent end-to-end latency distributions
remain unmeasured. See
`timed-acceptance/timed-acceptance-summary.json`,
`timed-acceptance/review-ready.json`, `timed-acceptance/review-work.json`,
`timed-acceptance/review-signed.json`, and
`timed-acceptance/replay-result.json` for the measured stages and actual
review and acceptance receipts. The original `replay-result.json` and
`advance-stderr.log` remain historical review-ready evidence. That earlier
replay took 11,976 ms to review readiness, and its explicitly selected typed
test exited 0 in 72,478 ms including sbt startup. The fixture requires
`SM_WORKFLOW_P34_ADVISORY_REPLAY` pointing to `replay-input.json` and explicit
`GoalPhaseRepairProviderFormattingSpec` selection.

### Real work and installed positive cases

The `ai-opportunities.jsonl` snapshot contained 653 records from canonical
development Session `54ed68a73c952c76ae2b103afbf09289` through P34-06. Seven
concrete Metals/Scalafix compiler candidate event records represented three
distinct `(step, candidate, opportunityId)` opportunities: one P34-02 and
two P34-03. No confirmed automatic application, successful automatic repair,
or avoided provider call was observed for these opportunities. This is not a
denominator for all defects or launches with incomplete telemetry, nor a
general success rate. Installed positive examples below are seeded
qualification and are separate from those unseeded development data.

* Metals applied the E006 ReceiptLabel QuickFix to
  `app/src/main/scala/Subject.scala` and recompiled successfully; see
  `~/backup/work.d/2026/12/p34-02-metals-9a9adb893d0a/qualified/application-evidence.json`.
* Scalafix applied RemoveUnused to the E198 Future import and recompiled
  successfully, with missing and stale metadata controls; see
  `~/backup/work.d/2026/12/p34-03-scalafix-46136a1b6095/qualified/evidence.json`.
  P34-01 BSP evidence is under `p34-01-compiler-evidence-7d74d10637a1`.
* P34-06's ordinary handoff at commit
  `d01cc00403800889915d4a9475e7e2291a728d75` includes a controlled four-route
  by two-tool-history matrix, real fixture formatting and compilation, and
  escalation stopping on success. Its latest focused eight checks passed,
  final Compile/ADMISSION and independent re-review were recorded in
  `repair-final-validation-evidence.json`,
  `qualified-repair-advance-response.json` and `rereview-submit-response.json`
  under the retained `p34-06-initial/inventory-adopted/producer-inventory-adopted`
  host input. These controlled providers are not the Ollama comparison.

### Actual CNCF formatting and review comparison

Installed qualification used CNCF canonical commit
`010cb169ee1784b8797f2c05a53f2bd55406ecc0` and producer JAR SHA-256
`0a56ded2048b5f9a869205db8e37fdd8fe93851438b90dc7db7df8833a72b3a3`.
The effective qualification configuration used Scalafmt 3.8.6 and targeted
filters; the checked-in 3.8.3 configuration remained unchanged. The original
configuration control returned three unavailable; the filter control excluded
three. The positive run applied two files and excluded one; a second run
reported two unchanged and one excluded. Preview, applied and staged evidence
uses tree `901264a8bc83e71585d0131f1626f90d2134f22b`, with typed Compile and
TestCompile both exit 0 and the same tree presented to review. Structural and
grouping readback and the individual effects are retained with
`p34-cncf-qualification-evidence.json`.

One synthetic matched review using the same model and effort reported three
versus one style findings and 3 versus 5 seconds; both detected the same
deliberately planted behavior change. The marker was neither applied nor
executed. After subtracting the one-line behavior marker from each patch, the
review diffs grew from 3 added and 3 deleted style lines to 97 added and 55
deleted style lines, including the identical excluded-file whitespace change.
This single sequential comparison does not establish faster review or a
population effect. See `run-a.patch` and `run-b.patch`.
