# Phase 32: Review prompts by purpose and spot Claude routing

- Status — planned.
- Owner — sm-workflow development.
- Schedule — immediately after [Phase 18](phase-18.md) and before [Phase 33](phase-33.md).

[Acceptance checklist](phase-32-checklist.md) · [Design rationale](../journal/2026/12/2026-12-08-review-prompt-by-purpose.md)

## Goal

Deliver purpose-specific review prompts and the AI opportunity fallback
order before strategic convergence. Reuse the evidence-selection and sizing
mechanisms from [Phase 30](phase-30.md) and the existing typed review contracts.
Use Claude Code Pro as a supplementary route for eligible reviews, compiler
fixes and bug fixes. Codex remains the parent and invokes Claude Code for
one bounded assignment. The parent submits the actual attributed result
through the current workflow. Run this path with the existing CLI and
dispatch facilities independently of Phases 26 and 27.

## P32-01 — Add Step completion and re-review prompts

Select the English instructions from the issued review context. For Step completion,
review the Step conditions, complete relevant methods, diff and check receipts.
For re-review, start with the original finding IDs, repair delta and
revalidation, then check for newly affected conditions and regressions. Give
observations stable references to the candidate and retained evidence. Use the
existing missing-evidence path when the evidence is insufficient.

Use controlled responses to verify the issued conditions, prior findings and
review result are carried through ordinary admission.

## P32-02 — Add Phase completion and merge prompts

For Phase completion, prioritize integrated behavior, Step interactions,
applicable Phase conditions and actual validation. For RepositorySync, follow
the issued triage or detailed mode. Detailed review examines both parent
diffs, their interactions, and the coverage of checks. Preserve unknown input
classification and incomplete review as explicit outcomes.

Verify that the issued review mode selects the applicable prompt and that
the corresponding evidence and result contract reach ordinary admission.

## P32-03 — Include Claude Code in the AI opportunity route order

Use this order in the existing AI opportunity after any applicable
deterministic compiler repair.

1. Local LLM.
2. OpenAI API through its applicable verified free allowance.
3. Claude Code Pro.
4. Codex.

sm-workflow owns eligibility and selection for the same opportunity and
issued WorkOrder. The ordinary caller presents the available routes and the
reason for the effective selection. Measure the required input after
evidence selection and grouping of dependent changes. Evaluate each route
under its own limits and authority, and preserve the required evidence if
no eligible route can accommodate it. A candidate too large for the OpenAI
route can proceed directly to Claude without an OpenAI send.

Bind the approved evidence, result contract and actual execution identity to
the issued candidate. Use the issued work kind to choose how Claude runs.

- **Review** supplies the candidate-bound review evidence and receives a
  typed verdict for ordinary review admission.
- **Localized compiler fix** supplies the original diagnostics, complete
  relevant methods and authorized edit spans. Claude returns a typed repair
  proposal for sm-workflow to apply and validate.
- **Bug fix** hands Claude the issued repair WorkOrder using the same semantic
  task contract as the Codex caller. Carry the reproduction or failing test,
  prior findings, candidate identity and granted work scope. Claude
  investigates and edits within the authorized workspace and returns the
  result through the existing caller contract. sm-workflow checks the actual
  delta against the issued candidate and scope, then owns revalidation,
  result admission and closure.

Advance to the next eligible route when ordinary routing rules establish
that the previous route cannot provide a usable result, such as an input-limit
refusal, unavailable allowance, decline or a terminal timeout that permits
fallback. A blocking configuration error or an unresolved execution follows
its existing error or recovery path. Keep the cause and WorkOrder in history.
Prevent concurrent or repeated Advance from relaunching the same attempt or
admitting multiple verdicts. Under the same opportunity ID, retain
route candidacy, actual selection, observed launch and result admission as
distinct events. Preserve the existing checks, findings, history and repair
counts. [AI opportunity evidence](../spec/deterministic-diagnostic-repair.md)

Qualify the order and the CLI contract with an offline fixture that exercises
fallback and ordinary result admission.

## P32-04 — Add Claude Code ping and prompt diagnostics

Add a pinned `claude-code` target to the installed diagnostic surface. Reuse
the fixed ping and structured-prompt contracts described in
the installed structured AI diagnostics contract.

- **Ping** sends a fixed minimal probe through the configured Claude Code CLI
  and checks for an actual response. Report success, CLI unavailability,
  authentication or usage refusal, timeout, or other execution failure.
- **Prompt diagnostic** accepts a supplied prompt, work kind and output
  schema through `AiRecordDiagnosticService.generateRecord`. Return the
  schema-validated result and observed execution facts, such as model,
  elapsed time and usage when reported. Support test prompts for review,
  compiler fixes and bug fixes through the same Claude route as P32-03.

Both diagnostics pin execution to Claude and return its actual outcome.
They run outside a development Session and perform no candidate writes.
Qualify both entry points with offline CLI fixtures. Use the prompt
diagnostic for live comparisons and tuning after closure.

The SmWorkflow diagnostic operation accepts target `claude-code`. Supply the
ordinary `workKind`, `prompt`, and `schema` fields; for the fixed connectivity
probe use only `{"target":"claude-code","workKind":"ping"}`.
The host must register the fixed no-tools Claude process capability. A pinned
attempt does not consult provider routing or start a development Session.
The Phase 33 handoff includes the selected work kind, response and actual
attempt outcome; it does not imply permission for a live provider call.

## Handoff to Phase 33

Deliver the work-kind prompts, route eligibility, diagnostics and attempt
evidence to Phase 33. It adds design guidance and selects capable executors
within the permitted routes. Keep operational tuning outside the handoff.

## Later Phase 23 integration

Deliver prompt selection, the qualified AI opportunity choice, and the two
Claude diagnostics before strategic convergence. Phase 23 governs its own
[Astra-required divergence recovery](phase-23.md#bounded-divergence-recovery-p23-05).

## Operational tuning after closure

Use actual review, compiler-fix and bug-fix cases to tune the input-size
decisions for routing to Claude. Record the required input size
after evidence selection, route limits, actual launches, accepted outcome,
retries and elapsed time. Compare OpenAI and Claude Pro on difficult cases
when both routes are available. Verify the selected account and billing
route before a live Claude probe. Include Astra for strategic cases when
available under its authorized route.

Tune review prompts using comparable candidates, evidence and result
contracts. Keep model and effort fixed when comparing prompt variants.
Measure missed material findings, false findings, first-result admission,
elapsed time and total observed usage across all rounds. Adjust thresholds
using these observations after Phase 32 closes.
