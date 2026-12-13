# Force closure bug fixes

Date: 2026-12-11 (Asia/Tokyo)

## Phase force closure

The standard runtime could not dispatch the public force-closure service
during the manual closure of Phase 33. The existing service closed the
original Session through the explicitly configured runtime composition.
The fix should make the same operation available through the standard route
with the owning host's configured evidence and storage permissions.
[Phase 33 closure](../../../phase/phase-33.md#manual-closure) ·
[Force closure contract](../../../spec/workflow-force-closure.md)

Use a Phase with a pending Step review to check that the standard runtime
accepts the exact Human direction, retains the prior history and incomplete
work, and reports `ForcedClosed` on readback. Check that a delayed result
leaves the recorded closure intact.

## Step force closure

Investigate closing the current Step by Human direction within a GoalPhase.
Check how the runtime represents the outcome, preserves the Step's existing
results and unfinished work, and handles a result that arrives after closure.

Determine how the enclosing Phase should proceed when later Steps depend on
unfinished work. Capture that decision before selecting the fix and cover
both cases, with and without a dependent Step.

## Open bug, 2026-12-12 — P34 DelegateTask handoff and waiting

For `P34-CNCF-SCALA-TOOL-DSL`, sm-workflow-dev sent CNCF the work description
and request ID in the first chat message. CNCF received it but lacked the
adopted destination input needed for Start. A proposed reply with additional
repository and Session information was denied. The user was then asked to
authorize even a request for the missing input. The requester later sent the
input separately and waited for a Start acknowledgment. Users prompted status
checks before the requester established that the JAR had been published and
that Metals/BSP qualification had failed. Formal delivery remains pending.

### Proposed repair

1. In the requester-side dispatch path used by sm-delegate-task, construct
   the first chat message from the saved Dispatch. Include the assignment,
   exact destination input or destination-readable reference, original
   authority reference, return chat and permitted reply fields. Verify the
   outgoing message contains these before recording it as sent. Keep
   dispatch observation with the requester. Reuse the same request ID.
2. On incomplete intake, recover the missing input from the existing request
   or ask its owner for that item over the authorized return route. After a
   sharing denial, retain the denial and omit unrelated local details. Ask
   the user only if the essential item itself requires additional permission.
3. After sending, enter the existing parent-owned wait with the destination
   thread and cursor. Resume after routine timeouts. A Start acknowledgment
   is optional. Reconcile a blocker or completion with the same request on
   wakeup. Within the authorized reply scope, convey the failed condition,
   next owner and pending work. Keep publication, qualification and formal
   acceptance distinct. Preserve an explicitly selected notification-only mode.

### Regression through both chats

Exercise the ordinary requester and destination entry points. Require Start
from the first message, one destination Session, and continued waiting when
the Start notice is omitted. Inject a qualification failure after publication:
the requester must identify the failed check and its owner without a user
status prompt, while delivery stays pending. Also cover an incomplete handoff
and a denied overbroad reply. Recover through the permitted minimal exchange
without duplicate Dispatch or Start. On a later successful delivery, record
the return once and advance the original requester Session.

P34 evidence: `phase-34-01a26252/cncf-delegate/dispatch-response.json`,
`destination-input.json` and `dispatch-observation-response.json` under the
requester's `target/sm-workflow/host/inputs/`; `live-tool-qualification-outcome.json`
and `advance-delivery-decision-response.json` under CNCF's
`target/sm-workflow/p34-cncf-scala-tool-dsl-host/`.

### Subsequent P34 handoffs

For the worktree-apply request, CNCF reported commit `09f6400c` and
ReturnReady. The user then asked CNCF to share it; CNCF sent the return and
the requester recorded adoption. Exercise that transition with the original
return destination and sharing scope, with no additional user message.

For the separate BSP target discovery request, the P34 host initially
lacked the requested publication configuration. After the host update,
Start still returned 409: the destination input used repository identity
`goldenport-cncf` as componentIdentity while the registered publication
component was `org.goldenport.cncf`. Bind the field from the destination's
registered component. When it cannot be resolved, exchange the missing
identity before dispatch. Test with distinct repository and component names.
Keep host grant changes subject to their existing authority. The corrected
request delivered commit `87affa57` and the requester resumed P34-01.
The subsequent test-inventory revision error belongs to that Phase.

Evidence under the requester's Phase 34 host inputs:
`cncf-delegate-worktree-apply/advance-after-completion-response.json` and
`cncf-delegate-bsp-target-discovery/component-correction/advance-after-completion-response.json`.
