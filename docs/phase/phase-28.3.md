# Phase 28.3: Scala Equality Diagnostics, Repair Data, FixCheck Activation and Early CAR ABI Checks

Status: planned; execution not started
Planned: 2026-11-29 (Asia/Tokyo)
Scheduled: after [Phase 23](phase-23.md), before [Phase 40](phase-40.md) in the [current roadmap](README.md#adopted-development-priority--2026-11-24).
Predecessor: [Phase 28.2](phase-28.2.md)
Checklist: [Phase 28.3 acceptance](phase-28.3-checklist.md)
Original decision: [Equality diagnostics in ordinary Scala builds](../journal/2026/11/2026-11-29-equality-diagnostics-in-ordinary-scala-builds.md). The comparison API and adoption policy below supersede the original helper proposal.

## Goal

Let Scala 3 check direct equality where strict equality is active. Compare
WartRemover and Scalafix for hazards that remain. Use FixCheck to combine
their findings with applicable compiler diagnostics. Report an
unresolved operand or collection key as incomplete analysis; preserve the
reason and location. An equality analysis limitation alone cannot block a Step, Phase closure
or RepositorySync, or trigger a source repair; an executed but incomplete check
is not evidence that the expression passed analysis. Phase 28.2 qualified a narrow Vector membership rewrite. Its
success did not establish the quality of ordinary FixCheck diagnostics.

Begin collecting compiler and lint repair cases for AI tuning. Enable FixCheck
in normal operation before [Phase 40](phase-40.md) starts and keep it enabled
for subsequent development.

Detect public CAR ABI changes in the Step that introduces them and settle
compatibility and version choices before publication.

## Delivery groups

| Step | Work | Observable outcome |
| --- | --- | --- |
| P283-01 | Reproduce ordinary findings | Freeze the candidate, rule, source span, effective compiler and lint settings and actual inferred operand or key types for selected Phase 25.3, 25.4 and RepositorySync observations. Distinguish affected blockers and out-of-scope reports. Count both diagnostics and distinct expressions. |
| P283-02 | Assign direct comparison checks | Prefer explicit imports in the narrowest useful Scala 3 source scope. Also recognize an effective existing module flag. After a successful compile of the same source and settings, omit the redundant incompatible-type check only for compiler-checked `==` / `!=` at that expression. Keep compiler failures visible and retain lint outside proven strict scope, including for `.equals`. |
| P283-03 | Correct array and collection analysis | Resolve element access, chained collection transformations and key types. Preserve array reference-vs-element diagnostics and collection checks in either strict mode. Keep unresolvable cases visible as analysis limitations, without a violation or an automatic edit. |
| P283-04 | Qualify the installed workflow | Run the before/after cases through actual Step and RepositorySync FixCheck with checking enabled in isolated hosts. Compare issued repairs, retained findings and safety controls, then verify an ordinary production-source candidate with the installed rules. |
| P283-05 | Collect repair cases for AI tuning | Trace compiler and lint diagnostics through repair attempts to the verified outcome in ordinary work. |
| P283-06 | Enable operational FixCheck | Publish and activate the qualified build. Verify effective settings and actual runs at Step, Phase close and RepositorySync. |
| P283-07 | Check CAR ABI compatibility early | Compare generated exports with the stable release, resolve new changes during development and verify the packaged ABI before upload. |

## P283-01 through P283-04 — Select Scala 3.9 checks

Follow the [comparison design](../journal/2027/01/2027-01-01-scala-39-lint-selection.md).

- P283-01 labels the Phase 25.3 cases and the ten tests deferred for
  Scalafix in 1.0.0. Keep the historical replay separate from the Scala
  3.9 comparison. Pair each hazard with a valid control.
- P283-02 first establishes the strictest practical compiler profile for
  each source set. Compare current settings with strict equality, explicit
  nulls, safe initialization, unused code, shadowing, discarded values and
  non-Unit statements. Qualify warning promotion and record exceptions with
  reasons. Freeze the selected options before evaluating lint. Assign remaining
  language hazards and explicit Textus obligations to linters. Evaluate WartRemover as a compiler plugin
  for typed checks such as array equality,
  placeholders and discarded results. Retain Scalafix for syntax, project
  conventions and semantic checks supported by its public API. Keep automatic
  rewrites off. Do not add a TASTy reader or ban all equality operators.
- P283-03 compares the selected strict compiler alone, with each tool separately and with
  both on matched Scala 3.9 inputs. Test collection membership and key types,
  Goldenport results and array access explicitly. Record which tool covers
  each hazard, overlaps, gaps and the reason for each proposed migration.
- P283-04 compares correct detections, false positives, false blockers,
  misses, incomplete and skipped cases, clean and incremental compile time
  and total validation time. Qualify the selected rules through FixCheck.
  Reuse applicable compiler results and retain the original diagnostics.
  Issue at most one repair per hazard at a given expression. Apply the
  existing equality acceptance criteria to the combined result.

### Textus component constraints

Evaluate component conformance independently of general Scala quality.
P283-01 inventories required behavior from the [selected profile](../spec/scala-lint-profiles.md)
and the component contract. P283-02 and P283-03 map each obligation to
its enforcement point. Keep Goldenport-specific checks scoped to the selected
profile and reuse CAR lint for component boundaries and P283-07 for ABI checks.

P283-04 exercises the existing `ResultGoldenport` cases on Scala 3.9. Detect
discarded `Consequence` values and abandoned CNCF UnitOfWork programs, including
discard in callbacks. Accept propagation, composition, storage and managed
handoff. A compiler warning can replace a component rule only if it preserves
the same distinctions, scope and enforcement. Record any missing coverage
explicitly even when the generic lint score improves.

## Scala 3 strict equality and the Scalafix boundary

- Prefer a narrowly scoped `import scala.language.strictEquality` when
  adopting strict equality in new production code. Accept an effective
  `-language:strictEquality` from an existing module's compiler options but
  do not turn it on across modules as the default migration policy.
- Qualify the option-based decision first as a controlled fixture, then add
  lexical import handling. That verification order does not change the
  import-first adoption policy. An import elsewhere in the file or later in
  a scope is not proof that it applies to a comparison. Unknown scope or
  compilation provenance must not suppress the rule.
- Where the custom Scalafix rule `NoIncompatibleEquality` remains active,
  preserve the shared direct-call classifier. Hand off only the duplicate
  operand compatibility check for Scala 3 `==` / `!=` when effective strict
  equality and successful compilation of the same candidate and settings
  are established. Keep checks on `.equals`, array reference comparisons,
  and collection element/key comparisons wherever applicable. Distinguish
  executed-but-incomplete analysis from a passed or skipped check.

## Optional StrictEquality utilities in Goldenport Core

After the P283-01 baseline, qualify the `StrictEquality` API (P283-02).
The strict operand type constraint is separate from the comparison relation.
Infer both operand types without silently widening to a common supertype,
and require the intended static type relationship explicitly; qualify
mismatched and sibling-type calls with negative compile tests.

| Operation | Comparison contract |
| --- | --- |
| `StrictEquality.sameRef(a)(b)` | Reference identity (`eq`), restricted to reference operands; no boxing to invent object identity. |
| `StrictEquality.equalValueBy(a)(b)(key)` | Compare the value the caller explicitly selects. No implicit deep comparison of arbitrary objects or arrays; use an explicit element comparison where required. |
| `StrictEquality.scalaEquals(a)(b)` | Scala standard `==` semantics, including null behavior and the target type's equality. No direct `.equals` substitution, implicit array element comparison, or Cats instance. |
| `StrictEquality.withCatsEq(a)(b)` | Compare with the selected `cats.Eq` for the verified operand type. |

Keep ordinary `==` / `!=` where they express the intended comparison.
When that route does not express or cannot establish the intended comparison,
a developer may choose the applicable `StrictEquality` operation explicitly.
Do not use a helper to bypass an actual type incompatibility, work around
missing analysis, or force a blanket source migration. Introduce further
value-specific helpers only for demonstrated needs.

The existing Vector lookup contract is separate. Qualify
`values.typeSafe.strictContainsEq(value)` and `strictIndexOfEq(value)` with
receiver-bound element types and the existing Cats Eq semantics; keep
`containsEq` and `indexOfEq` as compatible forwarders. After qualifying the
resolved Core artifact, migrate only the existing allowlisted membership
repair output and the staging-order lookup in CommitHygiene (P283-03).
Preserve behavior, repair eligibility, revalidation and rollback. Never turn
an analysis limitation into automatic repair eligibility. Replay
`n.toString == parts(1)` unchanged.

## Phase acceptance on the Phase 25.3 repair

Use the complete production Scala equality diagnostic set in capture
`335-p253-phase-fixcheck-repair-work.json`, candidate tree
`61b2755bc0b45636c48403ad59f548dfa7de0a4a`. It contains 446 distinct
rule/span findings at 265 spans. Of these, 413 findings at 241 spans blocked
the affected scope; 33 at 24 spans were outside it. Several findings can
block the same expression in this single validation run.

Before changing the rules, classify the 241 blocked spans from source types
and intended behavior as confirmed valid, confirmed invalid, or unresolved.
Retain the reasoning for each disposition. Replay the same source, affected
scope and effective build settings with FixCheck enabled. For valid spans,
report the blocking count before and after, absolute reduction and percentage
reduction. Match by source span across rule changes and include newly blocked
valid spans anywhere in the replayed scope in the after count. Report type-resolution coverage, unresolved cases and out-of-scope diagnostics
separately; a drop in blocking findings alone does not prove type resolution.

Acceptance requires zero remaining or newly introduced false blockers on the
confirmed valid expressions, including the string/array-element regression.
Every confirmed invalid case must still be detected. Also run labeled invalid
controls through the installed checker even if the historical sample contains
no confirmed violations: mismatched ID comparison under strict compilation,
provably incompatible operands with strict mode off, and actual array
reference/default collection-key comparison under the applicable lint rules.
Record the expected compiler error or lint finding, location and severity.
An unrelated failure, skipped check or blanket suppression cannot satisfy
these controls. Report unrelated blockers separately from equality outcomes.

## P283-05 — Collect repair cases for AI tuning

Extend the existing repair observations in `target/sm-workflow/logs/ai-opportunities.jsonl`.
Link typed records by Session, Phase, Step where applicable, candidate, validation,
`opportunityId`, Request and attempt. Group related diagnostics into one repair
case and retain each location. A case may end before AI dispatch or span several
requests, providers and candidate revisions.

- Capture the compiler code or lint rule, message, source span, relevant types,
  effective settings and available cause, rationale and strategy version.
  Distinguish compile failures inside test execution from failing assertions.
- Record fixed-rule and Metals outcomes, including skips and reasons. Keep
  Scalafix cleanup distinct from error repair.
- For local LLM, OpenAI API, Claude Code CLI and Codex, link the actual prompt,
  supplied evidence and follow-up material to each attempt. Reuse existing
  routing and caller records. Distinguish selection, dispatch, failure, fallback
  and admission. Retain actual model, reasoning effort, input/output tokens and
  elapsed time when available. Keep unknown values distinct from zero.
- Link applied edits, before/after candidates, repeat attempts, recompile,
  relevant lint and test results and any review outcome. Count repairs separately
  from provider attempts. Mark a diagnostic resolved only when the applicable
  recheck confirms it. Preserve unresolved, superseded and pending cases.

### Compare a repair claim with its observed result

Record the AI's original assessment before validation (complete, partial,
unable or unknown), its source reference and the diagnostics it covers.
A proposed patch or an admitted answer alone leaves the claim unknown.
Keep application (applied, rejected or unapplied), independent check results
(pass, fail, unexecuted or inconclusive) and final case disposition separate.
Preserve the original attempt when a later repair succeeds.

Use existing candidate and validation references to match the exact applied
edit to its recheck. Reuse the original failure and applicable successful
checks as the before state. Compare the same checks, settings and expected
behavior before and after each edit and across the whole repair loop.
Record fixed, persistent and newly introduced failures separately. A failing
unrelated test can block acceptance while the targeted diagnostic is resolved.
Missing, stale or incomplete coverage leaves the affected comparison pending.

Keep a small versioned set of paired equality controls outside the repairer's
edit scope. The validation owner supplies the fixtures and expectations
independently of the proposed tests. Preserve valid String versus Array[String]
element equality and detect actual array reference equality and invalid ID
comparisons at the expected sites. Run the applicable controls on the exact
candidate. A changed expectation, skipped control or disabled rule cannot
establish success. Retain input and result references for P256-15 replay.

Keep large payloads and diffs in existing controlled files with stable references.
Exclude credentials. Resume or reread must not duplicate attempts. Missing
observations are reported as gaps and cannot block normal work. Verify the
chain on an ordinary installed workflow run. Continue collection during Phases
40 and 21. [Phase 25.6](phase-25.6.md) evaluates outcomes and total cost across
all attempts. [Phase 25.5](phase-25.5.md) uses the cases to tune shared repair
strategies and prompts.

## P283-06 — Enable operational FixCheck

Before activation, confirm the P283-04 rule selection and reuse applicable
comparison evidence. Detection by another tool cannot establish recovery of
the original Scalafix assertion. Revisit every unit test marked `ignore` for a Scalafix
limitation during the Scala 3.9 migration to 1.0.0. Match the release list
to the retained test bodies and original expectations. Run each case with
the ignore lifted in a trial build using the current Scalafix public API,
real Scala 3.9 classpath and compiler SemanticDB. Check the expected finding
and a valid control. Restore passing cases to the normal suite.

For each remaining upstream limitation, record the suite, case, versions,
observed diagnostic, upstream issue and condition for retry. Keep the ignore
specific to the affected case and version. Count ignored cases separately
from passes. Investigate any other failure as a regression. Keep switch and
configuration tests active. The P283-04 invalid controls remain mandatory.

After the P283-04 replay meets the acceptance criteria and P283-05 collection
is available, run normal `publishLocal`, verify the installed CLI loads the
qualified artifacts and enable the operational settings. Record the prior and
effective values of the [FixCheck switches](../spec/goal-phase-validation-recovery.md).
Enable `sm-workflow.fix-check` and, for Phase-owned work,
`sm-workflow.goal-phase.fix-check-all`. Check each narrower switch and the
effective project lint configuration.

| Entry point | Switch under `sm-workflow` | Paths subject to findings |
| --- | --- | --- |
| Step | `goal-phase.step.fix-check` | Current Step delta |
| Phase close | `goal-phase.fix-check` | Cumulative Phase delta from the Phase base |
| RepositorySync | `repository-sync.fix-check` | Changes in the synchronization candidate |

Use the same effective rules and severity for the same project at all three
sites. Apply the Phase master only to Phase-owned work. Verify actual execution
on eligible Scala changes through each ordinary installed entry point. Retain
candidate, baseline, selected paths, effective rules, execution result, findings
and repair decisions. Include an earlier Step change at Phase close and exclude
unrelated unchanged files. A skip, an enabled flag or an isolated run alone
cannot establish operational activation. Keep the settings enabled at handoff
to Phase 40.

## P283-07 — Detect CAR ABI changes during development

Use the [implementation rationale](../journal/2027/01/2027-01-01-early-car-abi-compatibility.md) to
coordinate Cozy, sbt-cozy and sm-workflow. This check applies to CAR producers
independently of FixCheck settings. It covers the complete exported contract,
including changes introduced by generation.

| Point | Required behavior |
| --- | --- |
| Phase start | Resolve the latest stable release for the component and retain its packaged ABI as the Phase baseline. Record a confirmed first release separately from an unavailable baseline. |
| Step design | Identify intended public changes, affected consumers and the planned release version. Carry earlier decisions into the Step. |
| Generation and Compile | Use the current generated manifest as soon as it is available, before focused tests and independent review. Report the changed symbols, old and new signatures, classification and minimum compatible version. Reuse a matching comparison when the ABI is unchanged. |
| Step review | Provide the reviewer with new, resolved and previously accepted changes, their rationale and version impact. Route accidental breaks through ordinary repair and recheck the edited contract. |
| Phase close | Reconcile the cumulative ABI against the pinned baseline and confirm the release version. An unchanged last Step must retain earlier changes. |
| Formal publication | Verify the actual CAR's embedded ABI and current release baseline. Reuse applicable evidence and compare any changed inputs before upload. |

Cozy owns ABI classification and version policy. sbt-cozy exposes the comparison
on the normal generation path. sm-workflow owns baseline selection, scheduling,
review input and continuation. Ask the Human once when an intentional change
requires an unresolved choice between preserving the contract and changing
the release version. Show affected callers, alternatives and consequences.
Scope any explicit exception to its approved release and differences.

## Boundaries

Use ordinary application source for acceptance. Keep the P254-01 Spec as a
control: a file-wide strict import produced 47 compiler errors. Deriving
`CanEqual` for Kind, Complexity and Footprint removed the eight direct
comparison errors and four pattern errors, leaving 35 unrelated errors before
test lint. These observations cannot establish that its 16 lint findings
cleared. Keep strict adoption selective in production sources. No blanket
import in Specs, universal CanEqual, array equality rewrite, or Scala 3 import
in the Scala 2 Cozy backend.

Phase 7.2 owns FixCheck selection and repair during synchronization. This
Phase owns the findings produced once FixCheck runs. Phase 29 owns broader
lint quality. P283-04 uses isolated settings. P283-06 completes operational activation. Report skipped checks separately from executed checks.
