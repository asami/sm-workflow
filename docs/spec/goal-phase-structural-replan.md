# Structural replan of an existing GoalPhase Session

A structural replan selects a new execution order within the existing Session.
It can insert work before a Step that has already been accepted under an older
Plan. The historical acceptance still records what passed under the old Plan.
The revised Plan determines which Steps count as accepted for the remaining
execution.

## Selection and native transition

The participant supplies a complete revised execution Plan. The proposal
selects registered checks, owned paths and acceptance conditions for each Step.
When the Phase uses selected planning documents, the runtime reads those
documents through the existing File capability. The public Markdown supplies
purpose and acceptance. Execution bindings come from the typed proposal and
the current host declarations.

The read-only description identifies the Session and current native frontier,
the old and proposed Plan revisions, the last accepted Git tip, and the
accepted Steps that can count toward the revised Plan. It identifies the first
Step that needs work, the old pending assignment being superseded and the
source of any outstanding execution uncertainty.

Call `GoalPhaseService.describeGoalPhaseRemainingPlan` with the Session and
a `proposal` tagged `sm-workflow.goal-phase-structural-replan.v1`. The proposal
contains `phasePath`, `checklistPath`, a complete raw Plan revision under
`revision`, and `endedWork`. The latter identifies the exact WorkOrder and
native revision under `work`, the `executorIdentity`, the actual
`terminalObservation` reference, a confirmed `termination`, and the assessed
`effect` of `retained-worktree-only`. The independent Human evidence includes
the same terminal observation reference. The existing `prepareEvidence`
kind `remaining-plan-adoption` prepares it. The adopter calls
`GoalPhaseService.adoptGoalPhaseRemainingPlan` with the original proposal,
the returned target, the actual rationale and the Human evidence reference.

The participant adopts a described replan through an independently admitted
Human directive. An issued but unfinished implementation may be superseded
only after its executing owner has confirmed termination and the host has
accounted for its effects. An unresolved native check, Git mutation, File
update or other in-flight or unknown effect blocks adoption. A known set of
uncommitted editor changes may remain in the worktree. The runtime records
supersession of the assignment without recording a submitted or accepted
implementation result. Native continuation storage owns the transition and
rejects a simultaneous completion or revision change. Repeating the same
adoption recollects the retained selection.
The eligible frontier is an ordinary pending Implementation with no active
repair reservation or repair count. Previously completed repair episodes
remain in the original Session history.

## Applicability of prior acceptance

Preserve the historical Step definitions, commits, reviews and check results,
including those that require requalification. Reuse applies only where the
revised requirements, selected checks, owned scope and prerequisite acceptance
are covered by the historical evidence. A change to any of those inputs
requires fresh qualification of the affected obligation. The description
reports fresh work and names the existing evidence that it can credit.

Git ancestry follows actual commit order across the replan. Execution order
follows the revised Step graph. The accepted physical tip remains the base for
new work even when only a shorter prefix qualifies under the revised Plan.
If the admitted branch has advanced linearly from that tip, the operation
reads each intervening commit and its changed paths. An intervening change in
an accepted Step's ownership ends the reusable prefix. The proven current
HEAD supplies the new physical base. A crossed branch, unknown ancestry, or
unsupported Git change cannot be adopted through this route.
The existing Session, original base and repair accounting remain available
through native history.

When Advance replays a Step closure, the standard runtime resolves its commit
program ordinal from the Plan active at that historical Closing transition.
Inserting a Step can change the ordinals in the revised Plan without changing
the ordinals of saved checks, attempts or commits. The saved receipts still
have to match their original closure input, ordinal and attempt. New closure
effects select their program from the current Plan.

Adoption appends the selection without staging, discarding, or committing
indexed or working-tree changes. Ordinary Advance issues the first Step that
still needs work. Later candidate capture uses that Step's admitted paths.
Existing edits outside those paths must be kept separate from the candidate
through the ordinary candidate boundary. Any required checks, independent
review and closure still belong to the revised Step.
