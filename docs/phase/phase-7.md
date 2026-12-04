# Phase 7: Multi-Repository Synchronization and Development Artifact Overlay

## Source-project follow-on on hold — 2026-11-23

[Phase 7.1](phase-7.1.md), with its [acceptance checklist](phase-7.1-checklist.md),
is on hold by user decision. Do not implement the proposed `localProject` route
or adopt its source-first default. Continue with the existing project-scoped local
JAR connection as recommended; machine-wide local JAR consumption remains an
explicit alternative. The hold preserves Phase 7's accepted results, historical
limitations and the separate operational residual in Phase 22. It reopens no
accepted Phase/Step and changes no live Session or captured delivery choice.

## Operational release follow-up — 2026-11-22

The operational integration candidate passed production Compile. Its four
focused suites recorded 379 successful cases and two stopped cases. After
configuring the fixture's owned validation-capture workspace, the connected
B delivery and A continuation case passed. The other case reached
`DirtyPostCommit`. Its managed Compile and TestOnly processes exited 0, but
the public compact receipt did not satisfy the fixture's inline exit-code
assertion, so the later dirty-source rejection assertions did not run.
The remaining case and the evidence required to close it are in
[Phase 22, P22-11](phase-22.md#phase-7-operational-qualification).
Keep the original failed observations and the successful cases at their
actual scope. The active Phase 7 Session and its adopted Plan retain their
current state.

## Parallel development first — 2026-11-11

The Phase order is **7 -> [11.1](phase-11.1.md) -> [8](phase-8.md) -> [8.1](phase-8.1.md) ->
[9](phase-9.md) -> [18](phase-18.md)**. Within Phase 7, deliver the minimum
practical managed parallel-development route first, then complete the remaining
Phase 7 acceptance.
Phase 8 owns subsequent operational improvements; Phase 8.1, formerly 6.12,
owns the Scala-quality plan. Neither is an entry gate for Phase 7.

Use two independent consumer/dependency lanes to qualify isolation and progress.
Each consumer A keeps its Goal and Session while runtime prepares its selected B
worktree, dispatches bounded semantic work, awaits actual checks/publication,
collects the attributed result and resumes the matching A continuation. Pure
waiting and result transport require no periodic AI coordinator. One lane waiting
or needing a Human decision must not serialize the unrelated lane. FIFO remains
local to its selected destination queue, not a machine-wide execution lock.

Source worktrees and artifact repositories remain separate managed resources.
Publish/select exact B artifacts in the selected development scope and validate
the affected A integration; an acknowledgement or worker exit is not delivery.
Synchronize only the selected B worktree with its explicitly configured GitHub
branch, using the existing direct managed-dependency route rather than collecting
another B checkout's changes or requiring canonical B main to be clean. Ordinary
main synchronization retains its separate local-first policy.

Reuse qualified 6.x execution, commit/recovery and synchronization. Bring the
minimal resource/artifact selection and A/C integration forward from the existing
A/B/C/D plan. Preserve all original scenario/checklist IDs, independent review,
required checks, genuine authority decisions, UNKNOWN/failure distinctions and
repair accounting. First-route delivery is not whole-Phase acceptance. This
priority supersedes the older assigned-chat-first and overlay-first schedules;
it neither changes an active Session nor grants new execution authority.

## Directory-list predecessor and local workspace scope — 2026-10-31

[Phase 6.11](phase-6.11.md) owns ordinary batch synchronization of explicitly
supplied existing checkout directories, including validated automatic merges,
partial results and preserved lower-level APIs. That caller simplification does
not wait for this Phase. Phase 7 retains project-local managed worktree/subtree
lifecycle, dependency-development modes/FIFO, artifact selection and integration.
Consume 6.11 for synchronization rather than rebuilding an AI-driven per-repository
loop. Existing A/B/C/D and P7-DD/DAO identities and evidence remain unchanged.
This clarifies ownership without declaring any pending Phase 7 condition accepted.

## Commit/recovery predecessor — 2026-10-26

The planned rollout is Phase 6.7 -> [Phase 6.8](phase-6.8.md) ->
[Phase 6.9](phase-6.9.md) -> [Phase 6.10](phase-6.10.md) ->
[Phase 6.11](phase-6.11.md) -> Phase 7 -> [Phase 11.1](phase-11.1.md) -> [Phase 8](phase-8.md) ->
[Phase 8.1](phase-8.1.md) -> existing Phase 9 -> [Phase 18](phase-18.md).
Consume 6.10's optional operating-profile selection and endpoint metrics without
changing issued work or requiring model comparison/complete usage measurement.
Consume 6.9's clean/dirty single-repository orchestration and impact-selected
validation under the [runtime contract](../spec/repository-sync-runtime-orchestration.md).
Do not recreate caller-side preparation or treat UPDATED alone as a FULL gate.
Consume 6.8's qualified common authority, commit preparation and result/recovery
owner for related-project delivery. Do not rebuild it or introduce per-file,
document-SHA or per-normalization Human/AI gates. Retain Phase 7's original
FIFO, dependency modes, artifact/subtree and synchronization acceptance. This
allocation does not stop the current P67 repair or enlarge 6.7 acceptance.

## Dependency development delivery priority — 2026-10-26

Adopt [three dependency modes and delivery](../spec/dependency-development-delivery.md):
Fixed, assigned development chat with runtime-owned FIFO, and managed development
subtree. Track implementation in the [P7-DD checklist](phase-7-dependency-delivery-checklist.md).
The English [handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-26-phase-7-dependency-development-modes-handoff.md)
records the user direction and preservation rules.

Assigned-chat work completes through local commit and successful scope-private
artifact publication, as refined by the 2026-11-10 policy below.
Small defects and larger ad hoc work use Phase 6.8's independent
[sm-delegate-task](../spec/delegate-task.md) route, with shared runtime execution
and impact-selected verification. Do not wrap or change test-fix/goal-task
contracts. Explicit Phase development uses the existing sm-goal-phase contract. Larger work
then attempts best-effort sm-repository-sync, with development/local publication
and synchronization reported separately. A failed/deferred sync does not revoke
local delivery or consumer usability.

Phase 6.7 supplies single-request Task/FIX execution and initial chat handoff.
Phase 6.8 supplies single-request delegated execution, mandatory commit, required
publication and returned-result adoption. Phase 7 owns mode selection, durable
FIFO, related-project delivery policy, consumer integration, subtree/workspace
selection and synchronization, reusing that route. Do not add these queue/three-mode
requirements to ongoing 6.6/6.7 acceptance. Existing GoalPhase execution is reused.
Phase 17 retains optional Task/FIX breadth and is not an initial dependency.

### Dependency synchronization routes — 2026-11-09

Keep two purposes and their routes distinct. Ordinary integration into main
uses working checkout -> canonical local main -> GitHub main (`local-first`).
For Phase 7's managed dependency B developed for A, synchronize only A's selected
B worktree <-> the explicitly configured B GitHub branch. No other local B
worktree or canonical main checkout participates; do not collect its dirty work,
merge its unpublished commits, update it or require it to be clean. This
preserves independence between parallel development efforts.

Use the existing scoped route/configuration owner. For a managed B request to
remote main, explicitly select `main-integration=direct` in that dependency's
synchronization context. A non-main target retains its configured branch.
Do not change ordinary defaults, force every A/root request to direct, infer a
target from directory proximity, or fall back to another checkout on failure.
Reconcile the selected GitHub changes with normal checks/review and permitted
non-force push; retain actual conflicts and separate local delivery/sync results.
Ordinary shared Git metadata/resource handling is not inclusion of another
worktree's source, and no new global locking or isolation machinery is required.

The [dependency contract](../spec/dependency-development-delivery.md#managed-dependency-synchronization-isolation--2026-11-09),
[main-route contract](../spec/repository-sync-local-main-integration.md#phase-7-managed-dependency-route)
and [decision journal](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-09-phase-7-managed-dependency-ai-cost.md#follow-up-two-synchronization-routes-for-parallel-development)
define this planned allocation. Exercise the distinction in P7-DD-09 and the
existing C workspace scenarios, including an unrelated B worktree with dirty
and unpublished work. Preserve its source and existing active Sessions; this
planning change does not authorize current worktree creation or a route change
for an already issued request.

### AI cost in managed dependency development — 2026-11-09

The user confirmed the managed-development scenario: A needs a B change; develop,
validate and commit B in A's explicitly managed area; publish B's JARs and metadata
into the selected development repository; A selects that exact result and runs
affected consumer checks; synchronize both registered A/B source targets under
existing authority. The [cost-planning journal](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-09-phase-7-managed-dependency-ai-cost.md)
records why this may reduce AI management cost compared with the assigned-chat
route. This is an expected benefit, not a measured saving or a change to the
three configured modes, FIFO ownership or revised delivery order below.

Connect the cost objective to the existing managed-subtree/overlay route:

- Runtime owns worktree preparation, managed build/publication, artifact
  selection, waiting/result collection and synchronization through existing
  CNCF resources and typed owners. The parent handles actual semantic work,
  conflicts, review and material Human decisions; do not reconstruct an AI
  command/confirmation loop for every mechanical operation.
- Keep a bounded B assignment and references to its existing contracts, code,
  decisions and evidence. Avoid repeatedly restating the request or importing
  the whole B development chat. Return usable result/artifact references and
  unresolved issues so A can continue without manual JSON or log transcription.
  Context isolation is not permission to discard knowledge and rediscover B.
- Preserve exact producer-result selection and reuse applicable producer
  validation at its actual scope. A still owns required generation, compilation
  and integration checks. Do not reduce cost by skipping review, required tests
  or actual effect admission, or claim producer publication proves A acceptance.
- Worktree setup and repeated builds can add cost. Use the standard
  `.textus/sm-workflow/work.d/` layout and explicit resource bindings; worktrees
  and artifact repositories are separate resources, and A consumes a selected
  publication rather than copying or finding the newest JAR. Git synchronization
  does not silently rebuild, republish or change A's artifact selection.

During the existing P7-DD-09 and A/C/D connected scenarios, record available
management/parent responses, cross-chat dispatch/wait/result handoffs, Human
prompts, control-transfer/context usage and actual implementation/review/rework
alongside successful producer delivery and consumer integration. Include setup
and both projects' attributable work; do not count moving work to a subagent or
another chat as eliminating its cost. Compare equivalent outcomes and required
checks with assigned-chat observations where available; mark gaps unknown.

Keep development, local publication/selection, A acceptance and A/B GitHub
synchronization separately attributable. Attempt the selected synchronization
through the existing policy; a failed/deferred sync does not invalidate usable
local delivery or become a false synchronized result. No new benchmark,
accounting subsystem, fixed savings threshold or dependency on completed
Phase 8/9/13 is added. The historical 67% per-Step observation is not a forecast
for this mode. Phase 8 retains broader round-trip/context improvements and
Phase 13 systematic usage collection. This planning selects no new worktree or
dependency mode for an active Session and changes no current ownership.

### Runtime-managed A/B dependency execution — 2026-11-09

For the selected managed-development scenario, the user explicitly requests:
**park A's work -> execute B in a dedicated subagent -> await B's result ->
resume A**, with that lifecycle owned by the runtime. Parking means waiting on
the dependency in the active Goal and existing A Session, not ending the Goal,
cancelling the work or requiring a new Start. A does not continue its dependent
implementation while B is unresolved. This synchronous composition does not
serialize unrelated projects or replace the three configured dependency modes.

Reuse the existing Workflow, WorkOrder/Continuation, native host dispatch,
execution and evidence owners for this connected sequence:

1. Retain A's current continuation, accepted work, owned changes and required
   dependency outcome. Issue one bounded B assignment associated with A's
   actual request/Session and selected B worktree. Pass relevant B contracts,
   source and acceptance/evidence references rather than A/B chat histories.
2. Dispatch the dedicated B semantic worker through the registered host route.
   The selected model/effort can still be Sol High; context isolation does not
   require a cheaper model. Runtime retains lifecycle ownership and actual
   agent/result identities; the host owns concrete agent creation/transport.
   If dispatch requires a caller operation, use the existing typed dispatch
   handoff rather than introducing another coordinator or pretending an agent
   started before its actual host result. Independent review and managed effects
   retain their existing owners; B's implementer cannot self-accept its work.
3. Await the actual B result and any runtime-owned checks/publication without
   repeated parent inference, an additional LLM wait monitor, or AI status
   polling. Existing lifecycle events/result collection retain progress and
   activity visibility. A needs no inference merely because a timer fired or
   another unchanged status/log fragment is available.
4. Retain B's actual outcome, source/commit, exact published artifact and
   validation/review references. An acknowledgement or agent termination alone
   is not successful dependency delivery. Missing/failed publication, failed
   required checks and live/unknown effects remain distinct. Return to the
   parent when a semantic judgment, genuinely new Human decision or exception
   needs it, instead of silently treating unresolved B work as success.
5. On successful delivery, schedule A's original continuation through the
   existing host/Goal integration. A receives a compact result with resolvable
   references, selects that B artifact and performs affected consumer checks.
   Preserve A's Goal/Session, accepted work, history and repair accounting;
   reuse applicable B results without re-Start, accepted re-Submit or successful
   effect replay. A/B source synchronization retains its separate existing
   policy and outcomes.

Prove the sequence in the existing P7-DD-09/A/C/D route: A is waiting while its
dedicated B worker runs; pure waiting causes no periodic parent/monitor inference;
the matching successful result resumes the same A continuation and reaches actual
consumer integration. Also exercise a B failure or decision-needed outcome and
stop/defer handling without false A success, lost pending work or duplicate B
execution. Confirm actual automatic Goal continuation through the selected host;
a saved result or notification alone is not acceptance of automatic A resumption.
If that host capability is unavailable, report the unsupported behavior and retain
the supported route rather than claiming this scenario delivered.

Keep sufficient scoped B knowledge and short result references so isolation does
not cause repeated discovery. Compare management/waiting inference and total A/B
work, including subagent setup/context costs. Dedicated workers are not themselves
an access-control boundary: worktree/resource authority and verification remain
enforced by their normal owners. Eliminating the worker is not an assumed cost
saving or a substitute for those controls. The earlier observed 17.5% cost for
parent waiting responses spans other work too; it is not a savings forecast for
this A/B route. The [journal](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-09-phase-7-managed-dependency-ai-cost.md#follow-up-runtime-managed-a-stop-b-subagent-wait-and-a-resumption)
records this clarification. No active Session or present CNCF development owner
is changed by this plan.

### Revised main-route order

Updated 2026-11-11: the parallel-development-first priority above supersedes
older assigned-chat-first and overlay-first ordering. Retain A/B/C/D, P7-DD and
P7-DAO identities, existing evidence and every remaining acceptance obligation.

| Order | Work | Connected evidence |
| --- | --- | --- |
| 1 | Reuse qualified 6.x routes; select managed B worktrees, scope-private artifact repositories and one bounded producer/consumer route | Actual source/artifact attribution and consumer integration; no whole-overlay or whole-8 gate |
| 2 | Qualify two independent managed A/B development lanes with runtime-owned dispatch, wait/result collection and matching A resumption | P7-DD-09 and existing A/C/D isolation cases; one waiting lane does not stop the other, no periodic AI wait monitor |
| 3 | Complete assigned-chat delivery and per-destination FIFO for two requests; retain fixed-mode refusal and Task/Phase return/adoption | P7-DD delivery/recovery cases, queue ordering and separate best-effort synchronization results |
| 4 | Complete remaining B/C, overlay/workspace breadth and every P7-DD/DAO scenario | Reuse applicable evidence and validate changed conditions; no silent loss of original obligations |
| 5 | D integrated review/upstream closure, supported-use guidance and Phase 7 closure | Distinct actual Phase acceptance; preserve history, failures, UNKNOWN and counters |

Both managed and assigned-chat delivery reuse the minimal scoped artifact route;
complete overlay breadth is not a prerequisite for that first route. Required
generation is included when the selected consumer needs it. Subtree denotes a
logical managed area, using existing CNCF resources rather than presuming a Git
subtree command. This order authorizes no current worktree creation or execution.
Planning changes no active Session, original base, accepted result, repair count
or validation history. Reconcile pending Human records only through public
admission; necessary same-purpose file additions do not create caller approval gates.

## Phase development permissions and scoped JARs — 2026-11-10

Consume [PDP-01–09](../spec/phase-development-permissions.md) and
[PA-D6–8](purpose-based-authorization-correction.md). Dependency projects already
incorporated into this Phase's managed scope are ordinary development targets:
their repair needs no additional dependency-repair Human decision. External
dependency repair and shared CLI update have independent Phase properties
defaulting to false. Initial true or genuine mid-Phase Human enablement allows
further in-purpose work without repeated permission questions. A shared host
installation remains distinct from development of its managed producer.

Dependency JARs are valid only in the selected development scope. Reuse existing
development artifact repositories, consumer bindings and overlay/selection for
producer publication and consumer resolution. Do not publish the repair JAR to
ordinary shared Ivy/Maven local repositories or change unrelated consumers.
The minimal isolated route belongs in main-route orders 1–2; full overlay breadth
can follow. This supersedes the earlier ordinary global publishLocal shortcut,
including older A/B/C/D wording where applicable. Retain P7-DEP01–03 and the
dependency-edge model; no second repository manager.

Track P7-DD-13–15. Preserve ongoing work and pending Human records; this allocation
does not restart/replan Phase 6.11, enable live properties or claim qualification.

Authorization reuse (2026-10-25), extended by the Phase policy above: related-project delivery consumes the
[purpose-based authorization correction](purpose-based-authorization-correction.md).
Additional necessary files within the admitted Component/purpose/acceptance/operations
are scope updates judged by sm-workflow, not automatic Human questions. Preserve
real Component and operation boundaries. Reuse the producer implementation and
evidence; do not create another consent owner or repeat accepted Phase 6 work.

### Phase/Task-owned chat permissions — 2026-11-21

Clarify P7-DD-01/04/10/13 within the ongoing Phase 7 delivery work. Reuse the
existing dependency-edge `AssignedChat` binding, delegated request contract and
purpose-based authorization owner. Existing source already checks the configured
destination; the Phase policy retains admitted in-purpose repair permission.
These authored mechanisms do not establish installed qualification of the complete
Phase/Task permission lifecycle described here.

Each Phase or Task retains its effective permitted destination chats and their
authorized scope in the existing Workflow state. Bind the actual chat identity
to the responsible Component/project, development purpose, acceptance boundary,
permitted operations and explicit exclusions, with the original authorization
references. A Task may inherit applicable authorization from its owning Phase
or retain its own adopted scope; it cannot enlarge that authority by changing
caller settings. A chat's availability or registration alone grants no effects.

Within that retained scope, runtime admits necessary requests, same-purpose
follow-up requests, repairs, affected revalidation and result return/adoption
without another Human permission question. Preserve destination FIFO and actual
validation, review and delivery ownership. A changed candidate, Step, source
revision, failure reason, or necessary file/test/fixture inventory does not by
itself invalidate the permission. Compare changes against the retained purpose
and actual restrictions, rather than treating an initial path estimate as a
Human-imposed exact-file boundary. Resume/reconnect retains the same policy.

A request to an unpermitted destination, work outside the adopted purpose, or
an operation beyond retained authority requires the missing direction; report
the actual difference instead of asking for the whole task again. Preserve
explicit Fixed choices, exclusions and independent shared-CLI/publication/push
permissions. Missing execution configuration is a setup error, not absent Human
consent. Unknown effects still require normal reconciliation before any retry.

For example, an admitted Cozy generation repair includes its necessary tests
and fixtures, follow-up corrections and revalidation within that same purpose;
changing their inventory must not produce another `ApproveDependencyScope`
question solely for those changes. This does not authorize unrelated Cozy work
or an excluded effect.

Integrate this clarification at the next applicable boundary of the existing
Phase 7 work. Retain original Step/condition IDs, accepted results, successful
checks, Sessions, histories and repair counts. Do not restart/rebaseline the
active Phase, add a separate permission store or approval gate, or mark existing
pending Human questions answered through this document. Reconcile legacy pending
records through the existing public continuation using genuine retained authority;
otherwise identify the actual missing decision. Track remaining qualification
under P7-DD-01/04/10/13 without reopening already covered acceptance.


Evidence ownership update (2026-10-20): consume [Phase 6.4](phase-6.4.md)'s
accepted operational use of [Phase 12](phase-12.md)'s common Evidence service.
Use Evidence/Journal IDs and automatic result recording; earlier references to
AI recording or exact destinations do not require Markdown edits or public
absolute paths. Shared storage remains one service. Existing work IDs, overlay
scope and evidence remain unchanged.

Production-first revision (2026-10-18): references below to Phase 6 delivery of
CBD-backed P6-SQ01..05 are superseded by [Phase 10](phase-10.md). Consume the
accepted ordinary review/Admission route for this Phase; do not wait for Phase
10 or claim deferred CBD coverage. Reuse CBD integration when actually accepted
and explicitly selected. Other owned delivery/validation obligations remain.


Status: planned
Planned: 2026-10-04
Depends on: Phase 1, Phase 5, Phase 6.3, Phase 6.4, Phase 6.5

## Workflow-optimization predecessor — 2026-10-20

[Phase 6.5](phase-6.5.md) now follows 6.4 and precedes this Phase. Consume its
accepted conditional Action policy, ordinary reviewless Step admission and
Step/Release FIX alongside 6.4 evidence storage. PLAN selects semantic-review
Steps when needed; Release retains integrated business/meaning review. CBD
remains OFF pending Phase 10; observed convergence extensions remain in Phase 9.
The existing A -> minimum C -> remaining B/C -> D implementation order, work IDs
and acceptance remain unchanged. Earlier ordinary Step-review references describe
the producer history, not a new mandatory per-Step review after 6.5 adoption.
See the [handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-20-phase-65-workflow-optimization-handoff.md).

## Evidence-storage predecessor — 2026-10-13

[Phase 6.4](phase-6.4.md) now follows 6.3 and precedes this Phase. Consume its
accepted local evidence allocation/archive/lookup and AI-recording interface
for released workspace execution evidence. Work files and logs/results/media
remain outside Git. Retain evidence using the configured host's
[local archive layout](../spec/evidence-storage.md#destination-and-representation).
Canonical source, decisions, accepted product
inputs and Phase state retain their roles. Storage location records do not
replace test/acceptance evidence, and archive failure is not product-test failure.

Use the facility before freezing selected synchronization paths; keep live
dependencies at their bound locations. Do not reimplement archival, silently
clean already tracked evidence or rewrite Git history. Artifact overlays remain
this Phase's separate development-artifact responsibility. The Phase 6–6.3
aggregate validation chain remains closed at its original final owner.

## Phase 6 split dependency correction — 2026-10-13

The earlier broad Phase 6 references in this document denote the accepted
[6 -> 6.1 -> 6.2 -> 6.3 family](phase-6.md#applied-split--2026-10-13), not
completion of the narrowed first member alone. Consume 6's client/modes/session/
provider contract, 6.1's execution/plan/Step-review contract, 6.2's FIX/reset/recording/
dependency contract and 6.3's integrated PHASE/FINAL/use evidence. Initial staged
review is owned by 6.1 and 6.3; it is not deferred to Phase 9. This Phase's identity,
scope and original historical decisions remain; no successor is started here.

## Execution plan — 2026-10-07

Continue gradual use of the accepted Phase 6 interface. Reuse Phase 2's
single-repository sync/effect path and Phase 5's validation/resources, rather
than build another workflow engine or selector. Use one explicitly configured
driver workspace for overlay and repository tests; project names remain data.
These batches preserve every overlay and workspace acceptance item below.

### Cost-first execution order — 2026-10-18

Keep the accepted 6.3 skills in production use while extending them; consume
6.4 evidence storage under the existing predecessor contract. The fastest useful
extension is one related producer/consumer development route, not completion of
every overlay operation before any workspace synchronization.

For the overlay branch after the ordinary assigned-chat delivery above, execute
**A's common bindings and one-producer/consumer main route -> C's minimum
connected workspace route -> remaining B and C cases -> D closure**. Batch letters
and work IDs retain their identities; this ordering creates no new tracking or
review cycles. Required generation from B is brought into the first route only
when that selected consumer actually needs it, not as a prerequisite to all C work.

Historical A/B/C/D work inventory: retain the cases below, while the
2026-11-11 revised main-route order governs delivery priority.

| Order | Reuse and missing implementation | Exit evidence |
| --- | --- | --- |
| 1 | Reconcile 6.3 local GoalPhase/RepositorySync, 6.4 archive and existing CNCF resources/SBT/Cozy behavior. Bind one explicit producer/consumer workspace and identify remaining CNCF101 closure duties early. | Actual required contract gaps and evidence references in the current plan; no fresh workspace or helper layer if the existing one suffices. |
| 2 | A: connect local development/commit to explicit publish/select/status and actual consumer compilation. Bring required generation wiring forward from B for this driver. | One selected development artifact reaches the consumer through normal operations, with truthful failure outcomes and necessary focused validation. |
| 3 | C: extend the accepted single-repository sync to this root plus related producer, reusing typed Git, validation and admission. | Actual dependency-ordered validation and permitted non-force convergence on the same workspace. Artifact publication/selection remains explicit; Git sync cannot switch it. |
| 4 | Complete A's second-consumer isolation and all remaining B/C requirements using the same driver: generation mismatch/correction, update/rollback/detach, verify/prune protections, workspace conflict/failure branches and plan refresh. | Applicable existing evidence plus bounded changed-path tests cover every retained checklist obligation; no new installation per branch. |
| 5 | D: assess integrated behavior, finish missing required regressions, independent review and CNCF101 acceptance/closure, then Phase 7 closure and supported-use guidance. | Full practical GoalPhase adoption with related-project management, preserving local-development/artifact/sync ownership. |

Keep necessary failure checks with the operation they protect: incomplete
publication must never become selectable, and unvalidated/unauthorized changes
must never be pushed. Later branch completion is not permission to defer these
conditions. Validate the main route as soon as it connects. Do not rerun unchanged
6.3 workflows or producer internals merely to populate Phase 7 evidence; selection
changes do require affected generation/compilation/validation even when source
revisions match. Reuse accepted integrated evidence during D rather than repeat
every successful scenario. All six SimpleModeler driver cases, nine workspace
cases, existing checklist rows and CNCF101 closure remain required.

Early A/C success does not declare Phase 7 complete or restore general worktree
use before the applicable acceptance. Continue the already accepted 6.3 scope;
record Phase 7 driver execution as bounded development until its full adoption
boundary passes. No Phase 8/9/10 wait or new cost-measurement framework is added.
See the [execution-order handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-production-cost-first-execution-order.md).

### Shared execution and plan ownership — 2026-10-12

Reuse the accepted ordinary review/Admission route from 6.1/6.3. Extend review
scope to actual workspace dependencies and consumer changes without another
review engine or repeated whole-Phase semantic review at Final. CBD P6-SQ01..05
and producer handoffs belong to Phase 10; consume them only when accepted and
selected, without making them a prerequisite for ordinary Phase 7 work.

Consume Phase 6's runtime-owned command lifecycle and live Phase-plan
synchronization. SBT/Git, generation, publication/selection effects and consumer
validation run through sm-workflow execution adapters from preparation to result
handling/cleanup, not AI command runners. AI handles semantic conflict resolution,
model/code edits and proposals; actual effects retain their existing permission
scope. No separate orchestration engine, AI log forwarding or new SBT mutex.

Refresh the relevant Phase documents before selecting the next workspace work,
retain per-repository/consumer execution facts under stable item IDs, and project
progress into the latest owned fields without replacing plan prose. Changed
dependency/acceptance requirements receive affected-scope handling under the
Phase 6 contract; document changes alone do not invalidate all workspace evidence.
Exercise this ownership through batches A/C and their integrated acceptance D:
include a plan edit between workspace steps and preservation of prior results.
No separate full workspace campaign is added for document synchronization.

### A. Normal operation to publication, selection and real compilation

1. Bind the shared project/repository/worktree graph and overlay ownership through
   CNCF Phase 101 resources. Reuse the Phase 5 slice and implement only necessary
   workspace extensions. Resolve dedicated and explicitly registered worktrees;
   no proximity discovery or second path/configuration model.
2. Fix the typed publication/selection input and SBT adapter contract together:
   unique development version format, cross-module/transitive coordinates,
   staging completion and the explicit per-build JVM-property argument. Keep
   existing dependency declarations and build.sbt unchanged on supported,
   enabled sbt-cozy; document plugin setup separately.
3. Implement native publish/select/status and their execution adapter alongside
   SBT publication/resolution. Prove normal sm-workflow invocation -> staged
   JAR/Ivy publication -> selected set -> actual consumer compilation -> result.
   Start with one producer/consumer and connect C's workspace route before the
   remaining breadth. Then extend the same spec to two consumers selecting
   different versions. Do not leave native operation wiring until
   after every SBT/Cozy helper is complete.

Existing tracking: P7-DAO-01..04 plus the publication/selection parts of 06/07;
acceptance A01/A04/A07/A08/A12 is developed with this connection. Test incomplete
publication and missing/conflicting inputs before allowing a consumer selection.
This milestone is not acceptance of all six operations or all driver scenarios.

### B. Generation, selection changes and the remaining operations

Connect Cozy generation and generated-output selection records to the same
published artifacts, then implement native verify/detach/prune and complete
status. Update/rollback must refresh or restart retained classpaths and regenerate
affected output; verify generated Scala against the selected runtime API.
Exercise unchanged ordinary Cozy, a new-generator/old-runtime mismatch, corrected
selection, rollback/detach and protected active/pinned dependency closures.
Use the shared two-consumer fixture for these scenarios instead of constructing
a new installation for every operation.

Tracking: P7-DAO-05..07 completion and A02/A03/A05/A06/A09, plus P7-TS03/04.
Observe that target shared Ivy artifacts remain untouched across all six
operations through the actual execution/output paths; do not add hash/copy-based
integrity certificates or cache-wide scans. Selection verification is resolution
and compilation evidence, not an unchanged-source proof.

### C. Workspace synchronization on the same resources and validation runtime

Extend existing RepositorySync to the explicit root plus related branches.
Connect fetch/classification, allowed integration, per-repository outcomes and
dependency-ordered validation before permitted non-force push/convergence.
Reuse CNCF-discovered FULL queries: validate changed dependencies before the
root, omit precautionary FULL for unchanged repositories, and preserve explicit
conflict/failure outcomes. Overlay publication/selection remains a separate
explicit operation; Git sync must not silently publish or switch artifacts.

Tracking: existing nine workspace scenarios, P7-TS01/02/04 and P7-DAO-A11.
Use table-driven Git outcome cases and representative real repository effects.
Independent test scheduling is allowed by product policy; development SBT still
uses the external registered runner/serial wrapper. Neither sm-workflow nor a
test fixture may bypass that harness rule to demonstrate product concurrency.

Batch C depends on the common resource/operation bindings in A, not completion
of every generation/prune detail in B. Both B and C remain required before
closure; C can advance once its actual prerequisites are available. Do not
suspend all workspace progress for unrelated overlay implementation detail.

### D. Integrated acceptance and upstream closure

Complete all six SimpleModeler driver cases, supporting overlay cases, nine
workspace cases and assigned managed-suite coverage using the assembled paths.
Required independent review covers the native operations, adapters, consumer
connections and sync/selection separation together. Reuse applicable producer
checks; repeat affected generation/compilation/tests after selection changes even
when Git revisions match. No blanket full test follows an unchanged sync.

Retain the existing order: Phase 7 driver acceptance -> CNCF Phase 101 full
acceptance/closure -> Phase 7 closure. Identify the remaining upstream closure
items during batch A and handle relevant gaps with these connections, so they
are not discovered only at the end. Do not claim full producer closure from the
Phase 5 minimum slice or weaken this gate through evidence reuse. Preserve
independent upstream acceptance obligations; batching is not a review exemption.
Document supported operations/worktree setup and continue use; optional broader
transports, providers and measurements stay in Phase 8.

## Use during development (2026-10-05)

Follow the revised [incremental-use plan](README.md): Phase 5 supplies the
runtime foundation without skills; Phase 6 delivers thinking modes and skill
integration. Gradual use begins after Phase 6.3 integrated acceptance and continues
through Phase 7. Exercise this phase against real,
explicitly configured project repositories and dedicated dependency worktrees;
use the resulting needs to prioritize bounded additions.

Use the accepted Phase 6 skill-facing contract for this integration. Extend it
explicitly when the synchronization scenario requires it and validate affected
skill consumers together; do not introduce a parallel invocation/result protocol.

Keep the planned synchronization/validation scenario as this phase's delivery
boundary. Missing functionality that prevents supported use is addressed early;
nonblocking additions belong here only when directly related and bounded.
Record other discoveries and inherited Phase 2 extensions in
[Phase 8](phase-8.md), retaining their origin, use case, implementation state
and existing evidence. Do not expand Phase 7 into every possible repository,
provider or recovery scenario. Its existing CNCF Phase 101 driver/closure
responsibility remains part of the planned work; the broader Phase 8 backlog
is not an additional Phase 7 completion gate.

Implement the connected synchronization route and its Executable Specifications
as a coherent batch, using compile/focused checks during development and
integrated validation plus independent review at the behavior boundary. Review
fixes require affected checks and required regressions, not repeated unrelated
reviews for every internal component. Once the planned scenario is accepted,
continue use and close the remaining necessary work in Phase 8.

## Goal

Extend the Phase 1 `RepositorySyncWorkflow` from synchronization of one project repository into dependency-aware synchronization and validation for a development project and the related repositories whose project-specific branches it uses.

The installed single-repository `sm-repository-sync`, including actual permitted
integration/validation/review/non-force push/convergence, must already be usable
at [Phase 6.3 completion](phase-6.3.md#single-repository-production-acceptance--2026-10-18).
Do not defer that basic route here or use Phase 7 as the first production-use
gate. This Phase adds multi-repository/worktree/dependency/overlay scope to the
accepted route, reusing its actual evidence and fixing only affected gaps.

For a root project X, synchronization MUST include X itself and the related repositories explicitly participating in X through project-specific branches. When remote changes are incorporated into one of those related repositories, sm-workflow validates the changed dependency first and validates X only after all changed dependencies have passed their full tests.

This is an extension of the existing `RepositorySyncWorkflow`, not a second synchronization workflow. It is also the project-workspace convergence counterpart to `sm-goal-phase`: GoalPhase closes work locally in one admitted repository/worktree; RepositorySync brings the root repository and its dedicated related worktrees into synchronized, validated GitHub convergence.

### Full practical GoalPhase adoption — 2026-10-18

Phase 6.3 already supplies ordinary `sm-split-phase` and single-repository
`sm-repository-sync`, plus limited single-repository `sm-goal-phase` use.
Phase 7 makes GoalPhase suitable for full practical use across related-project
development by connecting its local work/closure with this Phase's workspace,
worktree, development-artifact and dependency-aware synchronization operations.
This is the combined use of existing owners, not a new monolithic GoalPhase.

Use the existing A/B/C/D producer-consumer scenarios and accepted local GoalPhase
closure evidence to show the handoff: admitted local development/commit -> explicit
artifact publication/selection and affected consumer generation/validation ->
RepositorySync dependency-ordered synchronization and permitted convergence.
Record the actual selected repositories/artifacts and results. Do not repeat the
whole 6.3 campaign, introduce a second review cycle, or make Git sync silently
publish/select artifacts. Normal split/sync use remains available while this
extension is being developed; unsupported related-project use is not claimed
until its existing Phase 7 connected acceptance passes.

Update usage instructions at closure to distinguish the 6.3 limited GoalPhase
scope from this combined related-project workflow. Required validation, effect
authority and independence stay with their existing owners. See the
[development handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-18-three-skill-production-tiers-handoff.md).

## Development Artifact Overlay (2026-10-06)

Deliver [Development Artifact Overlay](../spec/development-artifact-overlay.md)
as native sm-workflow functionality for the same explicitly configured project
workspace. An owning worktree has a logical development-artifact repository;
each consumer explicitly selects an immutable set of unique development
coordinates. Record real producer origin and build dependencies. Do not overwrite
published coordinates, silently select the latest version, mix foreign overlays
or fall back to ordinary versions when a selected artifact is unavailable.

sm-workflow owns typed publication/selection/verification state and registered
Operations. CNCF provides standard Component configuration, persistence and
logical resource locations. SBT integration handles staged JAR/Ivy publication
and direct/transitive dependency selection; Cozy handles generator/runtime
selection, generated-output records and classpath refresh. Skills use the Phase 6
interface to call these Operations; they do not implement the state machine or
own a parallel `.codex-workflow` artifact ledger. The original skill-oriented
layout/command-envelope proposal is superseded by this native product design.

For each build, sm-workflow supplies the selected artifact input explicitly as
a JVM system-property argument. The same checked-in build.sbt serves ordinary
and overlay builds without per-selection edits. Put input handling and dependency
application in reusable common SBT integration, with any one-time plugin bootstrap
documented separately. Do not require project-specific parsing, persistent shell
environment selection or source-version rewriting to switch dependencies.

The existing build definition keeps its ordinary policy and dependency-coordinate
declarations. With a supported sbt-cozy installed and enabled, activate overlay
handling solely through the explicit selection argument; do not require
`.settings(cozyDevelopmentArtifactOverlaySettings)` or any other overlay-specific
build.sbt declaration. No argument retains ordinary behavior; an invalid explicit
selection fails. Plugin installation/enabling or version updates are separate
prerequisites, not per-build edits. Verify an existing sbt-cozy-enabled build.sbt
works without modification and without per-dependency wrappers. Actual resolved
JAR paths change with the selected unique development coordinates.

Define shared project composition and worktree operation under
`${project}/.textus/sm-workflow/resources/`: repository/dependency membership,
development branches, dedicated-versus-existing worktree policy, producer/consumer
roles and overlay owner. CNCF local configuration supplies machine-specific
existing-worktree paths. The provider places managed checkouts under `work.d/`
and development JARs/Ivy metadata under
`work.d/artifacts/<overlay-id>/repository/`, outside Git. sm-workflow resolves
these logical resources and passes explicit selection input to sbt-cozy; neither
component infers membership from directory proximity or selects the newest JAR.
Concrete definition filenames and helper APIs remain adapter design work.

Provide publish/select/status/verify/detach/prune. Preserve ordinary dependency
resolution and global caches, and leave SBT/Ivy/Coursier cache exclusion to those
tools. Do not introduce an SBT-wide or machine-wide mutex. Coordinate only real
resource conflicts such as the same publication target or selection/prune race.
The Codex development harness's existing serial wrapper remains an external
execution constraint and is not part of the product's public workflow contract.

Implement SBT publication/resolution with native sm-workflow operation/execution
adapters and normal invocation from the first batch, then extend that connected
path through Cozy selection/regeneration and the remaining operations. Keep the scope to the
[overlay checklist](phase-7-artifact-overlay-checklist.md), including the six
SimpleModeler driver cases: two independent consumer versions, unaffected
ordinary Cozy, generated-code/runtime API mismatch detection, no fallback on
failure, correct generated output/classpaths after update/rollback, and no
changes to shared `~/.ivy2/local` target artifacts across all six operations.
Use actual typed selection/resolution facts and compiler/tests, not management
hashes, full-content copies or tamper/unchanged-state certificates.

Overlay operations are distinct from Git synchronization and do not implicitly
publish, select, push or prune merely because a repository was synchronized.
Phase 7's Git validation policy below consumes the Phase 6.9 impact rules. An explicit dependency
selection change additionally requires affected regeneration, compilation and
relevant tests even with unchanged Git revisions; unchanged Git alone does not
prove an unchanged dependency environment. Publication/set creation alone is not
consumer compatibility acceptance. Phase 8 may take optional later breadth,
not the initial overlay delivery or its six required acceptance cases.

## GoalPhase / RepositorySync responsibility split

`sm-goal-phase` owns repository/worktree-local development closing:

```text
edit -> test/review -> admission -> CommitChanges -> local commit -> Step/Phase close
```

`sm-repository-sync` owns Project Workspace synchronization/convergence:

```text
root + dedicated related worktrees
  -> fetch/classify
  -> fast-forward or non-rewriting merge as required
  -> dependency-aware validation/full tests
  -> permitted non-force push
  -> convergence verification
```

RepositorySync MUST consume already-created local commits from GoalPhase without reimplementing GoalPhase closing. Conversely, GoalPhase MUST NOT grow multi-repository fetch/push/convergence semantics merely because its current worktree belongs to a larger Project Workspace.

The assigned-chat delivery policy composes these existing owners: finish local
Task/Phase acceptance and commit, publish the scope-private artifact, return the local result,
then attempt the selected best-effort sync. Reuse an applicable existing
post-completion sync result rather than scheduling it twice. Consumer adoption
does not wait for remote convergence; a live sync still retains its real resource
ownership. Failed/unknown publication is not a delivered dependency.

## Example

Project X uses project-specific branches of CNCF and Cozy.

If synchronization incorporates a remote change into CNCF only:

```text
sync Project X / CNCF / Cozy
  -> CNCF: remote change incorporated
  -> Cozy: unchanged
  -> full test CNCF
  -> full test Project X
```

If both CNCF and Cozy incorporate remote changes:

```text
sync Project X / CNCF / Cozy
  -> CNCF: remote change incorporated
  -> Cozy: remote change incorporated
  -> full test CNCF --+
                       +-> when both succeed -> full test Project X
  -> full test Cozy --+
```

Independent dependency tests SHOULD execute concurrently. Phase 5 execution policy applies: sm-workflow MUST NOT serialize sbt merely because multiple tests use sbt.

## CNCF Component resource integration

Phase 7 is the primary sm-workflow driver scenario for CNCF Phase 101. Dedicated/project-specific checkouts or worktrees MUST be acquired through the CNCF logical Component workspace/resource API. RepositorySync logic MUST NOT construct `$PROJECT/.textus/sm-workflow/...` paths itself.

The standard local mapping places sm-workflow definitions at the Component-area root, version-controlled assets under `resources/`, and runtime state/worktrees under ignored `work.d/`. The project generator supplies the generic `.textus/*/work.d/` ignore rule; RepositorySync MUST NOT edit `.gitignore`. The local provider may map project resources under the project-local Textus component area, while the logical contract keeps that physical layout outside Workflow semantics. Project-local runtime state/DataStore and worktrees share the same Component resource ownership model, but configuration continues to use CNCF's existing hierarchical configuration resolver.

## Repository set

The synchronization set consists of:

1. the root development project; and
2. related repositories explicitly used through project-specific/dedicated branches for that root project.

RepositorySync MUST NOT recursively synchronize every transitive library dependency merely because it exists in the build dependency graph.

The source of the project-specific repository/branch relationship MUST be deterministic project configuration or equivalent explicit project metadata. Discovery by repository-name guessing is not allowed.

## Synchronization result

RepositorySync records a typed result for every repository sufficient to distinguish at least:

- UNCHANGED — no remote change was incorporated;
- UPDATED — remote change was incorporated into the local project branch;
- CONFLICT — synchronization cannot be completed without resolution;
- FAILED — synchronization itself failed.

The implementation MAY refine UPDATED into fast-forward/merge/rebase-related facts when useful. Validation selection consumes the Phase 6.9 integration semantics and actual program/dependency impact; UPDATED alone does not require product tests.

A fetch with no incorporated working-branch change is not UPDATED.

## Validation policy

The Phase 6.9 target replaces the earlier UPDATED-implies-FULL rule. Historical
validation results remain unchanged; qualification/adoption is still required.

1. Each repository consumes the clean/dirty Phase 6.9 route. Equal, push-only and
   fast-forward need no additional product test solely for synchronization.
2. A document-only merge with no program-input impact needs no FULL. Program-
   affecting integration selects uncovered focused/FULL coverage by actual impact
   and reuses applicable validation/review, not by UPDATED or merge status alone.
3. Phase 7 additionally assesses actual changes to the root's consumed dependency
   or overlay selection. A changed selected dependency can require root validation
   even when its source is unchanged; a provider document update or unselected
   source change does not automatically change the consumed dependency baseline.
4. Run only required uncovered dependency checks, concurrently when independent,
   before dependent root checks. FULL applies only where that impact requires it.
5. Failed or unknown required dependency validation cannot establish successful
   root integration. Preserve completed results and the actual unresolved scope.
6. Unchanged applicable inputs and mere Git synchronization add no precautionary
   full test. HEAVY remains separately selected under the existing contract.

## Managed validation across repositories and overlays (2026-10-06)

Consume Phase 5's managed suites and Phase 6's semantic design/FIX connection,
following [the suite contract](../notes/managed-test-suites-and-verification-cost-guard.md)
and [decision journal](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-06-managed-test-suites-cost-feedback.md).
The policy above determines **when** a repository needs FULL; CNCF Phase 103
metadata discovery determines its FULL operation membership. FULL is not an
unconditional synonym for `sbt test`. Do not introduce a registry, another
annotation parser or AI-selected execution-time class list.

Query each required project's resolved metadata and record actual operation IDs,
metadata/ABI revision, Candidate/input context, reason, outcome and duration.
Missing required coverage is an explicit gap; metadata changes follow ordinary
Candidate/review/admission through Phase 5/6. Dependency validation precedes root
validation; failed dependencies do not permit successful-root acceptance.


The normal FULL target is <=10 minutes, with explicit justified exceptions and
separate optional HEAVY. Cost warnings do not change PASSED to FAILED, reject sync
by themselves, trigger a retry or invoke AI without a human decision. HEAVY is
not automatically added to RepositorySync. Independent tests remain eligible for
concurrent execution; SBT's own cache coordination stays outside Workflow policy.

Overlay selection changes can require validation even when source Git revisions
are unchanged. Capture the actual selection and resolved dependency context in
the invocation/result alongside the candidate and suite revisions. Perform
affected regeneration/compilation through the existing typed operations and run
the metadata-derived purpose/feature query required by the admitted policy.
Choose that profile before executing the change; do not improvise a broader test
set after a failure. Compile generated code to detect generator/runtime API
mismatch. Publication success alone is not compatibility evidence. Revision and
selection references are contextual facts, not hashes or unchanged-state proofs.

The [managed-suite Phase 7 acceptance](managed-test-suites-phase-checklist.md)
extends the existing Git/overlay cases: per-project FULL metadata selection and ordering,
unchanged repositories avoiding precautionary runs, PASS with cost warnings,
explicit HEAVY policy and overlay-context-aware verification using CNCF metadata
queries. No additional test-selection engine or integrity ledger is introduced.
Any resulting TEST_FIX/REVIEW_FIX uses the common Phase 5/6 convergence policy:
ordinary repair count as a convergence parameter, hygiene/minor ordinary-count
exclusions with retained convergence effects, bounded AI feedback, and a separate
absolute hard limit of 10 automatic Fix cycles including hygiene/minor work. Do not create repository-sync/overlay-specific lifetime
repair totals, reset active loops on a worktree/chat switch or add new measurement
machinery merely because several repositories participate.
Issue source identities include repository/provider scope so same-named failures
remain distinct. Use the shared ledger/reconciliation and evidence-confirmed
resolution rules, with no per-repository duplicate workflow. Normal continuation
after a requested answer retains applicable completed evidence, issues and both
counts. Changed overlay selection/resolved dependencies require affected
revalidation even when source revision matches. Verify these cases within the
normal execution. This does not promise recovery of an interrupted execution or
uncertain effects. The Phase 5.1 fresh-start boundary carries forward: abandon
an unsuccessful run and start a new execution from the beginning; do not restore
removed replay, history-comparison or intermediate-recovery guarantees.

## Dependency ordering

Validation follows the explicit project dependency relation, not repository enumeration order.

For the Phase 7 minimum scope, project X is the root and its dedicated-branch repositories are dependency nodes. If dependencies between those related repositories are explicitly known, their tests MUST respect that ordering. Otherwise independent nodes may be tested concurrently.

The root project is the final validation node.

## Operations

Consume Phase 5.3's current RepositorySync Start/Advance/Submit contract and
Phase 6's actual client integration. Extend the business payloads where required
for workspace scope; do not restore the historical WorkflowInvocationSelection
caller envelope or introduce a parallel ProjectSync protocol.

Git synchronization and full tests are runtime execution work, with actual
adapter results consumed through the existing continuation/completion boundary.
Only semantic work such as conflict resolution or review is dispatched to AI;
its Submit result is displayed before the next Advance as in the common loop.

## Evidence

For each repository preserve enough evidence to establish:

- repository identity;
- local/project-specific branch identity;
- synchronization result;
- whether a remote change was incorporated;
- before/after revision identity as normal Git revision evidence;
- whether full test was required;
- full-test execution identity and result when required.

Revision identifiers are observational Git evidence. Phase 7 MUST NOT introduce custom content hashing or integrity machinery.

## Conflict and failure behavior

A Git conflict is a normal explicit Workflow outcome requiring resolution. Phase 7 MUST NOT add speculative rollback, repository backup, duplicate working trees, integrity verification, or contamination-prevention machinery merely because synchronization may fail.

After conflict resolution, validation requirements are derived again from the actual incorporated changes.

## Executable Specification requirements

Demonstrate at least:

1. root and related repositories unchanged -> no full test;
2. root only UPDATED -> root full test;
3. CNCF-like dependency only UPDATED -> dependency full test, then root full test;
4. two independent dependencies UPDATED -> their full tests may overlap, then root full test after both succeed;
5. dependency full test failure -> root validation does not proceed as if the synchronized set were valid;
6. root unchanged but dependency UPDATED -> root still receives full test;
7. fetch without incorporation -> no UPDATE-triggered full test;
8. synchronization conflict -> explicit unresolved result, not automatic defensive recovery;
9. two sbt-based dependency full tests are not globally serialized by sm-workflow solely because they use sbt.

## CNCF Phase 101 closure gate

Phase 7 is the final driver acceptance for CNCF Phase 101. After the RepositorySync/worktree acceptance scenario succeeds, Phase 7 MUST cause/record CNCF Phase 101 full acceptance and closure before Phase 7 itself closes. A Phase 5 minimum-slice acceptance of Phase 101 is not sufficient for this gate.

The closure order is:

```text
sm-workflow Phase 7 driver acceptance
  -> CNCF Phase 101 full acceptance / close
  -> sm-workflow Phase 7 close
```

## Dogfooding / reference scenario

The development of sm-workflow itself is a normative driver scenario: sm-workflow uses a dedicated CNCF worktree to develop CNCF Phase 101 while the root sm-workflow project proceeds through its own phases. GoalPhase may locally close work in either admitted worktree; RepositorySync must later treat the root and dedicated CNCF (and, where present, Cozy) worktrees as one explicit Project Workspace for synchronization, dependency-aware validation, permitted push, and convergence evidence.

This scenario must be supported through the same public project/workspace model intended for later `sm-repository-sync` use, not by a one-off development script or hard-coded repository names.

## Practical completion condition

The [dependency delivery checklist](phase-7-dependency-delivery-checklist.md),
existing multi-repository synchronization scenario below and Development Artifact
Overlay checklist must be accepted for Phase 7 completion.
The Phase 7 [managed-suite integration items](managed-test-suites-phase-checklist.md)
are also part of those connected scenarios, not a separate generic framework.
Record actual integrated validation and independent review for each delivered
behavior; tracking rows are not separate helper-level review gates.

Phase 7 is complete when a real root project using at least two project-specific related repository branches can execute one RepositorySyncWorkflow that:

- synchronizes the complete explicit repository set;
- identifies exactly which repositories incorporated remote changes;
- runs full tests only where required by the validation policy;
- runs independent dependency tests concurrently where possible;
- waits for successful dependency validation before root validation; and
- returns typed synchronization and validation evidence for the complete operation.

## Non-goals

- Synchronizing every transitive build dependency.
- Global sbt/Ivy/Coursier locking.
- Full-testing unchanged dependency repositories as a precaution.
- Automatic semantic conflict resolution.
- Defensive repository backup/rollback/integrity machinery.
- Replacing Git's own merge/conflict semantics.
- General provider-selection semantics; generic execution-requirement semantics are established in Phase 6.
- Defining a new quality/assurance policy for RepositorySync. Phase 7 consumes the Effective Acceptance Boundary established in Phase 6 and MUST NOT enlarge it merely because repository synchronization exposes constructible race, recovery or consistency scenarios.

RepositorySync validation and Review use the same Effective Acceptance Boundary as the owning Goal/Phase. In particular, precautionary full tests, backup/rollback/integrity machinery, duplicate synchronization arbitration or clean recovery from out-of-model operational accidents do not become Phase 7 acceptance requirements unless the boundary explicitly requires them. Phase 9 owns richer boundary-aware convergence/routing behavior.


## Static-analysis consumer coordination

textus-cbd-support on Mac mini uses the same CNCF Phase 103 operation identities,
metadata revisions and bounded runtime evidence references for architecture
coverage/delta and declared-versus-observed duration review. Phase 7 must keep
repository and overlay context attributable in those references. It does not
implement cbd-support analysis or wait for its UI/KPI completion to validate
runtime queries. Cross-project planning documents are updated together.


Slice validation consumes the shared management-file contract: metadata query
plus explicit supplemental operation references/typed parameters tied to acceptance
conditions. Resolve them in the selected repository/overlay context and record
plan revision, selection origin and actual invocation inputs in evidence. A plan
supplement neither changes source metadata nor replaces required project FULL.

## Dependency property ownership clarification (2026-10-21)

Phase 7's shared workspace/repository graph must represent each development dependency with independent `localRepository`, `localJar`, and `localProject` properties (P7-DEP01). The dependency repository owns building, validating and publishing `localJar`; the consumer only resolves the published artifact. Git repository-sync and catch-up must not trigger producer builds or republish JARs implicitly (P7-DEP02). Preserve explicit publish/select/status and per-consumer artifact selection already planned in A/B. Distinguish Git source revision from published artifact version; use development-scoped artifact repositories to avoid global Ivy pollution (P7-DEP03). Reuse this graph for [Phase 21 catch-up](phase-21.md), restored from the former Phase 13 plan, rather than introducing another dependency configuration model. These are planned requirements, not completed work.

## Development Workspace dependency-edge clarification (2026-10-21)

The discussion concerns the **development environment definition itself**, not a new Workspace Profile abstraction. The existing Phase 7 Project/Repository/Worktree graph and Development Artifact Overlay remain the single configuration model. Revise P7-DEP01 interpretation: `localRepository`, `localJar`, and `localProject` are independent properties of the **consumer-to-provider dependency edge in a Development Workspace**, not intrinsic/global properties of the provider repository. Different consumers/worktrees may select different arrangements. `localRepository` supplies a registered local development checkout for Git operations; `localProject` is an explicit source-project binding; `localJar` is a consumer reference to a provider-published local artifact. The provider alone owns artifact build/validation/publication/update; consumer selection is explicit and cannot trigger provider publication. Reuse existing Consumer Binding and immutable Artifact Selection rather than adding a parallel profile, selector or state store. [Phase 21](phase-21.md) traverses only registered `localRepository` dependency edges. These are requirements, not implemented features.

## Optional operation candidates — reference only (2026-10-21)

See [Development Workspace operation candidates](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-21-development-workspace-operation-candidates.md) for possible Status, Impact, Freshness, Diagnostics and related operations. This is non-normative reference material: no additional implementation, acceptance item or dependency is introduced by this link. Evaluate overlap with existing typed Operations before selecting any candidate.

## Natural inclusion of operation candidates (2026-10-21)

During ordinary Phase 7 implementation, include Dependency Status, Artifact Freshness, and basic Dependency Impact when they follow naturally from the existing Development Workspace graph, Artifact Overlay status/verify, publication provenance, and dependency-aware validation. Prefer enriching existing typed operations/results rather than introducing separate operations, duplicate state, approval steps, or a new Phase. No additional approval is needed for such bounded implementation within Phase 7's existing acceptance boundary. Do not interpret the candidate journal as an unconditional new checklist or broaden Phase 7 into a general dependency-management system; materially larger scope requires a separate decision. See [candidate journal](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-21-development-workspace-operation-candidates.md).

## Validation profiles across participating repositories — 2026-11-02

Apply [dev-first validation](../spec/development-mode-validation.md) and consume
[VM-01..04](development-mode-validation-plan.md). Routine consumer/build
verification uses each project's common dev binding; explicit test/demo/
production acceptance stays selected and attributable to its actual repository,
artifact selection and scenario. Preserve normal suite obligations and use
impact-selected mode checks rather than four copies of each full suite.
Do not propagate the orchestrator's own mode as an implicit authorization or
overwrite a participant's explicit verification profile.

For nightly automation, also consume VM-05: select each participating project's
declared nightly suite and preserve explicit per-test mode requirements. Use dev
and production only as defaults for tests without a mode declaration, on isolated
test resources. Retain separate results and require all selected required variants
for that project's nightly success. Preserve
dependency/artifact selection and normal SBT serialization; this does not double
every daytime validation or implicitly select Slow/explicit-only/live-provider work.
Consume VM-06 for declared test-specific paths in each participating component:
focused feature/scenario checks include intended real/substitute adapter selection,
authorization, excluded modes and missing configuration. The declared lightweight
nightly set accompanies dev/production; required failures/not-run remain visible
and prevent overall success. No third full-suite pass or duplicate registry.

## Per-test mode producer/build integration — 2026-11-02

Consume VM-07 and [CNCF TM-01..04](https://github.com/asami/goldenport-cncf/blob/main/docs/phase/test-execution-mode-plan.md)
for participating repositories: metadata owns each test's required modes;
build.sbt wires the shared execution binding; sm-workflow selects exact variants,
starts/awaits the managed command and collects results by test/parameters/mode.
Keep explicit requirements distinct from dev-first/nightly defaults. Mixed-mode
suites and forked consumers must receive the actual mode without leakage or
duplicate declaration lists. No new Phase closure or implementation is claimed.

## P7-A implementation boundary — 2026-11-12

Plan revision 2 adopts explicit one-time consumer opt-in for P7-DAO-02 and
P7-DAO-A05, using the delivered sbt-cozy plugin/helper contract. Valid selections
need no resolvable ordinary baseline. All other condition descriptions, the five
ordered Steps and the 44 required Phase obligations remain unchanged and pending.
The [overlay contract](../spec/development-artifact-overlay.md#10-minimal-p7-a-native-route-2026-11-12)
describes the authored native publish/select/compile/status route and its exact
limits. The current source implementation and executable specifications are not
validation or independent review evidence. P7-C/P7-DD/P7-B/P7-D retain parallel
continuation, delivery policy, remaining lifecycle and integrated closure work.

P7-C's issued implementation context (continuation
`14fad7b7a87c61d8d8f2eeb432a65fb4:ordered-implementation:253`, revision 254)
adds an authored two-lane native build/isolation/reconnection scenario to the
registered `Phase7ManagedDevelopmentSpec`. It does not establish automatic
Goal continuation. The selected host configuration supplies no runtime worker
dispatch/result-to-Goal-resume binding; the existing delegation observation and
external continuation conversion APIs do not provide one. The required host
registration/API, authority and failure/defer behavior must be resolved before
P7-C can complete. Dependency-aware selected-worktree RepositorySync composition
also remains unqualified. See the [current native route boundary](../spec/dependency-development-delivery.md#current-native-route-boundary--2026-11-12).
No P7-C validation or review receipt is supplied by this source assignment, and
all 44 required Phase conditions remain pending their actual acceptance gates.

The resumed P7-C Request (continuation `ordered-implementation:257`, revision
258 in the same Session) supersedes the earlier blanket host-startup diagnosis:
the existing caller can dispatch a dedicated semantic worker and receive its
result in a live parent. The source batch now connects the existing dependency
edge to native selected-worktree RepositorySync, with explicit scoped direct
remote-main routing and original-root preservation on reconnect. It adds authored
resolver and native Start/Advance specifications in the same registered suite.
The [connection design and capability table](../spec/dependency-development-delivery.md#existing-caller-continuation-design-and-actual-host-gaps--2026-11-12)
separates unfinished project A/B composition from host event execution,
ended-turn scheduling and blocked Codex Goal reactivation. None is established by
a passive result or notification. The source assignment ran no validation or
independent review and changes no acceptance condition, Session or repair count.

The P7-C repair issued as `ordered-repair:494`, revision 495 addresses the four
original-purpose findings in the retained independent review. Managed B checks
now require actual ordinal validation aliases for that selected worktree; the
retained A Start root must match the configured consumer workspace; and managed
publication source must be B's clean accepted commit/tree. Adoption remains an
attachment operation. Explicit `selectDevelopmentArtifact` and
`compileDevelopmentConsumer` establish consumer integration; subsequent native
Advance authenticates those results and returns A's original public Request,
issued context and completion binding to the live caller. A's real semantic
Submit remains with its original owner and changes no Start or prior result.
Failed/deferred lanes and stale or crossed source/work references cannot return
A as ready. Registered specifications now include the connected public route,
canonical-check misbinding, selected-B failure and negative consumer/source
cases. These additions are authored source, not executed verification or
independent review evidence. The original 44 Phase conditions remain in force.

## P7-D current driver and closure evidence — 2026-11-21

The issued P7-D ImplementStep is continuation
`14fad7b7a87c61d8d8f2eeb432a65fb4:ordered-implementation:2370`, revision 2371,
Plan 2. Its accepted prefix is P7-A `4f9c659f`, P7-C `b4db3ca8`, P7-DD
`1895af77`, P7-B `372efcfa`. All 44 adopted conditions are still Phase-scoped;
an empty Step condition report is not their acceptance.

P7-D authors a bounded connection from the existing development edges into the
normal directory-list owner: captured provider-first order, native child
results, unfinished-provider consumer gating and explicit unknown consumer-input
applicability. The consumer remains unstarted even when provider trees match,
because artifact selection may differ. Historical unbound batches keep their
ordinary behavior. The [dependency gate contract](../spec/repository-sync-local-main-integration.md#p7-d-selected-workspace-dependency-gate--2026-11-21)
names the missing cross-repository validation subject. It is not replaced by
input ordering, three physical directories or successful producer checks.

| Original scenario | Current P7-D evidence obligation |
| --- | --- |
| 1. All unchanged | New registered equal-provider native scenario retains missing consumer-input applicability. Ordinary unbound equality already has its separate native evidence. |
| 2. Root program change | Existing per-repository program-impact specifications remain applicable only at their original subject; integrated workspace result remains owed. |
| 3 and 6. Selected dependency changes, root unchanged | Native gate retains actual provider results and leaves consumer unstarted; affected consumer validation subject and results are still missing. |
| 4. Two independent dependency changes | Provider scheduling can retain independent pending results; actual concurrent metadata-selected checks followed by root validation are not qualified. |
| 5. Required dependency failure | Focused gate cases preserve failed/nonterminal/unknown provider distinctions and prevent consumer Start. Actual multi-repository failed FULL integration remains owed. |
| 7. Fetch without incorporation | Reuse the original native policy/specification subject; no precautionary FULL may be inferred from fetch or Git classification alone. |
| 8. Conflict | New registered real-Git conflict arm retains the native conflict work, an independent provider result and the unstarted consumer. Execution/review remain required. |
| 9. Native SBT concurrency | No product-wide lock is added; actual overlapping provider checks in the related-workspace driver remain owed. |

Existing two-lane `Phase7ManagedDevelopmentSpec` exercises different scoped
publications and failed-consumer/reconnection isolation. Its connected A/B route
returns the exact original A Request after explicit selection and consumer
compilation. These distinct cases do not establish two simultaneous managed
A/B worker dispatches, runtime waiting without parent inference, or an ended-turn
automatic Goal reactivation. Retain that P7-PARALLEL/P7-DD-09 qualification gap.
Fresh invocation/generator processes likewise do not establish refresh of an
already-running external SBT/Cozy process (P7-DAO-A05).

No meaningful Phase completion record may claim these gaps resolved. First
obtain real driver results with registered resources, actual affected metadata
membership, dependency failure/order/concurrency and consumer input evidence.
Then obtain attributable CNCF owner Phase101 **full** acceptance/closure,
including its nine resource/workspace requirements and named driver worktrees.
The source documentation's planned status is not a native completion receipt.
Finally perform Phase7's own required checks, integrated independent review and
ordinary native closure. Preserve every earlier failure, UNKNOWN, review,
Session, accepted result and repair count through that sequence. P7-B's scoped
FileDelete delivery is usable dependency evidence at its own subject and does
not substitute for CNCF Phase101 closure.

## P7-D consumer-input/concurrency repair status — 2026-11-21

RepairStep `ordered-repair:2430`, expected revision2431, retains original
issues19/20, Session14fad7b7a87c61d8d8f2eeb432a65fb4 and Plan2. The source
repair adds an actual existing immutable consumer-input observation, retained
before/after applicability, scoped check binding and impact-selected native
Integrated validation. It removes the unconditional dependency refusal for
known inputs; missing/multiple envelopes and unsupported localProject execution
remain explicit unknowns. Equal Git alone is never input equality.

Per-child native Job intents and actual results replace the one-at-a-time
aggregate relation for related batches. Multi-worker engines can launch a ready
wave before foreground collection; the installed one-worker default retains
synchronous execution. The formally adopted CNCF delivery at canonical commit
`bcc3a50dcbab4c5df6eea2b20dbe522bc335b0f7` supplies the trusted bounded
`textus.job.scheduler.worker-count` setting and scoped consumer TestCompile /
TestOnly. The resumed source repair at `ordered-repair:2434`, revision2435,
joins each confirmed Job even after another submit/wait becomes unconfirmed,
collects available later success/failure receipts, and retains uncertainty
without replay. Actual overlapping checks on the configured consumer host and
mixed-outcome qualification remain runtime-owned requirements.

See the [current repair contract](../spec/repository-sync-local-main-integration.md#p7-d-consumer-input-continuation-repair--2026-11-21).
No source-only repair closes the nine-scenario driver, any of the44 Phase
conditions, CNCF101, independent integrated review or native Phase closure.

The earlier Compile-only CNCF admission and absent worker setting were producer
dependency gaps; their formal delivery is attached to the existing consumer
Session. Discovery and metadata-selected tests retain the exact same scoped
input under Component, build-Manage, owner-ReadOnly and operation-specific grants.
Consumer activation and fresh tests are still required; producer delivery alone
does not qualify the repaired consumer or close issue19/20. Explicit Git-only
edges may accompany one selected scoped-consumption edge; multiple independent
consumer envelopes and localProject execution remain outside the adapter.

<!-- sm-workflow completion 14fad7b7a87c61d8d8f2eeb432a65fb4 phase 7 -->
Accepted phase 7.
Evidence: 14fad7b7a87c61d8d8f2eeb432a65fb4:ordered-validation:2898:validation
Evidence: file:///Users/asami/src/dev2026/sm-workflow-dev/target/sm-workflow/runtime-phase-7-20261112/target/sm-workflow/tasks/phase-7-01a1555d/365-p7-open-issue-runtime-adoption.ckOtuf7j/review/independent-result.json
Phase source accepted; normal local record/commit closure follows. No later synchronization outcome is inferred.
Source revision: 8164981cc9b4cc14bed7f12ce50658aa3f796b81/1c2782ff2220b8a14dd2cc9c1010b6216487e48e. Source physical lines: start=254781; end=266654; net=11873. Cohort phase-7-managed-parallel-development:Classification(CODING,COMPLEX,ENGINEERING,LARGE,None) (Step, class=Classification(CODING,COMPLEX,ENGINEERING,LARGE,None), source=1c2782ff2220b8a14dd2cc9c1010b6216487e48e, window=2026-11-11T20:01:13.565482Z..2026-11-22T01:38:14.276115Z): eventual=5/5 (1); first-pass=0/5 (0); unknown first-pass=0; pending=0; outcomes=(accepted,5); profiles=standard@1/standard-2026-11-01; mixed=. P7-A completion-ms=unavailable elapsed-ms=unavailable; P7-B completion-ms=unavailable elapsed-ms=unavailable; P7-C completion-ms=unavailable elapsed-ms=unavailable; P7-D completion-ms=unavailable elapsed-ms=unavailable; P7-DD completion-ms=unavailable elapsed-ms=unavailable. codex tokens=unavailable unavailable; local tokens=unavailable unavailable. Ordinary-work observations do not establish model causality; missing resources are unavailable Issued profiles=standard@1. codex tokens=N/A (unavailable); tokens/net source line=N/A; N/A: attributable input/output usage is unavailable. local tokens=N/A (unavailable); tokens/net source line=N/A; N/A: attributable input/output usage is unavailable
Profile standard@1; mapping=caller-standard@standard-2026-11-01; logical dispatch=Capture(standard-2026-11-01,difficult,Vector(difficult, hardest),DELEGATED,None,HashMap(sol-medium -> difficult, ordinary -> difficult, small -> sol-medium, difficult -> hardest, mechanical -> small)); configured=unknown; selected=caller-retained or unknown; provider observations are retained separately per execution
Profile standard@1; mapping=caller-standard@standard-2026-11-01; logical dispatch=Capture(standard-2026-11-01,difficult,Vector(difficult, hardest),DELEGATED,None,HashMap(sol-medium -> difficult, ordinary -> difficult, small -> sol-medium, difficult -> hardest, mechanical -> small)); configured=unknown; selected=caller-retained or unknown; provider observations are retained separately per execution

No benchmark or model-causality claim. Missing original endpoints, usage, timestamps and launch observations remain unavailable.

Local record/commit closure is runtime-owned; later publication, return and synchronization outcomes are recorded separately.
