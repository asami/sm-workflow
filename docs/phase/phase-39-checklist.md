# Phase 39 acceptance checklist

Status: planned; all items open.
Plan: [Phase 39](phase-39.md).

- [ ] P39-00: Verify the default resolves the registered same-machine main worktree for each participating project and synchronizes it with GitHub through RepositorySync merge. Verify explicit alternate worktrees and an explicit empty list (GitHub-only); do not fall through on an invalid configured worktree.
- [ ] P39-00: On a release spanning two dirty projects, prove that the default prompts separately, rejects stale or declined changes without committing them, and that explicit auto-commit commits only the authorized scope without per-project prompts. Record exact input and commit; publication approval remains separate. Failed, partial, deferred or conflicting sync cannot start publication.
- [ ] P39-01: Preview a root with shared dependencies, verified pre-existing and external dependencies, and show exactly what would publish in dependency order without writes. Exercise recursive execution with a shared dependency published at most once, the root last, and consumers blocked on a failed dependency. Block unresolved or conflicting inputs and ordinary cycles.
- [ ] P39-01: Verify a GitHub-only plan with zero local worktrees, and a mixed plan using multiple explicitly named same-machine worktrees. Record the selected revision and artifact provenance in both paths; reject ambiguous revisions, dirty or changed inputs, and implicit selection of unlisted worktrees.
- [ ] P39-02: Exercise CAR, SAR and ordinary Maven library routing, including a project with multiple output types, an unclassified fixture, and SAR dependency readback. Verify artifact coordinates, metadata/catalog and content identity on a non-production target.
- [ ] P39-03: Exercise the explicitly registered CNCF–Cozy recipe with pinned bootstrap and target identities. Verify generation, build and runtime compatibility in a clean consumer; refuse an incompatible pair and do not promote a partially delivered pair.
- [ ] P39-04: Verify exact-plan approval and stale-plan refusal, same-digest reuse, different-digest refusal, and interruption/resumption without duplicate effects. Show per-artifact receipts and verified resolution before claiming completion. Do not perform an unapproved public write.

- [ ] P39-04: Complete a representative multi-project run in a non-production target with zero AI calls; record build/validation time separately from waiting and repeated work. Do not require a project BoK to qualify the current destination.
