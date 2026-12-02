# Prioritize Flutter delivery and AI processing stabilization

Date: 2026-12-02 (Asia/Tokyo)

Adopt **7.2 → 18 → 28.3 → 23 → 25.6 → 25.5 → 22 → 29** in the [development roadmap](../../../phase/README.md#adopted-development-priority--2026-11-24).

- Phase 7.2 worktree retirement can proceed independently of equality diagnostics. Keep any observed FixCheck failure as a failure; Phase 28.3 owns diagnostic correctness and the installed Step and RepositorySync replay.
- Prioritize Phase 18 rather than making Phase 28.3 an entry condition. Flutter W4–W5 still require the qualified CNCF Phase 117 producer delivery. If a confirmed equality false blocker actually prevents Phase 18 work, raise the specific fix separately rather than automatically advancing the whole of Phase 28.3.
- Phase 25.6 follows strategic convergence and precedes Phase 25.5 so observations about actual routing, retries and cost can guide template and cache priorities. That order adds no Phase 25.5 acceptance gate.

This is a scheduling decision only. It does not start a Phase, change an existing Session, alter acceptance, or convert failed checks to passes.
