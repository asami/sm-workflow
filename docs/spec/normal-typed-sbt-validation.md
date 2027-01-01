# Normal typed SBT validation

## Runtime-owned JVM memory (October 24, 2026)

Normal SBT validation is started, awaited and collected only by sm-workflow
through the CNCF typed SBT DSL. The shared producer owns JVM option resolution;
the component and semantic skills must not implement a second launcher or add
fixed JAVA_OPTS separately to every validation program.

The selected sm-workflow runtime project's ordinary `.textus/config.json` can
set the shared property:

```json
{ "cncf.sbt.jvm.maximum-heap-mib": 8192 }
```

The default is 4096 MiB and numeric increases are supported. The effective
maximum also preserves larger settings in the actual SBT workspace `.jvmopts`
and the producer's supported explicit launcher options. A dependency checkout's
`.jvmopts` does not configure a build launched with a different primary cwd.
Only Xmx is selected; this does not reserve 4 GiB or impose that Xms. The CNCF
`typed-sbt-execution` SBT-JVM-01 contract defines precedence and errors.

Skills submit issued work and use the existing Advance route for validation.
They do not launch SBT, construct an independent runner intake for Phase checks,
or replay an accepted Submit after a preparation correction. Source/runtime
restoration validation remains distinct from the active Phase's acceptance.
Retain the original Session, failed attempts, repair counters and applicable
results. A newly configured launch supplies a new observed result; configuration
alone supplies none. Manual shell SBT outside this route uses standard SBT
configuration, with concrete shared home-config edits confirmed by the human.

## Step Review after Human resumption

An accepted `ResumeAssignedWork` from Step Review retains the passed native
validation receipt for the same Step, Plan and candidate. Ordinary Advance uses
the receipt in the resumed generation when the required checks, finite
qualification policy and registered programs for those checks still match.
The existing candidate observation remains the source boundary. The original
review decision and validation remain in history. The resumed Step issues a
new independent review without running SBT again or spending a repair attempt.
Repeating Advance while that review is pending returns the same WorkOrder.

Executable coverage is in `GoalPhaseQualificationOperationSpec`.

## Approved dependency checks (October 24, 2026; source contract)

[Dependency validation](goal-phase-dependency-validation.md), DV-04..06,
extends the existing typed Git/SBT route with an optional captured dependency
subject. The host declares fixed checks and a logical dependency workspace; the
semantic result selects references only. It supplies no executable, argv, root,
success result or effect grant. Native capture and each check still require the
existing workspace/capability owners to admit their actual effects.

The primary candidate/base remain separate. Both check sets must complete
successfully before review. Public views expose primary receipts and dependency
capture/checks/executions separately. The actual attempt target and operation are
matched even for rejection or uncertainty. `TestOnly` exit zero without verified
suite execution remains unverified. Freshness is checked before and after each
dependency check; drift refuses continuation after retaining the observed result.
Review completion and closure recheck the same captured subject. These are
before/after observations under ordinary checkout ownership, not an atomic or
hermetic build snapshot. No dependency commit or publication is implied.

Executable source coverage: `GoalPhaseDependencyValidationSpec`,
`GoalPhaseNativeDependencyValidationSpec`, `NativeGoalDependencyValidationCliSpec`
and the dependency-subject cases in `GoalPhaseValidationRecoverySpec`. The CLI
suite uses canonical FOCUSED/HEAVY metadata with a runtime requirement and is
explicitly selected through ordinary `testOnly`; no class enrollment is needed.
It needs regenerated public DTOs and the normal owning native validation route;
authoring it does not establish that any suite has executed. Historical results
below retain their original, narrower scope.

Planned diagnostic consumer (2026-10-23):
[incremental SBT failure diagnosis](incremental-sbt-failure-diagnosis.md) reuses
these typed execution facts and retained evidence. It adds extraction, requested
detail and an AI repair proposal through existing work continuation, not another
SBT executor or an interpretation of missing output as success. Existing validation
results below retain their original scope; they do not certify the new route.

The receipt of a managed check keeps a reference to its stored output. When the
check fails with up to 16 MiB of combined output, collection extracts the
bounded diagnosis once. A repair worker's request for saved lines reads the
stored output again without starting SBT. A larger, missing or damaged output
returns no lines and is reported as unavailable.

Status: current connection contract. Actual validation188B passed 206 checks in
20 selected suites, including all seven normal SBT cases, the catalog,
DirectPreview and the corrected preparation/null-presence matrix. Normal and
lost-acknowledgement Goal completion retain their actual results over repeated
same-runtime and fresh-runtime reads without another completion or check.
Actual193 passed 139 checks in 21 selected suites, qualifying the common
fixture and repair-negative migration across all 18 concrete shared-fixture
consumers (9 direct, 8 via `NativeHostPreparationManagedFixture`, 1 via
`NativeHostPreparationOperationFixture`) plus 3 generated ABI/completion/retention
guards. This is scoped normal-route qualification; Step and Phase acceptance
remain open.

`WorkflowManagedProcessExecution.repositoryValidationC(core, ordinal, kind)` accepts
positive Int ordinals and constructs the logical
`SbtTarget(WorkspaceId("sm-workflow-repository-validation-" + ordinal))`.
Its ProcedureActionCall composes protected `sbt_compile`, `sbt_test` or
`sbt_test_only` for the selected Compile, Test or TestOnly kind as thin typed
intent; the omitted kind remains Test.
Constructing that intent performs no permission, service, binding or launch
check. The interpreter checks the actual current UoW context, admits and
executes the selected operation through the existing managed process lifecycle,
and returns `SbtExecutionResult` through that same UoW. The application supplies
no ProcessExecutionRequest, executable, argv, task string, cwd or environment.
Generic SBT-tagged ProcessExec cannot substitute for this typed boundary.

GoalPhase and RepositorySync pass the actual `.processResult` to their existing
durable receipt conversion. Selected check identity, saved intent,
candidate/policy preconditions, uncertainty and no automatic replay remain
unchanged. Review acceptance and effect authority remain separate from semantic
implementation results and check receipts.

CNCF owns the finite native capture limits for managed typed SBT execution.
After a typed result returns, application receipt admission requires nonnegative
byte counts equal to the actual captured bytes, the selected identity and operation kind,
and the actual termination/outcome mapping. Managed SBT completion keeps the output
outside the receipt: exit 0 with complete streams passes, also when the output
contains NUL. Receipts that embed their capture still require complete strict UTF-8
stdout and stderr without NUL. Output-limit and unconfirmed incomplete
results preserve raw captures, including truncated output. It imposes no second application byte
ceiling on complete typed SBT output. Retained typed receipts use the same strict
text validity without the historical 65536-byte limit, including genuine nonzero
failed results. Complete structural Git captures, legacy receipts without typed
`sbt` facts, and retained Goal diagnostics and rationale likewise have no second
application text-size ceiling. Existing strict UTF-8, NUL, completeness/count,
identity, provenance and evidence checks remain mandatory; CNCF owns execution
resource protection. Historical receipts retain their original shape. New
typed receipts use the closed nested `sm-workflow.native-sbt-validation-receipt.v2`
wire: canonical Base64 bytes, exact counts/truncation, full actual termination,
elapsed time, program identity and an explicitly empty artifact vector. The
optional public `processObservation` discloses these facts. Diagnostic text is
`complete`, `prefix`, or `unavailable`, with exact undecoded trailing-byte count;
replacement characters are never invented. Invalid new wire cannot fall back
to the historical reader. Output-limit diagnostics are never `Exited(143)`.

Actual Goal output-limit persists `incomplete` and an explicit Decision.
RepositorySync retains incomplete and Wait. TerminationUnconfirmed stays
unconfirmed; neither supplies complete successful validation. The distinct
[validation repair adoption](goal-phase-validation-repair-adoption.md) route
appends one corrective Step after the complete original accepted Plan.
`WorkflowSbtCaptureSpec` authors the actual40MiB/2162-history encoder capacity
control under the unchanged64MiB maximum; it does not claim an execution pass.

`NativeTestOnlyValidationReceiptSpec` covers large actual-shaped captures,
including multibyte and near-two-MiB stdout, large stderr, positive/nonzero facts,
codec roundtrips and malformed/incomplete capture controls. Shaped facts do not
prove external execution. The explicitly selected, discovery-excluded
`NativeGoalLargeValidationCliSpec` instead prepares 80000 finite ASCII diagnostic
bytes before the existing ProductCheck assertion in a fresh isolated fixture.
Ordinary Advance must retain its real failed Test as public RepairStep and a new
command must reopen the identical receipt without another SBT PID marker. When
`smworkflow.spec.installedCommand` is selected, both validation and reopening use
that installed executable with the isolated host; setup remains ordinary fixture
Start/Advance/semantic Submit. The scenario supplies no review or closure.

An old intent whose actual capture was not retained remains UNKNOWN. Supporting
test streams cannot reconstruct its process capture, so this boundary correction
does not establish which predicate rejected an earlier incident. Existing
describe/recover operations and independent Human direction remain required for
that unknown result; no automatic replay, backfill or historical promotion is
authorized.

The public runtime V2 host JSON selects typed SBT-only declarations for isolated
cases. V3 composes typed Git and SBT declarations for the owning workflows.
Both fix the component owner, workspace roots, same-owner Manage access,
independent capability grants, a real absolute normal `sbtExecutable`, finite
limits and environment. CNCF owns binding, command rendering and terminal
interpretation. The exact vector after the executable is
`--batch -Dsbt.server.autostart=false -Dsbt.supershell=false -Dsbt.color=false test`.
SBT owns its native locks and legitimate tool/JVM children.

## Process completion by execution ID — cutover contract

The shared SBT completion path is used by ordinary GoalPhase checks,
RepositorySync merge, integration and Purpose checks, and validation in
Standalone Fix and DelegateTask. Selecting a check still uses the owning
workflow's plan, candidate and host admission. A fixed TestOnly selector,
an estimated TestOnly body after TestCompile, and each compiled-discovery
build or selected batch have their own execution intent when they use this
path. Independent typed native-tool validation retains its existing contract.
Dependency checks, source-consumption checks and the existing specialized
review follow-up/reselection contracts use their current evidence owners.
RepositorySync's special Purpose TestOnly extension and FixCheck retain the
evidence required by their current continuation contracts.

For each new execution, the workflow generates one CNCF `ProcessExecutionId`
using the runtime's ID generation context. It saves the ID and selected check
in the native intent before invoking the typed runtime. On restart it uses the
same ID. The Session owns the decision to issue or retry an attempt.

CNCF has one writer per execution and stores its completion at
`<completion-root>/<owner-id>/<execution-id>/`. These components are the
authenticated owner's stable, filesystem-safe ID and the execution ID's
canonical value. CNCF closes the single managed `stdout` and `stderr` files
before writing `terminal.json`. The terminal record retains actual termination,
stream lengths and completeness, and the operation's typed evidence. GoalPhase
supplies a typed caller context containing its Session, Step when applicable,
source revision, candidate, check and attempt. CNCF persists it through the
caller's codec and treats its business meaning as opaque.

On resume, the typed SBT lookup returns process completion and SBT facts.
GoalPhase matches the original execution ID, typed context, actual candidate
and logical SBT target and operation before adopting the result once. Current
executable, environment and absolute path spelling do not reconstruct or
change that binding. Earlier stored UUID intents and terminal records are
read through the same typed lookup using the historical boundary codec.
A previously launched or uncertain attempt remains recoverable by its
original ID. A recorded pre-launch rejection retains its cause and may
authorize a new attempt with a fresh typed ID under the existing Session
policy. An unresolved legacy UUID conveys no permission to launch.

Workflow receipts and issued work keep typed facts and references. Captured
output stays in CNCF's managed files. A successful estimated TestCompile
retains its execution reference and elapsed time so the body can use the
original preparation without replay. A compiled discovery result retains
its typed build information. Repair and review can address the original
stream by execution ID. Each grouped check reports its build and batch
execution IDs. For a grouped check with several captures, a range read must
select one of those IDs within the exact issued check and receipt. Bounded
failure summaries contain observed line ranges and excerpts. Existing ADMISSION reporter interpretation and compiler
tool binding may read the original bytes on demand without storing a second
process capture in the workflow history. Generic reads use the original ID
under the same owner and check storage consistency and the requested range. Reading
another range does not repeat SBT result admission. Missing, unfinished,
incomplete, inconsistent or unreadable records retain their own disposition
and do not supply either a passing result or authority to relaunch.

Acceptance and independent review cover the literal owner and execution
directories, three managed files, typed context round trip and owner
separation. Exercise one normal typed launch, loss of acknowledgement after
the terminal record is written, and ordinary continuation that adopts one
result with zero additional launches. Check old UUID lookup, candidate or
check mismatch, absent terminal data, missing or short output, unreadable or
inconsistent completion, and bounded output reads. Mandatory digest scans, content or block hashes,
file identity and timestamp comparisons, reservations, locks, concurrent
writer guarantees, read-side fsync and forced directory sync are outside
this contract. Review evaluates actual adherence to the single-writer
Session flow. If a real caller can start two writers for one execution,
report the caller and sequence for correction in the Session owner.
Ordinary build locks and other storage contracts keep their own semantics.

## Host-selected shared SBT wrapper

A CNCF runtime that supports process plan v11 lets the operator set
`serialWrapper` on each applicable `sbtPrograms` entry. Set it to the
absolute path of `run-native-sbt-serial.sh` and keep `sbtExecutable` pointing
to the approved SBT launcher. The native entry prepares the invocation's
permission metadata and invokes the shared `run-sbt-serial.sh`, which
consumes the metadata before acquiring the same host lock used by
standalone SBT. When upgrading a v8 plan, keep the
existing declarations and supply the v11 `flutterPrograms` and
`scalaToolPrograms` arrays, using empty arrays when those tools are absent.
The same Scala tool and Flutter declarations are available on subsequent
GoalPhase Steps.

Each matching typed validation operation uses the host declaration across
Steps and Sessions. CNCF issues and observes each invocation. The shared
wrapper serializes participating invocations for one OS user across
checkouts while SBT keeps its native locks. A confirmed nonstart, a completed
nonzero exit, and an unconfirmed termination retain their respective
outcomes in the ordinary GoalPhase validation path. Existing plans without
a selected wrapper retain their configured CNCF launch behavior.

Development validation follows AGENTS: the registered `cncf_command_runner`
uses the stable `run-sbt-serial.sh` entry. Independent top-level SBT launches
on this workstation follow the shared serialization policy.
The label adapter applies the same preparation to ordinary `testOnly` and its
`runtimeTestOnly` alias when selected operations require runtime artifacts.
Ordinary `test` selects FULL through the
[sm-workflow selection contract](label-driven-test-selection.md).
Compilation alone performs no runtime preparation.
Existing shared-fixture fork=false and parallelExecution=false settings remain.

`TypedSbtHostPlanFixture` constructs public host JSON and the selected build
without executing a tool. Its reusable `normalExecutable` resolves only
`smworkflow.spec.sbt` to an absolute regular executable realpath, with no guessed
fallback. The three isolated SBT cases use SBT-only V2 and ordinal 1.
The common Repository/Goal/Repair fixture now constructs a clean Git plan
directly with `TypedGitHostPlanFixture.plan`, the actual test-owned repository
and bare upstream, exact conflict paths, selected Goal paths and Step messages,
then composes public V3 SBT declarations for the distinct required ordinals.
Combined `programs` is empty; typed File use shares the existing Git Manage
workspace. Ordinary runtime bootstrap decodes these public plans.
The SBT environment retains JAVA_HOME, HOME and PATH with JDK bin. The execution
limit defaults to 180000 ms; the closed repair timeout example selects 90000 ms.
Other limits remain 10000 ms launch, 1000 ms termination grace, 131072 stdout
bytes and 16384 stderr bytes. The existing SBT suite retains its independently
selected success/failure inputs and clean typed composition.

The SBT 1.9.7 / Scala 2.12.18 selected build compiles and executes `ProductCheck`
against `value.txt`. This deliberate test-owned product main prints its actual
native checkout cwd, fails on an incorrect value and records its external PID
in `sbt-executions.txt`. It is product-test input, never a product executor.
Common setup prepares the five fixed build paths only when `build.sbt` is
absent, before the original first setup/commit. Those paths are staged with
literal pathspecs immediately before that existing commit, so initial push and
clone retain the real build without adding a commit or changing setup indices.
Plan construction and fresh-runtime reopen never rewrite build inputs.

Repair setup specializes that tracked ProductCheck before the initial commit.
The actual resolved shared line passes the original check. The actual repaired
shared line selects only the closed connected/failed/indeterminate/intent-only
mode: connected passes; failed raises a real assertion and exits 1; indeterminate
sleeps 180000 ms under the 90000 ms managed lifecycle limit and yields an
indeterminate receipt with no exit code; intent-only prints and flushes an actual
NUL before returning normally, so the check exits 0 and passes. Each negative branch creates its actual PID
marker exclusively. Later Advance must Wait without changing either PID marker.
No check receipt, native intent or output is supplied by the fixture.

The executable obligations are:

- Isolated success/failure first commit selected intent in a managed Operation,
  then execute typed Test once from a fresh call and save the typed outcome,
  actual receipt, original capture bytes/counts/truncation, termination, elapsed
  time and safe identity. A fresh runtime rereads identical evidence and the
  one-entry PID marker. A saved intent without a result stays uncertain without
  launching a process.
- Repository success and failure now execute through public Start/Advance with
  required product validation. Success reaches Terminal/Completed; an actual
  nonzero product test remains Wait/Active. After the original runtime closes,
  fresh Advance must retain the selected receipt, native revision/history and
  exactly one PID entry, including the failed receipt without retry.
- Both one-Step Goal episodes perform the actual implementation edit, StepCheck,
  separately evidenced review and Step commit, PhaseCheck, Phase review and
  separately authorized installed RepositoryCheck. One episode completes
  normally; the other loses the first `goal-repository-completed`
  acknowledgement after the actual native completion append. That public call
  must report failure while the owning Goal is already Completed. A normal
  public retry in the same runtime must return its actual typed Terminal.
  Both episodes repeat public Goal Advance at least twice in that runtime.
  Repeated and fresh Goal and child
  Repository Advances must retain whole-Phase completion, child convergence and
  receipt, native revisions/histories and exactly three distinct PID entries,
  with no fourth launch or second completion acknowledgement. The retained
  original Step commit and current repository tips must agree throughout.
  Native business fields are compared across runtimes
  without requiring DefinitionBinding object identity. Closed cores and
  overlapping mutable Setup callbacks are never reused.

All seven cases passed actual188B: three isolated, two whole-Repository and two
whole-Goal cases. Each Goal retained exactly three distinct external ProductCheck
PID entries after same-runtime and fresh-runtime result reads, including the
lost post-append acknowledgement case.
Fixture review/Human/effect evidence does not establish genuine installed
operator acceptance. The common fixture's generic Java validation definitions
and repair JVM probe are removed. Actual193 qualified its original
Repository/Goal/Repair scenarios across all 18 concrete shared-fixture consumers:
9 direct, 8 via `NativeHostPreparationManagedFixture` and 1 via
`NativeHostPreparationOperationFixture`. This includes transitive preparation
and Git-only consumers, alongside SBT consumers. With the generated ABI,
completion and retention guards, all 21 selected suites passed 139 checks.
That bounded result does not establish original installed-task acceptance.
The two File Conflict/ConflictLiteral negatives explicitly select Git-only
plans on initial boot and physical reopen. Their required SBT policy remains
required: missing permission retains denial/Wait and no SBT PID marker.
The five TypedGit-only cases likewise execute no unsolicited SBT despite the
tracked build precondition. These intentional negatives grant no broader
product-test or whole-workflow acceptance.

The selected installed host `phase6-command-main-2` now replaces its residual
generic launch definitions with public strict V3 typed Git declarations. Its
`sbtPrograms` is empty: the old Git diff document check is not an SBT product
test. Required Step/Phase/Repository validation policy remains required. The
parent must select a truthful normal SBT build/test target before actual workflow
progression; this configuration supports passive preparation only and supplies
no actual SBT result or installed acceptance.

All nine original product main routes are absent from source and the actual
packaged JAR. Original full workflow/installed acceptance, Step review, the
sole full Phase review and local release remain required. Aggregate full-suite
validation remains owned by Phase 6.3. Historical actual1100/1101 belong to the
[Phase 2 record](../phase/phase-2-executable-specification-checklist.md), not to
current typed-SBT acceptance. See the
[runtime contract](sbt-validation-runtime.md).


## Explicit typed validation consumer (focused qualification accepted)

The S6-01D6T2 consumer change introduced the closed trusted Check kinds `test`
and `test-only`; P61-COMMAND-A adds `compile` to the existing logical
`sm-workflow-repository-validation-N`
binding. The existing ordinal and owning UoW still select the host program.
`compile` dispatches `sbt_compile`; `test` dispatches `sbt_test`; `test-only`
dispatches `sbt_test_only`. All three compose and return through the actual
owning UoW. CNCF owns
fixed TestOnly classes from the trusted host declaration, command construction,
permission, execution and selection verification. Application calls carry no
class names, suite expressions, configuration or arbitrary tasks.

A product Receipt can now contain `sbt` facts with `kind`, `outcome`, `selection`
and `reason`. Outcomes are `succeeded`, `failed`, `incomplete` and
`unverified-tests`. Successful TestOnly facts retain the actual bounded exact
`testClasses`, `completedSuites` equal to their count, and positive `testsRun`.
Raw exit zero with absent selection or any CNCF selection refusal is retained
as `unverified-tests`, with its actual refusal reason and unchanged raw capture.
It cannot open Review or satisfy completion. No application stdout parser or
claimed success supplies these facts.

Compile receipts require an actual `SbtExecutionResult` whose operation is
Compile. Test and TestOnly likewise require their exact operation; no selected
kind can accept another operation's result or receipt. Compile success requires
the actual zero exit and succeeded outcome, with no test count, selection or
reason. Nonzero and incomplete Compile results retain their negative outcome,
raw stdout/stderr and exit semantics. Compile never accepts TestOnly selection
metadata or persisted `unverified-tests`, selection or reason facts.

Current-schema records explicitly read absent Check `kind` as Test and absent
Receipt `sbt` as no typed facts. Test encoding preserves the historical absent
kind shape; absent `sbt` remains omitted. Present null, mistyped or unknown kind,
and present null or malformed `sbt`, fail decoding. These rules apply through
Goal validation, Repository validation state and native progress, Goal review
work, Repository review Request and the existing host definition. Unsupported
older schema versions remain unsupported. Existing saved records are not
rewritten, migrated or promoted from Test to Compile or TestOnly.

Both native workflows compare the selected identity and kind against actual
receipts; retained selection also resolves the original ordinal in the current
policy. A legacy receipt without typed facts can satisfy only Test. Exact
positive TestOnly facts are required even at raw zero; selected Compile requires
matching actual Compile facts. Retained results and
unknown intents are read without replay. Review Context and Request retain
complete typed receipts; evidence targets project typed operation, outcome,
classes and counts without copying raw logs or policy bodies. All-None review
targets retain their historical shape.

Parent accepted P61-COMMAND A-2: 2 selected suites and 17 passing tests, with
SBT/wrapper exit 0 and the shared serial lock released. This qualifies the
focused consumer/codec behavior. Parent also accepted A2-RUNTIME-1: 1 suite and
2 actual normal generator/compiler scenarios, with SBT/wrapper exit 0 and the
shared lock released, as scoped below. The seven actual normal Test episodes
qualified by actual188 and the 18 shared-fixture consumers qualified by
actual193 retain their original scope. Actual200 qualified the CNCF TestOnly
producer (nine selected suites, 111 passing checks); it does not establish this
consumer or an installed TestOnly workflow. The selected installed host still
has no truthful SBT declarations. A later trusted host binding must select the
genuine current `NativeHostPreparationOperationSpec` and
`NativeHostRepositoryStartInputSpec`, then return actual nonzero selected-suite
facts to the same ordinary installed workflow. That configuration and native
progression are not performed here. Original installed workflow, security/CBD,
independent review, Step/Phase and release obligations remain open.

## Normal Compile and configured source generation (runtime qualification accepted)

P61-COMMAND-A2 adds two isolated normal Compile scenarios to
`ThreeWorkflowSbtOperationSpec`. The public host fixture accepts a final typed
Compile or Test operation parameter, preserving Test as its default and the
existing Test declarations. Only the two new scenarios select Compile through
SBT-only V2 authority. Each first persists its Compile intent in a completed
managed Setup Operation, then a fresh owning call reads that intent and invokes
`repositoryValidationC(core, 1, Kind.Compile)`, converts the actual result with
`sbtReceiptC` and persists the existing complete result evidence.

The isolated SBT 1.9.7 / Scala 2.12.18 build configures ordinary
`Compile / sourceGenerators` and selects `target/selected-generated` as
`Compile / sourceManaged`. SBT writes `CompileGenerated.scala`, emits
`COMPILE_GENERATOR_ENTERED` with the actual repository cwd and appends its
external PID to `compile-generations.txt`. A source without a main references
the generated value. The success input generates `val value: Int = 42`; the
failure input assigns a String to Int, requiring a real compiler type error.

The authored cases require actual typed success or failure, exit/termination,
bounded untruncated captures and byte counts, selected generated content and
exactly one external generator PID. Success requires the generated and consumer
classes and passes only the Compile product gate. Failure requires a nonzero
compiler exit, the type mismatch diagnostic, no consumer class and a closed
product gate. Both receipts retain Compile facts without selection or reason.
Fresh-runtime reads must preserve the exact durable intent and result without
adding a generator PID entry.

Parent accepted A2-RUNTIME-1: both actual generator/compiler success and failure
scenarios passed in 1 suite with 2 tests. SBT/wrapper exit 0 and the shared serial
lock was released. This proves only normal owning-UoW Compile, configured source
generation, actual compiler success/failure and retained fresh-runtime reads.
The preceding Test qualification and A-2 focused consumer/codec result retain
their own scope. Existing normal ProductCheck supplies representative terminating
application acceptance through the same owning typed SBT path; it starts no
service, so service-specific readiness/cleanup is not applicable. This does not
establish full external-tool coverage or installed-host acceptance. The actual
B4 failure-to-AI repair connection is qualified below; independent COMMAND Step
review/local acceptance commit and the other Phase obligations remain open.

## P61-COMMAND-B selected failed-check repair (pure, managed runtime and B3/B4 CLI qualification)

New Step validation can select `repair-required` only for an actual-shaped
nonempty ordered typed receipt prefix with positive product-successful
predecessors and final matching `failed` facts, `exited` termination and nonzero
exit. Compile, Test and TestOnly use the same classification. Unknown intent,
legacy facts, missing/partial positive results, timeout, incomplete or unverified
tests, crossed identities/kinds/order, exhausted allowance and whole-Phase scope
never create an automatic repair. Historical saved `failed` outcomes retain
Decision without migration or replay.

The owning validation transition persists Repair and is also used for retained
admission and history reconstruction. Issued RepairStep carries separate
`checkFailure` business context with the actual failed candidate, selected
checks, raw typed receipts, changed paths and diff. It replaces no independent
review context: exactly one valid source is required. Semantic completion still
requires the selected acceptance report and returns to fresh runtime inspection,
checks and independent review. Submit supplies no receipts or commands.

Parent accepted B focused pure qualification: 2 suites and 47 passing tests,
including generated public DTO compilation. These scenarios use pure
actual-shaped facts and codecs; this result establishes neither actual external
execution nor provider proof.

P61-COMMAND-B2 adds one managed public-operation connection obligation in
`ThreeWorkflowSbtOperationSpec`: `repair a real failed SBT check through assigned
semantic work and fresh runtime validation`. Four separate runtimes issue
ImplementStep, submit incorrect semantic input and execute a real failed Test,
reopen the identical RepairStep and correct the assigned input before a fresh
runtime-owned Test, then reopen the identical pending independent ReviewStep.
The scenario requires actual failed and successful typed Test receipts, native
checkout output, two distinct external PID entries, retained original failure
diagnostics and no extra launch on Submit or pending-work reopen. It preserves
the original base, selected plan and consumed repair generation and leaves the
native Goal active at `phase.Review`.

The deterministic semantic fixture supplies only assigned source corrections
and participant result evidence. It supplies no native receipts, independent
review, effect authority or provider invocation. Parent accepted actual B2
managed public-operation validation: 1 selected suite and 1 passing test, with
SBT/wrapper exit 0 and the shared development lock released. This qualifies the
connected actual failure, assigned semantic-fixture correction, fresh validation
and retained pending review through ordinary public Operations.

P61-COMMAND-B3 authors the separate normal CLI connection in
`NativeGoalCheckRepairCliSpec`: `carry actual failed checks through ordinary CLI
repair and fresh validation`. An opt-in host fixture prepares the ordinary
selected SBT build before its initial repository commit, selects only value.txt
for workflow staging and combines finite typed Git observations with typed Test.
Separate standard CncfMain Start, Advance and semantic Submit commands retain the
actual canonical task and issued public work context. The selected incorrect
input must produce a real failed Test and RepairStep; only the assigned fixture
correction changes it to the expected newline. Explicit Advance must then run a
fresh successful Test and issue independent ReviewStep. Pending Repair and Review
rereads must retain their actual public context without another SBT launch, and
the two checks must have distinct external PID markers. Public CLI assertions
use the actual issued context and route; B2 retains the internal generation proof.

Parent accepted actual B3 ordinary CLI validation: 2 selected suites and 3 passing
tests, covering `NativeGoalCheckRepairCliSpec` and `NativeHostExecutionCliSpec`,
with SBT/wrapper exit 0 and the shared serial lock released. The repair scenario
stops at pending independent Review and supplies no review, commit or closure.
Its source correction is initial semantic fixture data; this qualification does
not establish genuine external provider repair.

P61-COMMAND-B4 authors two separately selected cases in
`NativeGoalProviderRepairCliSpec`: `prepare actual provider repair` and
`consume actual provider repair`. The suite is admitted only by explicit
testOnly selection and remains excluded from default discovery. Preparation
requires explicit `smworkflow.spec.providerOrigin` and the normal selected SBT
executable. Initial Start/Implement has a selected classification and no mapped
disposition. Its deliberately incorrect value and initial semantic Submit are
explicit fixture inputs, without execution evidence. Only after that Submit does
the host install the requested `p61-provider-sol-medium` OpenAI/gpt-6.1-sol profile
with `reasoning-effort=medium`, the parent high profile and isolated context.
CodingProgrammingStandard and ReviewStandard select medium without fallbacks.
These are requested configurations, not observations of provider execution.

Explicit Advance must execute actual failing Test and retain the typed nonzero
receipt, checkout diagnostics and candidate in RepairStep. A repeated Advance
must retain identical work/context with one external SBT PID. Ordinary
prepareExecution consumes the original mapping and origin and returns the actual
medium selection and opaque execution session, without completion evidence.
Preparation saves `provider-issued.json`, `provider-prepared.json` and the raw
`provider-session.json`, plus original `provider-mapping.json`,
`provider-origin.json` and passive `provider-input.json` business inputs in the
owned root. After all assertions it prints the exact anchored
`P61_PROVIDER_REPAIR_ROOT=<actual root>` and stops while the value remains
incorrect and genuine Repair is pending. The passive input grants no authority.

The parent must dispatch genuine external semantic work under that selected
profile with the original Request and actual failure context. The provider owns
only `repository/value.txt` and `provider-result.json`, may inspect assigned
source/diagnostics, and runs no SBT, Git, launcher or process commands. The result
file is a closed object with `result` and `reference`, using the public
GoalPhaseWorkResult and WorkflowArtifactReference shapes. Its reference identity
is the actual provider child context and revision is `1`. Only after actual
native provider completion does the parent write `provider-observation.json`
using the public harness attempt shape: actual selection, COMPLETED status,
Completed reason, actual executor context/profile, detail and observed resources.
Unknown resource fields are omitted. Observation coherence authenticates no
provider provenance; actual dispatch and honest observations remain parent-owned.

Consumption requires explicit `smworkflow.spec.providerRoot` and reopens only
that normalized existing direct child of `target/sm-workflow/work/native-cli`.
It reads the public host definition, Plan and existing provider task route;
it rewrites no host, Plan, build, Git or Workflow state. Its ordinary command
logs start at unused index 1000, preserving earlier outputs. Repeated Advance
must still equal the saved actual Repair despite the provider-corrected value.
Ordinary recordExecution consumes the original opaque session, actual observation
and semantic reference, returning completion evidence without another SBT.
Named Submit then supplies the actual provider semantic result/reference and that
returned evidence. Only an explicit subsequent Advance runs fresh Test and
issues pending independent Review with a positive typed receipt, fresh candidate,
retained base/plan/completed context and exactly two distinct external SBT PIDs.
A repeated Review Advance must retain that work and context without a third check.

Parent qualified actual B4 preparation plus the existing accumulator: 3 suites
and 4 tests. A genuine selected medium semantic provider then completed the
assigned repair, and the actual normal consumer passed 1 suite/1 test. Runtime
owned the failed Test, fresh Test and transition to pending independent Review;
the semantic worker ran no SBT, Git or process commands. Requested configuration
and parent-observed actual completion are distinct evidence, without runtime/model
attestation. This supplies no independent review acceptance, Step/Phase commit or
closure. COMMAND is connected and focused validated, pending its existing
protected independent Step review/local acceptance commit. P6-EX02, installed-task
acceptance, security/CBD, the sole full Phase review and local release remain
open; aggregate full-suite validation remains Phase 6.3. No raw logs or private
evidence package are added to Git.

## Default target application profile — 2026-11-02

[Development-mode validation](development-mode-validation.md) makes dev the
routine target profile through the existing project/typed execution binding.
Preserve explicit scenario profiles and record actual child mode; SBT Test scope
and workflow-host mode do not imply the child's mode. Select affected security/
deployment scenarios instead of multiplying all suites by four. Required live
demo/production acceptance retains its own configuration and evidence.
Integration remains planned in the [workstream](../phase/development-mode-validation-plan.md).
VM-06 additionally selects focused cases for CNCF mode-dependent behavior,
including test-only external integrations. Use the same managed execution and
metadata/reference selection, with actual mode/adapter attribution; no third
full-suite run or new caller-supplied command/configuration parameters.

## Confirmed terminated bounded validation continuation (November 6, 2026)

The shared bounded Task/Fix owner may continue a retained validation Wait on a
**later ordinary Advance** only when its last selected receipt contains a valid
original typed process capture and Incomplete SBT facts. CNCF's explicit
OutputLimitExceeded, TimedOut, Cancelled and ArtifactLimitExceeded terminations
are terminal observations; TerminationUnconfirmed is not. Missing captures,
legacy strings alone, unverified tests, nonstart, launch failure and unresolved
ValidationIntent remain outside this continuation. A nonzero product exit still
uses ordinary bounded Repair. AdmissionBlocked keeps its distinct confirmed
nonexecution continuation.

The same invocation that first observes Incomplete stops at Wait. On a later
Advance, existing root/branch/base/index/candidate/ownership freshness must pass
before saving Validate and a fresh typed execution intent. Failure to establish
freshness leaves Wait unchanged. Only the affected receipt leaves the active
check prefix; the original complete capture remains in the immutable managed
checkpoint/history. Prior successful checks, evidence references, semantic and
review attribution, worker exclusions, source, candidate, counters and repair
observations are retained. A repeated Advance encountering the new unresolved
intent cannot launch again. No new RPC, accepted Submit replay, Task restart,
private store repair, retry counter or additional approval mechanism is involved.

Operators correct the owning host's execution settings before continuing (for
example CNCF's stdout/stderr capture limits after OutputLimitExceeded). Settings
changes are not successful test evidence. A new result is required; another
incomplete result remains a new retained Wait. This is not an automatic retry
loop or permission to rerun an unknown/live process.

Source executable coverage: TerminatedValidationContinuationSpec,
StandaloneFixWorkflowSpec, GoalTaskWorkflowSpec and BoundedWorkNativeOutcomeSpec.
Fixture captures qualify behavior only; installed consumer acceptance and normal
validation/review/publication remain separate pending gates.
