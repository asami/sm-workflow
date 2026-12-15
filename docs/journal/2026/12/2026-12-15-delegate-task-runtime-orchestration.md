# Runtime ownership of delegated work and chat continuation

2026-12-15 · [Phase 38](../../../phase/phase-38.md) · [Acceptance](../../../phase/phase-38-checklist.md)

## Why follow Phase 37

The [current caller](../../../spec/native-delegate-task-caller.md) assembles
start material and selects delivery observations. Several skills reconstruct
outstanding work from chat context. A correct reply can therefore reach the
chat while the issuing Session still waits. A second Advance can also repeat
a continuation already paired with submission. P17-07 supplies execution,
P17-08 supplies the delivery contract and P37-04 reconstructs owner state.
Use these to compute one next action from durable facts at each boundary.

## Caller inventory and proposed migration

| Caller | Management to move into the runtime | Responsibility retained by the caller |
| --- | --- | --- |
| sm-delegate-task | Request construction, destination input, dispatch and return matching, delivery event selection and continuation | Express intent and convey actual messages |
| sm-goal-phase | Link an issued dependency to its requester and resume the original Step | Explain the dependency and assess semantic findings |
| sm-goal-task | Resolve the retained delivery and JAR choice and resume the Task | Supply explicit choices and task requirements |
| sm-test-fix and sm-review-fix | Correlate pending replies and resume the owning fix | Diagnose the test or review finding |
| sm-split-phase | Reuse a pending wait and retained partition frontier | Answer outstanding semantic gaps |
| sm-repository-sync | Select aggregate or child continuation and detect a completed paired Advance | Resolve issued semantic conflicts or policy choices |

Apply wait handling only where a caller already has an authorized chat
dependency. RepositorySync shares the continuation decision, retaining its
own synchronization protocol. Keep independent maintenance messages on their
existing route. Avoid creating a DelegateTask for every host interaction.

## Implementation sketch

The following actions describe proposed public behavior. Keep the existing
[DelegateTask operations](../../../spec/delegate-task.md) as the underlying
execution and persistence boundary.

1. **Resolve intent.** Accept the outcome, component, permitted scope,
   ordered criteria, exclusions, required validation and publication,
   actual user direction and designated return audience. Derive defaults
   from the issuing work and registered policies. Bind the original authority
   reference, permitted operations and shareable fields to the request.
   Reuse them for covered follow-up repairs. Ask for a genuine new purpose
   or additional permission only when existing authority cannot resolve it.
2. **Prepare once.** Key the request by issuing owner, work identity and
   logical request revision. For standalone work retain a runtime-issued
   request identity from initial admission. Use DelegateTask.sessionIdentity
   and destinationInputC to derive the destination contract. Persist the
   mapping and prepared send intent before transport. Build the versioned
   message with requester, destination, request reference, revision, expected
   return and allowed content. Carry bounded content inline or supply a
   recipient-readable reference. Resolve missing material against the same
   revision without assuming a shared filesystem.
3. **Transport.** Return a typed action such as Send, Wait, PresentDecision
   or Complete. The adapter sends the supplied body verbatim to the named
   chat and passes back the actual outcome and available host references.
   For inbound messages pass the original body and transport metadata.
   Validate observed sender, recipient and request binding against retained
   records. Message text alone cannot authorize new operations. Generate
   dispatch-observed internally from actual evidence.
4. **Receive and execute.** On the destination host, reserve the request
   identity before preparing Start. Reconcile an existing reservation with
   the actual local Session. Use prepareDelegateTaskStart and startDelegateTask
   internally with destination-local registration. Use ordinary Advance and
   work-result submission for implementation, validation, review and authorized
   commit or publication. A busy destination returns a pending disposition.
   Keep the original owner and suppress duplicates.
5. **Return.** Derive the outbound reply from returnedC and retained checks,
   publication references and outstanding issues. ReturnReady records local
   readiness. Record actual delivery separately. On the requester use observeC
   and DelegateTaskDeliveryService to derive the applicable observation,
   sourceReference and rationale. A matching assigned-chat completion takes
   completion-received and ordinary advanceDelegateTask. A retained
   ResultReceived can advance directly. Explicit adoption still verifies
   independent evidence against the exact target. Preserve consumer checks.
6. **Continue once.** Persist each observation with its owner revision and
   transport identity using conditional writes. Resolve concurrent duplicates
   by rereading the winning state. Consume the returned continuation if already
   advanced. Otherwise resume through the owning public operation. Reconstruct
   pending actions on ordinary re-entry from both the observation and current
   owner state. Do not require an atomic transaction across hosts.

## Waiting and failure cases

Codex calls wait_threads with the supplied destination and last usable cursor.
Record received messages before moving the cursor past them. On timeout
continue the same wait. Keep notification-only delivery resumable on reply.
Generate progress and the pending list from retained requests, respecting
progress OFF by default. Preserve the original language of approvals and logs,
use English for new machine exchanges and Japanese for user-facing questions.

| Observation | Runtime decision |
| --- | --- |
| Refused before send | Preserve intent and retry after the known setup issue clears |
| Send outcome uncertain | Correlate observed delivery, destination state or reply before permitting another send. Keep unresolved effects visible |
| Acknowledgement, partial work or progress | Keep waiting or surface the specific missing prerequisite |
| Duplicate, out-of-order or unrelated reply | Retain attribution, deduplicate and leave unrelated owners untouched |
| Correction within authority | Bind a revision to the existing request and retain earlier results and successful checks |
| Missing legacy reference | Apply Phase 37 reconstruction and request only indispensable missing evidence |
| Consumed reply followed by restart | Read the current WorkOrder or terminal result and avoid replaying the effect |

## Qualification

Use a controlled pair of existing authorized chats and separate host contexts.
Capture the actual sequence of generated requests, receipts, destination work,
publication when required, requester acceptance and consumer verification.
Inject interruption before and after each persisted boundary. Compare observed
operations with expected counts per request, including two in flight to one
destination. Exercise each caller in the matrix and an old Session against the
installed version. Include a denied scope expansion and mismatched artifact
as negative controls. Retain measurements and evidence in the task evidence
store. Publish the matching host contract and skill changes with the runtime.
