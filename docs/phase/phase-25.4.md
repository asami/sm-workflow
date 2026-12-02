# Phase 25.4: Strategic Judgement, Task Design and Context Assessment

Status: planned; execution not started
Planned: 2026-11-25 (Asia/Tokyo)
Scheduled: immediately after [Phase 25.3](phase-25.3.md), followed by [Phase 7.2](phase-7.2.md).
Depends on: existing Phase 9 routing, [Phase 25.2](phase-25.2.md) metrics and Phase 25.3 dual allowance
Checklist: [Phase 25.4 acceptance](phase-25.4-checklist.md)

## Goal

Improve task classification independently of model selection. Distinguish
reasoning difficulty from change size and context requirements so bounded API
tasks can use suitable high-capability models without unnecessary agent
execution. Supply provider-neutral capability requirements to Phase 27.

## Delivery

### P254-01 — Task taxonomy

Extend existing typed task and judgment contracts rather than replace them.
Classify purpose (implementation, repair, review, judgment, planning),
reasoning difficulty, change scope, context breadth, acquisition method,
continuity, quality requirements, verifiability and failure impact.
Distinguish deterministic repair, routine compiler repair, local semantic
repair, difficult type or logic repair, and exploration-dependent repair.
Distinguish lint, smell detection, local semantic review, specification and
invariant review, and architectural review. Include classification, strategy
selection, root-cause analysis, convergence and Take Over judgments.
Keep unknown dimensions explicit; file count alone cannot determine difficulty.

### P254-02 — Context assessment

Represent context sufficiency independently of reasoning difficulty:
self-contained, statically resolvable, dynamically resolvable, exploration
required, session dependent, or unknown. Identify required evidence, missing
context, provenance, exact candidate identity and bounded input requirements.
Reuse deterministic context extraction where possible. Allow typed requests
for additional information with bounded iterations; use existing Take Over
when exploration or session continuity is required. Do not expose additional
source or secrets beyond existing authorization and sharing policy.

### P254-03 — Capability requirements and classification policy

Derive provider-neutral requirements for reasoning, context, tools, output
contract and validation. Apply the strategic judgement and Task Specification
routing policy in P254-06.
Mechanically decidable facts and hard constraints remain programmatic. Record classification evidence and uncertainty.
Routing itself remains deterministic. Separate task taxonomy from the AI
capability model and allowance identity. Candidate routes include deterministic
tools, local LLMs, eligible API models and agent CLIs. Routine bounded tasks
may fit Terra/Luna-class models; difficult bounded type, invariant, security
or convergence judgments may fit Sol-class models when verified eligible.
These are hypotheses, not fixed model assignments or quality guarantees.
Reuse Phase 25.3 admission; preserve existing defaults unless an explicit
qualified policy changes them. Phase 27 owns generalized cost-aware routing.

### P254-04 — Failure-aware reclassification

Distinguish insufficient reasoning, missing context, exploration needs,
output truncation, excessive task size, ambiguous specification, nonconvergence,
quota refusal and uncertain execution. Choose bounded remedies: additional
context, different capable model, task split, clarification, or Take Over.
Do not escalate reasoning merely because context is missing. Preserve repair
limits, candidate validation, rollback and authorization; uncertain execution
must follow existing recovery semantics.

### P254-05 — Evidence and qualification

Extend available Phase 25.2 observations with task classification, context
assessment, selected capability and route, failure reason, validation outcome,
retries, latency and reported token usage. Preserve missingness and avoid
additional calls solely for metrics. Compare representative bounded tasks
using identical context and validation across eligible model classes where
authorized. Distinguish measured quality and cost from estimates; do not
assume stronger models always improve outcomes. Verify deterministic rules,
unknown classifications, bounded context requests, failure-specific routing,
resume and ordinary review/repair/judgment paths using fixtures and scoped
qualification. Record independent review before closure.

#### Work counts in the command result

Include a structured summary in the normal `sm-workflow` command result.
Select the work opportunities that the invocation issues, selects, attempts,
or resolves, using its actual Session and work references. Report their
counts by work purpose, execution route, and owning project. For example, an
Advance that runs validation and issues a review reports the completed
validation and the pending review. A Submit reports the disposition of the
work it receives. Apply this contract to every caller.

At GoalPhase completion, return the Phase total and relevant summary in
`completion.metrics`. Keep the complete Phase breakdown available through
the public retained completion. The same structured rows drive human-readable
output. Preserve confirmed zero, partial coverage, and unknown values for
the selected scope.

Count every work opportunity issued for the Phase or its linked workflows.
Use the declared work purpose and the retained reason when a shared
operation serves more than one purpose. The inventory includes the following
work where the selected workflows issue it.

- Requirements and context gathering, analysis, estimation, Phase or Step
  partitioning, strategy formulation, design, instruction preparation, and
  plan revision.
- Diagnosis and triage, implementation, error repair, FixCheck repair,
  review repair, and recovery or reconstruction after interruption.
- Validation, including Compile, ADMISSION, TestOnly, FULL, FixCheck,
  integration and installed-runtime qualification. Count test cases
  separately from validation work.
- Review, independent review, and re-review. Retain the actual review
  scope, including Step, Phase, merge, and delivery acceptance.
- Documentation and evidence recording, dependency development and
  delegation, result receipt and adoption, artifact publication and
  activation, repository integration and synchronization, local commit,
  and release closure.
- Human decisions, including scope approval, plan adoption, continuation,
  or deferral.

Verify coverage against the work and effect declarations of GoalPhase and
linked SplitPhase, GoalTask, DelegateTask, StandaloneFix, RepositorySync,
publication and evidence operations. Retain the original work kind and
an explicit unclassified row for an observed item with no purpose mapping.

Record an applicable built-in rule or template, attempted routes, and the
route that completed each item. Report completion by the command itself,
by external tool with the tool name, by AI with Codex, OpenAI daily
allowance, OpenAI monthly credit, or an unknown AI route, and by a human
when the operation requires a human decision. Attribute allowance use
from retained evidence.

Retain the Phase total and the same breakdown by the project that owns
each work item. Use the registered repository or Component identity for
each dependency project. Preserve the dependency edge and the local
worktree or assigned chat as attribution details. Join the parent request
and destination result through their retained identities. Receipt and
adoption are requester operations, and the dependency implementation,
validation, review, and publication belong to the dependency project.
Count a delivered result once at its actual work owner even if multiple
requests reference it. Report missing project attribution explicitly.

For each purpose, reconcile the total with completed work by route, unfinished
work, skipped work, and work with unknown disposition. Count selections,
attempts, retries, and outcomes separately from work completed. For example, a
repair completed by Codex after a Scalafix attempt is one completed repair
with one attempt on each route. A matched template followed by AI execution
retains the template match and credits completion to the AI route. Preserve
known subtotals, confirmed zero, and unknown coverage across resumed work
without duplicating a work item or an attempt.

### P254-06 — Strategic judgement and task design

Separate Strategic Judgement (strategy and risk), Task Assessment
(classification and capability requirements), Task Design (review viewpoints
and execution instructions), and Task Execution (performing the work).

Use existing diagnostics and applicability rules to select the first suitable
path before dispatch:

1. **Deterministic resolution.** Apply a supported rule or tool when the input
   establishes its applicability and the intended result is fully determined.
   Verify a repair through the usual validation path. This path uses no model.
2. **Template directive for the executor.** When the approach is already known
   and the work still requires code or semantic judgment, fill an applicable,
   versioned template with the actual diagnostics, permitted scope, required
   context and acceptance checks. Send the resulting typed Task Specification
   directly to the selected Terra or Sol executor under the execution policy
   below.
3. **AI-designed directive.** When the available templates cannot specify a
   safe approach, use strategic judgement to design the directive. Send the
   admitted directive to the executor and verify the outcome.

The initial applicability check uses existing evidence. A known case can
proceed immediately; a case outside the known patterns goes to strategic
judgement without first attempting a speculative repair. Use the same
distinction for reviews and other bounded work.

Connect [Phase 25.5's diagnostic-driven repair strategies](phase-25.5.md#p255-06--diagnostic-driven-repair-strategy-templates)
to the same applicability check and typed Task Specification. Phase 25.4
qualifies the connection with fixtures. Phase 25.5 delivers pattern matching,
template qualification, scope, versioning and invalidation after Phase 25.4.

Retain the diagnostic pattern, strategy or rule, candidate and tool versions,
and actual validation and repair outcome through existing evidence. Use
qualified strategies for later candidates whose current diagnostics, semantic
context, project policy and tool versions satisfy the template's conditions.
Bind the current candidate and let the execution policy select Terra or Sol.
Reuse the strategy and its validation conditions; a saved edit or a previous
PASS does not establish correctness on another candidate. Unknown, stale or
ambiguous matches continue through ordinary assessment. Promote a recurring
strategy to deterministic repair only after qualification at the owning rule
or tool boundary.

For cases that require AI strategic judgement or directive design, select the
design model in this order:

1. **Astra on verified free allowance** when the model is eligible and
   Phase 25.3 admission confirms that the bounded request fits the free route.
2. **Sol within the Codex subscription** when free Astra cannot admit the
   request and an eligible Sol route has verified room below the configured
   weekly utilization ceiling. Reserve the remaining headroom for other work.
3. **Last resort using a prepared directive** when neither design route is
   admissible or the design result is unusable. Select an existing versioned
   directive whose applicability conditions match the evidence. Bind the
   candidate context and scope, then delegate execution to Terra or Sol as
   required by the directive. An applicable deterministic rule can still
   resolve a known part directly. Keep any remaining problem explicit and
   use the existing Take Over or clarification path when no directive applies.

Use the latest available observation of utilization and reset time for the
actual account and shared allowance. Apply the existing route checks at
dispatch. An unknown or stale observation, a reached ceiling, or an unavailable
route leaves this subscription option inadmissible. The weekly ceiling is a
configurable policy value and must be qualified with representative use.

For an explicitly selected metered Sol route, require paid authorization
that covers this work and a verified remaining monetary budget for the
request. Keep this authorization and accounting independent of subscription
utilization. The ordinary subscription route uses the last-resort policy when
the weekly ceiling is reached. Mechanically decidable facts stay programmatic.

Use stateless requests with bounded Strategy Context: goal, current state,
constraints, evidence, summarized attempt history, available capabilities,
candidate identity and typed decision contract. sm-workflow owns persistent
state. Pass the strategy into the executor's directive as a typed Task
Specification containing review viewpoints, execution instructions, repair
strategy, task decomposition, required context, expected outputs and
validation conditions as applicable. Record applicability evidence, the origin
of the directive, selected model and entitlement where used, and uncertainty.
Avoid reapplying the same unsuccessful rule or directive to the same inputs.
Preserve reservations and apply existing recovery to uncertain dispatch or
usage before considering another invocation.

Model requirements are independent of entitlement: [Phase 23 P23-05 divergence
recovery](phase-23.md#bounded-divergence-recovery-p23-05) is an Astra-required
task class, not a routine strategic-judgement fallback. That separate
policy may use separately authorized paid Astra when free Astra cannot
admit the required context or quota. It does not change this default, allow
implicit paid overage, or permit substitution with a lower model.

Use eligible Terra-class models in the 10M daily allowance for most bounded
review, repair and code generation. Select Sol when the directive needs
reasoning or capabilities beyond the eligible Terra route. Apply the same
execution policy to ordinary templates, AI-designed directives and last-resort
directives. Choose on the content and capability needs of the work, subject to
existing route, entitlement and budget checks. Use agent CLIs for exploration
or session-dependent work when appropriate.

AI-generated plans are proposals. Programmatic controls enforce authorization,
sharing, quota, scope, mandatory tests and Admission. Plans cannot weaken
mandatory checks or grant permissions. Retain validated reusable review
viewpoints and instruction templates with provenance, applicability conditions
and versioning; revalidate before reuse. Promote generalized knowledge to
deterministic rules only after review and verification.

Compare AI-designed and template-based directives with applicable direct
review baselines. Hold execution capability constant when assessing the effect
of design and record Terra and Sol execution separately. Measure end-to-end
quality, missed findings, retries, latency and total tokens including design
calls. Verify free Astra priority, subscription Sol below the weekly ceiling,
last-resort directive selection, and separately selected metered Sol with
authorization and sufficient monetary budget. Include missing or stale usage,
a weekly reset, invalid plans, uncertain dispatch, restored free allowance and
unchanged mandatory validation.

### P254-07 — Entitlement-independent architecture and economic evidence

Treat Task Design / Task Execution separation as independent of billing
or allowance. Use fixtures and available free capacity to qualify the architecture
first. Phase 25.4 owns the weekly subscription guard and separately authorized
metered Sol option in P254-06. Preserve interfaces so Phase 27 can generalize
explicitly budget-authorized advanced design with lower-cost execution when
evidence supports its economic value.
Compare against direct advanced execution and programmatic design with
ordinary execution on comparable tasks and mandatory quality gates.
Measure total incremental cost per successfully accepted task, including
design, context preparation, execution, retries, validation, failed attempts
and amortized reusable design artifacts; report latency and quality separately.
Keep observed charges, allowance consumption, estimated prices and unknowns
distinct. Record conditions under which separation is beneficial or not.

#### OpenAI daily allowance and monthly credit

`textus-ai-core` owns and provides this reusable allowance feature. Phase 25.4
sm-workflow calls that feature through the normal Textus AI execution/admission
interface; it does not implement a separate refresh, quota ledger or daily/monthly
switch. Other Textus AI consumers can use the same host-configured behavior.
This producer/consumer dependency applies to this P254-07 route, without making
unrelated Phase 25.4 work wait for the feature.

The following are producer requirements for `textus-ai-core`, extending its
two-group OpenAI support delivered for sm-workflow Phase 25.3. sm-workflow
supplies the bounded review/repair request and consumes the typed outcome.
Keep the daily-group selection, reservation and reset behavior. Within this
Phase's AI routing policy, consider monthly credit after the daily routes are
exhausted, unavailable, or produce no usable result by the deadline. Apply the
same capability and model-policy checks to the monthly route and independently
verify its credit and reservation. Distinguish daily exhaustion, stale evidence,
ineligibility, reservation refusal and uncertain dispatch. Return to daily
priority when verified daily capacity becomes available again.

At admission, `textus-ai-core` refreshes daily allowance evidence on the first
eligible request of a new UTC day or when the current evidence expires. Share
the refreshed evidence by organization, model group and UTC day across the
user's processes. Keep the connection and policy in Textus AI's home
configuration. Verify the current enrollment, eligible models, group limits
and usage bounds before admitting a request. Reuse the shared reservation
ledger where its coverage includes all relevant organization traffic. Use
Organization Usage for reconciliation when traffic can run outside that
ledger, and account for delayed or unobserved usage with a verified upper
bound. Treat an unavailable, incomplete or stale refresh as unknown allowance
and leave OpenAI dispatch unavailable until verification succeeds. Preserve
existing reservations and reconciliation history across a refresh and day
rollover. Perform refresh on demand in the existing admission path.

#### User-level daily allowance

`textus-ai-core` owns the shared reservation ledger under the operating-system
user's home directory and resolves it through the existing Textus AI home
configuration. All Textus AI callers running under that user share the ledger
across invocations, components, projects and worktrees. The ledger persists
independently of each workflow database so those workflows retain their own
Sessions and history. Resolve the owning user and home from the runtime
environment so a working directory or caller-supplied identity cannot create
another quota pool.

Within the user's ledger, track reservations by OpenAI organization, model group
and UTC day. Allow an optional daily token cap per user and group. That cap
limits consumption without reserving a fixed share in advance. Use the existing
reservation operation to admit a bounded request only when it fits both the
organization allowance and any configured user cap. Serialize conflicting
reservations in the store across processes. Settle measured usage, release
unused capacity once and retain reservations while dispatch or usage is
uncertain.

Reuse Phase 25.1 request-sized reservations for this shared ledger. Qualify
10,000 tokens as a configurable target for ordinary bounded source review and
compiler repair, including the input bound, request overhead and the enforced
completion limit. Derive each reservation from the actual serialized request
and a verified model-specific sizing rule. Use a larger verified reservation
when the task needs it and fits the applicable limits. Include representative
payloads for both model groups to verify that fixed sizing overhead cannot
close an entire otherwise eligible daily group for a small request.

The provider allowance still applies to the whole OpenAI organization. If the
same organization is used from several homes or through other tools,
`textus-ai-core` must account for that traffic using the existing organization
reconciliation path and a verified bound for concurrent or delayed usage. The
same provider capacity may be admitted only once. An unknown balance leaves
daily admission unavailable. Reaching a user cap returns a typed refusal for
that user and group. Monthly selection requires the Phase routing policy and
independent verification and reservation of eligible complimentary credit.
Return the group, reserved and
settled usage, and refusal scope through the typed Textus AI result used in
sm-workflow's execution evidence.

`textus-ai-core` owns route selection, refresh, reservation and settlement.
Admit a monthly invocation only
when verified, unexpired promotional credit for the selected connection can
cover the full bounded cost. Share the credit reservation across the daily
groups and project processes using the same credit allocation, and settle it
from actual usage. Retain the reservation while dispatch or usage is uncertain.
Missing, expired or insufficient credit leaves the monthly route unavailable.
This route carries no authority for paid overage or automatic top-up.

Keep common OpenAI connection and allowance settings in the existing Textus AI
user home configuration so projects can use the same policy. sm-workflow calls the
provided feature, consumes typed admission/refusal and records the returned daily
or monthly attribution, model and usage. Workflow task classification, review,
repair and result Admission remain sm-workflow responsibilities.

Qualify refresh, switching, shared accounting and refusal cases at the
`textus-ai-core` producer using controlled transport and allowance fixtures.
Exercise three installed sm-workflow processes with separate workflow stores
under one home, plus another Textus AI consumer under that home. Verify the
same allowance accounting for all four callers, organization limits during
concurrent reservations, and isolation of caps between users. Use two
independent homes in the same organization to cover external reconciliation
and refusal when their combined use is uncertain.
Phase 25.4 reuses attributable producer results and verifies the consumer call,
returned route/refusal and unchanged Workflow behavior through the ordinary
packaged command. Source configuration alone does not establish provision or
consumer activation; retain the selected producer artifact/version and actual
integration result. This planning update neither implements nor releases it.

#### One runtime entry point for classified AI work

By Phase closure, every sm-workflow AI invocation passes through one runtime
admission and dispatch interface. Inventory the call sites, including task
design, implementation, review, re-review and repair. Each caller supplies a
bounded unit of work with its purpose, required judgment, scope, acceptance
criteria, independence and evidence. sm-workflow classifies its own work and
translates it into generic AI requirements, including required reasoning, tools,
context access, budget and output schema. Pass those requirements through one
textus-ai-core entry point for route, model and reasoning-effort selection.
textus-ai-core can execute an eligible API request or return a typed decision
with the reason, model and effort for caller execution. sm-workflow uses the
existing Continuation Protocol to issue that Codex work for the same scope.
Provider allowance accounting stays in textus-ai-core.

The sm-workflow Component configuration can map a workflow work kind to an
abstract thinking model in `sm-workflow.ai.thinking-models`.
The configuration keys and values use the wire names of the work-kind and
abstract thinking-model enums. The abstract models are `lightweight-thinking`,
`standard-thinking`, `independent-technical-review`,
`bounded-source-correction`, and `strategic-design`.

```json
{
  "sm-workflow.ai.thinking-models": {
    "ReviewStep": "independent-technical-review",
    "RepairStep": "bounded-source-correction",
    "strategic-design": "strategic-design"
  }
}
```

Configure a corresponding Textus AI binding for each abstract model used by the
workflow. The following example binds `independent-technical-review`.

```json
{
  "textus.ai.thinking-models.independent-technical-review.execution-class": "advanced-thinking",
  "textus.ai.thinking-models.independent-technical-review.codex.model": "gpt-6.1-sol",
  "textus.ai.thinking-models.independent-technical-review.codex.effort": "high"
}
```

The Textus AI binding may specify `api.model` when the abstract model mandates
one concrete API model. An omitted `api.model` leaves model selection to the
eligible provider routes and their existing allowance policy. Configure both
Codex fields together for abstract models that may return a Codex decision.
Keep the same abstract model name when replacing its Textus AI bindings.
The workflow retains the concrete model and effort returned for that request
and uses that decision when resuming the issued work.
The work-specific mapping takes precedence over a generic mapping such as
`independent-review`. When the mapping is configured, an unmapped work kind
fails with a configuration error.
Retain the unit identity, classification, selection reason, execution and
result so ordinary Advance can be traced end to end. Qualify one shared
policy change across review and repair, and exercise differently classified
units from the same task to demonstrate distinct intended selections.

Make the complete AI flow readable from two production methods. The sm-workflow
method shows where classification, generic translation, the Textus AI call,
and the Continuation Protocol response meet. The textus-ai-core method shows
how context, reasoning, model constraints and budget lead to an API result,
caller execution, or a recorded refusal or uncertain result. Both methods
may call helpers for encoding, transport and evidence handling. All current
AI work enters through those methods, including re-review, compiler and
FixCheck repair, and the Task, DelegateTask and RepositorySync paths.
Historical decoding cannot initiate a new invocation on its own.

Emit verification events at those two method boundaries using the same
correlation identity. sm-workflow records the work kind, classification,
selected continuation and result admission. textus-ai-core records the
selected route, provider/model and effort, decision reason, packet size and
token count when measured, and the actual reservation, usage, settlement and
dispatch outcome when available. Use the retained typed decision and receipt
as the source for command output and Phase metrics. Several events can
describe one invocation; they count as one logical work item. A retained
readback reports the existing result and does not create another attempt.

The shared entry point takes the generic request and an OpenAI input encoder.
The encoder materializes the same request's content when OpenAI is an eligible
candidate. It returns the typed input as a `Consequence`. The entry point
composes encoding with input validation and preserves the failure reason when
the input cannot be supplied before dispatch. Append stage context to the
original `Conclusion` chain at encoding and preparation boundaries, so the
caller can read the original causes in order.
Bind that input to the same work and result schema. textus-ai-core constructs
the provider request and measures and counts the actual input before reservation
and submission. The encoder has no provider call, reservation or route selection
authority. The single textus-ai-core method receives the request, returns
caller execution directly when that route is appropriate, or invokes the encoder
and tries the eligible API routes in the Phase order below. If they produce no
usable result, the method returns caller execution for the same work when an
eligible caller is available. Each uncertain inference attempt retains its
reason, available receipt and accounting state. The continuation issues one
Codex execution without resending the API request.
An encoding failure retains its original Consequence and occurs before submission.
For Codex with checkout access, the caller uses the generic request's concise
instructions and readable, revision-pinned references. For the
API, encode the relevant content in a compact, self-contained request within
the selected route's limits. Deduplicate overlapping excerpts, omit redundant
transport metadata and measure the complete serialized request. Compare its
bytes and model input tokens with the unoptimized encoding of the same work
when model counting is available. Preserve the task purpose, required
inputs, scope and expected result in both encodings. Record missing context
before dispatch. Apply this contract to every AI work kind and qualify it
with a non-review request as well as the review case below.

#### Review inputs for API and Codex

P254-07 implements and qualifies both delivery paths before Phase closure.
Bind each review once to the base, candidate tree, affected paths, acceptance
criteria and validation evidence. During ordinary Advance, sm-workflow retains
the textus-ai-core decision and its reason. Omitting a caller mapping field
must not bypass the runtime decision.

- For an API review, send the content needed to judge each criterion. Include
  an added file's full diff once; use the relevant ranges of unchanged files
  and retain full context wherever the decision requires it. Measure the final
  serialized packet against the current 512 KiB limit. If it still exceeds
  the limit, retain the size, uncovered material and disposition under the
  authorized routing policy. An oversized packet alone grants no fallback.
- For Codex with checkout access, send the purpose, questions, expected result
  and revision-pinned references. The reviewer reads the candidate, comparison
  base and evidence from those references. Record any inaccessible input as
  missing coverage. Referenced file sizes do not consume the API packet limit.

Use P254-06 capture 364 (ordered-review 1449) for isolated qualification.
It records a 606,012-byte lower bound, including 131,146 bytes of duplicated
added files, against 524,288 bytes. Record the actual final API size, coverage
by criterion and observed runtime outcomes for both routes on that candidate.
An offline full-source replay retained all 29 owned paths through the issued
diff and complementary candidate lines. The two added files were wholly
covered by the diff. The caller-format packet was 2,210,884 bytes and declined
before dispatch (zero tokens reserved). This is a conservative baseline.
For the criterion-scoped native replay, map each criterion to retained ranges
and checks before measuring the final serialized packet. Keep 524,288 bytes
as the hard ceiling. Within it, count the actual complete model input including
instructions and framing, add the enforced output-token limit and check model
capacity and available allowance before dispatch. Record packet bytes, model,
input count, output cap, required reservation, actual reservation and outcome.
When a gate declines before counting, record the count as unavailable.

#### API repair candidate and file scope

Reproduce the `scope-unavailable` refusal recorded for P254-06 repair 1365
and P254-07 repair 1788. Identify the failing candidate, checkout, or
owned-file check and retain its specific reason in the ordinary response and
when reading back the issued work.

Correct false refusals for the exact candidate and existing owned files. Use
an offline provider fixture on the ordinary repair path to verify that an
eligible request reaches API dispatch, its proposed change is admitted within
scope, and the usual validation follows. Verify that a changed candidate, a
mismatched checkout, and paths outside the owned scope still prevent API
dispatch and file writes.

#### Mac mini local API models

Use this order for eligible typed AI work in Phase 25.4: local Ollama API,
OpenAI API with verified daily complimentary tokens, OpenAI API with verified
monthly complimentary credit, then Codex. Evaluate API eligibility for every
classified AI request, including classification, extraction, scoped analysis
and task-instruction generation. Keep each work kind's typed result, model
suitability, reasoning, independence and validation requirements. Deterministic
mechanics stay with their existing runtime operations. Connect the Mac mini's
`gpt-oss:20b` and `qwen3.5:4b` through the existing Textus AI loopback Ollama
structured-record path (`/api/chat`) and the shared entry point. Configure
each host's model inventory, eligible work and execution settings explicitly.
The Mac mini operating profile uses only `gpt-oss:20b` for bounded review
or repair with `think=low` where supported. The MacBook Air profile uses
only `qwen3.5:4b` for small typed classification or extraction with
`think=false`. Qualify both single-model profiles with host-local fixtures.
Keep both installed models available on the Mini for isolated capability
tests. Broader Qwen eligibility requires its own qualification. After the Mini's
local review or repair attempt yields no admissible result, prefer an eligible
Terra model in the verified 10M-token OpenAI daily pool. The task's capability
and reasoning requirements still apply. Record route, actual model, elapsed time,
available usage, refusal or failure reason, and result admission in the ordinary
and retained responses. Count attempts, successful responses and admitted results
by provider and model, including how often work reaches the 10M-token pool.
Keep local usage separate from OpenAI
allowance accounting. Textus AI reserves and settles OpenAI usage. Use monthly
credit only when matching current complimentary credit can be verified and
reserved before dispatch. Paid credits and overage are excluded.

When bounded, tool-free inference yields no usable attributable result by
its deadline, move to the next eligible route without resending the original
attempt. Retain the prior disposition, actual timeout or transport error,
and any reservation and settlement state. Only the active attempt can
contribute a result for admission or application. Reconcile late results for
accounting only. Reconcile any uncertain file application or other workflow
effect against the current candidate before dispatching replacement work.
Keep the existing scoped result admission and mandatory validation.

Use the ordinary packaged workflow with controlled transport and allowance
fixtures to qualify the route order, both registered model bindings,
conclusive failures, timeouts and late responses. Reuse the local Ollama
smoke as connectivity evidence. No additional cloud probe is required.

### P254-08 — Human-selected optimization profile

Before a Project execution starts, accept an explicit Human selection of a
versioned optimization profile through the Project/Session start configuration.
Offer three named profiles (working names: Baseline, Standard, Aggressive).
Baseline uses the ordinary path without the new optional optimizations;
Standard enables qualified reuse and bounded optimizations; Aggressive may
add eligible proactive preparation within the same limits. Keep the mapping
explicit and versioned, and do not claim an optimization is enabled before
its implementation is available. Omitted selection preserves existing behavior
and is recorded as unspecified, not as measured Baseline.

Resolve the selection before dispatch and record the profile ID/version and
effective optional mechanisms with the execution identity. Inherit that
selection in child Steps and on resume; never let AI, quota changes or retries
silently change it. A different level requires a new Human-selected execution.
The same required checks, Admission, capability requirements (including any
mandatory Astra class), authorization and retry/spend ceilings apply to all
profiles. The profile is independent of model reasoning level and grants no
permission to spend. Use [Phase 25.2](phase-25.2.md) metrics for ordinary-run
comparison; [Phase 25.5](phase-25.5.md) consumes the profile for optional
template and cache behavior.

## Operational validation of Phase 25.3

Use the installed Phase 25.3 route for eligible actual work during Phase 25.4
development. Extend the two live release cases from Phase 25.3 by observing
ordinary reviews and bounded compiler repairs as they arise, with the existing
evidence, allowance, cost and Admission policies.
Record actual provider and model, allowance group, reported tokens and
verified billing separately. Preserve reasons for deterministic resolution,
ineligibility, fallback, or uncertainty. Use the observed classification and
context cases in P254-01, P254-02 and P254-04. Report cases with no live
opportunity or incomplete evidence explicitly.

During ordinary Phase work, the `sm-workflow-dev開発` chat uses the installed
sm-workflow and observes each eligible diagnostic, repair or review. For
Metals and Scalafix, distinguish availability, applicability, invocation and
outcome (diagnosis returned, edit applied, or repair verified). For OpenAI
API work, distinguish route selection, dispatch and actual response from
Codex fallback. Use retained Request and result records to explain bypasses.
A successful tool repair is complete without an API call.

When an applicable route is skipped without explanation or produces an
unexpected result, provide the `sm-workflow開発` maintainer with the Request,
installed version, expected and observed routes, and relevant evidence.
The maintainer diagnoses and repairs the runtime as needed. After installing
the repair, the Phase developer checks the next applicable ordinary Request
and records its version and outcome. Keep live confirmation pending until
such an opportunity occurs.

Use these observations, including recurring work suitable for reuse and
directive design costs, to prioritize the initial templates for
[Phase 25.5](phase-25.5.md), scheduled after
[Phase 23 strategic convergence](phase-23.md).

## Ownership and boundaries

sm-workflow owns task semantics, context assessment, Workflow and Admission.
`textus-ai-core` owns provider capability descriptors, generic execution and quota
admission, including daily-evidence refresh and daily/monthly route selection,
organization and user accounting, reservation and settlement.
Phase 25.4 sm-workflow is a consumer of that new
functionality. Reuse Phase 9 convergence and Take Over semantics, Phase 25.2
metrics and Phase 25.3 allowance accounting. Do not duplicate Phase 26 server
work or Phase 27 generalized routing. Planning does not start a Session.

P254-08 implementation note: the trusted Start property
`sm-workflow.goal-phase.optimization-profile` accepts `baseline`, `standard`, or
`aggressive`. A retained selection is independent of model selection. The initial
version records eligible optional mechanisms and marks them unqualified; it does
not claim that Phase 25.5 template or cache behavior is available. Omission stays
unspecified. Verification and Phase acceptance remain separate.
