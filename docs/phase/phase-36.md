# Phase 36: Reliable Local and Free AI for Review and Repair

Status: closed on 2026-12-29 at `bd92a1b0`. 48 of the 64 required conditions are met.
Plan revision 2 made the other 16 optional, with the agreement of the user. They stay recorded as
unmet and continue in [Phase 25.6](phase-25.6.md) (11) and [Phase 22](phase-22.md) (5).
The whole-Phase check passed (3,891 tests, 0 failures) and the independent review accepted the result.
Planned: 2026-12-14 (Asia/Tokyo). Scope revised and merged with [Phase 35](phase-35.md): 2026-12-25
Schedule: [Phase 37](phase-37.md) → Phase 36 → [Phase 23](phase-23.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24)
Checklist: [Phase 36 acceptance](phase-36-checklist.md)
Rationale: [Evidence that fits](../journal/2026/12/2026-12-25-bounded-review-evidence.md) and
[Phase 34 cases and implementation choices](../journal/2026/12/2026-12-13-review-repair-routing.md)

## Goal

Make the local LLM and the verified free OpenAI allowance carry the reviews
and repairs that suit their specifications, through to an adopted result.
Neither route produced adopted work when this Phase was planned. The [suitable work](#suitable-work)
defines the scope and [Closure](#closure--suitable-work-is-adopted) the condition.
Adoption rates are recorded for later tuning and are not closure conditions.

The central design aim is to bring as wide a range of work as possible within
the limits. Use four means in this order: select evidence, send a small first
input and supply the rest on request, split, and raise the free-route limit.

First prepare inputs that these routes can receive: evidence for
independent review, repair after a failed test and repair after a compiler
error, selected for each acceptance condition or diagnostic. Then route,
split and admit work based on that evidence and measure it through
acceptance. Evidence selection can only be shown to work through this use,
so both parts belong to one Phase.

Reuse the [P17-07 controller and P17-11–13 repair path](phase-17.md),
[Phase 34 tool results](phase-34.md), [Phase 30](phase-30.md) packaging and
[Phase 32](phase-32.md) routing. Enrich only unresolved causes after eligible
deterministic fixes. Keep repair windows, validation and independent
acceptance in the existing workflow. Keep Claude Code available when an
earlier route cannot carry the evidence.

The Phase covers reviews and repairs carried out within the same chat, with
GoalPhase as the main workload. For work delegated to another chat it only
identifies and classifies why a reference was unavailable. Resolving those
references and qualifying delegated work belong to [Phase 38](phase-38.md#p38-06--qualify-free-and-local-routes-for-delegated-work).

## Suitable work

Work suits a route when its complete final input fits the route's limit with
the evidence required by P36-03. Measure after selection and, if needed, a
P36-09 split. The input includes instructions, contract and follow-up context.

| Work | Local LLM: at most 100,000 bytes | Verified free OpenAI: at most the configured limit, initially 512 KiB |
| --- | --- | --- |
| Review | A group of conditions with its hunks, declarations, callers and test results | A Step review, or a group or integration review too large for local |
| Repair after a failed test | One failed test or a shared cause, with the test body and methods under test | A cause spanning more methods or files than local can hold |
| Repair after a compiler error | One cause that deterministic tools left unresolved, with its types and signatures | A cause whose definitions and affected uses exceed the local limit |

Try the local route first when both fit, then the free route. A split review
needs its integration review before it yields a verdict.

The local model is `gpt-oss:20b` with a 131,072-token context, and
textus-ai-core rejects a local limit above 100,000 bytes. The free-route limit
is a provisional [tuning item](#free-route-input-limit). Check tokens as well
as bytes because the ratio varies.

The following work is outside the scope. Record its count and reason and use
the existing next route:

- Work that still exceeds the free-route limit after selection and splitting, or needs
  complete files beyond that limit.
- Work whose required evidence or impact cannot be bounded.
- Work that requires a specific actor, strategic design, and work delegated
  to another chat.

Size before selection is no reason to exclude work. An exhausted allowance
or an unavailable provider is recorded separately and leaves the work suitable.

### Free-route input limit

Make the limit a configuration value that applies to preparation, dispatch,
follow-up and splitting alike. Today 524,288 is a constant in several places
and the existing setting can only lower it. Start at 512 KiB. Raise it in the
steps below when records show work that selection and splitting serve poorly.

The estimate covers the 78 reviews and 28 repairs stopped by size from
December 18 to 25. "Selected" approximates selection by the diff with 40
surrounding lines plus 30,000 bytes for other material. Measure actual
selection at checkpoint 1.

| Limit | Reviews: current form | Reviews: selected | Repairs: current form | Repairs: selected | Approximate input tokens |
| --- | --- | --- | --- | --- | --- |
| 512 KiB | 0 | 59 | 0 | 21 | 150,000 |
| 768 KiB | 8 | 66 | 1 | 25 | 225,000 |
| 1 MiB | 19 | 66 | 3 | 25 | 300,000 |
| 1.5 MiB | 43 | 66 | 15 | 25 | 450,000 |
| 2 MiB | 46 | 71 | 19 | 25 | 600,000 |
| 3 MiB | 72 | 71 | 28 | 25 | 900,000 |

Token figures assume 3.5 bytes per token and need measurement. After selection
768 KiB is the most useful next step. The following bound any increase:

- **Library.** textus-ai-core refuses a prompt above 1,000,000 characters.
  A higher limit needs a change through its owner.
- **Model.** `gpt-5.6-terra` accepts 1,050,000 tokens including output. Input
  above 272,000 tokens has a higher price when it is not covered by the
  allowance. Treat about 900 KiB as the first review point.
- **Allowance.** Terra draws on the group of 10,000,000 tokens per day. One
  request with one follow-up counts the first input twice. At 22 requests a
  day that is about 6.6 million tokens at 512 KiB and 9.9 million at 768 KiB,
  so the average input must stay well below the limit. A request that crosses
  the daily total is billed in full. Check the remaining allowance first.
- **Time and quality.** The free route has a 60-second limit and took 43
  seconds for one input of about 110 KB. Set the deadline with the limit.
  Compare missed defects and false findings on the same cases at each step.

For every request record the configured limit, selection version, input bytes
and tokens per round, follow-up use, elapsed time, allowance used, outcome and
reason. Change one item at a time and replay the same cases, so that two
settings can be compared.

## Delivery order and checkpoints

1. **Evidence, P36-01 to P36-06.** Define the shared form in P36-06, limited
   to what the first two kinds of work need, and exercise it with one
   synthetic non-Scala adapter. Run P36-01 → P36-02 → P36-03 for reviews and
   then for one failed test. Continue with one compiler error through
   P36-04 and extend it to the remaining diagnostic families. P36-05 is
   **checkpoint 1**: a replay without sending shows whether inputs fit.
2. **Use, P36-07 to P36-10.** Route, split, admit and recover the work.
   Before P36-10, do the four pieces of added work: the
   [BSP connection for Metals](#added-work-before-p36-10--a-working-bsp-connection-for-metals),
   the [order of compile repairs](#added-work-before-p36-10--order-of-compile-repairs),
   the [settings of the source tools](#added-work-before-p36-10--settings-of-the-source-tools) and
   [braces instead of indentation](#added-work-before-p36-10--braces-instead-of-indentation).
   **Checkpoint 2** ends P36-10: each route has its first adopted result on
   the installed build.
3. **Qualification, P36-11.** Obtain an adopted result for each kind of
   suitable work on each route and close.

Start the evidence work on reviews as early as possible. Checkpoint 1 for
reviews and failed tests does not wait for the compiler families. A missed
checkpoint returns to the responsible Step with the observed cause.

| Former Step | Step in this Phase |
| --- | --- |
| P35-01 to P35-05 | P36-07 to P36-11, in the same order |

### P36-01 — Baselines and failure locations

**Review and test failures.** Freeze the 78 reviews and 27 repairs stopped
by size between December 18 and 25. Retain the candidate, base, owned paths,
conditions and check receipts of each case before Git prunes unreferenced
trees. Record a case whose inputs are already gone as unavailable. For each
case measure the bytes used by the diff, changed files, unchanged owned
files, contract and check output.

Resolve a failed test to its suite, test name, source file and failing
assertion. Prefer structured test reports. When output names only a file,
match it to one owned path and report an ambiguous match. Confirm why the 26
recorded test failures fell back to complete files before changing the
resolver.

**Compiler errors through BSP.** Freeze representative failures from the installed Phase 17 path, including
the candidate, failed Compile or TestCompile, target, diagnostic and outcome.
Reuse the Phase 34 target and sbt receipt through the CNCF typed operations.
Separate target discovery from diagnostic delivery. Compare BSP diagnostics
and compile verdicts with sbt in qualification. Avoid a second compilation
solely to populate context during ordinary repair.

Check whether the existing bridge supplies diagnostic events before adding
an adapter such as bsp4j. Qualify asynchronous completion, diagnostic reset,
timeout, target isolation and checkout changes. Keep the sbt verdict and
original diagnostic on missing or conflicting evidence. Record discrepancies.

### P36-02 — Evidence acquisition

**Review.** For each acceptance condition collect the changed hunks with
their complete enclosing declarations, definitions and signatures they use,
callers of changed contracts, the applicable contract text and the related
test results. Represent unchanged owned files by path, blob and declaration
list. Mark callers found only by name matching as unconfirmed.

**Failed test.** Collect the assertion, expected and actual values, the test
body with the fixtures it uses, the methods under test, the relevant part
of the diff and earlier failed fixes. Keep complete logs by reference.

**Compiler error.** Reuse current Metals actions and existing evidence before querying tools.
For each unresolved cause, request only missing facts supported by the
selected language adapter. Stop when sufficient evidence is available or
the configured query count or time limit is reached. Reuse matching
evidence within a candidate. Skip enrichment when disabled or when the
retained diagnostic and source already answer the repair question.

| Failure | Evidence to request first |
| --- | --- |
| Type mismatch | Expected and actual types at the expression |
| Missing member | Receiver type and relevant member signatures |
| Unresolved symbol | Enclosing scope, imports, definitions and proposed actions |
| Overload | Argument types and candidate signatures |
| Implicit or given resolution | Required type, available scope and reported candidates |

Use Metals hover, definition and signature help where supported. Evaluate
Presentation Compiler or SemanticDB only for demonstrated gaps. Resolve
SemanticDB from actual compiler settings and qualify Scala 2.12 and Scala 3
separately. Preserve compiler facts, tool suggestions, inferences and gaps
as distinct evidence, including when compilation failed.

### P36-03 — Evidence contract and sufficiency

Give every input a manifest of supplied and omitted material. Each item has
a stable ID, path, blob, range and the condition or diagnostic it serves.

Judge sufficiency per condition or diagnostic. A decision may rest on
excerpts when the evidence required by P36-02 is present, every dependency
is resolved or listed as a gap, and no gap affects that condition. An
omitted line alone does not make the input incomplete. Require complete
files when the condition concerns the whole file, such as initialization
order or a file-wide invariant, when the source cannot be parsed, or when
impact cannot be bounded. Record the reason. Missing evidence produces a
request or a gap and never an accepting verdict.

When an input exceeds its limit, reduce it in this order and measure again
after each step:

1. Duplicate text and repeated log lines.
2. Unchanged owned files beyond their declaration list.
3. Added facts that no condition or diagnostic refers to.
4. Context around a hunk beyond its enclosing declaration.

Keep hunks, assertions, diagnostics, conditions and contract text. If the
input is still too large, hand it to the P36-09 split with its measured
size. Added facts must not push an input that fit over its limit.

Finalize the language-neutral codec with a diagnostic, source URI and
encoded range, severity, optional code, message, related locations and
bounded supporting facts. Include provenance and freshness per fact.
Bind reuse to workspace, candidate, target and source set, source content,
compiler options, classpath and tool versions. Invalidate affected evidence
on change. Read older records with absent enrichment through the baseline path.

Use [Phase 30](phase-30.md) to deduplicate by cause and render excerpts
and exact signatures. Keep full tool output behind authorized references.
Measure the final UTF-8 input per round, including carried context and
instructions. Apply 100,000 bytes locally and the configured free-route limit
for OpenAI. Check input tokens and output allowance separately.

**First input and follow-up.** Send what every decision needs first: hunks
with their declarations, failures, conditions and contract text. List the
rest in the manifest with an ID, a one-line description and its size: callers,
related definitions, further tests and unchanged declarations. The AI
requests by ID. Unowned files may be listed as read-only evidence. Reserve room
for the reply to a follow-up, initially 25,000 bytes locally and one quarter
of the limit on the free route, and record the values for tuning.
Honor disclosure scope. Reuse Phase 31 generation where available.

### P36-04 — Repair workflow integration

Supply review and failed-test evidence through the existing review and
repair preparation. For compiler errors, use one optional enrichment hook for GoalPhase, GoalTask, DelegateTask,
RepositorySync and Standalone Fix (test and review). Capture the effective
properties and trace each evidence decision to its cause and attempt.
Use the existing local/API/CLI route order and applicable Phase 25.5
strategies. Build a self-contained first request. Fall back to ordinary
repair with the original diagnostic and explicit gaps when collection fails.
Reconcile uncertain execution or edits before continuing.

Apply only candidate-bound edits. Return each edit to Phase 34 formatting,
recompilation, required tests and independent review. Reuse the P17-15
CNCF cases in the checklist. Use recorded failures for replay and a real
multi-module worktree for the positive path. Exercise each caller's entry
without repeating the full tool and model matrix for every workflow.

### P36-05 — Checkpoint 1: size and evidence quality

**Size.** Replay the frozen review and test-failure cases without sending
them. Report the size before and after selection, the share within the local
and OpenAI limits, and the reason for each case that still does not fit.
Classify each case as suitable for local, suitable for the free route, a
candidate for splitting, or outside the scope with its reason. Report how far each means
widens the scope: selection, follow-up, splitting and each limit step. The checkpoint
passes when real stopped reviews and failed-test repairs fit each route with
sufficient evidence and every remaining case has a specific reason. Use
independent adjudication on a sample to check that known findings remain
detectable from the selected evidence.

**Compiler enrichment.** Pair the same unresolved causes with and without enrichment. Hold candidate,
model, effort, route, tool versions, prompt instructions, budgets and checks
constant. Use fresh contexts and equivalent starting worktrees. Compare local
and OpenAI runs separately. Keep controlled transport tests separate from
measured model outcomes.

Count first-request acceptance only when the first proposal meets all
required checks and review without further inference. Report eventual
acceptance, escalation, failed collection, attempts, total tokens, retrieval
latency, elapsed time and cost across all rounds, retries and revalidation.
Include failed cases in the denominator and in total cost. Record unavailable
usage explicitly. Report zero acceptances without dividing by zero.

Record a per-route, per-cause recommendation for P36-08. Prefer enrichment
where first-request acceptance improves or equivalent quality costs less.
Retain the baseline for regressions or inconclusive samples. Supply measured
limitations to Phase 28.3 and remaining Phase 25.5/25.6 work.

**Result of December 28, 2026.** The [replay with real inputs](../spec/bounded-ai-evidence.md#replay-with-real-inputs)
sent nothing. The free route takes 41 of 76 stopped Step reviews and 16 of 17
repairs with failed tests. All 11 failed compilations fit the local model. No review and no failed
test fits the local model, because the strategy and the plan of the whole Phase
are part of every request. The checkpoint is therefore passed for the free route
and open for the local route. P36-08 reduces the contract, P36-09 splits, and
Checkpoint 2 replays the cases again. A limit of 768 KiB would take 61 of the
reviews. 512 KiB without the reserve for a follow-up would take 60.

### P36-06 — Shared evidence form

Define the form before P36-01. Name five provider roles: BuildProvider for
build and test, DiagnosticProvider for compiler, lint, static and runtime
diagnostics, SemanticProvider for types and symbols, CodeActionProvider for
proposed edits and RewriteProvider for deterministic changes. Reuse the
runtime's execution and validation operations. Expose capabilities
independently of LSP or BSP. Preserve language-tagged types, source
positions, workspace identity and optional native extensions. Model
unsupported, unknown, partial and stale results explicitly.

Implement Scala only. One synthetic non-Scala adapter shows that the form
carries no Scala assumption.

### P36-07 — Reconstruct the Phase 34 baseline

Join preparation, route decisions, launches, follow-ups, validation and
admission by request, candidate and attempt. Use the completed Phase 34 cohort in the journal.
Reconcile 25 review and 29 repair WorkOrders with provider events, including
reissues and missing events. Recover the 14 review-finding repair exclusions
from the actual WorkOrders. Compare the separate CNCF DelegateTask cohort
against Phase 17 X6/X7 reference resolution. Preserve evidence gaps.

Add the [December 12–18 Mini cohort](../journal/2026/12/2026-12-13-review-repair-routing.md#mini-follow-up-2026-12-18).
Count distinct opportunities separately from attempts and event rows. Compare
the last observed event with retained WorkOrders and settlements to detect
missing telemetry. Preserve the first actionable cause across fallback.

Add the December 18–25 cohort frozen in P36-01:
78 reviews and 27 repairs stopped by size, and 22 repairs that were sent
without an adopted result. This cohort is the baseline for later comparison.

The results are in [Joined records](../spec/bounded-ai-evidence.md#joined-records).
P36-08 receives three points from them:

1. Keep the reason "no finite candidate scope" in the log, and split an absent
   scope from one that is too large.
2. Name the failed stage of a reference of delegated work, and add the missing
   case of a repair with an unavailable reference.
3. Keep the reason of a refused proposal in the log.

### P36-08 — Separate route eligibility from payload construction

Build a shared description of the work and its required evidence. Evaluate
local, verified daily, Claude and Codex in order under their own constraints.
Replay the 21 oversized reviews and 14 repair scope exclusions.
Distinguish absent scope from a complete scope exceeding a renderer limit. Allow Claude evaluation even when a complete
OpenAI payload cannot be built. Record CLI eligibility before any shared
size exit. Preserve independence, scope checks and pending follow-up ownership.

Classify each DelegateTask reference failure as absent, unreadable, stale or
out of scope and hand the result to Phase 38. Identify which implementation
and delivery decisions require a specific actor. Keep that authority with
its owner.

Give Claude Code its own input limit and deadline. Its adapter currently
repeats the 524,288-byte API limit and stops after 180 seconds, so it cannot
take work refused by the API route for size. Compare two forms on the same
oversized cases: a larger inline input, and read-only access restricted to
the pinned candidate files named in the manifest. Select one from measured
completion, time and usage, and record the tested limits. If neither
completes a real case, remove size as a reason to route to Claude.

Qualify Claude Code CLI for bounded repairs as well as oversized reviews,
including the case where a repair recipe is unavailable. Apply the active
profile and distinguish daily, monthly and prepaid eligibility and spending.

Keep route order, input limit, deadline, follow-up support and billing class
as properties of each route. Confirm by inspection or a fixture that a
further route can be added without changing evidence selection or admission.
A possible Claude API allowance is a [future consideration of Phase 27](phase-27.md#future-consideration--claude-api-free-allowance-2026-12-25).

### P36-09 — Split, admit and recover bounded work

Select evidence by acceptance condition or diagnostic. Deduplicate, split
independent questions and reconcile coverage. Recover missing context from
the same candidate within each route's byte, token and attempt budgets.

Admit a verdict on excerpts when it meets the P36-03 sufficiency contract
for every condition. Replace the check that requires a single follow-up to
fill all omitted lines. Verify each cited evidence ID against the manifest.

**Follow-up.** Both routes accept one evidence request today, with these limits:

| | Review | Repair |
| --- | --- | --- |
| Request | One contiguous range of one owned file up to 500 lines, or one check capture | Up to 10 ranges of owned files, 200 lines each and 500 in total |
| Local | The first input is sent again with the addition | Same |
| Free OpenAI | The provider keeps the first input, which counts again as input tokens | Same |

Extend the request as follows:

- Accept several manifest IDs in one request, bounded by the reserved bytes
  instead of line counts. Use the same form for reviews and repairs.
- Correct a malformed request once without adding evidence. State the invalid
  item and the valid IDs. This does not use up the evidence request.
- Give each route its own evidence request. A local request that cannot be
  used passes the work to the free route, which may then ask for itself.
- When the request names evidence outside the manifest, supply it if the
  P36-02 collectors can resolve it from the same candidate. Otherwise record
  the gap and continue with the next route.

Keep one evidence round at first. A second round counts the first input a
third time, while a larger first request costs only the added evidence.
Record requests that remain incomplete after a valid first round. Enable a
second round on the free route as a tuning item if those records show that it
would complete work at less cost than a split or a Codex fallback.

Split only when the reduced input still exceeds the limit of an eligible
route. Define all four parts of a split before enabling it:

- **Grouping.** Group conditions with the hunks and declarations they need.
  Keep changes that interact in one group. Allow as many groups as the
  budget permits instead of the fixed two.
- **Diff.** Give each group its own hunks and a list of the other changed
  paths with their declarations. Every group must be smaller than the
  original. Every hunk belongs to at least one group.
- **Integration.** Finish with one bounded review of the group results,
  the interactions between groups and any gaps. Only this step can produce
  the verdict. A missing or contradictory group blocks acceptance.
- **Budget.** Set the total input and output tokens across groups, integration
  and follow-ups before the first send. If the estimate exceeds the budget or
  the remaining daily allowance, use the next eligible route.

Set the local deadline from measured time by input size. The packaged
30-second limit is `routeTimeoutMillis` in textus-ai-core. Change it through
that repository's owner and qualify the delivered version here. Compare
completions, total time and fallback delay before and after.

Replay the four incomplete Ollama repairs with P36-02 evidence. Trace
which required fact was absent, trimmed or unavailable on follow-up. Test
whether a compact first package or one targeted supplement resolves it.
Verify the applied change against the original failure.

### Added work before P36-10 — A working BSP connection for Metals

Added on December 28, 2026. Metals and Scalafix run before any AI, and the local
model gets the compiler errors that they leave. In the 11 recorded failures
Metals repaired nothing. Ten stopped while the BSP connection was prepared,
and one was refused before the start.

- Repair the connection so that Metals can propose an edit in ordinary work.
  The six latest refusals compare the registered command with `.bsp/sbt.json`.
  That file names a Java version that is no longer installed.
- Say in the refusal which part of the connection differs.
- Run Metals on recorded failures that an added import should repair. Two of the
  11 are clear cases, and a third has two possible types.
- Measure the local model in P36-10 on failures that these tools leave.

This work belongs to no Step of the running Session. Changes in CNCF go to the
owner of CNCF.

### Added work before P36-10 — Order of compile repairs

Added on December 28, 2026 and updated on December 31, 2026 for the cleanup and formatting policy. Each means of repair gets its own compilation, so
its effect is known, and AI gets only the errors that the tools leave.

1. After implementation, run applicable Scalafix syntax cleanup, then Scalafmt
   and compile. Select each tool's inputs independently.
2. On an error, apply the fixed repair rules and compile.
3. Then use Metals and compile.
4. Then use the local model and compile.
5. Then do the same with the free allowance, and after it with Codex.
6. After each repair, run scalafmt on the changed files before the compilation. The
   checks and the review use the formatted source, and no compilation is repeated
   for the formatting. The user chose this on December 29, 2026, in place of one
   run after the last successful compilation.

- Keep a repair that reduces the errors, also when some remain. After any other
  repair, restore the source to its state right before it. This covers AI edits.
- Use Scalafix for cleanup only. For new or changed Scala files, skip the
  probe and process when no effective rule could apply. Run on uncertainty.
  Reconsider inputs after a configuration change or incomplete cleanup.
- A Scalafix rule that needs compiled information runs after a compilation that succeeded.
- A syntax error in one file does not stop Scalafix or scalafmt for this order.

### Added work before P36-10 — Settings of the source tools

Added on December 28, 2026 and updated on December 31, 2026 for the formatting default and file selection.

- sm-workflow has its own scalafmt settings. Merge them with the `.scalafmt.conf` of the
  project and pass the result to the tool as a parameter. The project wins for each item.
  The own settings keep the layout of doc comments.
- Each tool can be switched off in `project.yaml`: `validation.metals.enabled`,
  `validation.scalafix.enabled` and `validation.scalafmt.enabled`. All three
  default to enabled. Explicit `validation.scalafmt.enabled: false` disables
  formatting independently of Scalafix.
- Before compilation after implementation and each edit, format only new or
  changed Scala files in the issued scope since the last successful formatting
  pass. On first use select the implementation delta. Skip unchanged retries,
  include a previously formatted file if edited again, and leave all other
  files untouched. A failed pass does not advance the formatting baseline.
- When a tool is on and does not work, the command ends with an error that names the
  tool and the reason. It is no such error when the tool finds nothing to change, when it
  cannot read a source with a syntax error, or when it is off.

### Added work before P36-10 — Braces instead of indentation

Added on December 28, 2026. Scala source uses braces everywhere, because an accidental
change of indentation can change the meaning of a program.

- Keep the lint rule `NoStructuralIndentation`, which allows indentation in the leaves,
  and switch it off by configuration.
- Compile this repository with `-no-indent`. Five files need a conversion for it.
  In other projects, convert only a file that a feature or a repair changes.
- State the rule in the shared coding rules and in the instructions for repairs.

The added work belongs to no Step of the running Session. It is done on the maintained
main line together with the finished Steps, and P36-10 uses the build of that line.

### P36-10 — Diagnose and recover unusable responses

Distinguish provider completion, conversion, native admission and verified
repair. Trace all six daily review responses through four review WorkOrders.
Reproduce four typed refusals and two missing follow-up evidence cases.
Follow the four daily and three local repair responses through proposal
admission, application and validation. Reconcile ambiguous launch records
before retrying. Preserve the executor of each round in fallback messages.
Correct the failing boundary and retain actionable rejection reasons.

In the December 18–25 cohort, 13 of 22 sent repairs stopped at the evidence
follow-up, and no additional evidence was ever sent. Local requests account for
seven: five named no range and two an invalid one. The log shows no launch of
the free route after any of the seven. Free-route requests account for six:
four were invalid and two could not be supplied. The rejected requests do not
show in the log which rule they broke, so recover that from retained records
or reproduce it. Apply the P36-09 follow-up rules to all 13. Require an ID
whenever the outcome is insufficient-context. Trace
the eight returned proposals that were not adopted to a named check. This
work does not wait for the generated schemas of [Phase 31](phase-31.md).

Reconcile the expanded cohort with Phase 34 by attempt. Track the six
daily repair launches to validation or an explicit stopping point. For each
typed review refusal retain the failing field, expected condition IDs and
actual conversion or readback stage. Reuse valid answers across resume.

**Checkpoint 2.** On the installed build, obtain an adopted result on the
local route and on the verified free route. Replay the frozen size-stopped
cases through splitting and confirm that every suitable case can be sent.

### P36-11 — Qualify ordinary operation

Run suitable work through ordinary Advance until the closure condition is
met. Compare matched runs where available. Demonstrate the oversized-review path to Claude or its removal
under P36-08. Report total cost, time and limitations before independent
review. Report settled usage per admitted task and tokens spent on
unresolved attempts separately, including zero-admission cohorts. Compare
Codex handoffs per eligible opportunity against matched controls. Separate
verified free usage from any authorized credit spend. Hand the results to
[Phase 25.6](phase-25.6.md), which reuses them for P256-10 through P256-13
and carries broader provider qualification.

## Closure — suitable work is adopted

Close when each cell of the [suitable work](#suitable-work) table has worked:
reviews, failed-test repairs and compiler-error repairs, each on the local LLM
and on the verified free route. All of the following apply:

- **Ordinary path.** The work ran on the installed build through ordinary
  Advance, from selection to adoption, without manual payload changes. If
  ordinary work supplies no case for a cell, use a retained real case in a
  disposable worktree and record that substitution. Synthetic cases do not count.
- **Adopted.** A review verdict passed formal admission, including a
  substantiated request for repair. A repair was applied and passed the
  required validation. A result redone by Codex on the same candidate does
  not count. A split review counts after integration, for each route
  whose answer the verdict uses.
- **Known stops removed.** The causes recorded from December 18 to 25 no
  longer stop suitable work: full-file input, the 30-second local deadline,
  invalid or missing evidence ranges, and stops without a recorded reason.
- **Follow-up works.** On the free route, at least one adopted result used
  evidence supplied after the AI requested it.
- **Sound results.** An independent check of the adopted reviews used for
  closure finds no missed known defect. Unauthorized paid use is zero.

There is no required rate, count of days or volume. An answer rejected on its
merits does not block closure when its reason is recorded and the cell has
an adopted result. If a cell cannot work within the model's capability,
report the evidence and ask the user whether to remove it from the scope.

**Decision of December 29, 2026.** Five of the six cells have an adopted result. The user removed
the failed-test repair on the local model from the scope, because about 19 answers gave no usable
repair. The request goes on to the free allowance by itself. The failed-test repairs and the local reviews
all come from one retained case, whose build ran one suite with a fixed random seed. The
[specification](../spec/bounded-ai-evidence.md#ordinary-operation-on-the-installed-command) records
this substitution. The user was told of this case and its changed build before the closure and accepted
them as sufficient. The user also accepted that one large
review of the free route missed four known defects. Both go to [Phase 25.6](phase-25.6.md). The
[checklist](phase-36-checklist.md#evidence-and-open-items-of-p36-11) lists all 16 items that leave this Phase.

**Record for tuning.** For each route and kind of work, record issued,
suitable, sent, adopted and rejected requests, reasons, input size, elapsed
time, timeouts, tokens, follow-ups and Codex fallbacks. The December 18–25 baseline is 0
of 82 reviews and 22 of 70 repairs sent, none adopted, and 8 of 17 local
launches timed out. Tune limits, routing and evidence selection in ordinary
operation after closure. Hand the records to [Phase 25.6](phase-25.6.md).

## Deferred language support

The following work leaves this Phase and has no assigned Phase yet. Select
one before starting it.

| Language | Diagnostic/build | Semantic evidence | Deterministic repair | Test |
| --- | --- | --- | --- | --- |
| TypeScript | tsc, package scripts | TypeScript Compiler API, tsserver, typescript-language-server | ESLint fixes | Vitest or project test runner |
| Python | Pyright/basedpyright or mypy, uv/project commands | Pyright LSP, Python AST for syntax | Ruff fixes | pytest |
| Java | Maven/Gradle, javac diagnostics | Eclipse JDT LS/Core, javac APIs | OpenRewrite | JUnit |

- Contract tests for TypeScript, Python and Java providers. Distinguish
  Python Any and Unknown from confirmed types, and qualify that JDT and
  javac use compatible classpath and build settings.
- Takumi (匠) Toolchain image plans: compatible versions, lifecycle,
  workspace isolation, network and credential boundaries. Keep credentials
  outside images. Require separate evidence before sharing servers.
- Coordination of CAR metadata, distribution and assembly with the deferred
  CNCF Phase 125 multi-language CAR plan.

TypeScript is the next strategic application after Scala. Keep initial
non-Scala work focused on build, test and CAR contract validation.

## Non-goals

Keep sbt, Metals, provider priority and independent acceptance in place.
Delegated work in other chats belongs to Phase 38.
