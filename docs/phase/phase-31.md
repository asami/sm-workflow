# Phase 31: Generated AI Structured Output Contracts

Status: planned; execution not started
Planned: 2026-12-05 (Asia/Tokyo)
Scheduled: after the March 10 demo; execution slot to be assigned in the [roadmap](README.md#adopted-development-priority--2026-11-24)
Checklist: [Phase 31 acceptance](phase-31-checklist.md)

Producer dependency: Cozy Phase 95, Generate AI Response Schemas from CML Values.
Phase 31 may inventory its contracts before delivery. Adoption and qualification
use the generator artifact verified by Cozy Phase 95.

## Goal

Use one CML definition for each AI response value object and its standard JSON Schema and separate
AI response schemas. Prompt construction, provider-result conversion and
formal Workflow admission consume the same contract for the issued request.
Keep the typed business verdict and its evidence bound to the original work,
candidate and independent execution.

The March 10 demo takes priority. Phase 18 closes through the bounded
acceptance-report compatibility fix and its existing independent review.
Phase 31 owns the schema migration and broader regression coverage.

## Delivery

### P31-01 — Inventory contracts and generate the schema

Inventory the response contracts used by AI work through the common dispatch
entry point. Record the owning Workflow, typed result, model routes, response
variants and rules that currently live in prompts, schemas, conversion or
formal admission. Start with ReviewStep, ReviewPhase and repair proposals.
Include review verdicts, evidence requests and follow-up results.

Define the sm-workflow response shapes in CML and use the Cozy Phase 95
generator to produce the typed value objects and their JSON Schemas. Record
the delivered revision, artifact, generation command and fixture evidence.
Reproduce the Scala value type, standard JSON Schema and target-specific AI schema in the sm-workflow checkout. Use the standard schema to verify the domain representation. Select the generated AI schema for the issued response variant and supported target, load it, and pass
it directly as the response schema to Textus AI. For OpenAI, this artifact is a formal JSON Schema in the Structured Outputs strict subset. Verify that the Responses API request carries the generated object in `text.format.schema`, with `type: "json_schema"`, a format name and `strict: true` in the enclosing format. Keep presence,
multiplicity, enumerations and shape variants in that source. Qualify the
provider-specific projection against supported structured-output dialects
and report unsupported shapes at preparation. Keep JSON serialization and
provider-specific null handling at the I/O boundary.

### P31-02 — Use the issued request's contract at all three boundaries

Resolve the response contract from the actual issued work kind, result
variant, request-specific criteria and referenced evidence. Use that contract
to construct the prompt and schema, decode the returned Record into the typed
response, and check it at formal admission. Keep provider-independent
business checks such as candidate, issue scope and review independence at
their existing Workflow owner.

When an issued review has zero applicable criteria, omission and an explicit
empty acceptance report have the same meaning. The review still evaluates
the assigned diff or unresolved issues. When criteria apply, require every
required observation and reject unknown, inapplicable and duplicate entries.
Preserve findings, unresolved issues and original provider receipts in
retained work. Use the same semantic contract for API and Codex results while
keeping their existing transport formats and route selection.

### P31-03 — Qualify the migration

Replay the Phase 18 zero-criteria case through prompt construction, typed
conversion, retained readback and formal admission. Verify both report
representations, a required-criteria case, malformed or incomplete reports
and the independent disposition of an existing finding. Cover repair
proposal scope and both initial and follow-up review responses.

Add a contract regression that changes a CML response field or variant and
detects divergence in generated values, schemas or their consumers. Exercise
the ordinary packaged CLI with controlled provider results and the Codex
result path. Record work-kind and route coverage, unsupported contracts and
any compatibility boundary for retained historical responses. Keep historical
records literal and reuse usable saved responses without redispatch.
