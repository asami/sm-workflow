# Reconstructing the next action in an existing Session — 2026-12-15

Design rationale for [Phase 37](../../../phase/phase-37.md).

## Why follow Phase 17

A plan revision can leave a valid compiler receipt attached to an older
validation position. A worker can finish correctly while the submitted
envelope fails decoding. Handling every pair of old and new stages in a
separate recovery branch makes these two ordinary situations expensive to
combine. Restarting the Session also loses the relationship between pending
work, consumed repair attempts and effects that may already have happened.

P17-07 gives the five workflow owners a common place to decide what work
comes next. This lets us ask which obligations the available facts satisfy
before interpreting the saved stage. Doing this before Phase 36 also gives
semantic lookups and suggested edits a consistent restart policy.

## Proposed implementation

### Collect facts at one revision

Use each owner's existing readers to assemble a typed view at the observed
revision. Keep references to the adopted plan, actual authority, candidate,
ordered work, attempts, receipts, decisions and effect observations.
Fetch large evidence only for obligations whose applicability is in doubt.
Retain the source revision and original schema when adapting an older record.

Extend the assessment used by `WorkflowManagementReconstruction`. Distinguish
absent optional metadata, an unreadable required fact and a known mismatch.
Read a retained result under the contract that issued it, then separately
evaluate whether it satisfies the current requirement. Applying today's
defaults retrospectively would invent evidence about yesterday's execution.

### Derive the next action

Feed owner-authenticated facts and properties into a deterministic decision
alongside `WorkflowDevelopmentController`. Build the required work from the
current adopted plan and its dependencies. For each obligation, record the
evidence used, the reason for reuse or invalidation, and any missing fact.
Select the first actionable dependency in stable plan order. Leave the
ordinary path alone when its next action already agrees.

For example, a new validation list may retain Compile and ADMISSION, retire
FixCheck and add a regression suite. If the candidate and existing check
semantics still match, run only that suite and then request outstanding
review. A different check executable is positive evidence of a change.
An absent legacy executable path alone does not establish one. For a changed
candidate, use the owner's impact and coverage rules. When equivalence cannot
be established, rerun the affected check within scope.

### Keep the original result when correcting a submission

The public submission operation should resolve the original issue, attempt,
executor, candidate and rejected result. Validate the replacement against
that binding and the required result shape. Append a correction referencing
the prior result and reason. A repeated identical submission reads back the
same disposition. Two different replacements racing for the same rejected
result require a fresh read after the first accepted write. Distinguish a
corrected envelope from new edits that require a new candidate and checks.

### Persist decisions and reconcile effects

Use the owner's existing revision-checked transition to append the decision,
its evidence references and the next pending action together. A concurrent
writer reloads and recomputes. Identify work by the logical obligation and
attempt across retries. Claim it through the normal owner before execution.
An append alone cannot make a remote effect execute exactly once.

After a crash, collect a live worker or read back an existing receipt. For
Git, compare intended refs and actual tips. For delivery, distinguish the
destination return from requester adoption. For a published artifact, check
the destination and candidate identity. A proven non-start can be retried
under existing authority. For ambiguous effects apply the operation's replay
policy and collect further evidence before any unsafe repeat.

A reconciliation event does not consume a repair. Count each real repair
once and retain the cumulative total and authorized window. Reuse the
owner's existing divergence and exhaustion decisions. If the same evidence
would produce the same unresolved state, return a stable reason and the
specific evidence needed. Route technical gaps to their owner. Ask the user
only when a real choice remains, such as discarding conflicting work or
accepting an unresolved risk of duplicate publication.

### Qualify the general rule

Start with known failures as fixtures. Have an independent reviewer compose
additional cases from the supported facts and specify expected effects
before running the frozen build. Combining a corrected submission, partial
success and an interrupted claim tests whether the rules compose. A table
keyed by incident ID or revision could pass historical replays while failing
that combination. Compare the observed operation sequence, retained history
and next accepted state with the expected ones. Keep raw execution records
in the normal evidence store.
