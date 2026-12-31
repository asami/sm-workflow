# Phase 23: Strategic Phase Convergence

Status: planned; no implementation, Session or acceptance claimed.
Selected: 2026-11-19 (Asia/Tokyo)
Owner: sm-workflow-dev development (development branch)
[Implementation journal](../journal/2026/12/2026-12-30-phase-23-strategic-convergence.md)
Scheduled: after [Phase 36](phase-36.md) and before [Phase 28.3](phase-28.3.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
Predecessors: Phase 9 Acceptance-Bounded Convergence and Provider Routing; Phase 18 Tool-Neutral Validation.
Checklist: [Phase 23 acceptance](phase-23-checklist.md).

## Purpose

Help a running Goal Phase converge by **strategically disposing of findings**, rather than repeatedly repairing every observed issue in the current Phase. Preserve the adopted Usage Contract and Effective Acceptance Boundary. Propose whether each finding must remain in the current Phase, is nonblocking Hygiene, is a Future Enhancement, or belongs to a separately planned Stabilization Phase. The purpose is not to conceal defects, manufacture PASS or force closure.

Astra is an optional high-capability **strategic assessor** for ambiguous multi-issue disposition. The bounded divergence recovery below is a separate task class that requires Astra if dispatched. It does not implement fixes, change acceptance criteria, approve its own proposals or control Workflow state. Deterministic evidence and inexpensive classification come first. Use Astra only when its expected benefit warrants the cost.

## Scope and ownership

- [Phase 17](phase-17.md) supplies the common controller. GoalPhase, GoalTask,
  Standalone TestFix, Standalone ReviewFix, DelegateTask and RepositorySync
  share assessment and recovery policy. Each owner keeps its scope, checks,
  authority, counters and completion rules.
- [Phase 37](phase-37.md) supplies reconstruction on ordinary Advance.
  [Phase 33](phase-33.md) and [Phase 36](phase-36.md) supply AI routing,
  evidence selection and admission. Verify actual use at every entry point.


- **Phase 9** supplies actual convergence observations, required/optional boundary interpretation, provider-routing capability and bounded Take Over. Do not rebuild it here.
- **Phase 18** supplies tool-neutral validation evidence for SBT, project-declared checks and Flutter. Preserve its selected priority and independent acceptance.
- **Phase 23** adds cross-finding strategic assessment, explicit disposition proposals, dependency/blocker checks and handoff to existing approval/journal/plan processes.
- Existing GoalPhase Fix Assessment remains advisory; its PROGRESSING/STALLED/REGRESSING/BLOCKED values are signals, not automatic authority.
- Reuse existing Candidate–Admission, Human decisions, Journal finding identity, Hygiene and Development Candidate mechanisms. No new planning engine, approval gate or issue database.

## Disposition contract

For each identified finding, retain original ID, origin, severity, source evidence, required acceptance criterion (if any), dependencies, proposed destination, rationale, risks, confidence and review/approval status.

Destinations:
1. **CURRENT**: required to satisfy the adopted acceptance boundary or protect mandatory correctness/security. Remains blocking until genuinely resolved or an authorized plan change.
2. **HYGIENE**: nonblocking maintenance/cleanup with explicit ownership and evidence; never reclassify a real defect as cosmetic.
3. **FUTURE_ENHANCEMENT**: new or expanded functionality outside the adopted scope; propose an explicit future development candidate.
4. **STABILIZATION**: deferred robustness, extended integration/qualification or hard residual work, only when not required for current acceptance. The existing Phase 22 is a specific stabilization owner for transferred Phase 8 residuals, **not** a universal sink for all future findings.
5. **UNDECIDED**: insufficient evidence, conflicting constraints or dependency uncertainty; keep visible and require further decision.

A destination is a *proposal*, not an accepted reassignment. A transferred finding is not resolved, passed or removed from history. Record target owner/phase when selected; do not invent one.

## Minimal execution route

1. Trigger only on meaningful observed stall/regression, repeated repair, scope expansion or an explicit Human request; never invoke Astra for every Step.
2. Deterministically collect the adopted goal/acceptance boundary, typed findings, actual tests/lint/review evidence, attempts and existing planned destinations into a compact, reproducible Context Package. Packaging must not require costly AI. Optional packaging assistance is limited to Local LLM or Luna under a strict budget.
3. Apply clear deterministic rules for required blockers and known nonblocking candidates. For ambiguous strategic cases use the admitted Phase 25.4 strategy route. Acquire missing evidence first and retain UNDECIDED if uncertainty persists.
4. Return a typed proposal: per-finding disposition, evidence, dependency impact, why current acceptance is preserved, unresolved questions, recommended next actions, and estimated value of reassignment.
5. Use ordinary Admission for covered repairs, in-scope changes of approach and recording nonblocking candidates. Seek a Human decision only for unresolved choices such as a new purpose, expanded authority or changed mandatory acceptance. Preserve external planning ownership and existing approval evidence.
6. After authorized adoption, record/reconcile canonical Journal and development-candidate references, preserving identities, provenance, open/closed state and actual evidence. Continue current Phase only against its genuine remaining blockers.

For steps 3–5 reuse the request construction, typed-result handling and
Japanese user presentation qualified by [Phase 24 Q1](phase-24.md#q1-language-verification-within-p24-05).
Write the assessment instructions and disposition rationale in English. Carry
approval quotations and log excerpts verbatim and retain finding IDs and
disposition values. Present the recommendation and any question to the user in
Japanese through the same path.

## Safety and cost constraints

- Required checks, tests, security and Usage Contract behavior cannot be deferred solely to accelerate closure.
- Unverified, failed or UNKNOWN outcomes remain truthful; accepted prior Steps and repair counters are not rewritten or reset.
- Do not create recursive review/assurance work to validate the classifier itself.
- Do not invoke Astra just to label routine Hygiene or restate existing rules.
- Bound context bytes/tokens, invocation count, estimated spend and fallback; record provider/model and usage via existing accounting.
- Strategic assessment may recommend changing direction, Take Over or stopping, but those are proposals governed by existing authorities.

## Bounded divergence recovery (P23-05)

When the existing runtime detects sustained divergence, stop the ordinary
repair loop first. Do not change its detector, counters, hard limits, or
terminal failure rule. If the current repair boundary still allows a retry,
consider one strategic replan for that repair sequence. This is an
**Astra-required** task class: entitlement and cost choose the route, not the
model. Routine strategic judgment keeps the Phase 25.4 default.

- Build the bounded Context Package from the adopted goal, permitted scope,
  acceptance criteria, current diagnostics and diff, relevant source evidence,
  and the previous attempts and results. Keep the evidence needed to decide;
  do not silently truncate it to qualify for a route.
- Prefer a verified eligible free Astra route only if the complete required
  context fits and quota admission succeeds. Otherwise use Astra on a
  separately authorized paid route only if the same context fits, admission
  confirms remaining budget, and applicable controls allow the dispatch.
  An uncertain dispatch or usage result is not permission to dispatch again.
  If neither route qualifies, record the reason and stop. Never substitute
  Sol, Terra, or another model for this assessment.
- Astra may return one materially different, testable plan within the current
  scope, with its evidence, proposed action and progress criterion, or decline.
  Astra neither edits files nor changes workflow authority. If admitted, the
  shared execution route selects the implementer by purpose, difficulty and
  available capability. Attempt the plan once within the remaining repair budget. The runtime applies the existing deterministic validation and
  Admission. No admissible plan or no verified progress leaves the existing
  failure in place with the reason. No repeat Astra dispatch or counter reset
  is allowed, including after resumption.

See [Phase 25.4](phase-25.4.md#p254-06--strategic-judgement-and-task-design)
for the general strategy default and [Phase 25.3](phase-25.3.md) for free-quota
admission. This task class does not authorize paid access or more spending.

## Controller integration

The owner supplies the observed stop reason. For GoalPhase use the existing
four comparable observations for recurrence, oscillation or regression.
Distinguish these from exhaustion, missing evidence and uncertain effects.
Evaluate the alternative after stopping ordinary repair and before final
failure. Preserve existing Take Over decisions and prevent parallel retries.
A replan consumes no edit. Its one repair counts against the existing window
(default ten). Verify the original failure against the admitted progress
criterion and check for new blockers. Improvement permits ordinary continuation.
Only the original acceptance checks can establish completion.

On ordinary Advance recover the same trigger, admitted plan and charged repair.
Neither restart nor candidate change grants another strategic retry in that
sequence. Check the candidate before applying a plan. Preserve earlier valid
checks and run the outstanding or affected checks through the existing owner.

## Delivery order

Step keys S01–S12 are execution units. P23-01 through P23-15 remain stable
acceptance IDs. The checklist maps each Step to its conditions.

| Step | Delivery |
| --- | --- |
| S01 — Map current entry points | Trace each caller from failure to admission and closure. Identify bypasses of the Phase 17 controller and capture baseline cases before changing behavior. |
| S02 — Build the inventory | Join current findings to checks, attempts, dependencies and accepted criteria using retained identities. Preserve distinct occurrences and earlier evidence. |
| S03 — Classify blockers | Apply the five dispositions deterministically. Propagate required dependencies and flag incomplete evidence before proposing a transfer. |
| S04 — Prepare bounded evidence | Reuse Phase 30 selection and Phase 36 packaging. Fetch missing evidence against the same candidate within route limits. |
| S05 — Assess strategy | Separate routine disposition from the Astra-only alternative after sustained divergence. Validate the typed proposal and its measurable progress criterion. |
| S06 — Connect shared repair control | Use the Phase 17 controller for eligibility, one admitted repair, post-edit checks and progress evaluation. Keep each owner's final decision. |
| S07 — Apply existing authority | Automatically admit covered decisions. Route only unresolved changes of purpose, authority or acceptance to the proper decision owner. |
| S08 — Record handoffs | Use canonical findings and development candidates. Select bounded Hygiene work for an eligible future plan with separate acceptance. |
| S09 — Recover interrupted decisions | Use Phase 37 reconstruction across assessment, dispatch, adoption, repair and validation. Retain the original sequence and its spent allowance. |
| S10 — Qualify every entry | Exercise the six public entry points through installed operations. Check initial execution and reopened results against the same shared policy. |
| S11 — Measure convergence | Replay retained incidents in controlled candidates against the baseline. Compare matched outcomes and report unresolved cases. |
| S12 — Integrate and deliver | Run Phase-wide validation and independent review. Publish locally through the normal release route and verify the installed result. |

## Dependencies and limits

Follow Phase 36 and precede Phase 21. Reuse the Phase 9 and 18 contracts.
S01 identifies the concrete existing admission, Journal, candidate and provider
interfaces and records any missing capability. Keep one controller and one
finding history. Strategy produces proposals only. Execution belongs to the
existing repair workflow. Planning remains with its authorized owner.

## Hygiene selection during stabilization planning — 2026-11-19

A strategic disposition to HYGIENE retains the finding as **open, nonblocking, attributable work** rather than silently fixing or deleting it. When planning a future Stabilization Phase, collect eligible accumulated Hygiene candidates from the existing canonical Journal, including oversized handwritten source-file warnings originating in Phase 9. Select a **bounded subset** based on maintainability impact, expected reduction in AI context/processing cost, dependencies, change risk, and cost/benefit. Record which findings are selected, their destination/owner and acceptance conditions; keep unselected Hygiene open for later consideration.

The Stabilization Phase must have its **own fixed Effective Acceptance Boundary**. Do not import every Hygiene item automatically, convert a warning into a mandatory source split, or let cleanup work recursively expand closure requirements. File splitting may affect Scala visibility, given/implicit resolution, initialization and contracts; require appropriate validation and normal Admission. Existing mandatory defects remain CURRENT and cannot be reclassified as optional Hygiene.

Lifecycle: discover/record during ordinary development -> assess as nonblocking Hygiene where justified -> select a bounded set when creating stabilization work -> implement and verify through ordinary controls -> update original canonical findings without duplicates. This is a planning/handoff policy, not a second backlog system or an authorization for autonomous Phase creation.
