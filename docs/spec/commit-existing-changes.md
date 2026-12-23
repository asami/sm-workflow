# Commit of existing changes

Status: source contract. Installed acceptance is recorded separately.

Two starts commit changes that already exist in the selected repository. The
user chooses one of them. Neither start converts a request into the other.

| Start | Result |
| --- | --- |
| `StandaloneFixService.startReviewedCommit` (`sm-review-commit`) | An independent review of the selected change, then a local commit of exactly the reviewed tree. |
| `StandaloneFixService.startDirectCommit` (`sm-commit`) | A local commit of the selected change with the supplied message, without AI review. |

Both use `CommitExistingInput`, `advanceStandaloneFix` and the ordinary
StandaloneFix Session. The reviewed route returns its review through
`submitStandaloneFixWorkResult`. Neither route pushes, synchronizes, publishes
or repairs.

## Input

Every entry of `ownedPaths` must be an entry of the path list that the host
allows for this repository. An entry can be a file or a directory. The start
refuses any other path. `message` is used without
change as the commit message. `checks` names registered checks to run before the
review or commit. `skippedChecks` names checks that the user decided not to run.
At least one of the two lists must have an entry, and one check cannot be in both.

`prepareReviewedCommitStart` and `prepareDirectCommitStart` prepare the user's
selection for the matching start. A selection prepared for one start is refused
by the other.

## Candidate

The first Advance reads the selected files and creates the candidate tree and
commit object from the base commit and those files. HEAD, the index and the
worktree do not change. The candidate is the selected content, so unrelated
staged content is not part of the review or the commit.

- No selected change ends as `NoChange` without a commit. A staged edit that the
  worktree has already reverted is not a selected change, and it stays staged.
- An unfinished merge, an unmerged path or a detached HEAD is refused.
- The selected files must be text files. A changed file mode is refused, whether
  or not it is staged. A new executable file is refused unless it is staged with
  that mode.
- Deleted files can be selected, also when their directory no longer exists.
- When a rename crosses the selection, only the selected side is committed.
- Git refuses whitespace errors, such as trailing spaces, including Markdown hard
  breaks, or extra blank lines at the end of a file. The refusal names the file
  and line.
- One request can change up to 256 files.

## Unrelated work

Staged, unstaged and untracked changes outside `ownedPaths` stay as they are.
Checks run in the live worktree, which can include that work. The result says so
when a check ran while unrelated changes were present.

A selected file can have different staged and unstaged content. The commit takes
the worktree content. For a file that the base commit contains, the differing
staged content remains staged. When both edits change the same lines, the request
is refused.

## Review

The reviewed route uses the shared review dispatch, including its provider
selection, fallback, usage records and independence rules. The reviewer receives
the selected difference. When no included provider can take the review, Advance
returns the review as a request to the caller together with the reason. When no
check was selected, the reviewer is told which checks were not executed.

| Review result | Next state |
| --- | --- |
| `accept` | The next Advance commits the reviewed tree. |
| `repair` | `NotCommitted`. The findings are retained and no repair starts. |
| `decision-needed` | `Human`. The change stays uncommitted. |

A direct commit never replaces an unavailable or unfinished review.

## Commit

Before the commit, the runtime confirms that the base commit, index and selected
files still equal the candidate. A difference ends the request as `NotCommitted`.
A review result for a changed candidate is refused. Start a new request for the
new content.

The runtime saves its commit intent first. After an interruption, Advance
observes the branch and the index. It never repeats a commit.

| Observation | Result |
| --- | --- |
| HEAD is the prepared commit, and the index agrees for its files | `Completed` |
| HEAD is the prepared commit, but the index holds other content for its files | `Incomplete`. Correct the staged content and advance again. |
| HEAD is still the base | `NotCommitted`, or `Incomplete` while Git has not confirmed the end of its process |
| HEAD is another commit | `Incomplete`. Inspect the branch. This request cannot finish by itself. |

Advance on a completed request returns the same commit.

The result states the commit ID, which checks ran, which were not executed, and
whether an AI review took place. When the host archives evidence, a
`NotCommitted` request is recorded as `failed`, never as `passed`.

A commit request is not a source for the delivery of a Standalone FIX result.

## Policy and hooks

The host setting `sm-workflow.commit.review` accepts `optional` or `required`.
The default is `optional`. With `required`, the direct start is refused and the
user can choose the reviewed start. The setting is read again before the commit.

The commit does not run Git hooks. A start or commit is therefore refused when
the repository has a `pre-commit`, `prepare-commit-msg`, `commit-msg`,
`post-commit` or `reference-transaction` hook, or configures `core.hooksPath`.
A checkout whose Git directory is outside the worktree is refused because its
hooks cannot be examined. Only the repository's own configuration is examined. A
`core.hooksPath` in the user's global configuration or in an included file is
not detected.

## Executable specifications

- `CommitExistingSpec` covers admission, policy, state transitions and the
  selected difference with fixture receipts.
- `CommitExistingWorkflowSpec` runs the public Operations against isolated real
  Git repositories. Its reviewer is a specification-owned worker, not an AI provider.
