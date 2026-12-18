# Phase 39 acceptance checklist

Status: planned; all items open.
Plan: [Phase 39](phase-39.md).

- [ ] P39-01: Preview a root with shared dependencies, verified pre-existing and external dependencies, and show exactly what would publish in dependency order without writes. Block unresolved or conflicting inputs and ordinary cycles.
- [ ] P39-02: Exercise CAR, SAR and ordinary Maven library routing, including a project with multiple output types, an unclassified fixture, and SAR dependency readback. Verify artifact coordinates, metadata/catalog and content identity on a non-production target.
- [ ] P39-03: Exercise the explicitly registered CNCF–Cozy recipe with pinned bootstrap and target identities. Verify generation, build and runtime compatibility in a clean consumer; refuse an incompatible pair and do not promote a partially delivered pair.
- [ ] P39-04: Verify exact-plan approval and stale-plan refusal, same-digest reuse, different-digest refusal, and interruption/resumption without duplicate effects. Show per-artifact receipts and verified resolution before claiming completion. Do not perform an unapproved public write.
