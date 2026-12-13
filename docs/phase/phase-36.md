# Phase 36: Semantic Diagnostic Enrichment for Compiler Repair

Status: planned, execution not started
Planned: 2026-12-14 (Asia/Tokyo)
Schedule: immediately after [Phase 17](phase-17.md) and before [Phase 35](phase-35.md) and [Phase 28.3](phase-28.3.md); the March 10 demo retains priority.
Checklist: [Phase 36 acceptance](phase-36-checklist.md)

## Goal

Increase verified compiler-repair success through single-request OpenAI API and local LLM inference by supplying compiler-grounded semantic evidence rather than requiring repository exploration. Reduce unnecessary escalation to CLI agents. Reuse existing Phase 30 packaging, existing routing, Phase 25.5 repair strategies and Phase 28 deterministic repair where available. Phase 35 is downstream, not a prerequisite. Establish and measure semantic evidence acquisition before subsequent routing, repair and context optimization; provide evidence to Phase 35, Phase 28.3 and remaining Phase 25.5/25.6 work.

Scala is the first production implementation. Keep the Repair Context and language support interfaces language-neutral so the same repair workflow can be reused by Takumi (匠) for TypeScript, Python and Java.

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

### P36-06 — Multi-language support architecture and Toolchain integration

Define a capability-aware Language Support SPI with independent responsibilities:
- BuildProvider: build, compile/type-check and test execution.
- DiagnosticProvider: normalized diagnostics, including compiler, static checker, lint and runtime categories.
- SemanticProvider: types, symbols, signatures, definitions and related evidence.
- CodeActionProvider: tool-proposed edits with applicability and provenance.
- RewriteProvider: deterministic transformations with validation.

LSP and BSP are implementation mechanisms, not mandatory common interfaces. Use language-specific APIs or CLI adapters where necessary. Model unsupported, unknown, partial and stale evidence explicitly; preserve native type expressions as language-tagged values rather than imposing Scala's type system. Normalize source ranges and build/workspace identity; keep language-specific extensions optional. Keep provider routing and acceptance independent of language.

| Language | Diagnostic/build | Semantic evidence | Deterministic repair | Test |
| --- | --- | --- | --- | --- |
| Scala (first implementation) | sbt/BSP | Metals, Presentation Compiler, SemanticDB | Scalafix | Existing Scala test suites |
| TypeScript | tsc, package scripts | TypeScript Compiler API, tsserver, typescript-language-server | ESLint fixes | Vitest or project test runner |
| Python | Pyright/basedpyright or mypy, uv/project commands | Pyright LSP, Python AST for syntax | Ruff fixes | pytest |
| Java | Maven/Gradle, javac diagnostics | Eclipse JDT LS/Core, javac APIs | OpenRewrite | JUnit |

Treat these as candidate adapters, not qualified implementations. TypeScript Compiler API can provide contextual/actual types and resolved signatures. Python type annotations improve evidence but Any, Unknown and dynamic behavior must not be treated as verified types; distinguish static checking from runtime validation. Java JDT and javac APIs are complementary; qualify classpath and build configuration consistency.

Align with Takumi language-specific Toolchain Docker images: Scala (sbt, Metals, Scalafix), TypeScript (Node.js, TypeScript, ESLint), Python (uv, Pyright, Ruff, pytest), Java (JDK, Maven/Gradle, JDT LS, OpenRewrite). Pin compatible tool versions, isolate workspace/server sessions, respect existing authorization and network policies, and keep credentials outside images. Reuse common toolchain lifecycle and capability discovery. Do not require every tool in every project.

Deliver the language-neutral SPI and Scala adapter in Phase 36, plus non-Scala contract fixtures and integration plans. TypeScript is the second strategic application target, but advanced semantic repair and inference optimization outside Scala are optional, not required follow-up deliverables. Prioritize basic build/test and CAR contract validation when non-Scala support is activated. Coordinate with [CNCF Phase 125 — Multi-language CAR Components](https://github.com/asami/goldenport-cncf/blob/main/docs/phase/phase-125.md), a deferred plan for common metadata, documentation, distribution and assembly. Production non-Scala adapters and Docker image delivery are not Phase 36 acceptance dependencies.

## Non-goals

Replacing sbt or Metals, changing provider priority, or weakening independent acceptance. Shared BSP sessions are optional and require concurrency/isolation qualification.
