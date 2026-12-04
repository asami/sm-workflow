# Tool-neutral workflow validation contract

## Scope and authority

A Workflow owns Check selection, acceptance, progression and repair. A registered
execution binding owns invocation through its tool-specific CNCF operation. The
common types describe requests and observations; constructing one does not execute
anything or authorize a command. They do not replace SBT receipts or change a
retained Session. Flutter operations and their concrete producer contract are not
implemented here. CNCF Phase 117 C1 is specified as the alignment point, but its
checklist has not established a completed producer contract at this revision.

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
Step defines the declaration boundary; execution and discovery are later work.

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

This Step introduces vocabulary and a projection only. It does not wire GoalPhase,
RepositorySync, StandaloneFix, Flutter or Python execution into the new contract;
those changes and their installed continuation qualifications belong to later Steps.
