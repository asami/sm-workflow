# Phase 36: Semantic Diagnostic Enrichment for Compiler Repair

Status: planned, execution not started
Planned: 2026-12-14 (Asia/Tokyo)
Schedule: provisional, after Phase 35; exact priority to be decided without displacing the March 10 demo.
Checklist: [Phase 36 acceptance](phase-36-checklist.md)

## Goal

Increase verified compiler-repair success through single-request OpenAI API and local LLM inference by supplying compiler-grounded semantic evidence rather than requiring repository exploration. Reduce unnecessary escalation to CLI agents. Reuse Phase 30 packaging, Phase 35 routing, Phase 25.5 repair strategies and Phase 28 deterministic repair.

## Delivery

### P36-01 — BSP diagnostic acquisition
Qualify sbt BSP with bsp4j as a candidate; compare diagnostics and compile results against existing sbt execution. Capture build target, source URI, range, severity, code, message and related information. Handle diagnostic reset, asynchronous completion, timeouts, session isolation and checkout changes. Retain existing compile fallback.

### P36-02 — Semantic evidence acquisition
Use Metals LSP hover, definition, signature help and code actions where supported. Evaluate Presentation Compiler and SemanticDB adapters for information unavailable through LSP. Prioritize type mismatch, missing member, unresolved symbol, overload and implicit/given failures. Collect expected/actual types, receiver type, signatures, relevant definitions, imports and enclosing scope when available. Distinguish compiler facts from inferred or unavailable information; never fabricate candidates. Qualify Scala 2.12 and Scala 3 separately, including failed compilation and stale SemanticDB.

### P36-03 — Repair Context contract
Define provider-independent structured diagnostic enrichment with provenance, source revision/content hash, build target, position encoding, freshness and missing-evidence markers. Include bounded source excerpts and exact signatures. Invalidate on source or classpath changes. Deduplicate and prioritize evidence under Phase 30 route budgets (local 100,000 bytes and API 512 KiB where configured); respect actual token limits and external disclosure policy. Reuse Phase 31 generated contracts where appropriate without making it a prerequisite.

### P36-04 — Repair workflow integration
Share the context across sm-goal-phase, sm-task and standalone FIX. Apply deterministic repair/Scalafix first where applicable, then existing local/API/CLI routing. Use enrichment to construct a self-contained prompt for API repair; permit bounded evidence follow-up and existing escalation when incomplete. Validate edits against the candidate revision and recompile using the existing acceptance contract. Do not treat compiler success alone as proof of business correctness.

### P36-05 — Comparative qualification
Replay identical compiler failures with baseline diagnostic/source context and enriched context under the same model, budgets and acceptance criteria. Record first-pass and eventual accepted repair rates, input/output tokens, retrieval latency, total time, attempts, escalation rate and total cost per accepted repair. Include failed enrichment, stale data, multi-module and large-file cases. Report measured outcomes and limitations; no assumed savings.

## Non-goals

Replacing sbt or Metals, changing provider priority, or weakening independent acceptance. Shared BSP sessions are optional and require concurrency/isolation qualification.
