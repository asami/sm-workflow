# Phase 36 acceptance checklist

- [ ] P36-01: BSP diagnostic and compile parity with sbt verified; fallback and session isolation tested.
- [ ] P36-02: Scala 2.12/3 semantic evidence fixtures cover type mismatch, missing member, unresolved symbol, overload and implicit/given cases; unavailable and stale evidence explicitly represented.
- [ ] P36-03: Repair Context codec, provenance, revision invalidation, range mapping, route budgets and disclosure policy tested.
- [ ] P36-04: Common repair path integrates deterministic repair, local/API inference and existing escalation; candidate-bound compilation and acceptance verified.
- [ ] P36-05: Paired baseline/enriched evaluation records accepted repair rates, tokens, latency, attempts, escalation and cost per accepted repair; limitations documented.
- [ ] Regression tests and independent acceptance evidence retained.
- [ ] P36-06: Language-neutral Repair Context and capability-aware SPI qualified with Scala implementation and synthetic non-Scala adapter fixtures; no Scala-specific types required by the common workflow.
- [ ] P36-06: TypeScript, Python and Java adapter/toolchain integration plans document diagnostic, semantic, rewrite, build/test capabilities and gaps; Python unknown/Any and static-analysis versus runtime evidence distinguished.
- [ ] P36-06: Toolchain lifecycle, version compatibility, workspace isolation, fallback and external disclosure constraints documented; production non-Scala adapters explicitly deferred.
