# Session reconstruction

This specification describes how sm-workflow rebuilds the obligations of retained
work when stored management data is missing, damaged or inconsistent. Phase 37
delivers it in Steps. This document covers the assessment (P37-01), the reuse of
evidence and corrected results (P37-02), the automatic continuation of a
GoalPhase Session (P37-03), the use of the same decision by GoalTask,
DelegateTask, RepositorySync and both Standalone Fix entries (P37-04), and the
qualification through the installed command, including an absent Session (P37-05).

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

### Next response

Each unmet obligation has one advised response, which is the least work that
closes it. The first matching row applies.

| Condition | Response |
| --- | --- |
| The purpose changed | Stop and settle the purpose. |
| An effect is uncertain, or a record that may hold one is unreadable | Observe it before anything repeats it. |
| A proof failed, a repair is in progress, or a review finding is unanswered | Repair in the owning Step. |
| No check and no work result exists | Assign the work. |
| A check is missing | Run the checks that no evidence covers. |
| Only the review is missing | Review only. |
| Only the commit or closure is missing | Close. |

A damaged check or review record is only a lost receipt, so its check or review
is requested again. This holds while every later record belongs to the checks,
the review or the one result that ended them, and the last one shows that they
settled: the review started, was assigned or ended, or the result led to a
repair, a triage or the closure. A confirmed failure before the checks, such as
a failed local publication, also ends in a repair, so its checks run again. An
intent without an answer,
a last result that may be an unconfirmed termination, a decision, a started
closure or a moved HEAD is still observed first. The damaged record is kept.

A review finding stays open until a review resolves it. After a repair answers
it, the next response is a check or a review, not another repair. The assessment
names the next response and every open finding, and also any commit that Git
cannot read. The response is advice from facts. The owner selects and saves the
action as described in [Automatic continuation](#automatic-continuation).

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
   parent and tree. A commit that is no longer in the history of HEAD is
   uncertain, for example after a reset. Local edits of the two documents are reported as unadopted.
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

If the Session cannot continue automatically, the message and classification of
the original refusal are unchanged. Its cause chain gains one entry that starts
with `Session reconstruction assessment` and names the earliest unmet
obligation, the state of each item, the completed commits and the later records.
A command prints only the first cause, so that cause also carries the same text
as the property `sessionReconstruction`. This holds for every workflow that
returns an assessment.
A commit made after the last verifiable revision is accepted only when the
candidate was already accepted, the commit has the candidate's known parent as
its parent, and its tree is exactly that candidate. Any other movement of HEAD
makes the commit of the Step, or the closure of the Phase, uncertain.

If the documents cannot be read or do not match the Session, the refusal is
returned without an assessment. A refusal at the current revision has no later
record to assess and is returned as it is.

The assessment itself runs no check, starts no work, asks no question and writes
nothing. A Session that replays completely never requests it.

This applies to a host with and without a runtime definition. Without one, the
host takes the Plan and candidate paths of the Session from its last readable
state. Every other operation still needs a complete history.

## Absent Session

If the store holds no record of the requested GoalPhase Session, Advance keeps
its original refusal and adds an assessment of what remains. The lost record
cannot name its Phase, so the assessment uses the Phase that the host selects and
says so. It reads the two documents and Git, and nothing else. No Session, check,
commit or question results from it.

- The host selects a Phase only when its configuration contains a runtime
  definition. Without one, as in the standard configuration, nothing names a
  Phase. Advance then returns only its original refusal.
- The reason is `AbsentSession`. The report names the earliest unmet obligation,
  the commits that Git proves, and what only the lost Session could prove.
- Checks and reviews of the lost Session are not known, so their obligations stay
  open. An owner that holds authenticated checks or reviews outside the Session
  can supply them to the same decision. A supplied commit is ignored, because Git
  alone proves commits.
- With the same evidence, an intact Session, a Session whose record ends early
  and an absent Session give the same next obligation.
- If the Session id is only mistyped, the report says that no record exists under
  that id. Phase 40 owns an explicit restart.

An earlier copy of the store is a different case. Its records are readable but
older than the repository. Advance then treats the repository as it is: a commit
that matches the accepted candidate is adopted, and otherwise the checks and the
review of the current candidate are repeated. In GoalPhase the adoption applies
when the copy ends at the accepted review, as described below. RepositorySync has
a narrower rule, which its section below states.

## Automatic continuation

Ordinary Advance uses the assessment to continue the same Session. No separate
operation or question is needed.

| Unreadable record | Continuation |
| --- | --- |
| A review result, after its checks passed | Keep the candidate and the checks, and assign the review again. |
| A check result | Keep the candidate and run the checks of that Step or Phase again. One run is one unit. A target that must be published before these checks prevents the repeat. |
| The receipt of a Step commit, with no later work | Adopt the commit and continue with the next Step. |
| The receipt of a Step commit, followed by later work | Keep the later work, its assignment and its worker. Save nothing. |
| None. The history ends at the accepted review, and Git already shows the commit | Adopt the commit and continue with the next Step. |

A commit is adopted only when it is the first commit after the accepted parent in
the history of HEAD, the accepted parent is its only parent, and its tree is
exactly the accepted candidate. No second commit is made.

If the history ends at the accepted review, the conditions of an ordinary closure
apply as well:

- The commit is HEAD of the selected branch, and no merge is pending.
- No staged change and no edit in the paths of the Step remains. Other unstaged
  files are left alone.
- The closure of this Step is granted, by Start for planned Step commits, which is
  the default, or by the host. Without the grant, Advance asks for it as usual.
  With it, a commit that a person made is adopted without a question.
- The consumed dependencies are unchanged.
- The Step requires no completion records.

Otherwise ordinary closure decides, and it neither adopts nor repeats the commit.

A record counts as unreadable only when storage returns it and it cannot be
decoded. Before a recovery is saved, the record is read again without the current
check settings and with the largest receipt capacity. Changed host settings, a
failed read and a refused but readable record therefore keep the original
refusal, and replay continues once their cause is corrected. The same holds for a
missing record and for a record whose envelope is readable but whose content is
incompatible, because another version of sm-workflow may have written it. An
unreadable record of a review provider call is not repeated automatically either;
the storage owner restores it.

Except when later work follows, one recovery entry is appended to the history. It
records the last verifiable revision, the revisions that stay unverified, the
Step, the selected response, the adopted commit and the effort. The entry and the
next stage are saved together against the observed revision. Replay continues
from the entry, and it never reads the damaged records again. The damaged records
are not changed or removed.

- **Interruption.** Before the entry is saved, nothing has changed. Afterwards the
  next Advance continues from it.
- **Concurrent calls.** A verified revision admits one entry. The caller that
  loses reloads the Session and returns the same work.
- **Repairs.** The repair count, repair window, generation, findings and stop
  decisions come from the verified revision and do not change. A lost result that
  asked for a repair had not started it, so repeating the review counts it once.
- **Checked marks.** A checklist mark without proof is reported and never replaces
  a check.

### When Advance stops

Advance returns the refusal with the assessment and one reason. The Session, the
records and the source stay unchanged. Repeating Advance gives the same answer
and starts nothing.

| Reason | Missing fact | Who settles it |
| --- | --- | --- |
| `ChangedPurpose` | Agreement between the documents and the Session | The user: adopt the documents, keep the requirements, or restart |
| `UncertainEffect` | Proof that an effect ended or never started | The owner of the effect |
| `UncertainEffect` with assigned work | Readable history before the assignment | The storage owner; the worker then submits its result |
| `NotDamaged` | An unreadable check, review or commit record | The owner of the original refusal, such as the host settings or the storage |
| `NoNewEvidence` | Evidence newer than a former recovery that cannot be read | The storage owner |
| `SourceEdits` | Source that equals the checked candidate | The author of the edits |
| `Disproportionate` | A recovery that costs no more than a restart | The user |
| `UnrelatedEffect` | An external result that contains the accepted candidate | The person who changed the repository outside the Session |
| `Unsupported` | A readable record for the unmet obligation | The storage owner |
| `AbsentSession` | The Session record and every proof that only it held | The storage owner, or the user for an explicit restart |

The first applicable reason is reported in this order, except that
`UnrelatedEffect` follows `UncertainEffect` and `AbsentSession` never competes
with another reason. `UnrelatedEffect` applies only to RepositorySync.
A launch, provider call or
assignment without proof of its end is always uncertain. While work is assigned,
no entry can be added. A Submit replays the same history, so it is refused until
the damaged record is restored; the worker keeps its result and submits it then.
After a damaged commit receipt the assigned work continues and is submitted as
usual, because the commit replaces the receipt. Checks that
depend on a publication, another repository or a host selection are not repeated
automatically.

The effort counts the work items, checks and reviews that have to be done again.
The recovery side includes earlier recoveries of the same Step and generation.
The restart side counts the current Step or Phase once more; later Steps remain
in either case and are not counted. Time and usage are compared only when both
sides recorded them. GoalPhase records neither today, so they are reported as not
recorded and never stop a recovery. This comparison also bounds repeated losses.

The report says whether an explicit restart is possible. It is not possible while
an effect is uncertain. Advance never cancels a Session and never starts another
one.

## Other workflow families

GoalTask, DelegateTask, Standalone Fix and Standalone Review Fix save the same
checkpoints, so one classification, `BoundedWorkReconstruction`, serves them.
Every work unit of a Task is an obligation of its own. The whole request keeps
its integrated checks, review and commit. A requester keeps its adoption.

Advance looks for a lost checkpoint only when the checkpoint that it needs cannot
be decoded. It goes back to the last readable checkpoint and decides from the
stage of that checkpoint:

| Last readable checkpoint | Continuation |
| --- | --- |
| A stage that starts no effect by itself, such as an assessment, a decision, a wait or a returned result | Apply the same transition again. |
| A recorded launch of a check whose original invocation can be collected | Collect that invocation. It is not started again. |
| A candidate capture | Stage the candidate again and run its checks. A candidate whose formatting was complete is not formatted again. A capture that continues a stopped validation or a corrected candidate starts from the current source, so its owner formats that source first. A complete passing batch for the identical candidate is reused. If a formatted file was edited after its capture record was lost, Advance refuses until the formatted content is restored. |
| Issued work whose result is retained | Apply the retained result again. The worker does nothing. |
| A selected commit that Git shows with the accepted parent and tree | Adopt that commit. |
| A stage that may have started a check, a formatter, work or a commit without proof | Stop with `UncertainEffect`. |

More than one lost checkpoint in a row is uncertain. A retained result that
cannot be applied to its source again, and a completed Session, are not supported.
Both keep the original refusal.

A recovery is saved as one new checkpoint. It records the readable revision, the
damaged revisions, the affected unit or request, the response and the effort. The
damaged records, earlier history, findings, receipts and repair counts stay as
they are. If the recovered checkpoint is the last readable one again, the next
loss stops with `NoNewEvidence`. A Session that was never recovered keeps its
saved form.

- **GoalTask.** Only the affected unit continues. Finished units keep their
  results, and the integrated checks of the whole Task stay required.
- **DelegateTask.** A destination that lost the acknowledgment of its commit
  returns that commit once. A requester that lost a received result waits for the
  same result again. Receipt never counts as adoption, which the requester still
  verifies independently. A refused result changes nothing: the same work stays
  assigned, and the corrected result uses the same Submit operation. Only
  GoalPhase examines a reference that names the refused version, as described in
  [Semantic result projection](semantic-result-submission.md). The other
  workflows do not examine such a reference and give it no meaning.
- **Standalone Fix and Standalone Review Fix.** The original failed check or the
  original review findings stay in the Session, together with its selected checks.
  Each entry closes under its own rule.

### RepositorySync

A synchronization that somebody else completed goes through the same decision. Its
records can be readable, so the result itself is the evidence.

- The branch, the clean checkout and the local, tracking and remote tips must
  agree, and the pushed content must contain the accepted candidate. Then the
  Session closes on the observed commit. No merge, commit or push is repeated.
- This closure applies only while the Session waits at `ReviewDecisionRequired`,
  `ReviewRepairRequired` or `RepairDecisionRequired`, as
  [the convergence contract](repository-sync-native-convergence.md#external-reconciliation-after-explicit-manual-git)
  defines.
- After an accepted review, a merge commit is adopted only if its saved intent is
  readable. Without that intent, Advance refuses and changes nothing, also when
  every ref already shows the accepted result. This happens with a store copy from
  before the intent, and when a person commits and pushes the merge before the next
  Advance. For the store copy, the storage owner restores the newer record.
  sm-workflow has no route yet for the merge that a person completed.
- Git never proves a check or a review. The closure names every check that failed,
  did not run or did not examine the pushed tree, and the missing review.
- If the recorded checks or the recorded review cannot be decoded, the closure
  names them as unread. They are not repeated and not assumed to have passed.
- A record that cannot be decoded while the synchronization is still in progress
  is not recovered. Advance returns the storage refusal and changes nothing until
  the storage owner restores the record. If readable history ends at a finished
  check, only the remaining checks run. The result of a started test is collected,
  and the test is not started again. If the history ends at a started inspection of
  the merge without a result, that inspection is uncertain and is not repeated.
- An unrelated tip, or content that lacks a requested change, stops with
  `UnrelatedEffect`. Advance writes nothing and reports the difference.

## Reuse of checks

After a changed Plan is adopted for the same Step and the same candidate, the
earlier check results are compared with the current selection in order. A result
is carried while all of these hold:

- the check succeeded, and every check before it in the original run succeeded;
- it is an ordinary compile or test check, and its definition is unchanged;
- its workspace, target and registered program are unchanged.

The first difference ends the carried run, and that check and every later one
run again. A removed check, such as a FixCheck that is no longer selected, does
not affect the others, and neither does a later check that failed. If nothing
can be carried, all checks run normally. Results of another candidate or Step
are never carried, even when the check names are equal. Checks that discover
their tests from metadata are not combined with carried results.

The number of carried results is saved with them, so a later replay does not
depend on the current programs. While a remaining check of that run has not
finished, the programs of the carried checks must stay registered. If one changes
in that time, Advance stops with the name of the check and starts nothing.
Restore the original program and Advance again. Adopting the same Plan again does
not run the carried check, so replace a program before the adoption or after the
run has finished.

Removing generated files, such as build output or intermediate notes, changes
neither the assignment nor any retained result. The same issued review continues.

## Executable specifications

- `WorkflowObligationReconstructionSpec`: the shared decision.
- `GoalPhaseObligationReconstructionSpec`: collection, wrong pairs, damaged
  records, consistent Sessions and next responses.
- `GoalPhaseReconstructionAdvanceSpec`: continuation of real Sessions after a
  damaged review, check or commit receipt, with interruptions and concurrent calls.
- `GoalPhaseEvidenceReuseSpec`: carried checks and a removed workspace.
- `GoalPhaseSubmissionCorrectionSpec`: corrected results and open findings. See
  [Semantic result projection](semantic-result-submission.md) for the format.
- `WorkflowReconstructionOwnersSpec`: GoalTask, DelegateTask and both Standalone
  Fix entries after a lost checkpoint, through their public operations.
- `RepositorySyncExternalReconstructionSpec`: an external synchronization with
  unread checks, and an unrelated tip.
- `NativeSessionReconstructionCliSpec`: every workflow through the installed
  command and the packaged candidate, one process for each operation. Each case
  loses a part of a real Session's record and then uses only public operations.
  Cases prepared by the independent reviewer are kept apart from the known ones.
- `NativeStandardSessionReconstructionCliSpec`: the GoalPhase cases again on a
  host without a runtime definition.
- `GoalPhaseStepPlanningContinuationSpec`: carried checks after an actual Plan
  revision, with unchanged and changed programs.
