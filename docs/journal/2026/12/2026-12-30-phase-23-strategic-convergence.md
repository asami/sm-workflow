# Strategic convergence through the shared repair controller

[Phase 23](../../../phase/phase-23.md) · [Acceptance](../../../phase/phase-23-checklist.md)

## Where to connect

The four-observation detector in GoalPhaseRuntimeRepairControl.Context.stop
already distinguishes repeated findings, oscillation and sustained regression.
GoalPhaseOrderedProgression currently admits an ordinary repair only while the
trend is empty and budget remains. Otherwise it records a Decision. Trying to
submit another ordinary repair after this transition will hit the same guard.

Extract the decision about the next action into WorkflowDevelopmentController.
Keep the existing detector and pass its typed reason, comparable observations,
candidate, available authority and remaining allowance from the owning workflow.
For owners without equivalent observations, connect collection at the point
where the owner accepts a repair outcome. Missing history cannot prove divergence.
Do not parse user-facing reason strings. Keep the stored legacy Decision readable.

| Owner entry | Evidence and continuation to preserve |
| --- | --- |
| GoalPhase | Step or Phase finding, candidate, remaining checks and original Step |
| GoalTask | Task criteria, dependent units and integrated Task review |
| Standalone TestFix | Failing selection, actual test counts and post-edit rerun |
| Standalone ReviewFix | Finding identity, review scope and independent re-review |
| DelegateTask | Destination ownership, request scope, return and separate consumer adoption |
| RepositorySync | Merge candidate, validation references, Git effects and terminal readback |

A common decision must appear in each normal public trace. Compare the initial
and reopened response with its saved evidence. The RepositorySync case where
only the initial response attached validation references is a regression example.
A matching terminal status alone would have missed the absent reference.

## Decide from evidence

1. Build an inventory from the accepted plan revision, findings, checks, review
   and repair history. Use canonical finding IDs with owner and source references.
   Keep observations separately. Follow explicit prerequisite links from required
   criteria to a fixed point. A cycle with a required member stays blocking.
   Fetch missing links or evidence before classifying unresolved cases.
2. Apply deterministic dispositions first. Record routine Hygiene and future
   candidates with their original IDs. An out-of-scope improvement can remain
   open while the owner proceeds. A failed required check stays blocking even
   if a related issue was recorded elsewhere. Ask the user only for a specific
   unresolved choice, with consequences and supporting facts in Japanese.
3. Keep ordinary progress on the existing path. For a confirmed trend, stop
   ordinary repair before issuing more work. Check for an unresolved effect,
   an exhausted allowance, a competing Take Over or a change outside authority.
   Resolve those through the existing owner before considering a strategic retry.
   An advisory Fix Assessment alone cannot trigger that retry.
4. If eligible, evaluate one Astra replan before the ordinary stop becomes
   terminal. Use the existing decision owner for a retained, still actionable
   stop. Never reopen a terminal failure merely to run a new assessment.

## Route and execute

Reuse the [work-purpose contract](2026-12-29-work-purpose-model-routing.md).
sm-workflow supplies the purpose, difficulty and constraints. Textus AI selects
an eligible route. Routine strategy follows Phase 25.4. Divergence requires
Astra. Verify capability and budget before dispatch. An unavailable free
route permits a paid route only with actual separate authorization and budget.
Do not interpret an uncertain send as a refusal before dispatch.

Package the failing evidence, relevant source, prior approaches and why they
failed. Deduplicate shared excerpts. Use the selected route's byte and token
limits, reserving output. Allow bounded evidence retrieval for the same
assessment and candidate. Count every turn. If the provider cannot continue
the same assessment, retain an incomplete outcome. A missing fact never
authorizes a fresh strategic attempt.

Require a structured alternative containing cause, changed approach, affected
finding IDs, scope, evidence, verification and a progress criterion. Reject a
restatement of an attempted fix, stale candidate or a weakened check. The
runtime validates the criterion against the original obligations before editing.
For example, require the original failing test to execute and pass with no
new mandatory regression. A shorter diagnostic list from skipped tests fails.

Bind the adopted plan reference and actual instructions to the normal repair
request. Verify the rendered prompt contains the alternative and its checks.
Select execution through shared routing. Apply normal formatting, compile,
focused checks and independent review as applicable. A verified improvement
can resume ordinary work within the remaining allowance. Only the owner can
declare acceptance. A failed alternative returns the existing stop with evidence.

## Persist and reconstruct

Use the existing Session and repair sequence, scoped by owner and original
trigger. Persist the trigger once. A new candidate after editing, provider
change, process restart or new observation of that trigger cannot mint another
Astra opportunity. Bind each decision to the candidate and plan revision it
actually examined. Reassess applicability after change without replaying effects.

Persist intent before dispatch, observed response, admitted plan, charged
repair identity and validation references through existing owner transitions.
Use conditional writes on the owner revision. On a race, reload the accepted
transition. Reuse the Phase 37 assessment on ordinary Advance. Reconcile
uncertain effects before issuing work. Resume missing validation only. Count
the edit once through admitRepairC, including an unsuccessful attempt.
Assessment itself does not consume an edit. No automatic window renewal.

Use the canonical finding and destination reference for idempotent handoff.
After interruption, reconcile an existing destination before writing again.
Keep proposals, adopted transfers and verified resolutions distinct.

## Compare matched cases

Start with attributable incidents from Phase 17 repair loops, Phase 36
failed-test repairs and RepositorySync readback. Record which cases actually
contain divergence. Use controlled fixtures for missing branches and label
them separately. Never replay live pushes or mutate closed Sessions.

Match starting candidate, acceptance, checks, available models and budget.
Report by owner and case the number of repairs, repeated findings, Human
prompts, AI calls, total tokens across turns, elapsed time, observed cost,
remaining blockers and accepted outcomes per eligible case. Report unknown
cost as unavailable. Compare a real installed strategy-to-repair result with
the baseline. Independently check known defects and negative controls.
Retain evidence under the task's evidence store and link it from acceptance.
