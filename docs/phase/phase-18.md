# Phase 18: Tool-Neutral Validation, Project Checks and Flutter Integration

Status: closed on 2026-12-05 under adopted Plan 12.
Date: 2026-10-28
Owner: sm-workflow development
Roadmap: after [Phase 30](phase-30.md), followed by [Phase 32](phase-32.md)
Predecessor: [Phase 6.7](phase-6.7.md) shared Task/FIX route and existing GoalPhase/RepositorySync validation
Producer: CNCF Phase 117 (required for W4–W5)
Checklist: [P18 acceptance](phase-18-checklist.md)
Handoff: [design handoff](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/10/2026-10-28-tool-neutral-validation-handoff.md)

## Release acceptance

The Phase Session `89e4bda039abf49c3e4246388219974a` reached `Terminal` with
outcome `completed` on release commit `8393cdc636f338cf37b55b0d3df61294b7b25f6d`.
All five Steps and all 13 conditions required by Plan 12 were accepted.
The [acceptance checklist](phase-18-checklist.md) records the validation and
review references, the three deferred qualifications, and the FixCheck deferral.

## Current scheduling

The [current roadmap](README.md#adopted-development-priority--2026-11-24)
continues with Phase 32 after Phase 18. Earlier scheduling notes below are
historical.

## Purpose and preservation

Commonize SBT, project-declared checks and Flutter validation requests/results
inside sm-workflow so existing Workflow progression, repair, review and
acceptance can consume the selected tool's actual evidence.
CNCF supplies tool-specific DSLs/results: preserve `sbt_xxx` and consume new
`flutter_build`, `flutter_test` and `flutter_analyze`. Do not make SBT DSLs
tool-neutral or move Workflow acceptance into CNCF.

This numbered plan replaces the former unnumbered plan. W1–W5 retain their
work-unit identities; the separate P18 checklist owns acceptance tracking.
Preserve active Sessions, accepted work, history, repair counts and verification.
This plan starts no execution and does not change live configuration.

## Roadmap position and dependencies

The 2026-11-24 roadmap places Phase 18 after Phase 7.2 and before Phase 23.

The user selected Phase 18 immediately after [Phase 9](phase-9.md) on
2026-11-11: **7 -> 11.1 -> 8 -> 8.1 -> 9 -> 18** after the Journal split.
Phase 11.2 is deferred without becoming a Flutter prerequisite. This supersedes
its previously unassigned place in the delivery priority. It remains a toolchain extension
using the shared execution baseline delivered by Phase 6.7; no completion of
unrelated Phases 10-17 is required. This scheduling does not add Flutter to
Phase 9 acceptance, start a Session or enlarge an active Step. See the
[decision record](https://github.com/asami/sm-workflow/blob/9debf6484e3e16e6739b83688a30a814772c7b29/docs/journal/2026/11/2026-11-11-parallel-development-first-and-phase-8.1.md#subsequent-decision-phase-18-after-phase-9).

After the scheduled Phase 18 start, W1 aligns with CNCF Phase 117 C1.
W2–W3 can proceed with the existing SBT route
while CNCF C2–C4 are developed. W4 needs W3 and the qualified CNCF C5 delivery;
W5 then establishes consumer acceptance. Existing qualified behavior from 6.8/6.9
must be preserved if present at implementation time; this Phase does not rebuild
their completion or synchronization features. Phase 7 retains multi-repository
delivery; independent producer handoff is sufficient for this initial integration.

## Main route first

| Unit | Depends on | Work | Connected result |
| --- | --- | --- | --- |
| W1 | Existing validation baseline; align with CNCF C1 | Specify common requests/results/evidence and migration mapping | Purpose, selection, process state, validation verdict and retained evidence have a tool-neutral contract; existing FixCheck semantics remain covered |
| W2 | W1 | Adapt SBT results and GoalPhase progression | Existing SBT behavior is preserved while progression/acceptance consume common results |
| W3 | W2 | Connect RepositorySync, StandaloneFix and other shared-engine consumers; add project-declared checks and Python defaults; qualify persistence/resume | Mixed Python/TOML/skill repositories use applicable checks; old records remain readable and new results resume through supported public routes without duplicate execution |
| W4 | W3 and CNCF Phase 117 C5 | Bind Flutter configuration and typed DSLs | Analyze/test/build execute for the selected target/profile and convert real results to common validation |
| W5 | W4 | Qualify real Flutter development, SBT regression and installed usage | Failure/repair/revalidation/review/acceptance and interrupted continuation are evidenced; consumer delivery is independently reviewed |

W5 observed the opt-in managed fixture using Flutter 3.47.5 / Dart 3.13.4
and seven pinned offline inputs. It retained failed invalid-Dart analysis,
bounded repair, successful analyze, two selected widget tests, and Web/Release
build artifacts with sizes and hashes. Independent fixture review and isolated
Step commit `a7f0af6a854b5f69fd1f7072added2b0298c1bd2` (only `lib/main.dart`)
preceded reopening; the retained failure, successful payloads, commit and
progression were unchanged after reopening.

The tested candidate was `b8dcb48f33a8201729606a2249cce98e38e3872b`, tree
`ee5fb671a32441289656a310024e313a610fa28b`. Receipt
`89e4bda039abf49c3e4246388219974a:ordered-validation:2011:validation`
records Compile success, ADMISSION 103/103 and TestOnly 3/3, including the
live managed fixture. The subsequent documentation update is not part of that
tested tree. The selected CNCF artifact derives from `1ffe5054` and its loaded
JAR SHA-256 is `8e5ba741420b218620637636775a3464d9e23a324921b298b31009f358aea623`.
The managed fixture does not establish separately installed consumer CAR usage
or production deployment. Other SDK versions and platforms and old-Session
migration beyond this reopening are not qualified. See
[Release acceptance](#release-acceptance) for the later whole-Phase
validation, review and terminal outcome.

## Contract and implementation boundary

Define the smallest coherent common contract, considering proposed names
`ValidationRequest`, `ValidationAttempt`, `ValidationResult` and
`ValidationEvidence`. Separate Compile/Analyze/Test/Build purpose from all/selected
test scope; do not require every tool to implement every purpose. Map SBT TestOnly
within its adapter and explicitly preserve FixCheck outcomes and continuation.

Separate process termination from validation verdict. Retain not-executed,
uncertain and unverified outcomes; exit zero alone is insufficient when selected
tests or required artifacts are unproven. Zero/all-skipped or unverified tests
are not automatic acceptance; any allowance belongs to explicit project policy.
Keep tool-specific facts, diagnostics, counts, artifact/log references and the
association with the requested Check/workspace/profile. Programs process raw
logs; normal AI handback uses summaries and relevant diagnostic references.

Inspect `WorkflowSbtValidation`, `GoalPhaseNativeValidation`,
`WorkflowManagedProcessExecution`, `RepositorySyncNativeMergeValidation`,
`StandaloneFixNativeRun` and related capture/codecs/recovery under
`src/main/scala/org/simplemodeling/textus/smworkflow/admission/`.
Trace shared Task/FIX callers rather than replacing names mechanically.
ScalaTest discovery in `GoalPhaseValidationMetadata` and CNCF's SbtExec binding
stays in the SBT route. Start Flutter with explicit test selection; equivalent
automatic discovery is not an initial prerequisite. Update generated contracts
through their existing CML/generation path when required.

## Project-declared validation and Python defaults — 2026-11-05

W1 specifies a project validation declaration; W3 connects it to the common
execution/result contract and RepositorySync acceptance. A declaration identifies
the Check, applicable changed inputs, registered execution binding, workspace,
project environment, selected targets and success conditions. An explicit project
setting takes precedence over the documented default. File types identify
candidate checks; they do not prove that all project behavior is covered.

For Python, the initial default is `python -m unittest discover` in the declared
project environment and working directory. A project using pytest explicitly
selects `python -m pytest`; project settings may override discovery paths and
test selection. These are logical invocations resolved through the existing
registered execution owner, not a requirement to use the machine's global Python.
Resolve the selected framework before execution. A missing interpreter/framework
is an unavailable prerequisite; do not silently switch frameworks or install one.
Capture discovered/executed/skipped test counts and required target coverage.
No discovered tests, all-skipped tests or unverified selection are not automatic
success even if the process exits zero; any allowance requires explicit project
acceptance policy.

The same repository may declare Python syntax/import/lint/tests, TOML parsing
and application-specific schema/reference checks, and skill frontmatter,
referenced-file and bundled-script/isolated-behavior checks. TOML syntax alone
does not establish valid application configuration. Structural skill checks do
not replace required semantic review. Check contents and sufficient coverage
remain project-specific; execution, waiting, collection, verdict mapping,
repair/review progression and retained evidence are shared.

CNCF retains registered tool/process execution and tool-specific results;
sm-workflow owns selection, common result adaptation and Workflow acceptance.
Reuse applicable existing registered execution APIs and identify any missing
producer capability during W1/W3. Do not encode these checks as fake SBT tasks
or have AI construct execution evidence. W3's project-check qualification can
proceed independently of Flutter's W4 producer dependency. For an existing
Session, use a qualified public selection/adoption route where needed and
preserve accepted results, history and repair counts.

## Validation and completion

W1–W2 cover common outcome mapping, SBT success/failure/non-execution/uncertainty,
selection verification, FixCheck and existing GoalPhase transitions. W3 covers
historical decoding, new result roundtrips, public resume, applicable accepted
result reuse and each shared consumer's repair/review/closure behavior.

W3 additionally qualifies explicit Python settings overriding the default,
unittest default discovery, explicitly selected pytest, missing framework,
zero/all-skipped tests and incomplete target evidence. Exercise a mixed
Python/TOML/skill repository through actual RepositorySync checks, formal
failure -> repair -> revalidation -> independent review and purpose commit,
plus interrupted continuation without replaying successful checks. Include
configuration/schema and referenced-file failures, not only valid syntax.

W4 covers each Flutter operation, unavailable SDK/target, mismatched selection,
zero/all-skipped tests, diagnostics and artifact evidence. W5 exercises a real
recorded Flutter project/SDK/target through success and failure -> repair ->
revalidation -> review -> acceptance, plus interruption/resume. Include SBT
regression and required integrated independent review. Fixture conversions and
CNCF operation success alone do not prove consumer Workflow completion.

Historical SBT records retain their original meaning. Never fill absent facts
with success. If an active Session needs migration, provide and qualify its public
adoption/continuation route while retaining identities, history and repair counts.
Do not substitute re-Start, private storage edits, accepted-result replay or
rerunning successful effects. Lost acknowledgement and unconfirmed termination
must not cause blind duplicate execution.

Exclude device/emulator management, distribution/publication and nested Workflow
management. Qualify at least one explicitly selected build target/mode and do
not claim unsupported platforms. Execute required checks through their existing
owning routes and keep missing evidence incomplete.

## Producer handoff and consumer delivery

The producer plan is `docs/phase/phase-117.md` in goldenport-cncf. Request its
bounded outcome, scope and acceptance conditions. CNCF completes its own
implementation, compilation, tests and required review, returning usable
revision/artifact, API guidance, evidence and limitations. It is not a child
Workflow in the parent Session; source edits alone are not completed delivery.
Reconcile already-recorded dependency work through supported public procedures.

W5 returns the usable sm-workflow version, configuration examples, qualified
SDK/targets, validation/review evidence, old-Session handling and remaining gaps.
Publication/deployment retains its actual authorization. Consumer acceptance
remains separate from producer acceptance, avoiding circular whole-Phase gates.
