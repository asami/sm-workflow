# Phase 38: Runtime-managed DelegateTask and cross-chat continuation

Status: planned, execution not started
Planned: 2026-12-15 (Asia/Tokyo)
Schedule: [Phase 17](phase-17.md) → [Phase 37](phase-37.md) → Phase 38 → [Phase 36](phase-36.md) → [Phase 35](phase-35.md).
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

## Handoff

Close against the [checklist](phase-38-checklist.md). Pass the retained
candidate and validation references to [Phase 36](phase-36.md) for diagnostic
enrichment. Phase 38 can qualify with the existing compiler baseline.
