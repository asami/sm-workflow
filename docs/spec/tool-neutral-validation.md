# Tool-neutral workflow validation contract

## Scope and authority

A Workflow owns Check selection, acceptance, progression and repair. A registered
execution binding owns invocation through its tool-specific CNCF operation. The
common types describe requests and observations; constructing one does not execute
anything or authorize a command. They do not replace SBT receipts or change a
retained Session. Flutter analyze, test and build use the qualified CNCF Phase
117 producer contract through registered bindings. Phase 18 W5 has observed a
managed Flutter fixture; separately installed consumer usage remains unqualified.

## Request and declaration

A request binds the Check identity, purpose (Compile, Analyze, Test, Build or
FixCheck), selection (All, Selected or NotApplicable), registered binding,
workspace, optional project environment and profile, optional target, and explicit
success policy. Selection contains requested target identifiers, not a claim that
they ran. Tools need not support every purpose. The producer-specific request
retains additional inputs such as SDK, build mode or SBT lint input.

A project declaration specifies Check, applicable input patterns, registered
binding, workspace, project environment, targets and success policy. Explicit
project configuration takes precedence over defaults. Applicability suggests
checks; filename matching alone does not establish behavioral coverage. Logical
Python defaults are `python -m unittest discover` in the declared environment and
working directory; pytest is an explicit `python -m pytest` choice. Project
configuration may override discovery and selection. Resolution is through a
registered owner, without installation or fallback to another interpreter. This
The host binding fixes the executable and argument vector; the interpreter path
selects the Python environment. No interpreter or framework is installed or
substituted. A declared logical Python environment is accepted only when the
host-owned fixed program explicitly sets `SM_WORKFLOW_PYTHON_ENVIRONMENT` to
that label and `VIRTUAL_ENV` to an absolute normalized host path, and its
absolute interpreter is that environment's `bin/python*`. The environment may
be outside the checkout. At live host preflight the executable and environment
are resolved to real paths: the configured executable must already equal its
real path inside that environment's real `bin` directory. A copied interpreter
at a canonical path is supported; a symlinked interpreter is refused. Historical
receipt decoding does not inspect live paths.
The host still owns the binding, workspace and process grants; the label does
not discover or select an executable. Supported unittest discovery overrides are fixed `discover` options
`-s`, `-p` and `-t`, each at most once. A selected unittest check uses
`python -m unittest -v` followed by exact fully qualified test-method names.
A selected unittest check uses success policy `unittest-selected-v1`; a selected
pytest check uses `pytest-selected-v1` and `python -m pytest -v` followed by exact
node IDs ending in a test function or method. A parameter ID may contain ASCII
letters, digits, underscore, dot, plus or hyphen. Class-only, directory-only,
wildcard and other selection expressions do not establish per-case coverage.
The explicit selected names must equal the fixed host arguments in order.
Complete verbose runner output must report each selected case as passed exactly
once and agree with the terminal count. Missing rows, unexpected cases, skipped
cases, partial capture and mismatched arguments remain unverified or incomplete.
The ordinary runner summary reports an executed count, not a discovery count;
the latter remains unknown. Real interpreter and project qualification is still
required in the owning workflow.

A `pyproject.toml` file identifies a Python project. It does not establish which
tests a command discovers. Tests kept beside skills or scripts need a declared
check whose inputs name those directories and whose fixed arguments select
their tests. RepositorySync reports a missing, ambiguous or mismatched binding
only when a changed input needs that check. Correct the host binding and resume
the same Session. When a review finds uncovered inputs after other checks have
succeeded, use [an added registered check](repository-sync-validation-continuation.md#added-registered-checks).

The versioned `pytest-complete-v2` and `pytest-selected-v1` policies classify an
exact Python `No module named pytest` startup diagnostic as an unavailable
prerequisite rather than a test failure. Other nonzero results remain failures.
An admission-rejected native invocation is retained as a known rejection and
does not acquire a synthetic process receipt. Neither case installs pytest or
selects another interpreter. The older `pytest-complete` policy retains its
historical result interpretation.

## Attempts and evidence

An attempt retains the request and separately records process state and verdict.
NotStarted, LaunchFailed, Exited, TimedOut, Cancelled, Unconfirmed, OutputLimitExceeded and ArtifactLimitExceeded are process
observations; Exited carries the actual exit code. Passed, Failed, NotExecuted,
Incomplete, Unverified and Empty are distinct verdicts. An unconfirmed process is
not proven terminated; a zero exit is not by itself a test-selection, coverage or
artifact proof. Empty is not Passed. Consumers must apply the declared policy and
check the evidence before accepting a result; the value types do not themselves
perform admission or enforce cross-field consistency.

Evidence retains diagnostic, artifact and log references, optional discovered,
executed and skipped counts, optional selection verification, tool identity and
native tool facts. Unknown is absent, not zero. Raw tool captures and association
to the exact candidate, Check and execution must remain in their owning receipts;
references must resolve to those retained records. The native process capture remains
authoritative for details such as the output-limit stream. A zero/all-skipped run,
unverified selection, missing required artifact or incomplete capture cannot become
an automatic pass; an explicit project policy must govern any empty-test case.
Tool-specific diagnostics, identities, selected cases and result fields must not be
lost by projection. Attempt JSON roundtrips without supplying missing observations.

## Existing SBT projection

| Existing operation | Common purpose | Requested selection | Retained native interpretation |
| --- | --- | --- | --- |
| Compile | Compile | NotApplicable | Compile facts and capture |
| TestCompile | Compile | NotApplicable | Discovery and metadata remain SBT-specific |
| Test / Full | Test | All | Full test; historically absent scope means Full |
| Test / Admission | Test | Selected | Native case inventory and reporter verification |
| TestOnly | Test | Selected | Requested suites or scenarios; native selected-suite/mode checks remain in force |
| FixCheck | FixCheck | NotApplicable | Lint input and failure/resumption remain SBT-specific |

SBT Succeeded, Failed, NotExecuted, Incomplete, Unverified and AdmissionEmpty map
respectively to Passed, Failed, NotExecuted, Incomplete, Unverified and Empty.
The entire native `Facts` JSON is retained alongside any common coverage. The
existing legacy receipt encoding is unchanged; its absent kind and scope keep the
existing Test and Full meanings. A historical receipt must not be silently rewritten
or filled with counts it did not record. An SBT selection's observed testsRun can
be projected as executed; discovered and skipped remain unknown when not recorded.
AdmissionEmpty is a separately verified native disposition, not ordinary success.
Existing Workflow consumers may have distinct policies for it; this projection does
not change their behavior. Existing successful Full checks retain their historical
interpretation; future stricter coverage policy must not rewrite old outcomes.
TestOnly verified selection, scenario and provider mode, complete captures and
FixCheck failure/continuation remain subject to the existing native checks.

The initial vocabulary and projection Step did not wire GoalPhase, RepositorySync,
StandaloneFix, Flutter or Python execution into the new contract. Later Steps own
those integrations and their separate continuation qualifications.

## Candidate workspace binding

For a declared fixed native check in a RepositorySync Purpose candidate, the
host must provide exactly one source binding and one candidate-alias binding
whose fields other than target are identical, with the candidate capability
granted to the owning component. Ambiguous or changed bindings are rejected.
The selected request records the candidate workspace and its fixed binding.
Its typed observation and verdict are retained with the check receipt. A
resultless execution intent is not replayed; the SBT-specific Test interruption
recovery does not establish termination of a native validation process. A returned
command error, typed `Uncertain` or admission rejection is retained against the
original intent and exits that invocation. A later ordinary invocation may make
a fresh attempt of the same check after its current binding and candidate are
checked. An attributable pytest-module prerequisite failure follows that same
path while retaining the actual process observation as error evidence. Ambiguous
diagnostics and observed unconfirmed termination do not authorize this retry.
# Flutter declarations

The opt-in consumer qualification in `WorkflowFlutterValidationSpec` uses
`SM_WORKFLOW_P18_FLUTTER_SDK` for the absolute Flutter executable and
`SM_WORKFLOW_P18_FLUTTER_FIXTURE` for the prepared offline application. Both
must be supplied together. Set `SM_WORKFLOW_P18_CNCF_SHA256` to the lowercase
SHA-256 of the admitted CNCF runtime JAR as well; before starting the live
fixture, it verifies the CodeSource of `FlutterExecutionResult` against
that digest and fails if the JAR is absent or differs. The producer's published
evidence does not itself establish consumer validation. The fixture uses a private
managed GoalPhase repository and Session, a fixed v9 Flutter host binding, and the
selected `test/widget_test.dart` and Web/Release target. In the observed W5 run,
Flutter 3.47.5 / Dart 3.13.4 used seven pinned offline inputs. A failed analysis
of invalid Dart was retained, followed by bounded repair, successful analyze,
two named selected widget tests and a Web/Release build with attributed file
sizes and hashes. Independent fixture review and the isolated Step commit
`a7f0af6a854b5f69fd1f7072added2b0298c1bd2` preceded reopening; the earlier
failure, successful payloads, commit and progression remained identical after
reopening. The fixture commit changed only `lib/main.dart`.

The tested sm-workflow candidate was commit
`b8dcb48f33a8201729606a2249cce98e38e3872b`, tree
`ee5fb671a32441289656a310024e313a610fa28b`; receipt
`89e4bda039abf49c3e4246388219974a:ordered-validation:2011:validation`
records Compile success, ADMISSION 103/103 and TestOnly 3/3, including one live
managed fixture case. The later documentation correction is not part of that
tested tree. The loaded CNCF artifact from `1ffe5054` had SHA-256
`8e5ba741420b218620637636775a3464d9e23a324921b298b31009f358aea623`.
This is managed-fixture qualification, not proof of a separately installed
consumer CAR or production deployment. Other SDK versions and platforms, and
old-Session migration beyond the observed reopening, remain unqualified.
Phase FULL, integrated review and terminal acceptance remain pending. Running
the ordinary offline suite without the fixture inputs does not qualify the SDK.

Declare each Flutter check in `project.yaml` under `validation.checks`, using
`purpose: Analyze`, `Test`, or `Build`; `profile` selects a host-admitted
Flutter profile, and `binding` identifies its fixed program. Set `selection` to
`NotApplicable` for analyze and build. For tests use `All` with no targets,
or `Selected` with the explicit workspace-relative test files in `targets`.
Build currently accepts `target: web/release`. Use
`successPolicy: flutter-verified` and list the inputs whose changes require
the check in `applicableInputs`.

The v9 runtime host must independently declare a matching `flutterPrograms`
entry for workspace, profile, operation and binding identity, together with
the executable, bounded environment and limits. The component must have the
workspace Manage grant and program capability. Project declarations do not
grant access or select an arbitrary command. The producer's decoded diagnostic,
test and build observations accompany the original process capture. Missing,
unverified, incomplete, empty or mismatched evidence cannot establish success.
