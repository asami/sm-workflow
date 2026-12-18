# Phase 39 acceptance checklist

Status: planned; all items open.
Plan: [Phase 39](phase-39.md).

- [ ] P39-00: In a mixed GitHub/worktree case, show the exact pending changes and require Human approval before committing, including rejection and stale-diff controls. Reuse RepositorySync in merge mode, verify post-merge refs, and prove that failed, partial, deferred or unresolved synchronization cannot start publication. GitHub-only requires no local commit or merge.
- [ ] P39-01: Preview a root with shared dependencies, verified pre-existing and external dependencies, and show exactly what would publish in dependency order without writes. Block unresolved or conflicting inputs and ordinary cycles.
- [ ] P39-01: Verify a GitHub-only plan with zero local worktrees, and a mixed plan using multiple explicitly named same-machine worktrees. Record the selected revision and artifact provenance in both paths; reject ambiguous revisions, dirty or changed inputs, and implicit selection of unlisted worktrees.
- [ ] P39-02: Exercise CAR, SAR and ordinary Maven library routing, including a project with multiple output types, an unclassified fixture, and SAR dependency readback. Verify artifact coordinates, metadata/catalog and content identity on a non-production target.
- [ ] P39-03: Exercise the explicitly registered CNCF–Cozy recipe with pinned bootstrap and target identities. Verify generation, build and runtime compatibility in a clean consumer; refuse an incompatible pair and do not promote a partially delivered pair.
- [ ] P39-04: Verify exact-plan approval and stale-plan refusal, same-digest reuse, different-digest refusal, and interruption/resumption without duplicate effects. Show per-artifact receipts and verified resolution before claiming completion. Do not perform an unapproved public write.

- [ ] P39-04: Complete a representative multi-project run in a non-production target with zero AI calls; record build/validation time separately from waiting and repeated work. Do not require a project BoK to qualify the current destination.
