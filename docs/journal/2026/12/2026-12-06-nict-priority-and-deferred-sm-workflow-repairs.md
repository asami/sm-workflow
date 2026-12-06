# NICT priority and deferred sm-workflow repairs

Date: 2026-12-06 (Asia/Tokyo)

Prioritize NICT work while the weekly allowance is constrained. Defer the
sm-workflow repairs in this journal until the allowance recovers. Append
further confirmed defects here as design records, with their cause, proposed
correction and acceptance conditions.

## GoalTask source references in provider review and repair

**Status** Deferred until the weekly allowance recovers.

A GoalTask can start with a local scope document such as `scope.md` as a
`file:` URI in `sourceReferences`. During provider preparation, the workflow
combines those references with `evidenceReferences` and requires each
reference to be present in the retained execution evidence. A scope document
recorded only as a source reference therefore stops preparation with
`reference-context-unavailable`. The ordinary caller route can still be
selected, allowing the defect to recur even with a valid OpenAI daily
allowance. [Reference resolution](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/BoundedWorkIncludedAi.scala#L327)

Resolve the admitted scope document through the existing authorized resource
reader. Retain the selected content and its source revision with the owning
Session so review and repair can build their provider input from the same
material. Apply the existing size and source checks. Keep the execution
evidence checks for test and semantic-result receipts. An unavailable or
unreadable source should produce a specific preparation reason and use the
ordinary fallback.

When work resumes, qualify this with an isolated GoalTask that starts with a
`file:` source reference. Use an offline provider fixture to verify that both
review and repair receive the retained scope text and return results through
ordinary admission. Check that an inaccessible source blocks dispatch and
that stale execution evidence is still refused. Preserve existing Sessions,
history and accepted results during rollout.

## OpenAI review result admission in CNCF Phase 117

**Status** Deferred until the weekly allowance recovers.

OpenAI returned review responses that sm-workflow rejected with
`typed-result-not-admitted`. The preserved rejection summaries identify
`canonical-result`, the stage that checks the typed result's round trip and
the identity of the applicable acceptance criteria. The original records
examined for Phase 117 leave the exact failed predicate unresolved. A later
review passed through the same OpenAI route, making the response contract
and the specific issued review the relevant boundary. [Canonical result
checks](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/GoalPhaseNativeReviewAttempt.scala#L1407)

Build on `a8286c56` for continuation after repeated rejection and `1f6b3ba6`
for retention of rejected output and precise reasons. Reuse any available
saved response and the exact issued criteria for offline reproduction.
Carry the Phase 18 compatibility handling for reviews with zero applicable
criteria into the shared response contract work in [Phase 31](../../../phase/phase-31.md).
Qualify ordinary admission for a valid response, including both supported
zero-criteria representations. Verify that missing or extra required
criteria produce specific reasons and preserve the received result for
diagnosis. Keep the candidate and independent review requirements in force.

## Metals and Scalafix compiler repair in CNCF Phase 117

**Status** Deferred until the weekly allowance recovers.

The C2 compiler error was E172 on a comparison between `WorkspaceId` and
`null`. Metals returned `no-action`, and Scalafix returned
`formal-failure` after invoking `ProcedureSyntax` for that diagnostic.
The existing automatic import correction does not cover this type error.
The Scalafix selection can fall back to the first compiler diagnostic when
no diagnostic matches its procedure-syntax recipe. That can launch the
wrong rule and obscure the applicability gap. [Tool
selection](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/ScalaMetalsProcess.scala#L137)

Reuse the configured repair and diagnostic changes in `b9eaeebc`. Bind the
Scalafix recipe to a matching diagnostic, record why no rule applies, and
consider whether a bounded repair for the E172 case is safe. Qualify with an
E172 case and positive fixtures for the supported tools. A proposed edit
must match the pinned candidate and pass recompilation before it counts as
a successful repair. An unsupported diagnostic proceeds through the
ordinary AI route with its actual reason.

## RepositorySync automatic commit and execution approval

**Status** Deferred until the weekly allowance recovers.

The ordinary directory sync was requested with only `syncMode=FULL_STATE`.
The applicable default was `auto-commit`. The execution approval layer
rejected the launch because uncommitted content could reach GitHub, so
the native workflow did not evaluate the working tree on that invocation.
A later invocation explicitly selecting `confirm` started and returned
`PolicyDecisionRequired`. The caller's proposed journal-file exclusion
was never adopted. [Policy
selection](../../../../src/main/scala/org/simplemodeling/textus/smworkflow/admission/RepositorySyncPolicies.scala#L65)

Keep the `auto-commit` default. When that policy applies, the native
workflow owns purpose grouping, validation, review, commits and
synchronization of the intended changes. The skill follows the work and
decisions the workflow issues. If the workflow retained `confirm`, the
skill presents its Human decision and returns the operator's answer to the
same Session. Execution approval failures are reported with their actual
reason and do not select a different synchronization policy.

When work resumes, verify the ordinary directory and single-repository
entries with an isolated dirty checkout and the default policy. Confirm
that intended changes are committed and the configured remote converges
without an additional dirty-work approval. Verify that explicit `confirm`
waits for an answer, `error` stops before mutation, and existing Sessions
retain their selected policy. Investigate the launch refusal separately
from native policy execution.

The installed `sm-repository-sync` skill and the sm-workflow source copy
now describe the same policy. An offline walkthrough covered automatic
synchronization, an already supplied Human answer, and a launch refusal.
Keep the standing automatic-sync policy and its scope in sm-workflow
configuration. The skill invokes the ordinary entry and follows the
decisions it returns.

After the runtime work, begin the end-to-end check at the installed skill
entry with an isolated dirty checkout and test remote. Verify that a standing authorization for
that repository and destination allows an ordinary sync to reach the
expected remote tip without a caller-generated approval prompt. Verify
that `confirm` presents the native Human question and returns the real
answer to the same Session. Exercise a launch refusal and verify that the
skill reports it without changing policy or using a different push route.
