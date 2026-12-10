# Phase 31 acceptance checklist

Status: planned; all items open.
Plan: [Phase 31](phase-31.md).

- [ ] P31-01 — Receive the qualified Cozy Phase 95 generator revision and
  artifact, invocation and fixtures. Reproduce the Scala type, wire codecs,
  manifest, transformation report and standard, OpenAI and Claude Code
  schema selections before migrating Workflow consumers.
- [ ] P31-01 — Capture a normally constructed review request and compare its
  response schema with Cozy's target-specific AI schema. Verify structural equality
  at the OpenAI Responses API boundary in `text.format.schema`, check the format name, `type: "json_schema"` and `strict: true`, and decode a matching response with the generated type.
- [ ] P31-01 — Verify that the OpenAI and Claude Code request builders carry
  the generated property order, with a non-alphabetical declaration fixture.
- [ ] P31-01 — Select Claude Code and verify that the supplied
  `--json-schema` is the generated schema for the issued result. Decode
  `structured_output` into the shared type. Exercise a review, a repair
  proposal and an agent-led bug-fix completion report. Verify ordinary
  candidate-diff checks and revalidation for the bug fix.
- [ ] P31-01 — Inventory AI response contracts by work kind, response variant,
  owner and route. Cite the CML definitions and the generated value objects and
  schemas for each migrated contract.
- [ ] P31-01 — Exercise schema generation for required and optional fields,
  nullability, collections, Powertypes and tagged variants. Verify that
  deferred constraints remain enforceable and unsupported shapes report
  their cause before sending. Verify reproducible regeneration and refusal
  of a stale generated schema or codec after a CML change.
- [ ] P31-02 — Verify prompt, Record conversion and formal admission derive
  the same response contract from the issued request. Verify the same
  semantic result requirements for OpenAI API, Claude Code and Codex and
  preserve candidate binding, issue scope, independent review and repair
  write safeguards.
- [ ] P31-02 — Round-trip shared domain fixtures through the selected wire
  codecs. Check omission, explicit null and empty collections. Verify that
  the transport envelope, wire schema, normalized standard schema and
  typed admission are each checked at their respective boundary.
- [ ] P31-02 — For zero applicable review criteria, admit omitted and empty
  acceptance reports and preserve an actual independent finding disposition.
  For applicable criteria, require all required observations and reject
  inapplicable, unknown or duplicate entries and an unsupported acceptance.
- [ ] P31-03 — Qualify review verdicts, typed evidence requests, follow-up
  results and scoped repair proposals through ordinary packaged operations.
  Include valid results, refusal, truncation, malformed records, incomplete
  evidence, stale contract digests and results bound to a different request
  or candidate.
- [ ] P31-03 — Read and admit a usable retained same-candidate result without
  sending a new request. Retain the original receipt, evidence and issue
  history. Record coverage and historical compatibility limitations and
  obtain independent review before formal closure.
