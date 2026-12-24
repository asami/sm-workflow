# Session reconstruction

This specification describes how sm-workflow rebuilds the obligations of retained
work when stored management data is missing, damaged or inconsistent. Phase 37
delivers it in Steps. This document covers the read-only assessment (P37-01).
Evidence reuse, corrected resubmission, automatic resumption and the other
workflow families are not delivered yet.

## Shared decision

`WorkflowObligationReconstruction` receives obligations and authenticated facts.
An obligation has an item identity, the Step that owns it, the prerequisite
Steps, its required proofs (check, review, commit or closure) and the recorded
progress.
The decision gives each obligation one status:

| Status | Meaning |
| --- | --- |
| Satisfied | Every required proof has a verified fact. |
| Outstanding | A proof is missing, failed or belongs to other work. |
| Unresolved | A needed proof is unreadable, or its effect is uncertain. |
| Contradicted | The purpose of the work changed. |

- Recorded progress is never a proof. A checked item without proof and a proven
  item that is not checked are both reported.
- Crossed work, changed purpose, unreadable evidence, failed evidence, missing
  proof and uncertain effects have distinct reasons.
- An unusable fact does not matter when a verified fact gives the same proof.
- Fact order and repetition do not change the result.
- The result names the earliest unmet obligation whose prerequisites are
  satisfied, and the completed commits that must not be repeated.

`WorkflowManagementReconstruction` still decides whether a contradiction or an
uncertain effect permits resumption.

## GoalPhase facts

`GoalPhaseObligationReconstruction` collects facts in this order. Each source is
optional except the documents. The whole Phase is always the last obligation,
because its own checks, review and closure remain after every Step. A release
commit is a completed effect, but only the recorded closure completes the Phase.

1. **Phase and checklist.** Both must name the same Phase. A selected
   `sm-workflow-plan` block supplies Steps, dependencies, purposes and items. A
   prose Phase supplies its Step headings in written order, and each Step then
   depends on the one before it. A checklist item without an identity is named
   after its Step and position, such as `P37-01-AC-01`.
2. **Git.** Recorded and retained commits are compared with the actual commit,
   parent and tree. Local edits of the two documents are reported as unadopted.
   Other local edits are reported as preserved work in progress. When Git facts
   are unavailable, the assessment says so and leaves every commit unproven.
3. **Retained Session.** The retained Plan replaces the document order. A closed
   Step supplies its check, review or admission, and commit. For the current
   work, the stage decides whether a retained receipt is a passed check, a failed
   check or an accepted review.

The recorded progress block is a claim. Without a Session, its commits are
compared with Git. With a Session, a claim proves nothing: a commit that differs
from the retained closure is crossed work, and a claim for a Step that is not
closed is ignored.

A wrong pair, a missing document, a repeated identity, an item without a Step,
an unknown Step, and a progress block that is duplicate, malformed or from
another Phase are refused with separate reasons. A missing progress block or
another optional field does not refuse valid work. With a retained Session, only
a wrong pair or a missing document prevents the assessment. For the other
item problems each retained Step becomes one obligation, and an unusable progress
block is ignored. The result reports both.

## Damaged history

Advance replays retained history as before. If a later record cannot be read,
the last replayed revision is the last verifiable revision. It is a reference
for analysis only: the active revision, the unreadable record and every later
entry stay as they are.

The original refusal is unchanged. Its cause chain gains one entry that starts
with `Session reconstruction assessment` and names the earliest unmet
obligation, the state of each item, the completed commits and the later records.
A commit made after the last verifiable revision is accepted only when the
candidate was already accepted, the commit has the candidate's known parent as
its parent, and its tree is exactly that candidate. Any other movement of HEAD
makes the commit of the Step, or the closure of the Phase, uncertain.

If the documents cannot be read or do not match the Session, the refusal is
returned without an assessment. A refusal at the current revision has no later
record to assess and is returned as it is.

The assessment runs no check, starts no work, asks no question and writes
nothing. A Session that replays completely never requests it.

## Executable specifications

- `WorkflowObligationReconstructionSpec`: the shared decision.
- `GoalPhaseObligationReconstructionSpec`: collection, wrong pairs, damaged
  records and consistent Sessions.
