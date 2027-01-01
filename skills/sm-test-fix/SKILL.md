---
name: sm-test-fix
description: Repair one authorized single-repository test or compiler failure through the native standalone FIX runtime.
---

Follow the [workflow message language contract](../../docs/spec/native-host-execution.md#workflow-message-language).
Default to English for new workflow/AI requests and results. Use Japanese for
user-facing reports and questions. Preserve approvals and logs in their original language and wording.

## Shared Journal operations

For a concrete Journal recording or lookup purpose, use the
[semantic-entry contract](../../docs/spec/development-journal-semantic-entries.md).
Decision, Issue and Handoff use the delivered public operations; keep immutable
Entry reads, actual references and Workflow acceptance separate.

## Compact runtime responses

When an issued response contains retained references, follow the shared
[retained response contract](../../docs/spec/native-host-execution.md#retained-responses-and-prepared-imports).
Read only needed exact owner revisions; keep the original issued context and
return contract. A reference or successful detail read is not workflow acceptance.


## Show who is working

Show the preparation and matching return/error for each
[sm-workflow call](../../docs/spec/native-host-execution.md#chat-progress-indicators).
Show each [subagent dispatch and result receipt](../../docs/spec/native-host-execution.md#subagent-call-display)
as its own chat update.

Use the shared [AI activity quick start](../../docs/spec/native-host-execution.md#ai-activity-quick-start)
for the renderer location and actual chat forwarding.

Before each authorized subagent spawn/resume, announce `subagent依頼：` with
the request name, task/role, scope, expected result, and selected model ID and
reasoning effort. Include these in chat before the tool call. Follow the shared
[request and result pairing](../../docs/spec/native-host-execution.md#subagent-call-display);
the later generated dispatch/receipt markers do not replace this pre-call notice.

Apply the [activity transitions](../../docs/spec/native-host-execution.md#caller-activity-transitions)
from the first actual work segment, including a resumed turn. Parent-only
investigation, planning, editing or repair needs `actor=parent, event=working`
in the first ordinary progress update for that segment; do not wait for a
subagent call, runtime response or code edit to trigger it.
For a subagent, forward dispatch/resume and paired results, and also forward
`actor=subagent, event=working` when existing tool output or a worker message
establishes active work. The generated **🤖 ✨ AI作業中** indication must not
be replaced by dispatch-only text or an `Agent Use` block. Unknown start is not
active work. Parent work uses the generated **🤖 🛠️ 親AI作業中** indication.
Use the bundled renderer and forward `presentation.commentary` verbatim to
chat: tool stdout alone is not a user-facing commentary message. End the active
indication at actual waiting/result/control-transfer boundaries in the ordinary
update; waiting alone is not parent work. Do not repeat unchanged status or
create extra AI calls, monitoring or business Operations for these indications.

Periodic separate-chat progress reporting OFF does not disable these actor
transitions. `Agent Use` and tool stdout alone do not deliver the icon message.

## Native semantic execution owner

Resolve ordinary runtime-issued `sm_workflow_*` work through the
[sm caller contract](../../docs/spec/native-host-execution.md#ordinary-sm-semantic-role-resolution),
preserving its issued context and captured role/profile/effort/disposition and
alternate policy. Do not use `cncf-agent-execution`, its model selector/fallback,
or CNCF Manifest/verifier rules for this resolution, even if retaining an sm
role name. An explicitly authorized independent cncf-* maintenance producer is
separate; its consumer still uses native sm admission. Preserve current workers,
reviews, Session/history/counters and successful evidence; an unnecessary CNCF
reference alone does not require restart, re-review or another approval.


# sm-test-fix

For newly assigned implementation or repair, follow the shared
[implementation handoff](../../docs/spec/native-host-execution.md#implementation-handoff): normally use a fresh subagent
without parent history and state the purpose, approach, scope, acceptance criteria
and expected return. Preserve the issued disposition and any retained continuation.

## Test classification and selection

Follow the [standard-annotation policy](../../docs/spec/native-host-execution.md#validation-cadence-with-standard-annotations).
ADMISSION is the sole custom label; FULL/focused are run scopes. Use standard
Slow for heavy selection. Verify broad-run exclusion and exact named selection
with the configured runner before relying on DoNotDiscover. Use task-specific
SBT filters or an explicit opt-in before host setup when a discoverable suite
must stay out of broad test, testOnly or testQuick runs. A named TestOnly with
zero executed tests is unverified. Preserve its receipt and use ordinary Advance.
An explicit `fix-check` uses the [Session checkout binding](../../docs/spec/native-host-execution.md#session-state-and-semantic-returns).
Read [FixCheck attribution and exceptions](../../docs/spec/native-host-execution.md#fixcheck-attribution-and-exceptions) when it returns lint diagnostics.

## Waiting for another chat

For a new default wait after authorized dispatch, the requester itself uses
[parent-owned cross-chat waiting](../../docs/spec/native-host-execution.md#parent-owned-cross-chat-waiting).
Keep the existing Goal active in this turn. Call Codex `wait_threads` directly
with the destination and latest cursor, and re-enter the same wait after a
routine timeout. Once the matching result is available, inspect and admit it
through the existing requester route, then continue the same Goal and Session
without a separate resume prompt. Surface actual Human decisions and honor an
explicit stop. Preserve the request, history, repair counts and checks.

Progress reporting defaults to OFF. Preserve explicit ON/OFF preferences and
honor changes in the parent using the
[mode selection](../../docs/spec/native-host-execution.md#cross-chat-waiting-mode-selection).
Explicit **notification-only** / **結果返信で続行** uses the
[reply-based return contract](../../docs/spec/native-host-execution.md#cross-chat-notification-only-return)
when the user chooses to end this turn after dispatch.

At each send/receive, follow the [separate-chat display contract](../../docs/spec/native-host-execution.md#separate-chat-delegation-display):
show **💬 📨 別チャットへ依頼中** at the actual send outcome, separately from
parent-wait indicators. Name the destination/sender and request, then show this caller's outstanding
requests from retained context. Distinguish result receipt from runtime adoption;
include the waiting list in any final handoff if the requester turn ends. No status queries
or new display storage are needed.

Use the [public runtime contract](../../docs/spec/standalone-fix-runtime.md) and
[existing-chat delivery contract](../../docs/spec/task-fix-delivery.md).
The [native host contract](../../docs/spec/native-host-execution.md) owns actual
execution and the [caller information contract](../../docs/spec/caller-information.md)
owns attributed observations. This skill is a thin caller/semantic adapter.

## AI activity forwarding

Follow [receipt ordering](../../docs/spec/native-host-execution.md#result-receipt-inspection-and-runtime-acceptance):
at the first opportunity after actual result delivery, forward the generated
receipt marker **before** reading result files, inspecting diffs or submitting
to the runtime. Include it in the first update saying the worker has returned.
Then distinguish `内容確認済み` after inspection from `runtime受理済み` after
actual native acceptance. Worker `completed` means only its assigned work is
finished; it does not establish verification success or native acceptance.
Keep `accepted=unknown` until native acceptance is observed. Render receipt
from the delivered message/envelope first; never bundle it after result-file
reads, diff assertions or submission-file preparation in the same script.

Workflow ownership is not active execution. `runtimeControl=sm-workflow` adds
only `進行管理：sm-workflow`; AI dispatch/work/result uses its own marker without
a gear/running prefix. End an actual runtime invocation's interval when its
response returns work to the caller, then show parent/subagent work separately.
Only a separately observed live invocation may retain a runtime progress marker;
a local display-helper command is not such an invocation. No extra polling,
AI call or repeated receipt display.


At each existing authorized subagent dispatch/resume return and actual result
handler, pass only actual known metadata through the bundled
`native-goal-command.py` `observe_ai_activity` API (or its finite local
`ai-activity --observation /absolute/input.json` transport). Forward the returned
`presentation.commentary` **VERBATIM** to chat; retain its `activityContext` in
the ordinary continuation context and reuse it for the actual paired result.
Follow the [program-generated AI activity contract](../../docs/spec/native-host-execution.md#program-generated-ai-activity).
Do not compose AI markers, infer model/start/success/native acceptance or make
display metadata a work gate. Empty resume acknowledgements retain identity but
prove no start. Feed already available progress, actual parent work/wait and
authorized existing-chat dispatch/results (with the actual chat title) through
the same API when applicable. Keep ongoing runtime control and existing gear
before/after intervals tied to actual calls; child results imply neither native
acceptance nor cancellation of another live call.
Report buffered or failed delivery honestly in the normal update. Add no AI
call, agent, polling, dedicated wait, display ledger or sm-workflow command for
presentation.

Adopt an explicitly authorized objective, repository, literal owned paths, selected
checks, ordered conditions and original source references as `StandaloneFixInput`. No Phase
management files are required. Freeze that input; later suggestions do not expand
scope. Existing Phase repair stays in its current Session. Preserve other edits.

When the request comes from a specification, an Issue, a review, an investigation
proposal or several sources, fill `requirementAdoption` by the
[requirement source rules](../../docs/spec/goal-task-runtime.md#requirement-sources-and-approved-proposals).
Name the sources of each adopted condition. Do not turn other source text into
conditions. An investigation proposal needs the user's recorded approval with its
exact paths and conditions. Without it, keep the investigation read-only and ask.

Pass the selected `StandaloneFixInput` to the installed sm-workflow caller
`native-goal-command.py --action start-standalone-fix` through the
[normal StandaloneFix start](../../docs/spec/standalone-fix-runtime.md#public-route).
The owning host supplies its attributable approval, executable, runtime root,
task and output. The start action returns the Session and first native result.
If Start is retained and validation stops, continue that Session.

Use `StandaloneFixService.advanceStandaloneFix` on the retained Session. The
runtime owns candidate capture, typed checks through their registered bindings,
evidence, diagnosis, repair limits, waiting and closure. Report process state
and check verdict separately. After correcting a returned check execution or
prerequisite error, use the same Session and ordinary Advance for a fresh
attempt when the runtime admits it. A process with no returned outcome follows
its existing recovery route. Use the assigned finite information operation for
information requests. Keep validation and execution with the runtime.

For actual issued semantic work, consume the complete work request and
`issuedWorkContext`, including adopted conditions, candidate, prior review,
original sources, failure and repair counts. Perform only the issued scope;
Review is read-only and independent of every implementation/repair worker.
Return `StandaloneFixWorkResult` with actual findings, conditions, unresolved limitations and
required diagnostic/disposition facts. The caller records genuine execution
observations through existing `prepareExecution`/`recordExecution`, then submits
only the actual result/reference/evidence through `StandaloneFixService.submitStandaloneFixWorkResult`. Submit closes that
WorkOrder; a separate native Advance owns validation and request acceptance.
A semantic return is not native acceptance.

No implicit commit. Accepted repairs return accepted-uncommitted; missing checks, failed execution and UNKNOWN remain incomplete. Compilation failure keeps affected tests not executed.

On a compiler failure, `Advance` can repair one shared cause itself and run the
original checks again, as described in
[shared compiler cause repair](../../docs/spec/runtime-owned-repair-control.md#shared-compiler-cause-repair).
A `Progress` result needs only the next ordinary Advance. Do not repeat that
repair by hand. When the runtime issues a `Request`, perform that work normally.

For another existing chat, obtain genuine direction for the exact destination,
objective/effects and result return unless already authorized. Retain distinct
requester and destination identities. Send through the existing authorized chat
tool; do not create a chat service or polling loop. Use public
`prepareTaskFixDelivery` for the unchanged actual destination response and its
real source artifact, and `prepareTaskFixAdoption` for the requester's explicit
adopt/defer/reject disposition. These passive preparations authenticate nothing
and mutate no Session. The requester consumes the attachment through its current
supported workflow, checks affected integration and supplies its own actual
semantic result. Return commit versus uncommitted truth and remaining gaps.
Installed and cross-chat acceptance require actual retained evidence; source
fixtures, dispatch acknowledgement and tool exit zero do not establish them.
