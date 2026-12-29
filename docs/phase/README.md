# sm-workflow incremental-use roadmap

## Phase 7.2 temporary dependency worktree retirement — 2026-11-24

[Phase 7.2](phase-7.2.md) and its [checklist](phase-7.2-checklist.md) plan
RepositorySync-owned retirement after verified remote synchronization, including
later manual sync after an automatic failure. Local Phase closure and
[Phase 7.1](phase-7.1.md)'s source-project hold are unchanged. No execution or
change of adopted priority is implied.

The 2026-11-27 update adds [shared FixCheck repair](phase-7.2.md#p72-04--fixcheck-selection-and-shared-repair)
to Phase 7.2. Build and RepositorySync each default to enabled and can disable
FixCheck independently. Both use the same deterministic repair path and fail
when blocking diagnostics remain.

Phase 7.2 also plans [merge test selection and review reuse](phase-7.2.md#p72-05--merge-test-selection-and-review-reuse)
for verified comment-only candidates and follow-up reviews after input classification.

## Phase 7.1 source-project integration on hold — 2026-11-23

[Phase 7.1](phase-7.1.md) and its [checklist](phase-7.1-checklist.md) are on hold
by user decision. Source-project integration is not selected for implementation;
its original proposal is retained. The existing project-scoped local JAR route
is recommended, and machine-wide local JAR consumption is an explicit alternative
with shared-publication effects. Delivery location remains a separate choice.
Preserve accepted Phase 7, the separate Phase 22 operational residual and all
existing Sessions and histories. This decision starts no live-consumer operation
and changes no adopted delivery slot or priority below.

<a id="adopted-development-priority--2026-11-22"></a>

## Adopted development priority — 2026-11-24

The 2026-11-24 scheduling decision keeps the immediate AI-cost reductions
first, then brings forward validation, workflow stabilization, and everyday
development support before expanding the provider pool. Phases 24, 25 and 28
have completed locally. [Phase 28.1](phase-28.1.md#human-approved-formal-local-release--2026-11-24)
has a user-approved formal local release with comparison work carried to Phase 28.2.

| Order | Group | Phases |
| --- | --- | --- |
| 1–5 | Immediate AI-cost reductions and Scala comparison follow-up | [25](phase-25.md) (OpenAI Task API, locally released) → [28.1](phase-28.1.md) (Metals and deterministic Scala fixes, locally released) → [25.1](phase-25.1.md) (OpenAI daily allowance sizing and settlement) → [25.2](phase-25.2.md) (completion metrics and short Step validation through CNCF) → [28.2](phase-28.2.md) (strict Scala comparison migration) |
| 6–17 | OpenAI routing, AI task design and instruction reuse, worktree retirement, validation, bounded AI inputs, and convergence | [25.3](phase-25.3.md) (ordinary OpenAI routing and dual daily allowances) → [25.4](phase-25.4.md) (strategic judgement, task design, and operational validation of 25.3) → [7.2](phase-7.2.md) (temporary dependency worktree retirement) → [30](phase-30.md) (bounded AI review and repair inputs) → [18](phase-18.md) (tool-neutral validation and Flutter) → [32](phase-32.md) (purpose-specific review prompts and spot Claude work) → [33](phase-33.md) (Phase and Step strategy, per-task selection) → [34](phase-34.md) (project-aware Scala repair and formatting) → [17](phase-17.md) (Task, Standalone Fix and delegated delivery) → [37](phase-37.md) (automatic Session reconstruction and recovery) → [36](phase-36.md) (reliable local and free AI for review and repair, including former Phase 35) → [23](phase-23.md) (strategic convergence) |
| 18–22 | Routine development operations, publication, investigation, and shared work | [21](phase-21.md) (recursive repository catch-up) → [15](phase-15.md) (workspace operations) → [39](phase-39.md) (project release publication) → [14](phase-14.md) (investigation) → [40](phase-40.md) (shared routine-work intake and delivery) |
| 23–29 | Chat delegation, AI and runtime stabilization, instruction reuse, output contracts, and Scala lint | [38](phase-38.md) (runtime-managed chat delegation) → [25.6](phase-25.6.md) (AI processing stabilization, with [31](phase-31.md) (generated output schemas) provisionally beside it) → [25.5](phase-25.5.md) (hierarchical instruction generation and caching) → [22](phase-22.md) (runtime stabilization) → [28.3](phase-28.3.md) (Scala equality diagnostics) → [29](phase-29.md) (Scala lint quality) |
| 30–33 | AI measurement and provider expansion | [13](phase-13.md) (usage baseline) → [26](phase-26.md) (shared-server, two-CLI baseline) → [27](phase-27.md) (forecasting and dynamic cross-provider allocation) → [20](phase-20.md) (Phase-total usage) |

Current scheduling update — 2026-12-25: AI cost reduction comes first. After
[Phase 37](phase-37.md), closed on 2026-12-25 at `aca6d58b`, and [Phase 36](phase-36.md), closed on
2026-12-29 at `bd92a1b0`, the order is [Phase 23](phase-23.md) → [Phase 21](phase-21.md) → [Phase 15](phase-15.md) →
[Phase 39](phase-39.md) → [Phase 14](phase-14.md) → [Phase 40](phase-40.md) →
[Phase 38](phase-38.md) → [Phase 25.6](phase-25.6.md) → [Phase 25.5](phase-25.5.md) →
[Phase 22](phase-22.md) → [Phase 28.3](phase-28.3.md) → [Phase 29](phase-29.md).
[Phase 31](phase-31.md) has a provisional slot near Phase 25.6 until Cozy
Phase 95 is delivered. Later Phases keep their order. [Phase 35](phase-35.md)
is merged into Phase 36, which closed with adopted reviews and compiler-error repairs on the
local LLM and the free OpenAI allowance, and failed-test repairs on the free allowance only. Tuning continues in ordinary operation. Phase 36 covers work
within one chat. Phase 38 qualifies the same routes for delegated work, and
chat delegation problems remain until then. See the [evidence and decision](../journal/2026/12/2026-12-25-bounded-review-evidence.md).
Where an earlier dated update below gives another order, this one applies.
The March 10 demo priority in those updates is a past record and no longer
applies to sm-workflow.

Scheduling update — 2026-11-27: Phase 25.3 follows Phase 28.2. Run Phase 25.4
next and use its ordinary development work for
[operational validation of Phase 25.3](phase-25.4.md#operational-validation-of-phase-253).
Phase 7.2 follows Phase 25.4. See the
[routing decision](../journal/2026/11/2026-11-27-phase-25.3-ordinary-openai-routing.md).

Scheduling update — 2026-11-30: [Phase 23](phase-23.md) follows Flutter delivery
in [Phase 18](phase-18.md). [Phase 25.5](phase-25.5.md) follows Phase 23 and
precedes [Phase 22](phase-22.md). Use observations from Phases 25.4 and 23 to
prioritize reusable instructions without reusing case-specific judgments.

Scheduling update — 2026-12-02: the adopted order is **7.2 → 18 → 28.3 → 23 → 25.6 → 25.5 → 22 → 29**.
Prioritize Phase 18 Flutter delivery without making Phase 28.3 a prerequisite.
Record any equality false blockers without marking them passed. Phase 25.6
precedes Phase 25.5 so observations from ordinary AI routing, retries and cost
can inform template and cache priorities; this does not add an acceptance gate.
See the [decision record](../journal/2026/12/2026-12-02-phase-18-and-ai-stabilization-priority.md).

Scheduling update — 2026-12-03: execute [Phase 30](phase-30.md) after Phase 7.2
and immediately before Phase 18. See the [implementation decision](../journal/2026/12/2026-12-03-bounded-review-and-repair.md)
and [Phase 30 checklist](phase-30-checklist.md).

[Phase 17](phase-17.md) starts with X10 (shared model defaults and updates),
X6 (P17-07, shared implementation, testing, repair, review and AI routing
across five workflows), X11 (bounded evidence and external
tool output) and X12 (initial and supplemental Python checks and reconciliation
after manual sync). Continue with X7 → X9 → X8 → X1/X2 → X3/X4 → X5 for Task,
Standalone Fix, delegation and combined [acceptance](phase-17-checklist.md).
[Phase 37](phase-37.md) uses P17-07 to resume automatically within a usable
Session despite partial information loss, allowing safe, proportionate
rework. If the next action is uncertain, recovery is too costly or the
Session is lost, return a recovery error with the reconstructed facts for
an explicit Phase 40 decision. GoalPhase takes the selected Phase and any supplied checklist as
authoritative and reconciles progress with Git, work in progress, validation
and review evidence. Its [checklist](phase-37-checklist.md)
covers corrected results, legacy Sessions and recovery without duplicate
effects across the five workflows. See the [design rationale](../journal/2026/12/2026-12-15-session-reconstruction.md).
[Phase 38](phase-38.md) moves DelegateTask preparation, cross-chat tracking
and continuation into sm-workflow. Its [checklist](phase-38-checklist.md)
covers shared caller behavior and actual delivery across two hosts.
See the [implementation design](../journal/2026/12/2026-12-15-delegate-task-runtime-orchestration.md).
Phase 36 bounds review and failed-test evidence and enriches the shared
P17-07 compiler repair path, then improves routing through acceptance.
The Phase 6.8 operational residual stays assigned to
[P22-14](phase-22.md#phase-68-delegation-operational-qualification).
This scheduling and ownership change does not close the Phase 6.8 Session.

Scheduling update — 2026-12-05: prioritize the March 10 demo. Keep Phase 18 on
the bounded review-admission fix. Schedule the full structured-output migration
as [Phase 31](phase-31.md) after the demo, with its own
[acceptance checklist](phase-31-checklist.md). Give Phase 31 a provisional
slot immediately after [Phase 23](phase-23.md). Phase 31 adopts the generator
once Cozy Phase 95 qualifies it, and covers both OpenAI and Claude Code.

Scheduling update — 2026-12-19 (JST): after Phase 31, run **[Phase 21](phase-21.md) →
[Phase 15](phase-15.md) → [Phase 39](phase-39.md) → [Phase 14](phase-14.md) →
[Phase 40](phase-40.md)** before [Phase 25.6](phase-25.6.md).
Phase 39 owns formal publication to SimpleModeling.org; it is separate from
Git catch-up, workspace upgrade, and RepositorySync. Phase 40 collects recurring
work found during earlier phases and implements a bounded first batch; its
intake can start as soon as an item is found.

The [Phase 40 first batch](phase-40.md#first-batch--explicit-session-cancellation-and-restart)
includes explicit Session cancellation and restart through sm-repository-sync,
sm-goal-phase and sm-goal-task, and two [local commit choices](phase-40.md#p40-04--commit-selected-changes-locally)
before Phase 25.6. The content-review choice reuses applicable reviews from the
Session. Explicit restart can accept disclosed gaps in the old Session’s
history. Phase 40 uses [Phase 37](phase-37.md) evidence to start a new
Session at the earliest unverified prerequisite.
[P40-05](phase-40.md#p40-05--start-goalphase-from-ordinary-development-plans)
also lets `sm-goal-phase` interpret existing development plans without
rewriting them. The runtime validates and retains the execution Plan.
Checklists and HOCON, YAML or JSON execution settings are optional.

Prioritize moving routine repository catch-up, workspace operations and
investigation into sm-workflow to reduce repeated AI work. Prefer deterministic
operations for known steps and reserve AI for cases that need interpretation.
Cost savings are a hypothesis to check against ordinary use, not a claimed
result or a new acceptance gate. Preserve the March 10 demo priority, existing
phase prerequisites and acceptance boundaries. The early Phase 15 initializer
remains independent of Phase 21, and Phase 14 gains no implementation dependency
on Phase 15. This scheduling change starts no Phase or Session.

Scheduling update — 2026-12-15: following the formal completion of
[Phase 18](phase-18.md), the order is [Phase 32](phase-32.md) →
[Phase 33](phase-33.md) → [Phase 34](phase-34.md) → [Phase 17](phase-17.md).
NICT work is complete. Immediately after Phase 17, run [Phase 37](phase-37.md) →
[Phase 38](phase-38.md) → [Phase 36](phase-36.md) → [Phase 35](phase-35.md) → [Phase 28.3](phase-28.3.md) → [Phase 23](phase-23.md).

Planning update — 2026-12-14: Design the language-neutral P36-06 interfaces
before P36-01. Run P36-01 through P36-05, then finish P36-06 qualification.
Reuse Phase 30 packaging and the Phase 17 controller. Verify BSP and Metals
against the P17-15 CNCF cases and measure the effect of richer diagnostics
on local and API repairs before Phase 35, Phase 28.3 and remaining Phase
25.5/25.6 work. See the [Phase 36 checklist](phase-36-checklist.md).
The March 10 demo retains priority.

Planning update — 2026-12-13: Phase 35 uses Phase 34 cases to improve local
and verified daily completion and to qualify Claude independently of the API
input ceiling. See the [checklist](phase-35-checklist.md) and
[implementation rationale](../journal/2026/12/2026-12-13-review-repair-routing.md).

The December 18 [follow-up](phase-36-checklist.md#mini-follow-up-qualification)
uses this evidence to measure ordinary Claude CLI routing, validated local
repairs, API admission and avoidable Codex fallback in GoalPhase. Phase 38
qualifies the same routes for DelegateTask.

[Phase 32 acceptance](phase-32-checklist.md) covers purpose-specific prompts
and spot work under a Codex parent. The eligible opportunity order is local
LLM → verified free OpenAI API → Claude Code Pro → Codex.
[Phase 33 acceptance](phase-33-checklist.md) covers Phase and Step design,
prompt delivery and selection by difficulty and current allowance on those
routes. Phase 33 was [manually closed](phase-33.md#manual-closure) on
2026-12-11 with unverified items. Shared-server operation and forecasting
remain subsequent work.
Continue the matched guidance and route comparisons and same-Session Claude
Code qualification in [Phase 25.6](phase-25.6.md#qualification-carried-forward-from-phase-33).

Later, Phase 26 qualifies independent CLI clients taking turns on one Server
and Phase 27 uses measured demand and surplus across providers. See the
[allocation decision](../journal/2026/12/2026-12-10-phase-and-step-strategy.md).

Planning update — 2026-12-10: [Phase 34](phase-34.md) uses the active
development worktree for Metals QuickFix and Scalafix and passes useful
diagnostics to subsequent repair even when no edit is adopted. Scalafmt
uses bundled defaults with project overrides before validation and review.
See the [checklist](phase-34-checklist.md) and
[implementation rationale](../journal/2026/12/2026-12-10-worktree-scala-repair.md).

**Deferred:** Phases 10 (CBD Review), 19 (Docker clean installation), and 16
(experimentation), and the [language support](phase-36.md#deferred-language-support)
removed from Phase 36. Phase 7.1 remains on hold. Phase 7.2 keeps its existing
dependency delivery and local Phase closure boundaries.

[Phase 7](phase-7.md) and [Phase 9](phase-9-checklist.md#actual-local-completion)
have completed locally. Phase 24 operational qualification follows its release.
Phase 18 closed under Plan 12 after qualifying the CNCF Phase 117 delivery
for Flutter W4–W5. See the [acceptance record](phase-18-checklist.md#release-evidence).
Phase 25 release evidence includes the OpenAI allowance connection, a real
review and a real compiler repair. Phase 25.3 qualifies and repairs the
ordinary deployment path. Phase 25.1 delivers request-sized reservations and
settlement before broader provider routing in Phase 27.
Phase 26 remains the functional prerequisite for Phase 27. Phase 13 usage
observations inform routing without adding a Phase 27 acceptance condition,
and Phase 20 requires Phase 13. Phase 21 precedes Phase 15. Resolve concrete
dependency gaps at their owning boundaries.

This decision supersedes older priority sequences **for scheduling only**.
It changes no historical status, scope, evidence, acceptance, or active
Session. See the [decision rationale](../journal/2026/11/2026-11-24-phase-25-follow-on-development-priority.md).

[Phase 28.2](phase-28.2.md) is a separate follow-up for strict Scala comparison migration and deterministic repair, after metrics and before worktree retirement. The migration is deferred until then and is not a Phase 28.1 completion gate; this scheduling decision does not mark a failing FixCheck as passed.

## Adopted development priority — 2026-11-21

> See the [2026-11-24 adopted priority](README.md#adopted-development-priority--2026-11-24); this older schedule is retained for history.

The user selected this **execution order** after the currently running Phases 7 and 9:

1. **Phase 24** — practical OpenAI API-credit use.
2. **Phase 28** — deterministic compiler/lint auto-fix.
3. **Phase 18** — tool-neutral validation and Flutter integration.
4. **Phase 23** — strategic Phase convergence.
5. **Phase 29** — Scala lint quality and Bad Smell analysis.
6. **Phase 25** — generic textus-ai Task API and provider expansion.
7. **Phase 26** — common Server and multi-CLI interoperability.
8. **Phase 27** — AI Capability Pool and surplus-allowance cost optimization.
9. **Phase 22** — runtime stabilization and difficult continuations.
10. **Phase 17** — Task, Standalone Fix and RepositorySync readiness.
11. **Phase 21** — recursive repository catch-up.
12. **Phase 15** — development workspace operations.
13. **Phase 14** — development investigation.

**Deferred:** Phases 10, 19, 13, 20 and 16. Phase 29 follows Phase 23 and precedes Phase 25 for Scala lint strengthening. Phase 25 is deliberately scheduled before Phase 26 to provide the reusable task/provider contract for common Server and CLI integration; Phase 27 follows both. Phases 7 and 9 remain in execution as last reported. Scheduling only: no Phase/Session starts, no existing evidence or acceptance is changed. Preserve normal ownership and concrete prerequisites.

Previous consumer development priority — 2026-11-19 (sm-workflow-dev開発):
**stabilization -> remaining [Phase 7](phase-7.md) ->
[necessary producer/setup prerequisites](phase-24.md#prerequisites-and-development-schedule) ->
[Phase 24: practical API-credit use](phase-24.md)**.
[Phase 7](phase-7.md) continues under its owner; its formal completion is not a
Phase 24 gate, and its accepted work and history remain intact.
[Phase 25](phase-25.md) follows with generic textus-ai Task API and selected
provider expansion. The current scheduling decision above now governs;
the earlier 8.1 -> 9 -> 18 producer/feature sequence below remains recorded with
its original ownership. Whole Phases 8.1/9/13/20/22/23/25 are not added ahead of
Phase 24; concrete missing producer capabilities are named and scheduled in its
PRE-1–4 table. Reuse applicable Phase 9 dispatch/handoff evidence without
duplicate implementation or acceptance claims.

API plans previously called 22/23 existed only as unpublished local documents.
They are now [24](phase-24.md) / [25](phase-25.md), preserving the canonical
[22 runtime stabilization](phase-22.md) and [23 strategic convergence](phase-23.md)
plans and checklists. Phase 8's accepted FORMAL release is consumed without
reopening its approved NOT RUN boundaries. See the
[allocation record](../journal/2026/11/2026-11-18-api-credit-routing-development-order.md).
No Phase/Session is started by this planning change.

Current release and priority — 2026-11-19:
[Phase 8](phase-8.md#human-approved-formal-release--2026-11-19) is closed as a
Human-approved FORMAL local release, without additional validation or review
(`NOT RUN — USER-APPROVED`). Its remaining unverified requirements and Workflow
management issues are recorded in [Phase 22](phase-22.md), P22-01–06, and its
[checklist](phase-22-checklist.md). Historical successes, failed/UNKNOWN outcomes,
accepted Steps and repair count 10/10 are retained. Native Session reconciliation
remains Phase 22 work and does not invalidate this accepted release. The
release-time sequence was 8.1 -> 9 -> 18. The current adopted priority is
recorded above. Phase 22 does not interrupt API-use priority. No
successor is started and no push is selected by this release.

Historical priority and residual allocation — 2026-11-18:
retain the selected Phase 8 -> [Phase 8.1](phase-8.1.md) ->
[Phase 9](phase-9.md) -> [Phase 18](phase-18.md) order. Reach Phase 9's API-use
delivery quickly by completing each preceding Phase's bounded practical scope.
API priority does not skip or reorder those preceding Phases. Expensive residuals
are explicitly transferred with their ownership and acceptance conditions;
unverified work is not relabeled PASS or left as an unexplained closing gate.
[Phase 22: Runtime Stabilization and Difficult Continuations](phase-22.md)
and its [checklist](phase-22-checklist.md) own the difficult P8-05 residuals:
current-runtime reconstruction, connected-before-FULL scheduling, history-comment
normalization and extended connected qualification. Phase 8's required
performance/cost improvements and bounded representative verification remain
in Phase 8, which continues through normal Steps without forced closure.
Schedule the difficult stabilization work
after API delivery without inserting a new prerequisite for Phase 8 closure,
Phase 9 or the Phase 9 -> Phase 18 sequence. Transfer is a scope disposition,
not successful qualification or a rewrite of the existing Session/history.

Phase 8 result-submission simplification selected 2026-11-12:
[program-owned semantic result submission](phase-8.md#program-owned-semantic-result-submission--2026-11-12)
connects saved worker envelopes to the actual issued public DTO through typed
caller/dispatch construction. Preserve complete payloads, references and required
validation; remove parent-AI JSON reconstruction. Planned only, with no current
Session/submission change. See the
[related observation](../journal/2026/11/2026-11-12-phase-8-program-owned-host-initialization.md#related-submission-format-gap--2026-11-12).

Phase 8 host-startup simplification selected 2026-11-12:
[program-owned host initialization and Evidence setup](phase-8.md#program-owned-host-initialization-and-evidence-setup--2026-11-12)
reuses the Phase 15 early initialization route for normal settings, admitted
storage bindings and existing-installation reuse. Routine Phase startup must
not require parent-AI source/CAR inspection or manual CommonEvidence wiring.
Existing overrides, data and Sessions remain intact; this is planned work.
See the [decision record](../journal/2026/11/2026-11-12-phase-8-program-owned-host-initialization.md).

AI efficiency allocation adopted 2026-11-13: Phase 9 refines comparable
quality/time/consumption evaluation and developer-led operating-profile feedback;
Phase 13 refines available work-category attribution. Only
[Phase-total completion accounting](phase-20.md)
is the separate planned Phase 20, with its [acceptance checklist](phase-20-checklist.md).
Schedule it after the required Phase 13 measurement route is accepted. This does not reorder the roadmap or add
active Phase completion gates. See the
[note](../notes/ai-efficiency-evaluation-and-phase-total.md) and
[decision record](../journal/2026/11/2026-11-13-ai-efficiency-planning-allocation.md).

Recursive catch-up plan restored 2026-11-16:
[Phase 21](phase-21.md) / [P21 checklist](phase-21-checklist.md) restores the
former Phase 13 Recursive Repository Catch-up requirements, preserving the
P13-01–06 to P21-01–06 correspondence. It updates a selected existing repository
and registered local development dependencies from GitHub tracking refs or local
main, without implicit push or artifact publication. Phase 7 supplies the shared
dependency graph; Phase 15 consumes catch-up for related workspace operations.
Current [Phase 13](phase-13.md) remains AI usage accounting. The restoration
selected no delivery slot at the time. The current roadmap schedules Phase 21
between Phases 31 and 15. See the
[restoration and allocation](phase-21.md#restoration-and-allocation) in the plan.

Phase 6.11 closed with unverified items — 2026-11-11:
[plan](phase-6.11.md) / [checklist](phase-6.11-checklist.md).
The user ended this Phase without whole-Phase validation. Its existing Session
is `ForcedClosed / NotAccepted`; B1–B5 results, commits and history remain
preserved. Whole-Phase regression, independent Phase acceptance and normal
release completion are unverified/unfinished, not PASS. See the
[ending disposition](phase-6.11.md#closed-with-unverified-items--2026-11-11).
The roadmap continues beyond this ended Phase; this record starts no new work.

Phase 8 validation/closure efficiency selected 2026-11-11:
[proportionate validation and bounded closure](phase-8.md#proportionate-validation-and-bounded-closure--2026-11-11)
selects impact-based checks, applicable evidence reuse, grouped connected
qualification, finite Session rescue and fixed closing scope. Qualify through
representative existing work without a new broad validation campaign. Planned
only; no additional Phase 6.11 close gate or change to active Session authority.
See the [decision record](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-11-phase-8-proportionate-validation-and-bounded-closure.md).

Roadmap priority adopted 2026-11-11:
**[Phase 7](phase-7.md) -> [Phase 11.1](phase-11.1.md) -> [Phase 8](phase-8.md) ->
[Phase 8.1](phase-8.1.md) -> [Phase 9](phase-9.md) ->
[Phase 18](phase-18.md)**.
Within Phase 7, prioritize practical managed parallel development. Phase 11.1
then delivers the minimum single-entry Journal route before Phase 8 improves
runtime operation; 8.1 contains the former 6.12 Scala-quality plan with
all three stages and existing SLP identifiers/statuses retained. Existing Goals,
Sessions, accepted results, history and repair counts are unchanged; this planning
decision starts no development or completion operation.
The user subsequently selected Phase 18 immediately after Phase 9. It owns
tool-neutral validation and Flutter integration; W4-W5 still require the
qualified CNCF Phase 117 delivery. This scheduling does not start either Phase
or make Flutter a prerequisite for Phase 9 closure.
The user also split Journal work: 11.1 retains Decision/Issue/Handoff, single-entry
correction/status/query and one real consumer; [11.2](phase-11.2.md) owns later
batch management and selected additional consumers. Phase 11.2 has no fixed
delivery slot and is not a prerequisite for 8, 9 or 18. See the
[split record](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-11-journal-single-entry-and-batch-split.md).
If the assessed remaining Phase 8 work, including validation and review, is
about half a day and independent of unfinished Phase 7/11.1 delivery, it may run
in parallel with Phase 7. Otherwise retain the sequence above. This is a
conditional scheduling option, not an estimate or a reduction of acceptance.
See the [decision record](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-11-parallel-development-first-and-phase-8.1.md).

Context compaction coordination allocated 2026-11-07:
[Phase 8](phase-8.md#context-compaction-coordination-framework-2026-11-07) owns
meaningful-boundary selection, concise continuation information, optional host
handoff and truthful outcome handling. Actual desktop-host automatic compaction
is a best-effort integration goal, not a Phase completion gate. Preserve active
Sessions, accepted work and existing authority; unavailable compaction must not
stop ordinary supported work. This allocation starts no Phase or implementation.

Phase development permissions and scoped JAR delivery adopted 2026-11-10:
[PA-D6–8](purpose-based-authorization-correction.md) adds independent Phase
properties for external dependency repair and shared CLI update, default false,
with same-Session Human enablement and no repeated in-purpose permission questions
once true. [Phase 7](phase-7.md#phase-development-permissions-and-scoped-jars--2026-11-10)
needs no additional repair decision for incorporated dependency projects and
publishes/resolves their JARs only in the development scope, without shared
publishLocal pollution. Track [P7-DD-13–15](phase-7-dependency-delivery-checklist.md)
and the [PDP contract](../spec/phase-development-permissions.md). Planned only;
active Sessions, pending Human, accepted work, history and counts are unchanged.

Shared Scala lint profiles allocated 2026-11-01:
[Phase 8.1](phase-8.1.md), formerly 6.12, follows Phase 8 and precedes Phase 9. Reuse Phase 6.5 Q3
for baseline/team/project settings: `sm-workflow.source.style=goldenport` selects
naming and inherited history; `sm-workflow.source.history.style` overrides history
only. Old source-history keys are removed without compatibility aliases. Project
`.scalafix.conf` remains optional differences only. Preserve accepted Q3 and active
work; progress is recorded solely in the [checklist](phase-8.1-checklist.md).
See the [specification](../spec/scala-lint-profiles.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-01-shared-scala-lint-profiles-handoff.md).
The [cross-project delivery plan](phase-8.1-dependencies.md) now identifies
the Core API, SimpleModeler/Cozy generation, model compatibility, build/runtime
qualification and shared AI-instruction handoffs. All remain planned; existing
Phase/checklist states and active work are unchanged.

Directory-list RepositorySync adopted 2026-10-31:
[Phase 6.11](phase-6.11.md) follows 6.10 and precedes the Phase 7 parallel route. One normal
entry accepts existing checkout directories and sync intent, resolves settings,
executes equal/push/fast-forward and validated automatic merge paths, and returns
aggregate results without routine AI decisions. Dirty/conflict meaning returns
only when unresolved; completed targets are retained. Preserve lower-level Git
workflow APIs for explicit adjustments. Phase 7 retains project-local managed
worktree/subtree and dependency-development management, consuming this route.
See [contract](../spec/repository-sync-directory-list.md),
[checklist](phase-6.11-checklist.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-31-phase-6.11-repository-sync-directory-list-handoff.md).
This adds no gate or state change to ongoing Phase 6.10.

Docker installation/customization qualification adopted 2026-10-28:
[Phase 19](phase-19.md) establishes empty-environment installation/bootstrap/use
before configuration, customization-preserving update and failure/cleanup cases.
The [CI-01–18 matrix](../spec/clean-installation-qualification.md) is HEAVY-only,
with no developer HOME/cache/classpath reuse and no new gate for active Phases.
Consume Phase 15 initialization and 6.10 profile delivery where relevant; retain
separate native desktop coverage. See the [checklist](phase-19-checklist.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-28-docker-installation-customization-handoff.md).

Tool-neutral validation allocated 2026-10-28:
[Phase 18](phase-18.md) / [checklist](phase-18-checklist.md) extends the Phase 6.7
shared execution baseline. The 2026-11-11 scheduling decision places it after
Phase 9, without requiring completion of unrelated Phases 10-17 or adding a
gate to earlier deliveries. Within Phase 18, common SBT validation and
persistence work can proceed alongside CNCF Phase 117; Flutter integration
requires its qualified delivery. Phase 18 owns consumer acceptance, not
tool-specific CNCF DSLs.

AI operating profiles and lightweight metrics adopted 2026-10-27:
[Phase 6.10](phase-6.10.md) follows 6.9 with standard/current, cost and quality
profiles and a logical sm-goal-phase profile parameter. At Phase close, show
start/end source-line counts, signed net increase and already acquired tokens per
positive net source step, with coverage/N/A reasons and no added AI calls.
Preserve active configuration/work/results; Phase 9 owns model evaluation and
Phase 13 owns usage acquisition. See the [specification](../spec/ai-operating-profiles.md),
[checklist](phase-6.10-checklist.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-27-phase-6.10-ai-operating-profiles-handoff.md).

Assembly-free installed startup correction adopted 2026-10-27:
[AF-S1–5](assembly-free-startup-correction.md) consumes CNCF's ordinary standalone
wiring correction, removes residual fixed-file assumptions from helper sources
and installation guidance, and qualifies preserved-Session adoption. It adds no
acceptance gate to active Phase 6.7 or CBD Phase 12 and does not alter 6.8/6.9.
See the [English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-27-assembly-free-startup-handoff.md).

Completion-record closure adopted 2026-10-27: [Phase 6.8 C2/C4](phase-6.8.md)
owns required completion records and local commits through scoped Terminal.
Stage completion leaves its enclosing Phase active when appropriate. No external
post-Terminal commit skill or repeat FULL is required for established record facts.
See [P68-23–27](phase-6.8-checklist.md) and the
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-27-phase-6.8-terminal-record-closure-handoff.md).

Delegated delivery adopted 2026-10-27: [Phase 6.8 D1–D4](phase-6.8.md) adds
[sm-delegate-task](../spec/delegate-task.md) as an independent entry using the
shared execution engine. Keep test-fix/goal-task contracts unchanged. Runtime
selects verification and owns mandatory local commit, required publishLocal,
result return and consumer adoption. Phase 7 adds FIFO/modes/workspace breadth.
See the [English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-27-phase-6.8-delegate-task-handoff.md).

RepositorySync optimization adopted 2026-10-27: [Phase 6.9](phase-6.9.md) owns
both clean automatic synchronization and dirty purpose-based commits. Establish
equal/push/fast-forward first, then impact-selected merge validation and dirty
commit preparation joining that route. Keep sync optimization in 6.9, separate from 6.8 commit/recovery/hygiene
and delegated delivery; Phase 7 composes the qualified routes. See the
[contract](../spec/repository-sync-runtime-orchestration.md),
[checklist](phase-6.9-checklist.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-27-phase-6.9-repository-sync-handoff.md).


Commit/recovery standardization adopted 2026-10-26:
[Phase 6.8](phase-6.8.md) follows active Phase 6.7; Phases 6.9, 6.10 and 6.11 then precede Phase 7; former 6.12 moves to 8.1 after Phase 8.
Reuse the bounded P67-T1 repair, purpose-based authorization and completed-result
collection; finish common authority/recovery, configurable automatic commit
hygiene and Step/release/RepositorySync integration. Document SHA and fixed file
inventories are not approval gates. Keep 6.7 acceptance and its restoration
independent of 6.8; retain Sessions, history, counts, evidence and explicit real
recovery consent boundaries. See the [checklist](phase-6.8-checklist.md),
[target contract](../spec/commit-completion-and-recovery.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-26-phase-6.8-commit-recovery-handoff.md).

Dependency delivery adopted 2026-10-26: [Phase 7](phase-7.md#dependency-development-delivery-priority--2026-10-26)
owns fixed dependencies, FIFO requests to assigned development chats, and managed
development subtrees. Assigned-chat delivery includes local commit and publishLocal;
larger Task/Phase work adds best-effort repository sync afterward, without making
remote success a local-delivery gate. Reuse Phase 6.7 single-request execution.
Within Phase 7, prioritize the managed parallel route, then complete
assigned-chat/FIFO and remaining overlay breadth; retain all original Phase 7 obligations and active Sessions/results.
See the [contract](../spec/dependency-development-delivery.md),
[P7-DD checklist](phase-7-dependency-delivery-checklist.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-26-phase-7-dependency-development-modes-handoff.md).

Task/FIX priority allocation adopted 2026-10-26:
[Phase 6.7](phase-6.7.md) promotes the single-repository sm-test-fix,
sm-goal-task and sm-review-fix main routes from the unnumbered GTASK/SFIX
plans, including initial installed delivery and actual separate-chat adoption.
[Phase 17](phase-17.md) consolidates the remaining input, selection, composition
and investigation/related-project integrations. Transfer bounded items from 17
to the appropriate active/next Phase as actual needs arise; preserve source IDs
and evidence, and distinguish transfer from completion. Existing Phase 7/9/14/16 owners
remain unchanged. Neither allocation reopens completed Phase 6.6 or resets any
Session/history/counts/results. See the
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-26-phase-6.7-task-fix-priority-handoff.md).

Repository Git correction adopted 2026-10-26:
[RS-C1–4](repository-sync-git-correction.md) first consumes the in-progress CNCF
default-Git route, then corrects fetched-tip adoption, completed-effect recovery
and redundant observations. Preserve ongoing source-history/RRC and Phase work,
all Sessions, counters and results. This adds no new numbered Phase or blocking
gate to unaffected work. See the
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-26-git-execution-and-recovery-handoff.md).

Source-history/result-collection correction adopted 2026-10-26:
[SHR-C1–7](source-history-recovery-result-collection-correction.md) first recovers
completed producer outcomes, then delivers same-authority comment normalization
and public legacy-Session adoption. Phase 6.6 D3/D4 consumes the correction;
accepted D1/D2 and current evidence/counters remain intact. No new Phase, general
effect replay or per-comment Human gate is introduced.


Purpose-based authorization correction adopted 2026-10-25:
[PA-D1–5](purpose-based-authorization-correction.md) replaces per-file Human gates
with runtime admission against Component, purpose, acceptance and operations.
AI submits extra files/reasons; only a formal runtime Human request reaches the
user. Preserve ongoing work and all historical evidence; already approved
restoration does not wait for this correction. Phase 7 reuses the delivered owner.
See the [English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-25-purpose-based-authorization-handoff.md).


Runtime repair correction adopted 2026-10-25:
[RRC main path and acceptance](runtime-repair-control-correction.md) removes
caller-created stop/approval loops and connects runtime-owned convergence,
the ten-cycle ceiling and same-Session adoption. Prioritize the blocked Control
Center restoration at the next coherent producer boundary; preserve ongoing
work/results. Phase 6.6 reuses this owner and Phase 9 retains broader routing.
See the [English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-25-runtime-owned-repair-control-handoff.md).

Label-driven test migration adopted 2026-10-24:
[LTEST-1–4](../notes/label-driven-test-migration-plan.md) restores canonical
metadata discovery/selection/preparation for runnable tests, retiring DoNotDiscover
and manual class-name enrollment used as execution classification. Intentional
disabled/helper exclusions remain explicit. Establish FULL/default exclusion of
HEAVY/external services before removing runnable exclusions. This is a bounded
correction, not reopened Phase 6.3 acceptance or a new gate for active Sessions.
See the [specification](../spec/label-driven-test-selection.md) and
[English producer/control-center handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-24-label-driven-test-handoff.md).

Project initialization adopted 2026-10-24: deliver the bounded
[Phase 15 early slice](phase-15.md) / [INIT-1–4 plan](../notes/project-initialization-delivery-plan.md)
for a proposed `initializeProject` Operation callable without project runtime
configuration. Generate compatible setup through existing typed contracts,
reuse existing installations and keep Start separate. This adds no dependency
on Phase 7/catch-up and no reset of active consumer Sessions. See the
[specification](../spec/project-initialization.md) and
[producer/control-center handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-24-project-initialization-handoff.md).

Ad hoc GoalTask adopted 2026-10-24: [sm-goal-task](../spec/goal-task.md) accepts
journals or other development inputs and completes Task-wide integrated review
and local commit without a numbered Phase. The
[GTASK-1–4 plan](../notes/goal-task-delivery-plan.md) shares the SFIX execution
path, retaining distinct terminal policies: sm-fix is Step-equivalent and does
not implicitly commit. Deliver a single-repository main path before broadening
inputs/composition. Phase 6.7 owns that initial delivery; Phase 17 owns the
remaining inputs/composition. Neither adds a gate for ongoing Phases.
See the [English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-24-goal-task-handoff.md).

Standalone sm-fix acceptance adopted 2026-10-24: one repair request is one
Step-equivalent unit with required focused tests and conditional independent
review. The [SFIX-1–4 delivery plan](../notes/standalone-fix-delivery-plan.md)
consumes existing Phase 6.5 FIX and Phase 6.6 diagnosis as a follow-on slice;
it adds no acceptance gate to those Phases. Start with single-repository
`sm-test-fix`, then reuse it for finding-origin repair and dirty/focused options.
Phase 6.7 owns initial test/review fix; Phase 17 owns the remaining selection and
Phase 14 diagnosis integration. No automatic
Phase/Release Review or commit is added. See the
[specification](../spec/standalone-fix-acceptance.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-24-standalone-fix-handoff.md).

Recovery observation correction adopted 2026-10-24: extend the active producer
commit-selection/ordinary-recovery fix with the
[ROBS-1–4 plan and checklist](../notes/recovery-observations-delivery-plan.md).
Deliver actual selection and safe continuation first, then deterministic
Journal/Evidence/Finding recording, recurrence and cause closure, and existing
Session adoption. [Recovery success and cause resolution](../spec/recovery-observations-and-cause-resolution.md)
are independent; successful recovery does not erase the defect signal. No extra
AI call, Human gate, numbered Phase or reopening of accepted 6.4/6.5 work is
introduced. Implementation/live adoption remain pending. See the
[English handoff for both development chats](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-24-recovery-observations-handoff.md).

Next-development priority adopted 2026-10-23: complete GoalPhase first, then
attempt RepositorySync on a best-effort basis. See the
[C1-C3 delivery plan and GPSYNC checklist](../notes/goal-phase-post-completion-sync-plan.md),
[planned specification](../spec/goal-phase-post-completion-sync.md), and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-23-goal-phase-post-completion-sync-handoff.md).
Deliver this bounded correction before Phase 6.6 diagnosis work at the next
coherent boundary. Sync failure/deferral preserves Phase completion and unrelated
dirty work; it does not replay accepted checks/review. This is separate from
Phase 6.6 and does not add gates to ongoing 6.4/6.5. The prior 17-file dirty-sync
proposal is not a prerequisite; start with completion plus safe sync deferral.
The subsequent Human-confirmed continuation amendment adds one combined question
for moved HEAD/uncommitted changes; acceptance continues the same Session without
repeated dirty/HEAD gates. C2 includes confirmed Equal/LocalAhead synchronization
with dirty work preserved (GPSYNC-09..12); general dirty merge remains later work.
The initial GPSYNC-01..08 producer boundary is verified and locally published;
the CNCF Phase 116 owner has adopted it and completed that same Session.
GPSYNC-09..12, the amended parts of the earlier criteria and shared-skill
promotion remain pending. This roadmap update performs no live Session operation.

Incremental SBT diagnosis completed 2026-10-26: native Session f01d809d1b4bfe8a4b5c241dac301b81, all sixteen Plan1 conditions accepted, Advance060 Terminal/completed. Original allocation adopted 2026-10-23: [Phase 6.6](phase-6.6.md) and its
[P66 checklist](phase-6.6-checklist.md) own the
[D1–D4 plan](../notes/incremental-sbt-failure-diagnosis-plan.md), prioritizing one
failure → structured diagnostics → batched information request → repair → focused
validation route. Reuse existing repair, Evidence/Journal and caller contracts;
do not add gates to ongoing 6.4/6.5 or reopen accepted work. Phase 9 consumes the
result for convergence/routing; model comparison and parallel scheduling are not
prerequisites. Plan adoption after 6.5; 6.4/6.5 continue without waiting for 6.6.
The caller's fixed response/stderr limits and read cap are already removed and
are not remaining Phase 6.6 work. Preserve live Sessions, histories, repair counts
and validation.
See the [specification](../spec/incremental-sbt-failure-diagnosis.md) and
[English handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-23-phase-6.6-incremental-diagnosis-handoff.md).

Terminology revision adopted 2026-10-23: `host` is limited to network connection
destinations. [Runtime/caller specification](../spec/runtime-caller-terminology.md)
and [N-01–04 adoption plan](../notes/runtime-caller-terminology-adoption-plan.md)
define purpose-specific type/configuration/CLI names with no compatibility aliases.
Integrate the caller-information main route first, preserving active Sessions,
history, repair counts and evidence. This is not a new Phase or a reopening of
accepted Steps. [Developer handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-23-network-host-terminology-handoff.md).

AI usage accounting adopted 2026-10-22: [Phase 13](phase-13.md) /
[checklist](phase-13-checklist.md) is PLANNED. First connect one actual
sm-goal-phase invocation plus delegated execution to measured token usage,
retained observations and host completion display, then reuse it for
RepositorySync/SplitPhase. Include descendants and failed/retried attempts;
exclude overlapping/inclusive totals and distinguish complete, partial and
unknown coverage. Also show observed model types and model-invocation counts,
separating parent-chat self usage from delegated agents even for the same model.
Turn counts remain a separately labeled metric where invocation counts are
unavailable. Display Codex and local-LLM consumption separately, classified by
actual inference destination (local inference through Codex counts only as local).
Keep per-category coverage and parent/delegated model breakdowns. Reuse current
execution resources and common Journal/Evidence.
This adds no gate to ongoing 6.4/6.5, no Phase 9 evaluation prerequisite and no
Goal/session/history reset. See [spec](../spec/ai-usage-accounting.md) and
[handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-22-ai-usage-accounting-handoff.md).

Phase 6.5 refinement, adopted 2026-10-21: [deterministic assessment](../spec/goal-phase-step-assessment.md)
admits ordinary Steps with no AI when declared checks pass and no unresolved
semantic obligation requires resolution before continuation. Known failures use FIX; uncertain execution stays in
the validation route; only residual meaning selects AI triage and, if needed,
detailed review. Explicitly planned review bypasses triage. Runtime records the
branch in common Journal. See the [handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-21-phase-65-deterministic-assessment-handoff.md).
Further adoption: [workflow-specific semantic gaps](../spec/workflow-semantic-gap-routing.md)
extends the sequence to Q1 -> Q2 -> Q3 -> Q3-R RepositorySync clean merge/FIX ->
Q3-S SplitPhase saved-answer/context reuse -> Q4 integration. Existing Step IDs
and active 6.4/12 work are preserved. LLM evaluation is outside 6.5; Luna is
optional through supported profiles and its failure is not a Phase blocker.
Model comparison/enhanced routing remain Phase 9 work. See the
[combined handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-21-phase-65-three-workflow-optimization-handoff.md).

Early-warning refinement: Step supplies fast feedback against its own acceptance
and subsequent prerequisites. PLAN-eligible later/nonblocking observations remain
unresolved in existing Journal records until addressed, with no extra permission
gate. Release consumes them in one integrated Phase/Release review of
Plan/Usage Contract <-> Given/When/Then <-> implementation and architecture.
FIX uses affected re-review; Final reuses acceptance. Structural scenario signals
use existing explicit metadata only; unsupported optional detectors stay OFF.
CBD remains OFF and LLM evaluation remains outside 6.5. See the
[handoff addendum](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-21-phase-65-three-workflow-optimization-handoff.md#追記-step早期警告release単一統合レビュー).

Common Evidence adopted 2026-10-20: [Phase 12](phase-12.md), owned by
sm-workflow開発, delivers one automatic Action -> actual archive -> common
Journal -> fresh-process read route before Phase 6.4 E2 adoption. Phase 6.4,
owned by sm-workflow-dev開発, reuses it for operational acceptance and extends
the same service for failure/batch/compression/retention. No absolute display-path
API, AI journal transcription or duplicate service is required. Phase 11's
accepted Journal is reused; 11.1 and 7–10 are not prerequisites. Preserve ongoing
6.4 execution and all accepted results. See the [shared specification](../spec/common-evidence.md)
and [both-chat handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-20-phase-12-common-evidence-handoff.md).

Workflow optimization adopted 2026-10-20: [Phase 6.5](phase-6.5.md), with its
own [checklist](phase-6.5-checklist.md), follows active 6.4 and precedes 7.
Deliver ordinary reviewless Step admission first, then Step/Release FIX,
planned conditional Actions and integrated acceptance. Compile/focused tests
and applicable lint support ordinary code Steps; Q3 delivers a minimal Scalafix
syntactic-rule profile verified on Scala 3.3.8, then enables adopted applicable
rules. Integrated semantic review remains at Release. CBD is OFF pending Phase 10; enhanced convergence and the
ten-cycle backstop remain Phase 9 work. Preserve current 6.4 execution and all
earlier acceptance. See the [adoption handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-20-phase-65-workflow-optimization-handoff.md).
Historical mandatory Step-review descriptions below remain records of the
earlier deliveries; 6.5 changes subsequent accepted workflow behavior only.

Journal delivery priority, adopted 2026-10-20: [Phase 11](phase-11.md) is a short
independent delivery before the remaining Phase 6.4 work: common structured
record/read/find, accepted-finding recording and installed trial-skill connection.
It does not depend on 6.4 archival or on Phases 7–10. Phase numbering does not
set execution order. Phase 6.4 consumes this shared Journal through its normal
adoption boundary while retaining ongoing work, issued requests and evidence.
[Phase 11.1](phase-11.1.md#完了記録の照合--2026-11-17) is completed: native Terminal,
independent Phase acceptance and later separately authorized integrated-main delivery
are recorded at their actual scopes. Its real host-correction consumer passed; a
historical immutable Finding-to-Decision consumer chain remains unverified.
[Phase 8](phase-8.md#human-approved-formal-release--2026-11-19) is formally closed
under explicit Human approval, with residual unverified work and native management
reconciliation transferred to Phase 22. Its five-Step history and completed
INIT-1/SST-1/RSP-1 prerequisites retain their actual evidence scopes.
It adds decisions/issues/handoffs and single-entry
revision management; [Phase 11.2](phase-11.2.md) owns later batch/consumer
expansion. Neither retroactively delays the 6.4 trial. The main rollout below
remains, with this selected prerequisite delivery inserted before 6.4's remaining
integration. No active Goal or closed Phase is reset by this planning decision.
See the [design](../design/development-journal.md) and
[handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-20-common-journal-phases-handoff.md).

File Workspace clarification adopted 2026-10-15: Phase 6 P6-SBX03 uses protected
`file_read_text` / `file_write_text` for development-file manipulation and retains
ordinary `read_resource` / `read_resource_text` with runtime-owned limits for
logical resources. SBT -> Git -> File implementation order is unchanged;
workspace authority is coarse per admitted logical root. This does not resume
local worktree operations or pull Phase 7 overlays forward. See the
[implementation handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-15-phase-6-file-workspace-dsl-handoff.md).

Managed-effects correction adopted 2026-10-15: [Phase 6](phase-6.md#safety-correction-managed-gitsbt-and-capability-laundering--2026-10-15)
now drives the minimum CNCF110/CBD16 producer slice before accepting its main
route: SBT DSL -> Git DSL -> managed resource I/O and Process-file rejection ->
default-deny/opt-in command and HTTP -> shared classification and real workflow
continuation. P6-SBX01..05 belong once to Phase 6. This also separates ordinary
focused tests from unnecessary runtime/JAR preparation. Successors reuse the
contract/evidence; PHASE-6.3 remains the aggregate full-suite owner. Full Safety
Sandbox stays later work. The original Phase 6 duration estimate predates this
scope and must be reassessed for remaining work. See the
[detailed journal](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-15-phase-6-managed-effects-and-sbt-plan.md).

Security projection adopted 2026-10-14: the
[Phase 6 family security profile](phase-6-security-review-profile.md) assigns
Slice/Boundary selection to 6, Step evidence to 6.1, FIX/recording to 6.2 and
Phase/Final assessment to 6.3. It preserves the split and PHASE-6.3 aggregate
validation ownership; producer plans alone are not implementation acceptance.

Decision: 2026-10-05; replanned at the user stop on 2026-10-07 (Asia/Tokyo)

Phase 5 / 5.1 Goal execution boundary, adopted 2026-10-11:
[preserve mixed work -> Phase 5 accepted release and stop -> separately instructed Phase 5.1 accepted release and Goal end](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-11-phase-5-release-boundary-handoff.md).
Checkpoint `2291d2fec20cf7335a8bec2af4077c4b2dd0e71a` saves existing work without
acceptance. Latest user revision: Phase 5 releases the completed implementation
at that stage; actual connection verification moves to Phase 5.1. The later
explicit user decision approves an unverified formal Phase 5 release with
commit only: additional tests/review are NOT RUN — USER-APPROVED, not PASS.
Open connection work is carried forward, not declared
complete. Phase 5 formally released in
`cf053352161bccc59871395cc8797e492f5e13c6`; the later explicit user instruction
resumed Phase 5.1 under the same Goal. Its latest fixed normal-use/check-removal
functional acceptance is PASS; the user has authorized its formal local release
without additional tests/review. Native commit/closure success establishes that
release and the adopted Goal end. Phase 6+ remains
planned future work outside this Goal's revised ending scope, not completed or
cancelled. The longer rollout below remains a roadmap, not authority to advance
automatically beyond either release/stop boundary.

Planned follow-up, adopted 2026-10-11: [Phase 5.2](phase-5.2.md) completes the
minimal public Operation contract and removes residual checks before Phase 6.
The user requires complete migration: no legacy input interfaces, compatibility
adapters or fallback routes remain for future skills to adopt. This additional
plan preserves the preceding release/Goal history and does not start execution.

Successor design, adopted 2026-10-12: [Phase 5.3](phase-5.3.md) replaces the
uniform JSON-string business carrier with declared Start, work-result and Human
answer types. Start returns one session ID per execution; Advance and replies use
that ID without extra target selectors. JSON is a transport representation. Phase 5.2's
control-copy removal remains; Phase 6 consumes the Phase 5.3 contract.

Phase 5.3's delivery is the common GoalPhase/SplitPhase/RepositorySync loop:
Start -> Advance -> work Request or Human question -> typed Submit -> display
the returned chat-oriented result -> Advance again. It removes unnecessary
information retrieval and supporting code as well as obsolete selectors.
Phase 6 implements actual client/skill/chat integration with no extra status
queries or AI acknowledgement step; Wait, Terminal and errors govern continuation.
The adopted priority is lower AI cost and simpler implementation/debugging over
fewer transport calls. Advance stays separate from Start/Submit; accepted-result
display and the following Advance require no additional AI decision step.

Session identity clarification, 2026-10-12: Phase 5.2 hands off the runtime's
current identity inputs and selector inventory. Phase 5.3 P53-06 replaces the
many-target session lookup with Start returning one session ID per execution and
removes public selection/instance/context/request ambiguity selectors. Phase 6
defines and implements [ID acquisition/allocation, caller retention and propagation](phase-6.md#session-identity-lifecycle--2026-10-12)
across independent command/REST calls and independent developments in different
chats (P6-ID01..03). A usable chat ID may be proposed; otherwise Start allocates
one. Clients retain the returned ID. Distinct executions use distinct IDs.
This does not expand Phase 5.2 implementation; Phase 5.3 owns the runtime
identity correction and Phase 6 its actual client integration.

Execution/progress ownership, adopted 2026-10-12: Phase 6.1 implements the whole
command lifecycle for SBT/Git and other supported tools in sm-workflow, while AI
performs semantic edits/judgment. Phase documents remain the external plan and
progress interface; runtime encodes them and refreshes the latest relevant plan
before next-work selection, retaining execution facts and updating only owned
progress fields. No unchanged-content proof or AI command/log relay is required.
Phase 5.3 hands off its common loop without new acceptance gates. Phase 7 uses
the same execution/synchronization for workspace and overlay work; Phase 8
selected extensions and Phase 9 convergence/provider routing preserve it.
See [Phase 6 command ownership](phase-6.1.md#command-execution-ownership--2026-10-12)
and [live synchronization](phase-6.1.md#phase-documents-and-live-plan-synchronization--2026-10-12),
with P6-EX01..03 and P6-PS01..04 in the connected checklist. These are planned
deliveries, not a claim of existing implementation or authority to resume a Goal.

Delegation policy, adopted 2026-10-12: normally progress through parent chat and
sm-workflow, delegating semantic work for appropriate cost/capability, reasoning,
independence or context scope. The parent normally uses an upper-tier programming
profile; bounded implementation/fix favors suitable cheaper profiles, while
review can use a stronger profile and a separate, focused context as needed.
No fixed model names, most-expensive default, full-history review inheritance or
mandatory child per step. Phase 6 implements this
[operating policy](phase-6.md#parent-chat-delegation-and-review-context--2026-10-12)
with P6-DG01..03; Phase 9 extends it with validation-observed re-routing.

Production-first revision, adopted 2026-10-18: [Phase 10](phase-10.md) owns the
unfinished CBD-backed P6-SQ01..05 integration and CBD15/15.1 handoffs. Its
[checklist](phase-10-checklist.md) retains their IDs and unchecked status.
Phase 6.1 keeps ordinary reviewer-result/Admission/commit, 6.2 repair and 6.3
integrated review/Final/full validation. Initial production use after 6.3 does
not wait for CBD. Phase 10 is scheduled separately after initial use; it neither
waits for nor blocks unrelated 6.4/7/8/9 work. Keep the accepted Phase 6 managed-
effect/CBD16 slice and all existing source/evidence. See the
[development handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-production-first-cbd-review-phase-10.md).

The earlier 2026-10-13 staged-review allocation and same-day CBD15/15.1 adoption
remain history. Transfer unfinished integration rather than claiming it complete.
Generic review, independence, actual authority and meaningful acceptance remain
required for initial use.

Revised 2026-10-06: Phase 5 builds and validates the runtime without creating
skills. Phase 6 defines abstract thinking modes and the skill interface, creates
and connects the skills; Phase 6.3 starts gradual real use after integrated acceptance.
This replaces the earlier plan to start skill-based use after Phase 5.

Build a small usable system, start using it, and grow it from actual development
needs. The earlier rollout plan was **Phase 2 -> Phase 5 / Phase 5.1 -> Phase 5.2 -> Phase 5.3 -> Phase 6 -> Phase 6.1 -> Phase 6.2 -> Phase 6.3 -> Phase 6.4 -> Phase 6.5 -> Phase 6.6 -> Phase 6.7 -> Phase 6.8 -> Phase 6.9 -> Phase 6.10 -> Phase 6.11 -> Phase 7 -> Phase 11.1 -> Phase 8 -> Phase 8.1 -> Phase 9 -> Phase 18**.
Phase 17 extends Task/FIX after 6.7; its number does not require all Phases 8–16
to finish first. Only the specific workspace/investigation integrations consume
their relevant Phase 7/14 capabilities.
Phase 18 follows the current roadmap and reuses the 6.7 shared execution baseline;
it does not wait for unrelated Phases 10-17. Its Flutter integration depends on
CNCF Phase 117 delivery, while common SBT and persistence work within Phase 18
can proceed in parallel with that producer.
Phase numbers do not require Phases 3 and 4 to precede Phase 5.

Revised 2026-10-09: [Phase 5.1](phase-5.1.md) names the connected correction for
necessity-first check removal and session-resolved public Operations. It is a
subphase of Phase 5, not a reset of its acceptance or development history. Only
session context and actually required parameters/results cross the caller
boundary; Workflow resolves its internal context. Skill and CLI wiring remain
in Phase 6, using the corrected runtime contract.

| Phase | Delivery boundary | Use and carryover |
| --- | --- | --- |
| [2: First usable runtime slice](phase-2.md) | Completed finite direct-Operation slice in `ed1a76b07bb00c88123c50ef907f90604d3ce1bf` | Retain its actual evidence/history; later scope corrections do not reopen Phase 2 |
| [3: Resolved Failure Model](phase-3.md) | Supply the modeled failure contract to implementation workers | Orthogonal extension, scheduled by real need and its upstream dependencies |
| [4: Service Bus development events](phase-4.md) | Publish development events and integrate monitoring | Orthogonal extension, not a prerequisite for initial use |
| [5: Minimum runtime foundation](phase-5.md) | Phase 5-stage implementation and recorded limitations, including delivered execution/resource/metadata-facing contracts and check-removal changes | Formal release commit and stop; unverified state approved by user, no new tests/review and no claim of completed connection verification |
| [5.1: Connection verification and session-resolved Operations](phase-5.1.md) | Fixed normal public Operation request/result progression, safe selected file effects, NEW execution from the beginning, and removal of unnecessary checks | Functional acceptance PASS; formal release without additional validation/review is user-approved, with native closure establishing Goal end. Preserve history/counters; no direct AI executor, skill integration or excluded recovery guarantees |
| [5.2: Minimal interface and complete migration](phase-5.2.md) | Complete session-resolved Start/advance/result inputs, align public definitions and remove residual checks and legacy routes | Followed by Phase 5.3 business-type redesign; preserve preceding closure/history |
| [5.3: Common Workflow loop and minimal data access](phase-5.3.md) | Align all three families with typed Start/Advance/Submit, one session per execution and chat-oriented submission results | Before Phase 6; delete obsolete selectors, unnecessary reads and their processing without compatibility routes |
| [6: Typed modes and real skill/client completion](phase-6.md) | Actual semantic request/result/session/provider loop and bounded GoalPhase task | Freeze the usable client contract; successors remain planned |
| [6.1: Runtime commands, live plans and Step Admission](phase-6.1.md) | Actual command lifecycle, document sync, deterministic maintenance and ordinary review/commit | Consume Phase 6 typed effects/evidence; no CBD review handoff wait |
| [6.2: FIX, recording and dependency decisions](phase-6.2.md) | Correction/improvement/reset, semantic maintenance, actual discovery recording and Human dependency decisions | Consume Phase 6.1; recording does not adopt repairs |
| [6.3: Integrated quality/Final and start of use](phase-6.3.md) | Three-family connected acceptance (P63-USE01..03), PHASE/FINAL and aggregate repository-full validation | Ordinary SplitPhase and single-repository RepositorySync; limited single-repository GoalPhase; no wait for 6.4/7/8/9/10 |
| [6.4: Common Evidence adoption and development operation](phase-6.4.md) | Adopt Phase 12 automatic archive/Journal/read; complete failure/batch/compression/retention use | Preserve active E1/history and all P64 IDs; own consumer validation/closure |
| [12: Common Evidence and automatic Action recording](phase-12.md) | Actual common identity/save/read and Advance-to-Journal connection for one log producer | Short priority runtime delivery before 6.4 E2, independent of 11.1 and 7–10; [checklist](phase-12-checklist.md) |
| [6.5: Conditional Actions and workflow quality optimization](phase-6.5.md) | GoalPhase no-AI admission/FIX -> RepositorySync clean merge admission -> SplitPhase unknown-only/context reuse; applicable lint and conditional review | After 6.4 and before 7; preserve active execution; optional Luna, no LLM evaluation or wait for Phase 9/10 |
| [6.6: Incremental SBT failure diagnosis](phase-6.6.md) | Structured diagnosis, batched information and repair/focused validation | Preserve ongoing implementation, accepted work and existing evidence |
| [6.7: Ad hoc Task and standalone FIX](phase-6.7.md) | sm-test-fix -> sm-goal-task -> sm-review-fix -> real separate-chat delivery | Single repository; conditional fix review, integrated Task review/commit; [checklist](phase-6.7-checklist.md) |
| [6.8: Commit recovery and delegated delivery](phase-6.8.md) | Common authority/commit recovery, mechanical hygiene and independent sm-delegate-task | Shared execution; mandatory delegate commit, required publication/return; retain test-fix/goal-task contracts and active 6.7 |
| [6.9: Runtime-owned RepositorySync](phase-6.9.md) | Clean synchronization, impact-selected validation/review and dirty purpose-based commits | Runtime-owned main route; reuse 6.8 commit/recovery; Phase 7 composes it across repositories |
| [6.10: AI operating profiles and lightweight metrics](phase-6.10.md) | Standard/current, cost, quality selection; start/end source counts and observed tokens per net source step | No live config switch or extra AI calls; preserve issued work; comparison stays in 9 and usage acquisition in 13 |
| [6.11: Directory-list RepositorySync](phase-6.11.md) | Runtime-owned batch synchronization and selected validation | Closed with unverified items (2026-11-11); ForcedClosed / NotAccepted; results/history retained |
| [7: Multi-repository synchronization and artifact overlay](phase-7.md) | Minimum managed parallel A/B lanes first, then assigned-chat/FIFO and remaining workspace/artifact scenarios | Prioritize parallel development within Phase 7; retain all related-project, overlay and synchronization acceptance |
| [15: Development Workspace Operations](phase-15.md) | Workspace status, early project initialization and selected upgrade routes | Reuse Phase 7 resources and Phase 21 catch-up where relevant; early INIT and Phase 8 startup integration keep their separate dependencies |
| [17: Task and standalone FIX extensions](phase-17.md) | Wider inputs, dirty/focused/full options, multi-unit composition and authorized investigation/related-project integration | Closed 2026-12-24 at `99772926`; unconfirmed cases moved to [P22-24 to P22-27](phase-22.md#p22-24--heavy-specification-qualification); reuses 6.7; [checklist](phase-17-checklist.md); Phase 7/14 dependencies are scenario-specific |
| [18: Tool-neutral validation and Flutter](phase-18.md) | Common validation results, retained SBT semantics and Flutter integration | Closed on 2026-12-05 under Plan 12; reuses 6.7 and consumes CNCF Phase 117 for Flutter W4–W5; [checklist](phase-18-checklist.md) |
| [19: Docker installation and customization qualification](phase-19.md) | Empty-environment install/use, configuration, preserved customization, update/failure and owned cleanup | Independent HEAVY track; consume INIT and profile producers per case; [checklist](phase-19-checklist.md); no active Phase gate |
| [20: Phase Completion AI Consumption Summary](phase-20.md) | Aggregate attributable usage across one Phase execution, including repair and closure | Depends on accepted Phase 13 measurement; [checklist](phase-20-checklist.md); planned, not started |
| [21: Recursive Repository Catch-up](phase-21.md) | Existing local repository/worktree and registered dependency catch-up from remote/local main; fast-forward, explicit rebase/merge and resumable Human decisions | Restores former P13-01–06 as P21-01–06; scheduled between Phases 17 and 15; [checklist](phase-21-checklist.md); no implicit push/publication |
| [8: Runtime extensions and practical closure](phase-8.md) | Resolve necessary Phase 2 carryover and observed operational problems, including [work classification](phase-8.md#work-classification-in-practice--selected-for-phase-8), [review handoffs](phase-8.md#review-handoff-between-assignments) and [completion reports](phase-8.md#completion-reports-for-consumers) | FORMAL local release closed 2026-11-19; additional validation/review NOT RUN — USER-APPROVED; residuals in Phase 22; next 8.1 |
| [22: Runtime stabilization and difficult continuations](phase-22.md) | Phase 8 residual reconstruction, ordering/history robustness, extended assurance, remaining unverified requirements, native management reconciliation, [automatic cleanup and retention after completion](phase-22.md#p22-19--automatic-cleanup-and-retention-after-completion) and the heavy specification runs, P17-07 evidence, unconfirmed cases and later P17-07 requirements moved from Phase 17 (P22-24 to P22-27) | Scheduled after Phase 25.5; [checklist](phase-22-checklist.md); not a retrospective Phase 8 gate |
| [24: Context Packaging and practical API-credit use](phase-24.md) | Deterministic bounded context, existing textus-ai/OpenAI connection, ordinary acceptance, bounded agent handoff and no-paid-overage setup | [Formal local release](phase-24.md#formal-local-release--2026-11-22) on 2026-11-22; operational qualification follows the release; [checklist](phase-24-checklist.md) |
| [25: textus-ai Task API and provider expansion](phase-25.md) | Reusable task contract, capability/quota-aware provider selection and selected additional-provider integration | Immediately after 28, followed by 28.1; [checklist](phase-25-checklist.md) |
| [25.1: OpenAI daily allowance reservation and settlement](phase-25.1.md) | Request-sized reservations for code review and bounded bug fixes, followed by settlement that returns unused tokens | After 28.1 and before 25.2; [checklist](phase-25.1-checklist.md) |
| [25.2: Workflow completion metrics and short Step validation](phase-25.2.md) | Report observed AI/tool usage and reduce routine Step test time through CNCF typed ADMISSION | After 25.1 and before 28.2; [checklist](phase-25.2-checklist.md) |
| [8.1: Shared Scala lint and Goldenport conventions](phase-8.1.md) | A shared strict lint, B strict Scala 3 generation/AI, C Core safe collection APIs and consumption | Former 6.12; after Phase 8 and before existing Phase 9; [checklist](phase-8.1-checklist.md); retain SLP IDs and accepted Q3 |
| [11: Common Journal and trial skills](phase-11.md) | Actual common record/read/find, accepted Finding recording, packaged/deployed skills and Phase 6.4 trial-host connection | Short priority delivery before remaining 6.4 work; no 6.4 archive or 7–10 completion dependency |
| [11.1: Journal single-entry decisions, issues and handoffs](phase-11.1.md) | Linked semantic records, single-entry correction/history, state/query and one real consumer | After 7 and before 8; reuse 11 without reopening its trial |
| [11.2: Journal batch management and additional consumers](phase-11.2.md) | Finite batch, per-entry outcomes/continuation and selected additional skills | After 11.1 when needed; no fixed slot or prerequisite for 8/9/18 |


## Applied Phase 6 split — 2026-10-13

### Production availability by completed Phase — clarified 2026-10-18

These are release/acceptance commitments, not claims that current code already
provides every feature. Initial production use starts after 6.3 acceptance;
6.4 storage, 6.5 workflow optimization, 7 workspace breadth, 8 selected extensions, 9 observed routing and
10 CBD review integration are not prerequisites for that initial use.

| Completed Phase | Available delivery | Production-use boundary |
| --- | --- | --- |
| 6 | Installed skill/client start, work/result/continuation, configured semantic roles and shared typed Git/SBT/File effects | Bounded real task; whole-family initial production acceptance remains in 6.3 |
| 6.1 | Runtime command/result ownership, live plan/writeback, maintenance and ordinary review/Admission/local Step commit | Basic development route; no mandatory CBD review |
| 6.2 | TEST_FIX/REVIEW_FIX, affected validation, findings/recording, continuation/reset and dependency decisions | Repair-inclusive development route ready for integrated acceptance |
| 6.3 | Installed skills, integrated review/Final and aggregate validation | `sm-split-phase` and single-repository `sm-repository-sync`: ordinary production use. `sm-goal-phase`: limited production use within one selected repository, through development/repair/validation/review/local closure |
| 6.4 | Adopt shared Evidence/Journal references and real storage; batch, compression and retention operation | Adds operation to existing use tiers; no duplicate store or new initial-use gate |
| 6.5 | Lower-cost GoalPhase admission/FIX, RepositorySync reviewless clean merges and SplitPhase retained semantic/context reuse | Preserves existing single-repository use tiers; required semantic assurance remains; optional Luna, no model-evaluation gate; CBD OFF |
| 7 | Root/related-repository dependency-aware sync, dedicated worktrees and development artifact publish/select/verify/detach/prune | Full practical adoption of GoalPhase together with related-project management. GoalPhase still closes locally; RepositorySync and artifact operations own cross-project synchronization and artifact selection |
| 8 | Finite extensions selected from observed use and retained needs, potentially additional transports/providers/management and sandbox scopes | Actual delivered features depend on explicit scenario selection; no blanket promise of all server/MCP/local-LLM features |
| 9 | Detect non-convergence from validation/repair history and switch admitted provider/profile within the acceptance boundary | Adds observed routing and cost/convergence improvement to existing role selection and repair |

The concrete 6.3 condition is
[single-repository production acceptance](phase-6.3.md#single-repository-production-acceptance--2026-10-18),
tracked once as P63-USE01 in the
[shared checklist](managed-test-suites-phase-checklist.md#phase-63-production-use-acceptance--2026-10-18).
The [development handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-phase-63-single-repository-production-handoff.md)
preserves active work and existing evidence. A normal one-repository sync such
as development-workstation must not be deferred to Phase 7 because that Phase
also contains RepositorySync work. Repository names are examples, not hard-coded
targets or authorization to push them during planning.

The [three-skill use-tier clarification](phase-6.3.md#three-skill-use-tiers--2026-10-18)
and [latest handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-three-skill-production-tiers-handoff.md)
make this distinction explicit. Limited GoalPhase use is a supported scope, not
permission to skip required review, validation or actual local closure. Normal
SplitPhase use does not imply Phase 7 worktree provisioning or artifact management.

The current planned sequence is **6 -> 6.1 -> 6.2 -> 6.3 -> 6.4 -> 6.5 -> 7**, followed by
unchanged 8/9 scheduling. [Phase 6's split map](phase-6.md#applied-split--2026-10-13)
assigns every adopted requirement once; earlier references to the broad "Phase 6"
in this roadmap describe that complete family. Exact current owners are the rows
above and the shared checklist. General gradual use begins after Phase 6.3;
Phase 6 itself must prove a bounded actual skill/client task. Complete validation is
`final-only` / `sbt-full-suite`, owner PHASE-6.3; each member still needs focused
validation, independent review, Step acceptance, closure and local release.
Needed CNCF/Cozy integration follows Phase 6's adopted existing-main scope;
the earlier wait-only instruction is superseded for that scope.
The four-member split and aggregate ownership are retained. P6-SBX01..05 add
the bounded correction to Phase 6 as recorded above. The user
subsequently adopted Phase 6.4 as additional evidence-storage scope with its
own validation/closure; it does not move the aggregate owner from 6.3, postpone
gradual-use eligibility or absorb existing Phase 6.2 recording responsibilities.
Phase 6.4's [checklist](phase-6.4-checklist.md) is separate from the managed-suite
checklist. This planning addition claims no implementation, execution or commit.

## Cost-first delivery order

Cost-first execution order, adopted 2026-10-18: [6.3](phase-6.3.md#cost-first-implementation-order--2026-10-18)
reuses accepted setup/evidence, completes ready ordinary split/single-repository
sync routes, fills limited GoalPhase gaps, then accepts/releases the complete
initial-use scope. [Phase 7](phase-7.md#cost-first-execution-order--2026-10-18)
connects one producer/consumer through A into C workspace synchronization before
the remaining generation/selection/prune and workspace branches. Required
driver-specific generation moves forward with the main route. Closure obligations,
6.4's evidence-storage predecessor role, existing work IDs and accepted evidence
remain unchanged; the newly adopted 6.5 supplies workflow optimization before 7.
See the [development handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-production-cost-first-execution-order.md).

The [Core execution-overhead follow-up](phase-6.3.md#execution-overhead-in-ordinary-production-acceptance--2026-10-18)
also belongs to 6.3's existing P63-USE01..03 acceptance. Preserve active 6.2 work
and evidence; prove host-owned continuous progression, proportionate batches and
applicable validation reuse in the normal installed routes. Report available cost
facts and unknowns there, without an extra benchmark, gate or savings threshold.
The [adoption handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-phase-63-execution-overhead-handoff.md)
records the remaining gaps and safe adoption sequence.

## Independent post-adoption review integration

| Phase | Delivery boundary | Scheduling |
| --- | --- | --- |
| [10: CBD Review Integration](phase-10.md) | CBD prepare/external execution/result acceptance, then integrated review, affected repair and Final reuse; P6-SQ01..05 | After initial production adoption and required bounded producer handoffs; no dependency on whole 7/8/9 completion and no initial-use gate |

## Practical API use and subsequent expansion — 2026-11-18

| Phase | Delivery boundary | Scheduling |
| --- | --- | --- |
| [24: Context Packaging and practical API-credit use](phase-24.md) | Deterministic bounded context, one existing textus-ai/OpenAI route, normal acceptance, bounded Codex handoff and attributable usage | Formal local release complete. The [checklist](phase-24-checklist.md) retains the operational acceptance still due. |
| [25: textus-ai Task API and provider expansion](phase-25.md) | Generic task contract, OpenAI preference for eligible work and selected additional-provider integration | Immediately after 28, followed by 28.1. See the [checklist](phase-25-checklist.md). |
| [25.1: OpenAI daily allowance reservation and settlement](phase-25.1.md) | Task-specific limits and settlement of confirmed usage; evaluate provider-side enforcement before omitting reservations | After 28.1 and before 25.2. See the [checklist](phase-25.1-checklist.md). |
| [25.2: Workflow completion metrics and short Step validation](phase-25.2.md) | Report observed AI/tool usage and connect routine Step ADMISSION to CNCF typed SBT | After 25.1 and before 28.2. See the [checklist](phase-25.2-checklist.md). |

Existing Phase 9 routing/convergence and Phase 13 usage acquisition are reused
under their actual acceptance boundaries, without duplicate implementation.

## Scope and implementation policy

Latest planned follow-up: [Phase 5.2 complete migration](phase-5.2.md), followed
by [Phase 5.3 common Workflow loop and minimal data access](phase-5.3.md).
[Phase 5.1 fixed acceptance and release](phase-5.1.md) retains the Goal ending
boundary above; the new plan does not resume it. Phase 2 and Phase 5 releases
are complete. The following Phase 2 resumption account is retained
as history, not the currently executing Phase:
[Phase 2 remaining connected delivery](phase-2.md).
Development resumed after the explicit 2026-10-07 plan-adoption instruction.
Finish the pending producer handoff
and normal host connection first, prove a complete SplitPhase route, connect
RepositorySync then GoalPhase, and perform integrated validation/review/closing.
All three routes remain required. Preserve completed work rather than restarting
the implementation from this plan. Phase 2 acceptance does not require Phase 6
skills, Phase 7 workspace breadth or Phase 8 comparative cost/transport coverage.
The broader historical Goal and the current Phase completion boundary are
reported separately; retaining history does not restore deferred gates.

The detailed 2026-10-07 execution plans preserve the accepted scope:

| Phase | Connected implementation order | Completion/handoff |
| --- | --- | --- |
| [5](phase-5.md#practical-completion-condition) | Record the delivered Phase 5-stage tree and explicit user-approved unverified disposition; preserve mixed work and actual history | Formal stage release commit only and stop; carry open connections to Phase 5.1 |
| [5.1](phase-5.1.md#current-fixed-acceptance-boundary--2026-10-11) | Latest fixed normal-use/check-removal boundary supersedes broader historical A/B/C requirements | Bounded connected acceptance/review, formal release and Goal end; no skills or restored over-guarantees |
| [5.2](phase-5.2.md#connected-implementation-order) | One minimal public contract through all three normal workflows; migrate connected callers/storage and remove old paths in the same batch | Integrated specs/review; hand session-resolved behavior to Phase 5.3 |
| [5.3](phase-5.3.md#connected-implementation-order) | Connect the full GoalPhase loop first, then SplitPhase/RepositorySync; align types/responses and delete old selection and unnecessary-read processing in the same delivery | Integrated specs/review; hand the common loop, session and chat-display contract to Phase 6 without compatibility routes |
| [6](phase-6.md#goal-and-connected-implementation-order) | Actual installed skill/client/modes and one-session result loop on accepted runtime | Accepted bounded GoalPhase completion and frozen interface |
| [6.1](phase-6.1.md#goal-and-connected-implementation-order) | Runtime commands/live plans/maintenance and ordinary Step review/Admission | Actual CBD-independent Step Admission/commit and execution/plan/evidence handoff |
| [6.2](phase-6.2.md#goal-and-connected-implementation-order) | FIX/improvement/reset, recording and dependency decisions | Accepted connected branches and complete contracts |
| [6.3](phase-6.3.md#goal-and-connected-implementation-order) | Integrated PHASE/repair/FINAL and setup/use acceptance | Aggregate full validation and gradual-use eligibility |
| [6.4](phase-6.4.md#main-route-first) | Adopt Phase 12 real automatic one-log route, then failure/batch/compression/retention | Consumer acceptance on the common service; preserve accepted E1 and existing history |
| [6.5](phase-6.5.md#main-route-first) | Q1 reviewless Step commit -> Q2 Step/Release FIX -> Q3 conditional Actions/lint -> Q3-R RepositorySync -> Q3-S SplitPhase -> Q4 integrated acceptance | Lower-cost accepted workflow for Phase 7; no LLM evaluation; preserve Phase 9 routing/model comparison and Phase 10 CBD ownership |
| [7](phase-7.md#execution-plan--2026-10-07) | A: native publish/select/status through actual SBT resolution; B: Cozy generation/selection lifecycle; C: workspace sync using the same resources and validation runtime | D: combined overlay/workspace acceptance, CNCF Phase 101 full closure, then Phase 7 closure |

These letters are work ordering, not new tracking IDs or approval/review gates.
Write matching specs with the connected implementation. Reuse existing runtime
and producer evidence at its actual scope; check changed producer/consumer
connections and required regressions. Review the integrated behavior, not every
helper. Phase 7 native operation wiring starts in A rather than after all adapter
work. Its workspace work can proceed after shared bindings are ready without
waiting for unrelated generation/prune details. All accepted checklists remain.
Gradual daily skill use starts after Phase 6.3; no requirement is silently removed
to make a phase appear complete.

- Phase 2 practical completion does not claim every original runtime feature is
  implemented. Its revised contract takes precedence over historical full-scope
  statements. Keep completed evidence and unfinished work distinguishable.
- Phase 5 formally releases the delivered foundation with the user's approved
  NOT RUN disposition, without building provisional skills;
  Phase 5.1 verifies actual executor/resource/metadata/managed-validation connections.
  Phase 5.2 completes the minimal interface and removes remaining unnecessary
  checks and compatibility routes. Phase 5.3 restores explicit business types
  in Operation contracts while keeping JSON at the transport boundary, before
  skills are developed.
  Phases 6–6.3 deliver the skill-connected minimum; 6.3 starts gradual real use;
  Phase 7 proceeds alongside that use. Do not wait for Phases 7/8 to start use.
- Abstract thinking modes can change a skill's task, context and expected result,
  not only its model settings. Design their interface and selected skills together
  in Phase 6; do not prematurely freeze a Phase 5 public skill contract.
- Fix missing behavior that prevents a supported real-use scenario early. Add
  nonblocking work to an active phase only when directly related and bounded;
  otherwise record it in Phase 8 with its observed use case and impact.
- Freeze connected implementation and Executable Specifications for each usable
  delivery. Compile and run focused tests as needed, then validate/review the
  integrated behavior. Avoid a separate acceptance cycle per internal helper.
- Preserve required independent review and meaningful validation. After a fix,
  recheck affected behavior and required regressions rather than repeating
  unrelated checks. Specification expectations remain grounded in agreed behavior.
- Phase 8 is not an obligation to implement every old idea. Record why an item
  proved unnecessary or superseded; move genuinely new ambitions to future plans
  rather than leaving this rollout permanently open.
- Phase 7 includes [Development Artifact Overlay](../spec/development-artifact-overlay.md)
  as native product functionality, not a skill-managed artifact workflow. Use
  CNCF resources and SBT/Cozy adapters; leave SBT cache exclusion to its tools
  without a machine-wide product mutex. Development-harness restrictions stay
  outside the public product contract.
- [Managed Test Suites](../notes/managed-test-suites-and-verification-cost-guard.md)
  are allocated by the [Phase 5/6/7 checklist](managed-test-suites-phase-checklist.md).
  AI designs test metadata and selects Slice features; runtime queries CNCF
  Phase 103 discovery, with actual runtime connection acceptance in Phase 5.1.
  Executable test annotations/CML properties are the source
  of test declarations. The management file remains the Slice validation plan:
  acceptance conditions, metadata selection, additional operation refs and typed
  parameters. Evidence records the actual execution; metadata is not duplicated.
  ADMISSION 1min/FULL 10min are cost targets, not failure or expiry rules. FIX
  revalidation uses SMOKE and the same admitted Slice FOCUSED without silent
  expansion. Runtime warnings require a human decision before AI improvement.
  Phase 4 event delivery and later dashboards/analytics do not block this slice.
- Fix convergence uses the current affordable measurements and bounded AI hints.
  Ordinary repair count is a convergence parameter; hygiene/minor corrections
  do not increment it but their repetition still affects convergence judgment.
  A separate absolute hard limit of 10 automatic Fix cycles counts all batches,
  including hygiene/minor work. Phase 5 owns both counts/guard transitions,
  Phase 6 supplies AI assessments and Phase 7 uses the shared behavior. No
  automatic allowance reset, project-lifetime repair total or new expensive
  instrumentation is introduced.
- Orca-derived Issue tracking extends those same boundaries: Phase 5 owns scoped
  issue identity, deterministic Fix reconciliation, evidence-confirmed resolution
  and resume reuse; Phase 6.2 connects typed fixer/reviewer feedback; Phase 7 applies
  them across repositories/overlay selections. Zero-fix is a stall signal that
  still allows supported partial progress. Narrowing intermediate review cannot
  discard issues or required acceptance coverage. Missing stable source identity
  is not a new execution blocker; no hash/copy/TTL integrity mechanism is added.

Use the ordinary Phase 8 list and existing journals for carryover. No new hash,
snapshot, whole-content comparison, approval-expiry rule or independent
unchanged-state proof is introduced. Preserve existing Goal identities, original
bases, PLAN epochs, review/repair histories and actual validation evidence.

This roadmap changes planning only. It neither completes a Phase nor changes a
live Goal, performs the user's scheduled stop, resumes development, or publishes
or commits a release. The existing development task applies the revised scope
at its coherent stopping/handoff boundary.

The 2026-10-06 resumption is retained in the
[resumption record](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-three-workflow-resumption.md).
The subsequent 2026-10-07 user stop supersedes it: CNCF runtime validation 1059
passed 123 tests / 17 suites; SimpleModeler source/spec are applied but unvalidated,
and request 1060 was not started. See the
[stopped handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-07-approved-help-and-runtime-bootstrap-resumption.md)
and [replanning decision](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-07-development-plan-optimization.md).
This planning revision neither resumes the Goal nor checks off runtime acceptance.

Decision record: [incremental-use rollout](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-incremental-use-phase-rollout.md).
Interface/use timing revision: [Phase 6 skill integration](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-phase-6-skill-integration-boundary.md).
Phase 2 workflow selection: [three-workflow practical boundary](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-phase-2-three-workflow-boundary.md).


## Validation metadata producer/consumer sequence

[CNCF Phase 103](https://github.com/asami/goldenport-cncf/blob/main/docs/phase/phase-103.md)
provides the shared ABI and discovery. Phase 5 preserves the delivered foundation;
Phase 5.1 verifies actual runtime queries/selection/execution connections.
Phase 6.2 connects metadata/test authoring skills and Phase 7 extends use
across repository/overlay contexts. CNCF Phase 101 resource work remains separate.
[textus-cbd-support Phase 14](https://github.com/asami/textus-cbd-support/blob/main/docs/phase/phase-14.md)
static analysis/KPI uses the same ABI and runtime evidence;
implementation is assigned to Mac mini, with coordination documents updated here.
Its application completion is not a gate for Phase 5 runtime acceptance.


## GitHub planning summary — retained historical context

The following summary was published in the merged GitHub parent
`915e0e5ff0d5910353b62bec0940eab560e085e9`. The detailed roadmap above
retains the subsequently adopted Phase 5.2/5.3 and Phase 6–9 directions.

> The planned sequence is Phase 2, Phase 5/5.1, the Phase 6 family, Phase 7, Phase 8, Phase 8.1 and existing Phase 9.
> This page indexes the Phase 6–8 planning material published here. Earlier
> phase work and its acceptance remain separate.
>
> | Phase | Planned delivery | Use |
> | --- | --- | --- |
> | [6: Thinking modes and skill integration](phase-6.md) | Connect selected skills and command invocation to the existing workflow runtime | Begin gradual use after connected acceptance |
> | [7: Multi-repository synchronization and artifact overlay](phase-7.md) | Connect native publication, selection and workspace behavior to real consumers | Continue use and validate the selected overlay scenarios |
> | [8: Runtime extensions and practical closure](phase-8.md) | Select necessary extensions from carryover and real-use findings | Close the finite supported scope without requiring every optional provider experiment |
>
> The [manual local LLM trial](phase-8-local-llm-reference.md) is reference
> information. It is not a completion condition for any of these phases.
