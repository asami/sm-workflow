# Phase 38: Runtime-managed DelegateTask and cross-chat continuation

Status: planned, execution not started
Planned: 2026-12-15 (Asia/Tokyo)
Schedule: after [Phase 40](phase-40.md), before [Phase 25.6](phase-25.6.md). Rescheduled 2026-12-25 to put AI cost reduction first.
Checklist: [Phase 38 acceptance](phase-38-checklist.md)
Design rationale: [Runtime orchestration](../journal/2026/12/2026-12-15-delegate-task-runtime-orchestration.md)

## Goal

A caller states the intended outcome and supplies genuine semantic decisions.
sm-workflow owns request construction, correlation, delivery state, recovery
and continuation. Codex performs chat transport and presents the returned
status. Closing and reopening a chat must preserve the same next action.

Extend the [delivery lifecycle](../spec/delegate-task.md) and the
[public caller](../spec/native-delegate-task-caller.md). Reuse existing
Sessions and the shared controller. Keep execution on the destination host
and integration on the requesting host.

## Delivery order

### P38-01 — Generate the request from intent

Accept the requested outcome, scope, ordered acceptance conditions and actual
authority through one public entry. Resolve host registrations and the existing
delivery choice. Build and retain both sides of the request inside sm-workflow.
Use P17-07 for execution and P17-08 for delivery.

Keep semantic choices with the user or AI. Derive Session and WorkOrder
identities, revisions, destination, workspace bindings, evidence references,
launch arguments and the next operation from the admitted request and owner
state. Ask only for missing decisions or external facts. Map each control
field to its source and consumer for the [P22-20 inventory](phase-22.md#p22-20--workflow-state-integrity).

### P38-02 — Dispatch and start on the destination host

Return the exact recipient and prepared payload to the chat adapter. Record
the real transport outcome. The receiving runtime validates the request and
starts or resumes independent destination work on its own registered host.

Pass the prepared argument object directly through the adapter or resolve a
runtime-issued reference at the receiving boundary. Do not require AI to
copy paths, reconstruct JSON or infer control values from a status message.
Resolve host-local files on the owning host. Refuse a stale, foreign or
unresolvable handoff before dispatch or destination mutation as applicable.
Keep the pending request available for correction. Distinguish delivery,
worker launch and the [Phase 17 work start acknowledgement](phase-17.md#work-start-acknowledgement).

Deliver through Codex first. Keep chat transport behind a replaceable
adapter, so that Claude Code can be added later without changes to request
construction, delivery state or recovery. This Phase does not implement
the Claude Code transport.

Show the active request and the order of the waiting requests for each
destination chat. Derive both from the retained queue. The queue keeps its
current order.

### P38-03 — Receive the outcome and continue the requester

Prepare the return from retained destination results. Match incoming replies,
record the applicable observation and continue the correct owner. Keep
explicit artifact adoption and consumer integration checks independent.

Apply the same mechanical transfer to result submission, acknowledgement
and continuation. Correlate the typed result with the issued attempt and
current owner revision. Resolve missing control data through the owner.
If the host cannot transport a prepared value or reference, retain the
request and report the missing capability without asking AI to transcribe it.

### P38-04 — Share wait and recovery decisions across callers

Use Phase 37 reconstruction for interrupted delivery and paired continuation.
Generate the outstanding list, wait target, cursor and next action from
retained observations. Apply the caller matrix in the journal to all seven
sm-* entry points. Preserve workflow-specific validation and closure.
Exercise the common transfer contract wherever these callers issue work,
send results or resume. Keep local operations local.

### P38-05 — Qualify the installed contracts

Align the public specifications, packaged skills, installed callers and
shared host contract. Replay the Phase 34 dependency handoff as a controlled
two-chat scenario using normal installed entry points and independent review.

### P38-06 — Qualify free and local routes for delegated work

Resolve the review and repair references of a DelegateTask on its
destination host against the issued candidate and scope. Start from the
[P36-08](phase-36.md#p36-08--separate-route-eligibility-from-payload-construction) classification of absent, unreadable, stale and
out-of-scope references. Supply the authorized excerpts to the evidence
form, routing, splitting and admission of [Phase 36](phase-36.md) unchanged. Until this Step is delivered, delegated reviews and
repairs continue on the caller's route.

## Future consideration

These ideas are outside the acceptance conditions. Reconsider them if the
present operation causes a problem in actual use.

- **Representative chat:** register one representative chat for each project
  and send every request there. Today the user chooses the representative
  chat, and sm-workflow does not manage it.
- **Direct work beside the representative:** notify the user, or stop, when
  direct `sm-*` work starts while the representative is active. Stopping needs
  an explicit exception to the shared `workbench-control.md` rule and cannot
  prevent manual edits.

## Handoff

Close against the [checklist](phase-38-checklist.md). Pass the retained
validation references and delegated-route results to [Phase 25.6](phase-25.6.md).
