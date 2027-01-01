# Phase 7.2: RepositorySync FixCheck and Temporary Dependency Worktree Retirement

Status: planned
Planned: 2026-11-24
Scheduled: immediately after [Phase 25.4](phase-25.4.md) and before [Phase 30](phase-30.md).
Execution started: no
Owner: sm-workflow-dev development; RepositorySync owns retirement.
Depends on: [Phase 7](phase-7.md) managed dependency delivery and direct synchronization.
Checklist: [Phase 7.2 acceptance](phase-7.2-checklist.md).

## Storage accounting for P72-02

Return the temporary dependency worktree identity, estimated allocated bytes
including ignored build output, verified sync reference and retirement outcome
to [Phase 22](phase-22.md#p22-19--automatic-cleanup-and-retention-after-completion).
Check ignored files for unowned changes before retirement. Hold an uncertain
tree. A storage report never selects a worktree for removal.

## Goal

Retire an explicitly temporary, Phase-owned dependency Git worktree after
RepositorySync verifies that its accepted source has reached the configured
GitHub target branch. The same rule applies when automatic post-Phase sync
succeeds and when an operator later runs RepositorySync manually after an
automatic sync failure, deferment or unknown outcome.

Phase closure remains local: complete and commit the Phase without waiting for
GitHub synchronization. A failed or deferred synchronization, or incomplete
retirement, does not reopen the completed Phase.

Give build and RepositorySync validation the same deterministic FixCheck repair
behavior. Each route has its own option, enabled by default.

Select merge validation and independent review from the final candidate and
the applicable evidence already retained for it.

## Delivery groups

| Step | Work | Observable outcome |
| --- | --- | --- |
| P72-01 | Temporary worktree ownership and intent | When a Phase explicitly selects temporary local dependency development at Start or during execution, prepare its dedicated worktree from the selected GitHub main tip through the existing managed workspace owner. Support the agreed local `.codex-workflow/checkouts` placement through the workspace mapping, not a hard-coded RepositorySync path. Record the exact worktree/repository, target branch, Phase, and explicit retire-after-sync intent. |
| P72-02 | Verified synchronization and retirement | Reuse the existing direct RepositorySync route. After a verified remote result and successful safety checks, retire only the bound temporary worktree through Git. Automatic and manually invoked RepositorySync use the same persisted intent and post-sync path. |
| P72-03 | Deferred recovery and installed qualification | Preserve the worktree and intent across sync failure, deferment, conflicts, unknown effects or unsafe retirement. Qualify later manual sync with automatic retirement, crash/reconnect and protection cases on disposable repositories. |
| P72-04 | FixCheck selection and shared repair | Keep the existing build option and add an independent RepositorySync option. Both default to enabled. Use one deterministic repair and revalidation path, and return an error if blocking diagnostics remain. |
| P72-05 | Merge test selection and review reuse | Accept proven comment-only merges with structural checks. Preserve examined scope when input classification is the only change. |

## P72-04 — FixCheck selection and shared repair

- Keep the existing build-time FixCheck option and add an independent
  synchronization-time option. Both default to `true`. An explicit `false`
  skips FixCheck and its automatic repair for that route. Compile and test
  selection follow their existing impact rules.
- In RepositorySync, select only Scala files whose program logic the merge
  combines or edits. Apply this rule to both local-main integration and the
  remote merge. A complete file carried through from either parent, including
  an added file, is outside FixCheck scope. A proven ordinary comment or
  source-history-only difference is also outside scope. Skip FixCheck when
  there are no eligible files.
- Share the same implementation for build and synchronization. Reuse the
  deterministic Scala cleanup and candidate-bound patch path from
  [Phase 28.1](phase-28.1.md#p281-02--apply-deterministic-formatting-and-lint-corrections).
  Use the project's effective rule configuration. Apply only eligible
  deterministic corrections within the selected scope and rerun the
  applicable checks on the resulting candidate.
- If automatic repair cannot clear all blocking diagnostics, return an error
  and retain the diagnostic and candidate state. End the automatic repair
  attempt at that point. A failed synchronization candidate cannot proceed to
  commit, push or worktree retirement. The existing local Phase closure
  remains valid.

## P72-05 — Merge test selection and review reuse

Apply the following rules to both local-main integration and remote merges.
Use the final index and both parents already observed by RepositorySync.

- When the entire candidate differs from one verified parent only in ordinary
  Scala comments and that parent's validation still applies to the effective
  build and dependency inputs, retain structural checks and accept with zero
  additional Compile, product Test or AI review calls. This refines the comment
  case of the [Phase 25.2 Admission rule](phase-25.2-checklist.md).
- Inspect changes outside conflict hunks as well. If the merge also introduces
  executable changes or consumed inputs, or comment equivalence is uncertain,
  select checks using the existing [merge impact rules](../spec/repository-sync-runtime-orchestration.md).
  Preserve token boundaries, significant whitespace and tool directives when
  determining equivalence.
- Classify known inputs before issuing a review. Record the reviewer's
  examined scope, findings and outstanding questions separately. When the
  candidate, parents and effective inputs are unchanged and only the input
  classification is corrected, recompute the required coverage. Accept when
  retained results satisfy it and all questions are resolved. Otherwise run
  the missing checks or request review of the outstanding semantic questions.
  If a repair edits the candidate, reassess the delta and affected scope.

### Verify the actual Git action

Apply the [shared commit check](phase-40.md#p40-04--commit-selected-changes-locally)
at the existing Git execution boundary for manual and automatic sync.
Before commit or merge, read the actual inputs and parents. Before push,
resolve the effective push destination, repository, source commit, target
ref and current remote tip independently of the agent. Compare with the
authorized operation and the reviewed or otherwise qualified candidate.
Use the verified result of a planned merge as the next source. Preserve
normal non-force Git checks and verify remote inclusion after the write.

A stale candidate or unexpected target stops the affected write and
retirement. Report the difference and refresh the affected work under
existing authority. A new destination outside that authority needs an
explicit decision. Reuse the current Git and Session records. Qualify
this behavior on disposable remotes without adding a scheduling dependency.

## Boundaries

- Bind cleanup to the accepted source revision and exact configured target. A
  push attempt, local remote-tracking ref or generic success notification is not
  proof. Verify authoritative remote inclusion of the selected result and that
  later work in the worktree would not be lost.
- Before retirement, verify current ownership and identity, no tracked or
  untracked user changes, and no running or resumable work that still uses the
  worktree. Use Git-aware non-forced worktree removal. Preserve evidence,
  artifacts and unrelated branches; do not sweep existing checkouts or independent
  clones. Keep permanent or caller-supplied worktrees unless separately admitted.
- Retain and report the synchronization and retirement outcomes separately.
  A retirement refusal remains recoverable; retry through the existing owner,
  without replaying already accepted Git effects. A later manual RepositorySync
  needs its existing sync/push authority but no second delete instruction for the
  explicitly opted-in worktree. A raw Git push is not a RepositorySync trigger.
- Reuse current Phase, workspace, authority and RepositorySync records. No
  automatic retry loop, forced push, Phase reopening, or changes to the
  project-scoped JAR route. [Phase 7.1](phase-7.1.md) source-project integration
  stays on hold. [Phase 22](phase-22.md) operational qualification is unchanged.

Registration does not select a rollout slot, start a Session, synchronize any
remote or authorize removal of current worktrees.
