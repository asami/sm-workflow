# Early CAR ABI compatibility decisions

Design proposal for [Phase 28.3, P283-07](../../../phase/phase-28.3.md)
and its [acceptance checks](../../../phase/phase-28.3-checklist.md).

## Why compare at generation time

A public operation can compile successfully after its input type changes while
an installed caller still sends the earlier shape. Discovering that change
at publication forces a choice after downstream work has accumulated. The
first generated ABI gives the implementing Step time to preserve the old
operation, add a compatible alternative or plan a caller migration.

Use two views of the change. Compare the complete candidate with the last
published CAR to assess release impact. Compare the resulting findings with
the previous Step's findings to identify what this Step introduced or fixed.
Comparing successive Steps alone loses earlier breaks. Repackaging the CAR
on every edit adds work after the manifest already exists.

## Ownership and proposed interfaces

| Owner | Existing integration point | Proposed responsibility |
| --- | --- | --- |
| Cozy | `CozyCarAbiLint.compare` and its version policy | Expose a typed comparison independent of the requested version, then evaluate release policy separately. Return stable symbol paths, change kinds, before/after definitions, severity and minimum release level. |
| sbt-cozy | `CozyPlugin`, `cozyGenerate` and `CozyCarAbiEvidence` | Supply the current `target/cozy/abi-manifest.json` and explicit baseline to Cozy. Expose a task usable from ordinary Compile and explicit generation. Share its result within one build and expose a machine-readable result to the workflow. |
| sm-workflow | Phase and Step strategy, native validation, repair, review and publication | Select the baseline and proposed version, record intended changes, consume the typed report, manage decisions and verify the final package. Share one comparison result across these consumers. |

Cozy should retain the underlying changes even when a major version permits
them. A release policy verdict alone can hide a breaking change from the
reviewer. A development version such as `0.1.3-SNAPSHOT` keeps its identity.
Evaluate the intended release separately. With baseline 0.1.2 the current
rules permit a patch for an unchanged contract, require at least 0.2.0 for
additions alone and at least 1.0.0 for a break. Keep the version arithmetic
in Cozy. A changed manifest establishes a contract difference. Use focused
old-caller requests against the new implementation to investigate suspected
generator effects and record wire behavior separately.

## Baseline and build inputs

Resolve the stable predecessor by namespace and component ID from the
authoritative release inventory. Read its embedded manifest once and retain
the version and artifact reference in the Session. A lagging CDN listing or
a failed download leaves the comparison pending. Retry retrieval when
available and allow source work to proceed. Require resolution before
signing off compatibility. For a confirmed first release, validate the
structure and exported operations and establish the baseline at publication.

Use the output of the selected generation task. An older source manifest
or stale target file can describe a different candidate. A generation failure
keeps its diagnostic and invalidates the current output. A missing required
manifest is a build issue. For a producer with a separately authored ABI,
use the manifest selected by its packaging contract. Skip unrelated modules.

Reuse existing build input tracking to decide when generation is necessary.
Include CML, generator version and effective settings. Compare normalized
public definitions using Cozy's semantics, preserving meaningful ordering,
types, optionality and dependency contracts. Reuse a completed result for
the same component, baseline, public definitions and comparison policy.
Evaluate a new release number against the retained differences. A changed
baseline or comparator requires a fresh comparison. Keep large manifests
and reports in referenced files and pass typed summaries through the workflow.

## Repair and release decisions

Attach the affected service, operation or field, source location when available,
old/new contract, expected change, consumer impact and version recommendation
to the Step review. An unexpected required field goes back to normal repair.
For example, if the new value is optional by design, restore that optionality
and recheck the generated contract. Avoid automatic changes to semantics or
version numbers merely to satisfy the check.

Carry a recorded decision forward by baseline, affected symbol, exact change
and release scope. Show existing decisions in later reviews. Reopen only
materially changed choices. Record an explicit exception with its rationale
and covered differences so it expires with the selected release.

At Phase close reconcile all outstanding differences, including removals and
reversions. Before upload read the manifest from the actual packaged CAR and
refresh the stable predecessor. A matching contract reuses the reviewed result.
If either side changed, compare again and route only the new impact through
review or repair. Preserve applicable compilation and test results when
distribution metadata alone changes.
