---
name: sm-review-commit
description: Review existing selected changes independently, then commit exactly the reviewed content locally through the shared native standalone runtime.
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


# sm-review-commit

Use the [commit contract](../../docs/spec/commit-existing-changes.md) and the
[standalone runtime contract](../../docs/spec/standalone-fix-runtime.md). The
[native host contract](../../docs/spec/native-host-execution.md) owns actual
execution. This skill is a thin caller.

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

## Commit request

Use this skill only when the user asks for this kind of commit. Adopt the
repository, the literal paths, the commit message, the conditions and the
original source references as `CommitExistingInput`. Show the message to the
user when you wrote it yourself. List the checks the user selected in `checks`.
List a check in `skippedChecks` only when the user decided not to run it.

Prepare the selected import with `NativeWorkflowPreparationService.prepareReviewedCommitStart`.
A trusted host provisions the actual selection. Start through
`StandaloneFixService.startReviewedCommit` with the same input, participant, selectionId and
idempotencyKey. Preparation is not user consent.

Continue with `StandaloneFixService.advanceStandaloneFix` on the retained
Session. The runtime captures the candidate, runs the checks and creates the
commit. Do not stage, commit, stash or reset by hand.

When Advance returns a Review request, give the complete request and its
`issuedWorkContext` to a reviewer that did not write the change. The review is
read-only. Return `StandaloneFixWorkResult` with the actual findings and
conditions, prepare its evidence with `prepareEvidence` (family `StandaloneFix`,
kind `review`), and submit it through
`StandaloneFixService.submitStandaloneFixWorkResult`. The next Advance commits
only after acceptance.

A `repair` result ends the request without a commit. Report the findings and do
not start a repair unless the user asks. For `decision-needed` or an unavailable
reviewer, report the reason. Never use the direct commit as a substitute.

Unrelated staged, unstaged and untracked work stays as it is. When the start is
refused because of a Git hook, an unfinished merge, a policy or the path scope,
report the reason to the user. Do not disable the hook or widen the scope.

After an interruption, call the ordinary Advance again. It observes the branch
and never repeats a commit. If the result is `NotCommitted` because the content
changed, start a new request only when the user wants the new content committed.

Report the commit identity, the checks that ran, the checks that were not
executed and whether an AI review took place. This skill never pushes,
synchronizes or publishes.
