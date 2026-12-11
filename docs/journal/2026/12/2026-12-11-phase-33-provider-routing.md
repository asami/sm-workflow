# Phase 33: prove provider selection with one small review

Decision date: 2026-12-11 (Asia/Tokyo)

## What the test must answer

For [P33-04](../../../phase/phase-33.md#p33-04--allocate-design-and-execution-work),
can the same ordinary review reach a local LLM, the verified free OpenAI API
or Claude Code CLI and return a usable verdict? The development chat already
specified small inputs and the normal workflow. A direct provider probe can
explain connectivity, but cannot answer this question. Switching runtimes
between Start and review also changes what is being tested.

## Keep three decisions distinct

1. Phase and Step design precede review. Select the Codex designer directly
   through caller-local: Astra for Phase, difficult or unclassified Step,
   Sol for routine Step. Bind the caller identity and revision separately
   from the chosen designer model. Permit read-only inspection of the supplied
   checkout references. Preserve existing attempts under their original rules.
   An external design call or a demand that the parent match the designer
   can stop the test before any review provider is considered.
2. For the actual review, keep one issued request, evidence set and result
   contract. Use the existing Phase 32 order over eligible routes. A common
   preparation failure means the downstream providers were not evaluated.
   In particular, inspect the retained review binding and Claude program
   selection before attributing a failure to the CLI. Distinguish a known
   decline from unresolved execution. Preserve existing Codex fallback and
   record the actual executor separately from the intended one.
3. Host evidence admission determines whether the returned verdict belongs
   to the issued work. A 403 here says nothing about provider availability.
   A correctly admitted repair verdict is a successful handoff, while the
   candidate still needs repair.

## Decision logic for the existing dispatcher

The [Phase 32 contract](../../../phase/phase-32.md#p32-03--include-claude-code-in-the-ai-opportunity-route-order)
allows Claude to receive a review that exceeds the OpenAI input limit.
In the current single-review path, GoalPhaseNativeWorkContinuation
builds Claude eligibility from the successful API-sized input via
`input.toOption`. A size failure erases that choice. ReviewStore.eligible
also consumes a preceding attempt with selected terminal reasons. This
coupling can exclude Claude before its own limits are checked. It is a
conditional risk, not proof of the cause of the live failure.
An API transport decision alone does not prove an OpenAI send.

Both default byte ceilings are 524288. A shared oversize payload cannot
establish a Claude-only opportunity. Test a genuine OpenAI-specific refusal
such as insufficient input plus output token capacity, with the complete
Claude request inside its bound. Preserve any shared package limit. If
both routes exceed their limits, observe zero launches on both routes.

Use one decision over the existing issued work and retained outcomes.
Keep the current dispatcher, adapters and continuation store. First
distinguish design from execution by the issued purpose. A difficult
implementation still has implementation permissions and result shape.
Use difficulty to select capability. Reuse the recorded requestedDesigner
for new design claims independently of the parent model. Check caller,
revision and actual selected designer on return. Preserve old decisions.

For ordinary review, bind the candidate, criteria, evidence references,
independence and output contract once. Build the provider-specific payload
only when evaluating that provider. Shared evidence may be reused even if
one renderer exceeds its limit. Apply the same rule to grouped packets,
preserving cross-group coverage. For compiler fixes retain a typed patch
and revalidation. For assigned bug fixes retain the authorized edit scope.

| First applicable condition | Decision |
| --- | --- |
| Result already admitted | Return it, zero launches |
| Worker returned, admission pending or rejected for missing evidence | Reconcile that receipt, zero new provider launches |
| Existing execution unresolved | Use the existing recovery policy for that attempt |
| Shared scope, independence or mandatory evidence missing | Name the missing prerequisite, mark providers unevaluated |
| Route excluded, incapable, too large or out of verified allowance | Record its reason and evaluate the next eligible route |
| Route eligible | Reserve and launch once through its adapter |
| Known terminal decline with permitted fallback | Continue in order with the same work identity |
| Valid accept, repair or decision-needed verdict | Submit once for admission, stop provider selection |
| All routes exhausted | Report the actual reasons and existing continuation |

Only evaluate routes permitted for this request. Keep daily-only retries
and explicitly pinned calls within their scope. Handle missing-context
requests through the existing evidence follow-up. For an ordinary review
consider local, verified free OpenAI, Claude Code CLI and finally authorized
Codex. If the shared runner already tried local and OpenAI, consume its
per-route facts once. Let Claude selection consume an attributable skip
without manufacturing a preceding API invocation. Reuse the existing
attempt claim to prevent duplicate launches on concurrent Advance.

## Regression cases and stopping rule

| Given ordinary eligible review work | Expected actual launches |
| --- | --- |
| Local returns a valid repair verdict | Local only, admit repair |
| Local ineligible and OpenAI succeeds | OpenAI only |
| Local ineligible, OpenAI disabled by profile, Claude eligible | Claude only |
| Local ineligible, full required evidence exceeds API limit but fits Claude | Claude only, zero OpenAI sends |
| Local declines, free allowance exhausted, Claude succeeds | Local then Claude |
| All three unavailable and caller fallback allowed | Codex only |
| Missing shared independent origin | None, name the shared cause |
| Valid reviewer return followed by evidence 403 | No additional worker, retain verdict |

Run these cases against production selection with controlled adapters.
Check the selected route and actual call counts including zero. A passing
small review cannot cover the route-specific limit case. Keep the following live
matrix for integration. Close the routing defect when the boundary cases
and ordinary selection pass with attributable admission. Preserve separate
Phase acceptance requirements. Avoid expanding this change into forecasting,
new log infrastructure or changes to the common result schema.

## Smallest discriminating test

Use the [existing review profiles](../../../spec/ai-operating-profiles.md)
and one small Minutes.scala change with a known verdict. Hold the installed
build, plan, source, checks and output contract fixed. Vary only authorized
host settings in separate test Sessions. Run ordinary Start and Advance
through design, implementation, validation and ReviewStep on the same build
for each case. Reuse the existing test driver and normal selection logic.

| Profile | Expected observed review executor |
| --- | --- |
| mini-local | Local LLM |
| mini-openai-api | OpenAI API on verified free allowance |
| mini-claude-cli | Claude Code CLI |
| mini-full | First eligible route, normally local for this input |

Correlate selection, launch, return and admission with each Session,
candidate and review continuation. If the first case stops before review,
resolve the shared prerequisite once before repeating the other profiles.
If a result is absent, report the last observed boundary and concrete cause.
Use controlled declines to verify fallback separately. Keep fixture success
distinct from the required real Claude result in the development Session.

## Minutes.scala: compare the same review contract

The small Ollama diagnostic and the ordinary LIVE-01 review both used
`gpt-oss:20b` to assess the extraction of a private constant. The intended
behavior was `hoursToMinutes(2) == 120`. The two requests differed in both
instructions and output constraints.

| Input or observation | Standalone diagnostic v2 | Ordinary review reissue |
| --- | --- | --- |
| Instructions | Handwritten code and one arithmetic check | Generated review instructions, evidence package and applicable conditions |
| Acceptance | Required by schema, one entry requested, at most one allowed | Required for this verdict by admission, optional in the included-review schema |
| Condition identity | Restricted to `hours-to-minutes` | Generic string checked against the issued criteria later |
| Other branches | Closed object with four result fields | Additional fields for follow-up and missing evidence among other alternatives |
| Observed total tokens for this call | 360 | 3,810 |
| Result | Diagnostic returned accept with a satisfied condition | Returned accept, rejected as `invalid-public-record` |

The ordinary result omitted `acceptance` and included both a review-scope
`reviewFollowup` and an empty-valued `missingEvidence` request. In
[GoalPhaseApiReview](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseApiReview.scala),
public conversion and follow-up checks precede the missing-acceptance check.
The stored rejection identifies the earlier stage. It does not isolate
the first offending field. The ordinary prompt was inferred from the
generator, not recovered byte for byte. The totals include output and
cannot establish the effect of prompt length alone.

### Proposed correction and regression test

1. Build one normal ReviewStep input from the same candidate, evidence,
   strategy, criteria and retry context. Capture the final rendered prompt
   and provider-facing schema at dispatch. Reuse that pair in the diagnostic.
   Compare exact prompt text and structural schema equality, holding model,
   effort and generation options fixed. Keep the handwritten case as a probe.
2. Use the same issued criteria to generate the instructions, permitted
   response shapes and admission checks. Require acceptance for applicable
   verdicts and restrict IDs to issued conditions. Keep decision-only
   follow-up and insufficient-context evidence out of an accept verdict.
   Preserve legitimate missing-context requests and zero-condition reviews.
3. Replay the saved response through normal conversion and admission. Vary
   missing acceptance, misplaced follow-up and spurious evidence one at a
   time. Include a valid accept, repair, decision and evidence request.
   Verify the specific reason for each rejection without relaxing admission.
4. Exercise the same generator through ordinary Start and Advance. Count
   success only when the runtime admits the intended Ollama review for the
   candidate. Report fallback separately. Compare rejection rates, retries,
   time and total tokens across all rounds on matched cases.

### Matched Ollama run on December 11

The new `mini-local` Session `617723eb818d004bb7dc29a364f01a98` used the
same Minutes.scala candidate tree `bcdaebb3965d33da2bdf9e95a7ec9d0a55e17328`
and passed Compile. Its ordinary ReviewStep and the pinned structured
diagnostic each sent one request. The captured Ollama request bodies were
byte-for-byte identical: same prompt, schema, `gpt-oss:20b`, `think=low`,
and `num_predict=2048`.

| Request path | Returned JSON | Runtime result | Total tokens |
| --- | --- | --- | ---: |
| Ordinary ReviewStep | Accept with no acceptance report, plus review follow-up and missing evidence | `invalid-public-record` | 3,884 |
| Pinned diagnostic | Accept with a condition definition copied into the report and no advisories | `Provider output failed the structured result contract` | 3,760 |

An offline replay used the installed component's public-result converter
with the captured records and one-field variations. It made no provider
calls and did not submit any verdict. A valid accept, a repair verdict and a
decision with a follow-up converted successfully. Missing acceptance alone
gave `missing-acceptance-report`. Adding a review follow-up to a valid
accept gave `invalid-public-record`. Adding `missingEvidence` alone to
a valid accept still converted successfully at this boundary. The bare
insufficient-context response remained `CONTEXT_INCOMPLETE`.

The matched input reproduces the output problem on both paths. The public
converter also needs a regression for evidence requests attached to a
verdict. The Session remains at ReviewStep with its compile receipt and
original attempt retained.

## Ownership and recovery

Operational sm-workflow maintenance owns the review evidence 403 and the
supported continuation procedure. The development owner first checks the
existing continuation for completion and uses the verified public path for
the retained original result if pending. Preserve the answered Human decision,
accepted checks, candidate, history and counters. Keep the existing reviewer
and avoid duplicate submission. A prepared import alone proves no admission.

The development owner handles the three design findings together through
the issued repair scope, then qualifies the small review matrix. Use the
first failing boundary to decide whether a change belongs in the test driver,
shared preparation, route selection or admission. Keep unrelated logging
work separate. The matrix is a proposed acceptance method, not a claim that
the three providers have passed.

## Follow-up on December 11 — ordinary Ollama acceptance

The later Minutes run used a test CAR built from the operational baseline
with the review contract fix (SHA-256
`a8c3de920927f8b177f1670ea3bc1fa6ce904af42f27e0d1a199960b6e2ac0d9`).
After compile, one Ollama launch completed for candidate
`bcdaebb3965d33da2bdf9e95a7ec9d0a55e17328`. The native completion for
`ordered-review:15` records `accept` and `hours-to-minutes: satisfied`.
This separate run establishes ordinary result admission. The development
build still stops at design, the inline CallTree check remains open, and
the shared installation has not been updated.

Evidence under `~/backup/work.d/2026/12/sm-workflow-dev/minutes-review-contract-01a26252/`:
`completion.json` records admission. `routes.json` records one local launch
and its completed route result, but contains no `result-admitted` event.
Keep both observations distinct when diagnosing the missing inline trace.

## Next implementation and acceptance order

1. **Keep the review contract reproducible.** Carry the GoalPhaseApiReview
   change into the development build. Generate the diagnostic and ordinary
   requests through the same renderer. Compare the actual prompt, schema,
   model and generation options on the same fixture before comparing replies.
   Replay the nine converter and two context cases in `converter-results.tsv`
   and `context-results.tsv` through the production converter. Require the
   issued condition IDs for a conditional verdict. Reject an accept carrying
   missing evidence or a review follow-up. Preserve a valid decision-needed
   follow-up and the distinct insufficient-context result. Identical requests
   can yield different output, so check the contract on every response.

2. **Remove the daily quota dependency from new design work.** In
   GoalPhaseStrategy, select caller-local from the fresh intent before
   entering the verified-free API executor. Today the caller choice follows
   an external attempt classified as conclusively unsent. Use requestedDesigner
   for the worker, bind the parent separately in claimC, and allow inspection
   of the supplied read-only references. Record the actual designer receipt.
   Exercise Phase, routine Step and difficult or unknown Step with no daily
   allowance and a parent model different from the designer. Require zero
   design API calls, the expected Astra/Sol selection above and successful
   progression to implementation. Resume saved claims without redispatch.
   Keep the verified daily route available for eligible reviews.

3. **Locate the first missing event on the development CAR.** Check the
   loaded build first. Capture every relevant Advance response with inline
   tracing enabled, including the operation that admits the result. Compare
   the event producer, GoalPhaseRepairExecutionLog's enabled callTreeContext
   and mark call, serialized debug.calltree nodes and the script's filters.
   If admission emits nothing, emit result-admitted at successful native
   admission using the completed attempt identity. If marks disappear,
   propagate the active context through the continuation and export its
   observations. If serialized marks exist, check nesting and identity
   mapping in scripts/check-live-ai-profile.py before changing the producer.
   The test CAR alone cannot establish which boundary failed.

   Match session and work digests plus candidate. Join provider launch to
   route-result by provider attempt, then to included-ai completion by
   evidence digest and to admission by native attempt. Test split responses,
   missing admission, wrong candidate, duplicate launch and rejected output.
   Only a complete matching trace passes. Keep the file log diagnostic.

4. **Qualify the development build end to end.** Pin one CAR digest from
   Start through admission for each run. First pass mini-local on Minutes
   with compile, one Ollama launch, the satisfied condition, native completion
   and the inline checker. Then run mini-openai-api, mini-claude-cli and
   mini-full on the same fixture. Expect verified daily OpenAI, Claude Code
   and the eligible local route respectively. Record the actual executor,
   attempt count and admitted verdict per profile. A Codex fallback leaves
   the requested provider unproven. Resolve a shared preparation failure
   once before repeating affected profiles. Report shared installation
   separately with the loaded artifact digest when deployment occurs.

## December 11 follow-up — design claimed, execution attribution pending

**Historical investigation.** The [later decision](#decision--optional-codex-attribution-and-configurable-defaults)
supersedes the requirement to obtain model and entitlement before launch or
admission, including the earlier proposed tests for missing observations.

The caller-local change moved Minutes past daily API preparation. The next
work starts at design receipt handling. In the retained evidence for
`p33-caller-local-design-20261211-01a26252`, `strategy-test-summary.log`
records ten passing tests. `minutes-resumed-claim.json` shows Session
`9afa0efd6e0ee99ddf40a3aac75e1e17`, attempt `phase-strategy:2`, source
revision 2, pending revision 5, still `caller-claimed`. The requested
designer is `gpt-6-astra`. Observed provider and model remain unknown.
The claim alone establishes neither a launch nor a rejected submission.

This test CAR (`01f54a3e8f2f8594f5a89fdb1ce83b55d818d3ee3d8f7ad619cb39dde5e006cdf`)
contains selected design-routing and review changes. The full development
tree build, ordinary ReviewStep on this path, CallTree and all four profiles
remain open. The earlier operational-baseline Ollama acceptance belongs to
a different build and Session.

### 1. Establish what the execution host can attest

Trace one claimed design across the caller adapter, launch return, terminal
observation and GoalPhaseStrategy report. Inspect the host's supported
execution record by execution ID before scheduling any new worker. The
current launch response does not expose both required facts. Determine
whether the terminal record or a host-owned lookup supplies the effective
model and entitlement for that exact execution. Record field provenance
and availability separately. A parent model, requested model, configured
plan or model-authored assertion cannot establish actual use.

If the host exposes both facts, map them once in the caller adapter to
`rawObservation.observed.{executorIdentity,model,entitlement}`. Bind the
receipt to the claimed attempt and terminal execution ID. Preserve the exact
terminal result bytes as designBytes. Use the registered CallerReceiptSource
for both Phase and Step reports. Verify that exactly one source is wired
in the packaged runtime. Keep provider selection for reviews independent.

If neither host return nor lookup can supply the facts, the next dependency
is host support for a typed execution receipt. Expose the missing capability
before launching new designs. Keep the existing claim readable and report
which field is unavailable. If the host can only guarantee a bound launch,
evaluate that guarantee as a separately versioned contract with explicit
provenance and unknown actual usage. Never copy launch arguments into
observed fields or count unknown usage as verified subscription usage.

### 2. Exercise admission and resume without duplicating work

GoalPhaseStrategy currently adopts a valid design when the observed model
matches the decision and entitlement is `codex-subscription`. A valid design
missing either observation becomes `unavailable`. A conflicting observation
or mismatched terminal bytes yields `uncertain` on the bound receipt path.
Reporting persists the outcome. Test these branches with fixtures before
submitting a live observation. Include a different executor, stale revision,
missing receipt source, duplicate report and a parent using another model.
Assert that only one matching report advances to implementation and that
repeated Advance preserves the adopted design.

Read the current Minutes claim again. Reconcile any existing execution
before dispatch. Recover its receipt if completed, await it if running,
or launch once if confirmed unstarted and the receipt path is available.
Use the current revision and the ordinary report operation, then Advance.
Confirm the adopted Phase plan reaches Step design and that the adopted
Step decisions appear in implementation and review inputs. Preserve any
unresolved execution for reconciliation.

### 3. Qualify the integrated candidate

Build the complete development tree through normal workflow validation.
Capture the source snapshot, CAR digest and loaded version. Run the design
and review regressions together. Keep recovery of the retained Minutes
claim separate from a clean qualification run pinned to the integrated
CAR from Start through final admission. First run mini-local through design,
implementation, compile, ReviewStep and the inline CallTree checker above.
Then run mini-openai-api, mini-claude-cli and mini-full. For each, retain
design attribution, actual review route, launch count, terminal result,
native admission and checker verdict. Report the first failing boundary
separately from downstream checks that have yet to run.

## Decision — optional Codex attribution and configurable defaults

December 11, 2026. The host lookup returned thread settings and completion
state without execution-specific model or entitlement. The integrated CAR
built and 67 tests passed across four suites before this decision
(`p33-host-receipt-integrated-01a26252`, `regression-summary.log`).
Minutes remains caller-claimed at revision 5 with no execution ID or result
on file. A missing cost attribute must never block otherwise valid work.
An execution and its actual result must still be identifiable.

### Resolve Codex launch preferences once

Introduce two optional string keys through CNCF ComponentParameterKey and
ComponentInitializationParameters.resolve, following WorkflowFixCheckPolicy.
Use the host's existing configuration precedence and read-only settings.
The proposed operating values in HOCON notation are:

```hocon
sm-workflow {
  default-model = "gpt-6.2-sol"
  default-reasoning-effort = "high"
}
```

Use the existing Textus configuration source (for example the operator's
`.textus/config.json` with the equivalent keys). Use `.textus/config.conf`
where supported by the host. Keep file loading in Textus. Sol High is the
operator's current preference. Both keys default to absent in the program.

Resolve model and effort independently for each new Codex dispatch across
Phase and Step design, implementation, repair, review and re-review:

1. Honor explicit work or role selections, including Astra for Phase design.
2. Fill each unspecified field from the corresponding host preference.
3. Omit unresolved launch arguments so Codex can use its own defaults.
   Render missing values as `unknown` in status and reports. Never pass
   that string as a model ID or reasoning effort.

Resolve before constructing a concrete WorkflowAiDispatch caller route.
Represent inherited launch fields as optional through the adapter, including
the case where only effort is set. Keep explicit role constraints and
provider eligibility intact. Record the resolved request and per-field
source (work, host or inherited) with the issued work. Replay the captured
choice when settings change. Leave previous records readable with absent
provenance. Apply these defaults only to Codex launches.

### Admit results independently of cost metadata

Persist requested model and effort separately from optional observed model,
effort and entitlement. Populate each observation only from evidence for
the same execution. Retain available fields when others are absent. Keep
unknown usage in a separate reporting category, with no inferred subscription
or verified free allowance. Preserve independent API budget checks.

In GoalPhaseStrategy, validate the caller claim, participant, request,
attempt, revision, executor ID, terminal success, exact result bytes and
typed design. Accept a valid bound result even if all three observations
are absent. Use the same predicate in the report conversion, callerAdopted,
attributed and replay, including GoalPhaseStepStrategy. Allow an absent
observed model in the caller record without manufacturing a model string.
Keep existing checks for positive contradictions where a binding applies.
Keep the API receipt validator on its own path. Apply the same separation
to other Codex result handlers while preserving their work-specific checks.

### Verification and continuation

- Test no settings, either key alone, Sol High together, explicit overrides,
  and a changed configuration after claim. Inspect actual launch arguments.
- Accept complete and partial observations and a fully unknown attribution
  on a valid execution. Read each result back and Advance once without
  duplicate work. Reject wrong executor, conflicting bound model, stale
  revision, mismatched bytes and malformed results. Replay old records.
- Rebuild the integrated CAR and rerun the affected suites. Reconcile the
  existing Minutes claim with the caller before launching once if unstarted.
  Submit only its actual completed result. Verify Phase and Step adoption
  with unknown metadata, then compile, ordinary ReviewStep, inline CallTree
  and the four profiles above. Record the loaded CAR digest for each run.

## Qualification on the optional-attribution build

December 11, 2026. Local publication built `textus-sm-workflow 0.1.1-SNAPSHOT`
with SHA-256
`175fe101d731a2fc109d72a2ec40d760470f955e8442018e16c9cd44f3b18574`.
The same digest was checked at Start and before ReviewStep. The original
Phase 33 and its execution history were preserved.

The earlier Minutes claim in Session `9afa0efd6e0ee99ddf40a3aac75e1e17`
was reconciled through the normal caller report. Its Phase design adopted at
revision 6 with unknown usage attributes. The first Step design used prose in
`sourceAnchors` because the caller instructions did not specify exact path
strings. The runtime retained the rejection at revision 10. Another Advance
held that revision and did not issue more design work. The issued instructions
now require exact owned paths and the exact ordered check list.

The earlier clean Session `32393f488639d4fa29d5d96400314276` admitted an
Ollama `accept` after one explicit reissue. Its captured inline CallTree had
the provider launch and the completed native attempt. The first missing event
was `result-admitted`. The build above records this event after the native
admission commits. The completed-route regression verified single emission
and no duplicate on readback.

Each profile used the same base `4a1fe21d60f5effe7e06d28d57e94473e1ad829e`,
the same owned path and `compile` check, and the same required
`hours-to-minutes` condition. Independent design and implementation produced
byte-different private constant declarations and candidate trees. Phase and
Step designs were admitted with all three observed usage attributes unknown.
The fixture host supplied `gpt-6.2-sol` and `high` for implementation.

| Profile | Session | Compile | Observed review and inline checker |
| --- | --- | --- | --- |
| mini-local | `e8037a28e9cd285032e5712b4aed601d` | Passed | One Ollama launch. `accept`, `hours-to-minutes: satisfied`, checker passed. |
| mini-openai-api, first run | `381ec29e1aab982e97f33de10811f8bc` | Passed | The daily route declined before sending. The retained reason was `Managed HTTP admission declined`. No provider admission. The checker reported an unconfirmed launch. |
| mini-openai-api, host HTTP settings | `f0cacdd4066e9ff99eccdde6d4fc5c52` | Passed | One OpenAI launch with `gpt-5.6-terra` and `verified-daily-reservation`. `accept`, `hours-to-minutes: satisfied`, checker passed. |
| mini-claude-cli | `14317adee557593fdea79a1dc8f858a2` | Passed | One Claude Code launch. `accept`, `hours-to-minutes: satisfied`, checker passed. |
| mini-full | `d89b87ff10769bca0dfb027bd545c447` | Passed | One Ollama launch. `accept`, `hours-to-minutes: satisfied`, checker passed. |

The first OpenAI fixture overrode the registered host HTTP plan. The new
fixture inherited that plan and the existing daily ledger, and started a
separate Session on the same CAR and initial commit. The native result
recorded `verified-included` and `verified-daily-reservation`. The first
Session remains at its issued caller-review boundary with the original
decline retained.

The successful pinned Ollama diagnostic used the same CAR and test host as
the clean mini-local session. Its diagnostic request identity is
`94cc4babda6ec84d27d111b7f9e08454`. The native ReviewStep generated its own
candidate-bound request and retained a separate result. Successful sessions
were left at the LIVE-STOP design boundary for inspection.

The original focused Scala selection passed all 73 tests. The added native
admission regression passed separately. The broader selection passed 97 of
100. Two installed-profile scenarios and one operating-profile scenario
stopped before implementation issuance at the native strategy gate. Their
test outcomes are still open.

The evidence summaries, exact result joins, and loaded digest are retained in
`~/backup/work.d/2026/12/sm-workflow-dev/p33-optional-codex-attribution-01a26252/`.

## Next work — diagnose the three broad-suite failures

Start with the reopen case in `Phase610OperatingProfilesSpec`. It starts
with an explicit standard profile or no explicit profile, reopens the host
with an aggressive profile, then immediately expects ImplementStep. For
each variant, capture the Start selection, saved Phase and Step strategy
state, and the first ordinary Advance response after reopen. Identify the
first unexpected transition. The 97/100 summary alone cannot identify the
cause of any of the failures.

- If a design is pending and Advance correctly returns its request, update
  the fixture to claim, complete and report that design through the public
  test path. Do the same for Step design when requested. Then assert the
  original Start profile, compile checks and stable child work on repeated
  Advance. Keep the production gate enabled.
- If an adopted design is lost on reopen, work is reissued, or the reopened
  host overrides the Start selection, compare stored and replayed identities
  and revisions. Fix the first failing persistence, readback or issuance
  boundary. Add a regression that reopens the same Session after adoption
  and exercises repeated Advance.
- Trace both `Phase610InstalledProfilesSpec` failures through their actual
  helpers. Share a fixture repair only if they reach the same transition.
  In the recording case, reach native close and verify the durable English
  summary and exactly one release commit. In the metrics case, retain the
  original start/end measurements and comparison, reopen after the unrelated
  source edit, and verify the same terminal result with no repeated checks
  or close.

Rerun the three named scenarios first, then the original 100-test selection
against the repaired tree. Preserve the original failure summary and record
the new selection, source revision and results. The existing four Minutes
runs already establish review routing. Repeat an affected live case only
if the repair changes runtime behavior on its path.

### Reopen diagnosis and validation result

Both profile variants reopened with only Start and Plan retained. The first
ordinary Advance appended one Phase design intent and selection result. It
returned `Wait` with `unavailable` because the fixture had no authorized
Codex design caller context. The two installed-profile cases also attempted
to consume implementation before a caller completed the new design gates.
There was no previously adopted design to recover at those first Advances.

The fixtures now configure their own authorized caller and use the public
claim and report Operations for Phase and Step design. The profile case
reopens again after design adoption and asserts stable history, the original
Start selection, the declared Compile checks and the same issued work on
repeated Advance. The recording and metrics cases retain their native close
and replay assertions, including one release commit and unchanged checks
and HEAD after recollection.

At source HEAD `b0f76a826a0a90d53e45f28e6cc57ff313bece08` with the
repaired fixture working tree, the three focused scenarios passed first.
The original seven suites then passed 100 of 100 tests. This change touched
only test code, so the earlier live review evidence remains applicable.
The source snapshot, original failure, test selection and typed terminal
results are in
`~/backup/work.d/2026/12/sm-workflow-dev/p33-reopen-guidance-20261211/`.

## P33-05 — compare guidance first, then execution routes

Use ordinary Start and Advance on a multi-Step Phase. Match starting tree,
task, acceptance conditions, validation and review scope. Record the build,
configuration and available allowance. Use a comparable baseline without
guidance for the first comparison and document any unavoidable differences.

| Comparison | Hold fixed | Evidence to collect |
| --- | --- | --- |
| With and without adopted Phase/Step guidance | Executor route and matched work | Trace each applicable new WorkOrder to the adopted decision, the guidance actually delivered in its prompt and the observed dispatch. Report covered/eligible counts and explain every gap. |
| Eligible execution routes | Guidance, required evidence and matched work | Record selected and actual executor, exclusions, fallback, repairs and re-reviews. For independent reviews, use the same candidate and acceptance conditions. |

For each accepted Step and the whole Phase, count all attempts through
acceptance. Include preparation and design time, retries, fallback and
review in elapsed time and total usage. Report available input/output
tokens, allowance consumed and paid cost separately. Label missing usage
unknown. Have an independent reviewer check missed defects and false
findings against the accepted work and validation evidence. Report rework
and any unfinished work alongside the successful cases.

The four Minutes runs demonstrate reachability and admission. Their
candidate trees differ, so use matched runs for quality and cost comparisons.
Require complete guidance coverage in the ordinary run and demonstrated
savings at preserved quality before recommending a route. Record limitations
and obtain independent review against the [Phase 25.6 checklist](../../../phase/phase-25.6-checklist.md).

### Bounded comparison and resume point

The pre-strategy build at `1ef34bf1d72ef94713269edb3c69a0b41681f956`
completed the two-Step baseline on the shared comparison tree
`da526086df60bf50e534d8a5f1a2dbcaa8c0b6f0`. Both Step reviews and the Phase
review used Ollama and returned `accept`. Both Step Compile checks and
the Phase Test passed. The first Phase Test attempt was refused before
launch because the test program was registered under the wrong workspace
ordinal. Ordinary Advance reused the two accepted Steps after the fixture
registration was corrected.

The first guided run retained a rejected design because the Phase-scope
criterion was absent from the union of Step criteria. Its successor
`1fc4bf9fe6f48f96dccd3c9d055b3298` adopted Phase and CONVERT-01 Step design
at revisions 6 and 10. Continue at the next ordinary Advance before
implementation. The matched route comparison and independent quality review
remain pending. Retained evidence is in `p33-05-resume.json` under the reopen
validation backup directory above.

### Astra default effort

The operator clarified that Astra should use `medium` when no effort is
specified. Honor explicit work effort first and the configured host effort
second, including higher host values. Bind the effective effort at issuance.
Use controlled local fixtures to verify these choices without a provider
request. The retained comparison designs were already issued at `xhigh`.

### Decision — use the qualified routes and defer the comparison

The ordinary Ollama and verified free OpenAI receipts meet the operator's
condition for winding down Phase 33. Carry the matched guidance and route
comparison, and the remaining same-Session Claude Code qualification, into
Phase 25.6. Reuse the completed baseline and retained guided designs so that
finishing Phase 33 requires no new comparison runs.
[Phase 25.6 handoff](../../../phase/phase-25.6.md#qualification-carried-forward-from-phase-33)
