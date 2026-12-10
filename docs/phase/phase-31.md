# Phase 31: Generated AI Structured Output Contracts

Status: planned; execution not started
Planned: 2026-12-05 (Asia/Tokyo)
Schedule — provisionally after [Phase 23](phase-23.md) and before
[Phase 25.6](phase-25.6.md), after the March 10 demo. See the
[roadmap](README.md#adopted-development-priority--2026-11-24).
Checklist: [Phase 31 acceptance](phase-31-checklist.md)
Design handoff — [Cozy Phase 95 multi-provider structured outputs](https://github.com/asami/sm-workflow/blob/c9a6ef77d12701a55ec867da6808ae116d8c3155/docs/journal/2026/12/2026-12-09-cozy-multi-provider-structured-outputs.md).

Producer dependency — Cozy Phase 95, Generate target schemas from CML.
Phase 31 may inventory its contracts before delivery. Adoption and qualification
use the generator artifact verified by Cozy Phase 95.

## Goal

Use one CML definition and Cozy's general-purpose normalized schema model
for each response value. Generate the Scala type, standard JSON Schema,
OpenAI API schema and Claude Code CLI schema from that model. Prompt
construction, provider-result conversion and formal Workflow admission
consume the same contract for the issued request.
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
generator to produce the typed value objects, wire codecs and JSON Schemas.
Consume the generated contract manifest and transformation report alongside
the schemas. Use the manifest to identify the contract version, schema
digest, generator and capability profile, codec version and deferred
validators. Record the delivered revision, artifact, generation command and
fixture evidence.
Consume the selected outputs from the common model. Keep each route's schema
mapping at the generation boundary and its request envelope in its execution
adapter. Preserve the generator's field order when handing the schema to an
execution adapter. The model defaults to CML declaration order.
Reproduce the Scala value type and all three schema selections in the
sm-workflow checkout. Select the AI response schema by the issued result
variant and the effective execution route.

- **Standard JSON Schema** describes the CML value for provider-independent
  validation.
- **OpenAI API** uses the generated Structured Outputs strict schema through
  Textus AI. The Responses API request carries the generated object in
  `text.format.schema`, with `type: "json_schema"`, a format name and
  `strict: true` in the enclosing format.
- **Claude Code CLI** uses the generated Claude-compatible schema whenever
  that route is selected for a typed result. Pass it as `--json-schema` and
  read `structured_output` from the CLI JSON response. This applies to
  reviews, repair proposals and bug-fix completion reports. Reuse the
  generated standard schema body when it meets the CLI contract. Resolve a
  CLI-specific capability profile against the installed CLI version and
  effective model. The Claude Messages API has its own capability profile.

Keep field presence, nullability and multiplicity distinct in CML. Record
stable Powertype identities and unique variant tags. An optional non-null
field may use `null` as the OpenAI wire representation of omission, while
the Claude Code profile may permit omission. Where the domain distinguishes
absent, present-null and present-value, use a lossless mapping or report the
unsupported shape during preparation. A present empty collection retains its
meaning. For example, an empty findings list asserts that review found
nothing to report when the issued review contract requires that list.

Classify generated mappings as native, transformed, deferred or unsupported.
Require a standard-schema or semantic validator for any deferred constraint.
Report unsupported shapes for the selected route before dispatch. Qualify
initially supported scalar and collection fields, optional and nullable
values, Powertypes and tagged variants. Exercise explicit diagnostics for
dynamic maps and unsupported recursive definitions.

### P31-02 — Use the issued request's contract at all three boundaries

Resolve the response contract from the actual issued work kind, result
variant, request-specific criteria and referenced evidence. Use that contract
to construct the prompt and select the generated schema. Bind the contract
version and schema digest to the issued work and candidate in retained
execution evidence. Keep provider-independent business checks such as
candidate, issue scope and review independence at their existing Workflow
owner.

Validate the provider's termination and envelope, then the extracted
payload against the selected wire schema. Normalize through the generated
codec, validate against the standard schema, then run typed decoding and
ordinary semantic admission. Read object members by name. Separate
provider refusal, incomplete or truncated output, and execution failure
from valid domain verdicts such as a rejected review. An evidence request
or repair proposal proceeds through its existing authorization before any
retrieval or write.

When an issued review has zero applicable criteria, omission and an explicit
empty acceptance report have the same meaning. The review still evaluates
the assigned diff or unresolved issues. When criteria apply, require every
required observation and reject unknown, inapplicable and duplicate entries.
Preserve findings, unresolved issues and original provider receipts in
retained work. Use the same semantic contract for OpenAI API, Claude Code
and Codex results through their respective transport formats. For an
agent-led bug fix, the CLI schema describes the completion report.
sm-workflow inspects the actual diff and owns revalidation and admission.

### P31-03 — Qualify the migration

Replay the Phase 18 zero-criteria case through prompt construction, typed
conversion, retained readback and formal admission. Verify both report
representations, a required-criteria case, malformed or incomplete reports
and the independent disposition of an existing finding. Cover repair
proposal scope and both initial and follow-up review responses.

Add a contract regression that changes a CML response field or variant and
detects divergence in generated values, schemas, codecs or their consumers.
Round-trip the same domain fixtures through each qualified wire format.
Exercise the ordinary packaged CLI with controlled OpenAI and Claude Code
results and the Codex result path. Record work-kind and route coverage,
unsupported contracts and any compatibility boundary for retained historical
responses. Record any live provider compatibility or cost measurements
separately from the offline results. Keep historical records literal and
reuse usable saved responses without redispatch.
