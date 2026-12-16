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

### P38-02 — Dispatch and start on the destination host

Return the exact recipient and prepared payload to the chat adapter. Record
the real transport outcome. The receiving runtime validates the request and
starts or resumes independent destination work on its own registered host.

### P38-03 — Receive the outcome and continue the requester

Prepare the return from retained destination results. Match incoming replies,
record the applicable observation and continue the correct owner. Keep
explicit artifact adoption and consumer integration checks independent.

### P38-04 — Share wait and recovery decisions across callers

Use Phase 37 reconstruction for interrupted delivery and paired continuation.
Generate the outstanding list, wait target, cursor and next action from
retained observations. Apply the caller matrix in the journal to all seven
sm-* entry points. Preserve workflow-specific validation and closure.

### P38-05 — Qualify the installed contracts

Align the public specifications, packaged skills, installed callers and
shared host contract. Replay the Phase 34 dependency handoff as a controlled
two-chat scenario using normal installed entry points and independent review.

## Handoff

Close against the [checklist](phase-38-checklist.md). Pass the retained
candidate and validation references to [Phase 36](phase-36.md) for diagnostic
enrichment. Phase 38 can qualify with the existing compiler baseline.
