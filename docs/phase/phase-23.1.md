# Phase 23.1: Strategic Convergence Handoffs and Qualification

Status: planned, execution not started
Schedule: after [Phase 23](phase-23.md), slot pending in the [roadmap](README.md).
Checklist: [Phase 23.1 acceptance](phase-23.1-checklist.md)

## Goal

Finish the Journal handoff, prove that the six development entry points use
the shared convergence policy, and measure whether it reduces repeated work
without losing blockers. Qualify the installed result independently.

## Scope from Phase 23

Use the [original checklist](phase-23-checklist.md) and the recorded transfer
in `followup-scope.json` from the Scala 3.3.8 close. Phase 23.1 owns S08 and
S10–S12. The transferred Phase criteria are P23-10, P23-11 and P23-13 through
P23-15. Shared criteria below apply only to the named follow-up behavior.

Reuse accepted S01–S07 work and applicable S09 recovery evidence. Phase 23
retains the S09 implementation and recovery tests. The remaining S09 check
belongs to P231-02.a and is open at handoff.
Keep S05 issue-18 with its original Phase evaluation unless reassigned there.
Phase 23 closes its retained scope independently. Phase 28.3 can proceed
before this follow-up.

## P231-01 — Complete Journal handoffs (S08)

Reconcile the preserved implementation, separate CML heading change, failed
Compile and uncertain repair `ordered-repair:3690` against the current source.
Use the recorded disposition or supported recovery to establish actual effects
before applying any missing change. Verify the CML operation, generated help,
Journal service and retained readback together.

Preserve canonical finding identities across repeated handoffs. Select a
bounded set of Hygiene items for stabilization using impact, dependencies,
risk and expected benefit. Give each selected item an owner, destination and
independent acceptance conditions. Keep other items open and nonblocking.
Use Phase 22 only for work within its stated remit.

## P231-02 — Qualify the six installed entry points (S09 follow-up and S10)

For DelegateTask, persist the requester’s adoption of a returned result.
Reopen that requester Session twice from the real store. Compare the result
reference and adoption count before and after each reopen. Require the same
result and exactly one adoption throughout. Reuse this trace for S10.

Use the shared controller and the applicable S09 recovery results. Exercise
GoalPhase, GoalTask, Standalone TestFix, Standalone ReviewFix, DelegateTask
and RepositorySync through installed operations. Trace a representative
decision through each caller's checks and final disposition, then reopen it.
Use a negative case per caller to expose bypasses that yield the same status.
Reuse common policy tests and run only missing caller-specific coverage.

## P231-03 — Measure convergence (S11)

Use the incidents inventoried in `deferred-s11-baseline.json` to select
comparable cases. Establish a matched baseline where historical inputs lack
a paired result. Replay the same failure, candidate, acceptance conditions and
repair allowance under both policies. Count all attempts through final
disposition. Compare cost and outcomes, inspect known defects independently
and explain regressions before drawing a conclusion.

## P231-04 — Integrate and deliver (S12)

Run Compile and ADMISSION for changed Step candidates. At Phase closure,
run the applicable full validation and independent integrated review on the
final candidate. Publish locally through the ordinary release route and
verify that the installed CLI loads the delivered version, handles a normal
request and reopens its result. Record remaining findings and their owners.
