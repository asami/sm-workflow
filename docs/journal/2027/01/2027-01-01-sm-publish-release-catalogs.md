# Why sm-publish needs separate build and publication inputs

2027-01-01 · Design rationale for [Phase 39](../../../phase/phase-39.md)
and its [acceptance cases](../../../phase/phase-39-checklist.md).

## The release can change its own candidate

The sm-workflow 0.1.2 release exposed a circular requirement. The artifact
must exist before its catalog can describe it, yet the release commit must
include the catalog. The six changes selected for validation became seven
when the generated component YAML was staged during FULL. The runtime
compared the whole index with the original candidate and returned HTTP 409.
The commit helper also required an empty initial index. Both checks protected
legitimate assumptions at different points in the process.

The seventh file was `src/main/catalog/car/org/simplemodeling/textus/textus-sm-workflow.yaml`.
The shared `repository/catalog/index.json` belongs to the distribution
repository. Its failure mode is a lost update or stale public listing.
Treating both files as Git inputs would couple a project's validation to
releases by other projects.

## Assign ownership by the effect of a file

| Role | Examples | Decision |
| --- | --- | --- |
| Build input | Source, CML, release version, plugin and dependency pins, packaged resources | Changes can affect compilation, tests or the packaged ABI. Use the producer's actual input declarations. |
| Generated source metadata | CAR/SAR catalog YAML, CNCF's tracked runtime catalog | Declare the output path in preview, verify its contents after packaging and include it in the release commit. |
| Distribution artifact | CAR, SAR, JAR, POM, checksums, individual catalog and sidecars | Stage the selected files privately, then verify the exact released version at origin and through the public resolver. |
| Shared publication state | Repository index, runtime recommendations and mutable Maven metadata | Merge authorized changes into the current destination state after their prerequisites are available. |

A file can have two roles. If a producer reads its catalog during packaging,
treat that use as a build input. A path-based exemption for every catalog
would miss this case. An unlisted write needs investigation before promotion.

## Build once and commit the verified output

The `sm-publish` skill presents the plan and relays the user's decision.
The runtime retains typed per-project selections and progress in the release
Session. A single preview can describe outputs by producer, destination and
coordinate even when their bytes depend on the build. The preview should
distinguish existing work awaiting a purpose-specific commit from release
metadata generated later.

Cozy owns catalog generation. Its `RepositoryArtifactPublisher` can write
both a project catalog and a warehouse copy and update the repository index.
sbt-cozy exposes the selected build and packaging outputs. CNCF supplies
typed execution and Git operations. sm-workflow coordinates these operations
and decides which validation evidence applies.

1. Start from the synchronized revision. Apply the selected version and
   dependency declarations. Retain the candidate used for validation.
2. Keep packaging output under the task's staging root. For source-writing
   hooks, direct output to staging or defer the hook until validation results
   are collected. Avoid changing the live index to communicate progress.
3. Verify the generated metadata against the artifact and predecessor.
   Check the actual embedded ABI against [the early comparison](2027-01-01-early-car-abi-compatibility.md).
   Reuse the applicable result only within its approved scope. The 0.1.2
   exception for differences from 0.1.1 expires with that release.
4. Reconcile the final delta with the validated inputs and expected outputs.
   If the only additions are verified metadata, review that delta and retain
   existing build results. A changed input invalidates the affected checks.
   Use the normal commit operation to stage the exact final paths once.
   Record its resulting revision before any remote publication.

For ordinary Maven libraries, commit release declarations before the
producer's publish task. For a product with a source catalog hook, generate
its source metadata locally before the release commit. CNCF's tracked
`src/main/warehouse/repository/textus/runtime-catalog.yaml` and the
distribution copy must agree. Verify the CNCF–Cozy pair through the resolver
used by the next consumer. An old public compatibility catalog can make a
published pair appear unregistered.

## Promote shared records without a manual queue

Project-specific upload lists can be prepared independently. A complete
index built from an earlier snapshot can overwrite a later project's entry.
Retain an intended entry update per component, including its expected prior
selectors. Group ready changes by destination and key. Read the latest origin
object, apply those updates and use its ETag as the write precondition.
A changed ETag calls for a fresh read. Preserve independent additions, accept
an already applied update and surface a conflicting promotion of the same
entry. Avoid a global lock or cross-chat handoff for each writer.

The release example starts with 18 entries. Adding CBD Support and Fact Lens
raises the count to 20. Promoting SmWorkflow changes two selectors without
changing the count. A count-only check would miss an obsolete recommendation.
Compare each identity, recommended version and latest stable version with
its individual catalog. Preserve unrelated entries and prior versions.

## Public visibility and recovery

CloudFront can return an older index even after the origin and individual
catalogs are current. Include exact invalidation paths in the initial plan.
Coalesce updates to `/repository/catalog/index.json` after a publication
wave. Promote a prerequisite runtime catalog earlier when downstream
resolution depends on it. Keep each cache request scoped to approved paths.

Record the origin write, invalidation request identity and completion,
ordinary public readback and requested GitHub push separately. On resume,
reconcile an uncertain effect with the destination before issuing it again.
A stale response leaves visibility pending even after invalidation completes.
Verify through the ordinary URL without a cache-busting query or a seeded
local catalog. A pending edge refresh or failed push requires only the
remaining delivery work.
