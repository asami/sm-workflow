# Equality diagnostics in ordinary Scala builds

Decision: 2026-11-29 (Asia/Tokyo)

Add [Phase 28.3](../../../phase/phase-28.3.md) as a follow-up to
[Phase 28.2](../../../phase/phase-28.2.md). Phase 28.2 demonstrated a
behavior-preserving repair of resolved Vector[String] membership. Ordinary
builds subsequently exposed a different problem: FixCheck issues blockers
for valid expressions when its operand or collection-key analysis fails.

## Evidence behind the decision

| Retained observation | Interpretation |
| --- | --- |
| Phase 25.3 closing repair, capture 335: 446 production equality diagnostics at 265 spans, including 444 AnalysisUnavailable. The other two findings both concern `n.toString == parts(1)` in `GoalPhaseNativeWork._initial_phase_reference`. | `parts` comes from String.split. Both operands are strings. The incompatible-type and array-reference blockers on this expression supply a regression case for element access. |
| P254-01 FixCheck: the production expression `selectedPlan.steps.map(_.workClassification.map(_.repair)).distinct` reported an unresolved collection key. | Its elements are Option[Classification]. The rule needs the element type after chained transformations; an import at the call site cannot establish this for the linter. |
| The 27 November development/main synchronization repair, capture 02: 1,016 production equality diagnostics at 564 spans, all AnalysisUnavailable. | Track resolution coverage and actual affected blockers separately. Repeated diagnostics across runs do not establish additional source defects. |

The P254-01 Spec provides a separate compiler control. In isolation, with
the eight enum comparisons unchanged, a file-wide strictEquality import
produced 47 E172 errors. Deriving CanEqual for Kind, Complexity and Footprint
removed all eight comparison errors and four pattern errors. The other 35
prevented FixCheck reaching test lint. This experiment establishes compiler
behavior only; the original 16 Scalafix findings at the eight spans were
never re-evaluated successfully under strict mode.

## Responsibility and acceptance

- For Scala 3 direct equality, use the compiler's comparability decision
  wherever strict equality actually applies. Account for compiler options
  and lexical import scope. Keep incompatible-type lint in non-strict code.
  Migrate production types deliberately; a compiler rejection still requires
  checking whether the domain intends those types to compare.
- Keep lint for array identity and library collection comparisons in both
  modes. Report unresolved types with their reason. Reserve violation-based
  repair for findings supported by type and behavior evidence.
- General Specs can keep their existing comparison style. Use strict-mode
  fixtures for comparison contracts and keep Scala 3 strict imports out of
  Cozy's Scala 2 backend.
- Judge the follow-up on the original valid expressions, positive controls
  that must still fail, and installed Step and RepositorySync results.
  A disabled FixCheck cannot demonstrate the improvement. Phase 7.2 owns
  check selection and Phase 29 owns wider lint quality.

The proposed slot is after Phase 7.2 and before Phase 18. Scheduling remains
open. The [acceptance checklist](../../../phase/phase-28.3-checklist.md)
tracks implementation and qualification.

The acceptance baseline is the full Phase 25.3 capture 335. Its 413 blocking
findings cover 241 expressions. Classify these first, then measure the
reduction in confirmed false blockers on the same candidate while preserving
detection of genuine violations. The [replay criteria](../../../phase/phase-28.3.md#phase-acceptance-on-the-phase-253-repair)
also require invalid controls independent of the historical sample.

## Helper naming and migration order

Use `strict` to identify the static type constraint and `Eq` to identify
the chosen comparison semantics. First qualify `Typesafe.strictEqualEq` in
Goldenport Core together with `strictContainsEq` and `strictIndexOfEq`.
The Vector operations already fix the element type before accepting the
query. Keep their legacy names as forwarders while moving sm-workflow's
repair output and index lookup to the qualified Core API.

Decide on `Typesafe.strictEqualValue` only after inspecting an actual
production need for Scala value equality with a fixed operand type. A
deferral is acceptable. An unresolved lint diagnostic alone supplies no
such use case: the historical string comparison must pass in its original
form for the Phase 25.3 replay to demonstrate a lint improvement.
