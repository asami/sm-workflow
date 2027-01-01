# Choosing Scala 3.9 checks for FixCheck

Design rationale for [Phase 28.3](../../../phase/phase-28.3.md) and its
[acceptance checklist](../../../phase/phase-28.3-checklist.md).

## Where the type information lives

A compiler can resolve a call even when a downstream tool cannot recover its
signature. SemanticDB can identify a reference to Predef's `???` while a
lookup of the external method signature fails. The same distinction matters
for the element of a transformed collection. Treating either lookup failure
as a source defect leads to unnecessary repair requests. Treating it as a
clean result hides a gap in coverage. See [Scalafix issue 2049](https://github.com/scalacenter/scalafix/issues/2049)
and the [original equality design](../../2026/11/2026-11-29-equality-diagnostics-in-ordinary-scala-builds.md).

Prefer the earliest stage that has the required information and can distinguish
a violation from its valid counterpart.

| Stage | Proposed responsibility | Discriminating example |
| --- | --- | --- |
| Scala compiler | Use existing type checking and scoped strict equality. Measure unused, discarded-value, non-Unit statement, shadowing and initialization warnings individually. Respect the project's null policy. | Distinct ID types must fail under strict equality while an intended same-enum comparison compiles. |
| WartRemover | Evaluate selected compiler-plugin rules on typed trees. Try `ArrayEquals`, `TripleQuestionMark`, `Discard.Either`, `Discard.Try` and `Discard.Future` as warnings first. | An array comparison differs from comparing two strings obtained by indexing. A discarded failure differs from a handled result. |
| Scalafix | Keep syntax, Goldenport naming and comment conventions, and semantic rules supported by available symbols. Prefer exact resolved symbols where identity suffices. | Distinguish Predef's placeholder from a user method of the same name. |

A blanket `Equals` ban would reject valid Scala comparisons. A general discard
warning may miss a discarded Goldenport `Consequence`. Neither strict equality
nor a rule about arrays establishes that `List[CustomerId].contains(orderId)`
will be diagnosed. Test these separately, including `indexOf`, array keys,
chained `distinct`, aliases, a heterogeneous collection and an unrelated
method named `contains`. Consider a custom typed rule only for a measured
gap. Maintaining a second TASTy reader in sm-workflow would duplicate compiler
work and couple the workflow to a particular compiler release.

## Textus component constraints are a separate reason to lint

Scala accepts a program that constructs a description of an effect and
drops it. In a Textus component the operation may then appear successful
even though the managed executor never received the work. Likewise, a
discarded `Consequence` can hide a failure. A general warning about an
unused value identifies a location but may provide too little information
to choose a safe repair.

Use the [existing profile contract](../../../spec/scala-lint-profiles.md)
to distinguish general Scala safety, team conventions and component
obligations. For each obligation identify the governing contract, affected
code, expected behavior, severity, diagnostic and allowed response. Use
the same cases across all four configurations. Report component coverage
by obligation alongside the language-level counts.

| Obligation | Violation | Valid control |
| --- | --- | --- |
| Preserve failure handling | Drop a `Consequence` in a statement or Unit callback | Return it, compose it or collect the results |
| Preserve managed effects | Construct and drop a CNCF UnitOfWork program | Compose it or pass it to the managed executor |
| Recognize the actual API | Miss a CNCF program expressed through its type alias | Leave an unrelated `Free[Option, A]` outside the CNCF rule |

The deferred `ResultGoldenport` fixture connects the Scala 3.9 migration to
these checks. Add a managed-handoff control where the fixture lacks one.
Match resolved types and the actual algebra. Preserve the component-specific
explanation when a compiler warning also fires. Never silence a finding by
binding the discarded result to a wildcard or running a program outside
its owner. Use an integration test when actual execution must be established.
Reuse CAR lint for component boundaries and the generated ABI comparison for
public compatibility. Source lint alone cannot prove either property.

## Establish the compiler baseline first

Start with the same Scala 3.9 sources under current compiler options alone.
Use the strict-authoring subproject as a starting point for a second run.
Evaluate `-Wsafe-init`, `-Wunused`, `-Wshadow`, `-Wvalue-discard`,
`-Wnonunit-statement`, `-unchecked`, `-deprecation` and `-feature`.
Inspect warnings before applying `-Wconf` and `-Werror`. Test explicit nulls
and Java boundaries separately because they change accepted types. Exercise
strict equality in its actual lexical scope. Keep production, handwritten
tests and generated code separate so one incompatible fixture does not
weaken checks everywhere.

For each option record the extra defects found, valid code blocked and
compile cost. Select the strongest usable combination, verify it together
and justify each exception. Freeze that profile per source set. For example,
if the compiler satisfies the full obligation and controls for one type,
omit the matching plugin rule there. Keep a rule for other types only when
paired controls demonstrate extra coverage. Use the strict profile as the
denominator for all subsequent lint comparisons.

## How to isolate the contribution of each tool

Use the historical Phase 25.3 replay to measure improvement against the
original build. For tool selection, prepare a separate Scala 3.9 baseline
with the same expressions and expected outcomes. Document necessary porting
changes. Keep unportable cases visible outside the paired denominator.
Use the ten deferred 1.0.0 tests as a second corpus. Split compound fixtures
into labeled assertions for comparison while retaining the original tests
for Scalafix requalification. A configuration or suppression assertion
belongs to its original engine. A second tool can cover a source hazard
without fixing that engine's behavior.

Hold source, Scala patch, JDK, dependency inputs, compiler options and scope
constant within each comparison. Pin the plugin for the exact compiler
version. Vary strict mode in separate paired fixtures. Run four configurations.

| Configuration | What the comparison measures |
| --- | --- |
| Selected strict compiler only | Baseline errors, warnings and compile time |
| Compiler plus WartRemover | Additional typed findings and compiler overhead |
| Compiler plus Scalafix | Additional findings from compiled SemanticDB and check-only rules |
| Compiler plus both | Overlap, interactions and total time for the proposed selection |

Use the same SemanticDB settings across the four runs. Separate intentionally
non-compiling examples so that one expected compiler rejection cannot prevent
other cases from reaching lint. Mark downstream checks that could not run as
unexecuted. Compare each invalid example with a valid neighbor. Keep the
labels independent of the tool outputs.

For each configuration, report true detections, false positives, false
blockers, misses, incomplete analysis and skips by rule and distinct span.
Record why a stage was unavailable. Measure clean compilation and the same
incremental edit separately. Warm up the JVM, alternate run order and report
the median of repeated runs, including sample count, compile time, separate
lint time and end-to-end change from baseline. A plugin's cost appears in
compile time. The combined run need not equal the sum of the separate runs.

## How the workflow consumes findings

Use existing validation records to associate compiler and plugin diagnostics
with the candidate, source set, location, rule and severity. Run Scalafix
against compatible compiled inputs. Reuse applicable results at FixCheck
instead of starting another build. Keep normal compiler errors authoritative
even when FixCheck is off. During evaluation keep optional plugin findings
observable without promoting them globally through `-Werror`.

Group reports for the same hazard and expression into one repair decision,
retaining each tool's original evidence. Two distinct hazards at one span
remain distinct. Select one primary checker per hazard based on confirmed
coverage, false positives and incremental cost. Prefer the simpler option
when coverage is equivalent. Preserve existing checks until a replacement
passes its controls. Report uncovered behavior and its owner explicitly.
A missing plugin or a failed compiler invocation is a validation problem,
distinct from an unresolved operand. Keep lint independent of rewriting,
Scalafmt formatting and Metals Quick Fix.
