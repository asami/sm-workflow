# Standalone fix runtime entry

Date: 2026-10-26 (Asia/Tokyo)
Status: P67-T1 source implementation; installed behavioral acceptance remains pending.
Contract: [standalone acceptance](standalone-fix-acceptance.md).

`StandaloneFixService` owns one bounded single-repository test repair. It has its
own derived `StandaloneFixWorkflow`, canonical CNCF instance and WorkOrder
continuations. It creates no GoalPhase Plan, synthetic Step or Step commit.
`StandaloneFixNativeRun.Host` is a neutral capability view over configured storage,
repository, fixed Git path ordinals and typed SBT check bindings. The normal
multi-workflow factory projects its existing same-repository bindings into this
view; the business input and its recorded selection contain no Phase number or
Plan file. Matching host programs do not transfer another Session's authority or
accepted checks.

## Public route

The normal one-call entry for an authorized test fix or validation is the
sm-workflow-distributed caller. Pass the business input unchanged:

```sh
uv run --no-cache --managed-python --no-python-downloads --script /absolute/shared/scripts/native-goal-command.py \
  --action start-standalone-fix --executable /absolute/installed/sm-workflow \
  --runtime-root /absolute/host --task /absolute/host/target/sm-workflow/tasks/owned-task \
  --output /absolute/host/target/sm-workflow/tasks/owned-task/start \
  --input /absolute/path/to/input.json --approval /absolute/path/to/host-selected-approval.json
```

The owning host supplies the actual independently recorded approval through its
trusted invocation, alongside the ordinary runtime routing arguments. The
approval object has `schema: "sm-workflow.standalone-start-approval.v1"`,
`decision: "approve"`, `sourceReference: {identity, revision}` for the actual
approval, the approved complete `input`, and the configured `participant` and
`selectionCollection`. The owning caller authenticates the approval source
before selecting the file, just as for the existing trusted startup importer.
The program checks the input against that approval before invoking the runtime.
The native host still checks the principal, selected input, repository, paths,
and check bindings. The semantic skill supplies the business input.

The entry runs preparation, reads the retained importer, applies it through CNCF
StartupImport with Start, retains `workflow-session.json`, and issues one
ordinary Advance. Start and Advance responses are displayed in order and each
operation keeps its original response and stderr. A refusal before Start stops
validation. If the first Advance fails after Start, continue the retained
Session with ordinary `advanceStandaloneFix`. If Start's outcome is uncertain,
inspect its retained output and resolve that attempt before any new Start.

The individual native operations remain available:

1. `NativeWorkflowPreparationService.prepareStandaloneFixStart` reads a complete
   `StandaloneFixInput` from the normal Resource context and prepares the existing
   finite selection import. Its preparation DTO reuses the repository preparation
   fields: input URI, selection identity, participant, ExplicitHuman origin,
   idempotency key and selection collection. Preparation grants no authority.
2. `StandaloneFixService.startStandaloneFix` consumes that separately provisioned
   selection and the exact same input, plus selectionId, participant and
   idempotencyKey. The actual actor, managed store and canonical session routing
   remain owned by CNCF. Each requested path must be a fixed configured host path;
   each requested check must resolve exactly to the configured typed binding.
   The optional `requirementAdoption` records the source of each condition and
   the approved scope of an investigation proposal. Preparation and Start apply
   the [shared rules](goal-task-runtime.md#requirement-sources-and-approved-proposals).
   Before creating a new native instance or running repository/check effects,
   Start requires both the actual execution profile mapping and origin. The
   adopted code/documentation kind derives CodingProgrammingStandard or
   DesignStandard; possible independent review requires ReviewStandard. Missing
   classes, invalid origins and incompatible forced-inline/isolation preferences
   are rejected before Start. Fresh issues retain the resulting disposition.
   This admission does not rebind an already retained pending WorkOrder.
3. `advanceStandaloneFix(sessionId)` owns candidate observation, selected managed
   checks, diagnosis, semantic WorkOrder issue and completion assessment. Requests
   return their actual issuedWorkContext, submit operation/session and result type.
   Candidate and validation intents are retained before their effects. A loaded
   resultless candidate intent reconstructs candidate data through normal capture.
   A definitely ended incomplete validation restarts capture and fresh checks;
   an unconfirmed validation termination reports an error instead of authorizing
   replay or remaining indefinitely at Wait. Confirmed SBT
   admission rejection retains nonexecution and the unconsumed selection; a later
   normal Advance may continue corrected preparation without resetting counts.
4. An actual repair worker returns `StandaloneFixWorkResult` through
   `submitStandaloneFixWorkResult`, with its real result reference and worker
   identity. Configured execution disposition is admitted by common CNCF machinery;
   absence of the profile/origin pair creates no executor observation. Submit closes
   only that actual WorkOrder. A separate normal Advance captures the new candidate
   and validates its bytes.
5. `resolveStandaloneFixDiagnosticInformation` accepts the existing finite
   diagnostic-information DTO against the exact pending standalone WorkOrder. The
   historical GoalPhase DTO name does not create a Phase. Shared selection,
   same-call source-read caching, ownership checks, immutable Evidence delivery,
   Journal history and known-Evidence suppression are used directly. Information
   requests neither complete work nor consume a repair batch.

A code request selects Compile and an actual nonempty focused TestOnly check,
plus FixCheck when Scala lint is required. Test success is a typed managed result
with completed suites and positive executed test count. Exit zero, compilation
alone, empty selection and incomplete capture cannot establish behavioral success.
Compilation failure retains the actual diagnostic and records affected tests as
not executed, with no invented zero or PASS count.

### Read retained validation output

Use the exact reference in `retained_materials` from the desired validation
result. StandaloneFix, GoalTask and DelegateTask use the `state` reference.
GoalPhase uses `validation` for its Step or Phase, and RepositorySync uses
`validation` for its Purpose or integration candidate. A validation-only
StandaloneFix stop at Human can be read before review or repair is issued.
Pass the reference unchanged as `input`:

```sh
sm-workflow org.simplemodeling.textus.SmWorkflow.WorkflowRetainedWorkService.readWorkflowRetainedSnapshot \
  --input "$reference_json" \
  --outputRange '{"check":"compile","stream":"stderr","offset":0,"length":16384}' --json
```

The operation checks the retained snapshot, original participant, candidate and
check. CNCF resolves the managed execution for the authenticated Component and
process owner, requires terminal completeness for both streams and compares
the selected file's size to its terminal record. sm-workflow compares the
returned byte count to the requested slice of the saved receipt. The
`material` contains `check`, `stream`, `offset`,
`retainedBytes`, `returnedBytes` and `contentBase64` (snake case in CLI JSON).
If the check name identifies multiple executions, specify `executionId` from
the retained check evidence to select the exact execution. The ID selects an
occurrence within the authorized snapshot.
Offsets count bytes from zero. Read at most 1,048,576 bytes at a time. Decode
and join byte slices before interpreting UTF-8 if a character crosses the
requested boundary. A read at EOF returns an empty slice after checking the
selected file. An offset past EOF is invalid. Missing, incomplete or
contradictory captures return a reason without output bytes. Historical typed
inline and external captures can also supply a byte range when complete.
External artifacts still use their original verification. The original read
with no `outputRange` remains available for historical snapshots.

The existing managed diagnostics and review excerpts use the same typed range
reader. Their authorization and line-based response remain tied to their
original work and review references. The byte-range view uses validation owned
by the selected snapshot. Reading output does not change the Session or
authorize a retry.

## Assessment and completion

The shared deterministic check gate is also used by GoalPhase Step assessment.
The existing Fix classification predicate and runtime repair-trend policy retain
their meaning. One completed repair increments the existing automatic batch count;
classification may exempt the ordinary count but never renew the ten-batch ceiling.
Convergence stops and exhausted allowance return Human with retained evidence.

The adopted `reviewRequired` policy and remaining semantic questions determine
independent review. Settled local repair has no review or review-waiver AI call.
An unresolved expected value, selection/suppression change, public behavior or
combined effect must be reported as an unresolved semantic question; changed file
count is not an automatic review ceremony. A required review's exact Work/Result,
component, completion identity, result reference and actual independent worker
are admitted through the existing trusted external-evidence reader under purpose
`standalone-fix-independent-review`. The returned reviewContext is consumed by
normal `prepareEvidence` with family `StandaloneFix`, kind `review`. The repair
worker cannot be its own reviewer. Follow-up review retains prior findings and
candidate and judges the repair delta and affected meaning. Unknown or missing
provenance does not become accepted review.

Accepted standalone FIX changes remain uncommitted, including any selected index
staging. There is no commit, push, release, Phase Review or Release Review operation
in this route. The separate starts in [commit of existing changes](commit-existing-changes.md)
share this Session but are chosen explicitly. The entire adopted condition list must be satisfied. Initially
passing checks yield a distinct NoChange state without inventing a semantic repair
or condition assessment. A byte-identical candidate reuses its complete applicable
successful check batch. Changed bytes receive fresh selected checks. All old
checkpoints, failures, unknown intents, results and counts remain in canonical
history. Reentry reconstructs execution data from current source and retained
purpose; inapplicable checks restart through normal capture and validation.
Terminal redisplay executes no validation or repository operation.

Start accepts unrelated unstaged and untracked work, records it and preserves it
outside the selected candidate. Such work that appears later does not block normal
source reconstruction either. Start refuses unrelated staged content before any
effect, so that content also stays as it is. Selected checks stay as adopted: a
focused selection is not widened to a full run, and a full run is not reduced. Genuine
scope or effect expansion returns Human rather than silently widening the host.
Existing active Phase repairs remain in their existing Session.

## Evidence boundary

`StandaloneFixWorkflowSpec` is a bounded ADMISSION suite. Its receipts and source
reader are explicitly fixtures, covering progression, compiler-prevented tests,
nonempty focused success, conditional review, reuse, limits and shared information
selection. They do not prove an installed SBT process ran or that P67-01/P67-08
have been accepted. Real failing-test/compiler repair and installed CLI/skill
adoption remain the separately owned Phase acceptance work. No checklist is
checked by this source implementation.

## Lost checkpoint

When the latest saved checkpoint cannot be decoded, ordinary Advance continues
from the last readable one. The original failed check or review findings, the
selected checks and the repair counts are kept. A retained result is applied again
without new work. If a check, formatter, repair or commit may have started without
proof, Advance stops and names the owner. See
[Session reconstruction](session-reconstruction.md#other-workflow-families).
