# Phase 36: Semantic Diagnostic Enrichment for Compiler Repair

Status: planned, execution not started
Planned: 2026-12-14 (Asia/Tokyo)
Schedule: [Phase 17](phase-17.md) → [Phase 37](phase-37.md) → [Phase 38](phase-38.md) → Phase 36 → [Phase 35](phase-35.md) → [Phase 28.3](phase-28.3.md). The March 10 demo retains priority.
Checklist: [Phase 36 acceptance](phase-36-checklist.md)

## Goal

Help local LLMs and the OpenAI API resolve more compiler failures in one
request. Measure whether supplying verified types, signatures and definitions
reduces escalation and total cost through independent acceptance.

Use the [P17-07 controller and P17-11–13 repair path](phase-17.md) and
[Phase 34 tool results](phase-34.md). Enrich only unresolved causes after
eligible deterministic fixes. Keep provider selection, repair windows,
validation and acceptance in the existing workflow.

## Delivery order

1. Design the P36-06 language interfaces and exercise a non-Scala fixture.
2. Run P36-01 → P36-02 → P36-03 → P36-04 first for one unresolved symbol.
   Compare a direct fix with a missing action that needs AI repair.
   Extend the same path to the remaining diagnostic families.
3. Run P36-05 against the baseline captured before enabling enrichment.
   Finish P36-06 with cross-language contract checks and rollout decisions.

### P36-01 — BSP diagnostic acquisition

Freeze representative failures from the installed Phase 17 path, including
the candidate, failed Compile or TestCompile, target, diagnostic and outcome.
Reuse the Phase 34 target and sbt receipt through the CNCF typed operations.
Separate target discovery from diagnostic delivery. Compare BSP diagnostics
and compile verdicts with sbt in qualification. Avoid a second compilation
solely to populate context during ordinary repair.

Check whether the existing bridge supplies diagnostic events before adding
an adapter such as bsp4j. Qualify asynchronous completion, diagnostic reset,
timeout, target isolation and checkout changes. Keep the sbt verdict and
original diagnostic on missing or conflicting evidence. Record discrepancies.

### P36-02 — Semantic evidence acquisition

Reuse current Metals actions and existing evidence before querying tools.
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

### P36-03 — Repair Context contract

Finalize the language-neutral codec with a diagnostic, source URI and
encoded range, severity, optional code, message, related locations and
bounded supporting facts. Include provenance and freshness per fact.
Bind reuse to workspace, candidate, target and source set, source content,
compiler options, classpath and tool versions. Invalidate affected evidence
on change. Read older records with absent enrichment through the baseline path.

Use [Phase 30](phase-30.md) to deduplicate by cause and render excerpts
and exact signatures. Keep full tool output behind authorized references.
Measure the final UTF-8 input per round, including carried context and
instructions. Apply 100,000 bytes locally and 512 KiB for OpenAI, or lower
configured limits. Check input tokens and output allowance separately.
On a precise follow-up, obtain only missing evidence from the same candidate.
Honor disclosure scope. Reuse Phase 31 generation where available.

### P36-04 — Repair workflow integration

Use one optional enrichment hook for GoalPhase, GoalTask, DelegateTask,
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

### P36-05 — Comparative qualification

Pair the same unresolved causes with and without enrichment. Hold candidate,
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

Hand Phase 35 a per-route, per-cause recommendation. Prefer enrichment
where first-request acceptance improves or equivalent quality costs less.
Retain the baseline for regressions or inconclusive samples. Supply measured
limitations to Phase 28.3 and remaining Phase 25.5/25.6 work.

### P36-06 — Multi-language support architecture and Toolchain integration

Design first. Define BuildProvider for build and test, DiagnosticProvider
for compiler, lint, static and runtime diagnostics, SemanticProvider for types and symbols,
CodeActionProvider for proposed edits and RewriteProvider for deterministic
changes. Reuse the runtime's execution and validation operations. Expose
capabilities independently of LSP or BSP. Preserve language-tagged types,
source positions, workspace identity and optional native extensions. Model
unsupported, unknown, partial and stale results explicitly.

| Language | Diagnostic/build | Semantic evidence | Deterministic repair | Test |
| --- | --- | --- | --- | --- |
| Scala (first implementation) | sbt/BSP | Metals, Presentation Compiler, SemanticDB | Scalafix | Existing Scala test suites |
| TypeScript | tsc, package scripts | TypeScript Compiler API, tsserver, typescript-language-server | ESLint fixes | Vitest or project test runner |
| Python | Pyright/basedpyright or mypy, uv/project commands | Pyright LSP, Python AST for syntax | Ruff fixes | pytest |
| Java | Maven/Gradle, javac diagnostics | Eclipse JDT LS/Core, javac APIs | OpenRewrite | JUnit |

Qualify the Scala adapter and synthetic TypeScript, Python and Java
contracts. Document Takumi (匠) Toolchain Docker image plans, compatible
versions, lifecycle, workspace isolation, network and credential boundaries.
Keep production non-Scala adapters and images for follow-up work.
Require separate concurrency and isolation evidence before sharing servers.

TypeScript is the next strategic application after Scala. Keep initial
non-Scala work focused on build, test and CAR contract validation. Advanced
semantic repair and inference optimization in those languages remain
optional. TypeScript can expose contextual and actual types and resolved
signatures. For Python, distinguish Any, Unknown and dynamic behavior from
confirmed types. For Java, qualify that JDT and javac use compatible
classpath and build settings.

Plan language-specific Takumi images around the existing toolchain
lifecycle and capability discovery. Scala uses sbt, Metals and Scalafix.
The candidate TypeScript toolchain uses Node.js, TypeScript and ESLint.
The candidate Python toolchain uses uv, Pyright, Ruff and pytest. The
candidate Java toolchain uses a JDK, Maven or Gradle, JDT LS and OpenRewrite.
Keep credentials outside images and use the existing network policy.
Coordinate common CAR metadata, documentation, distribution and assembly
with the deferred CNCF Phase 125 multi-language CAR plan.

## Non-goals

Keep sbt, Metals, provider priority and independent acceptance in place.
