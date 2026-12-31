# Phase 39: Formal Project Release Publication

Status: planned; execution not started
Planned: 2026-12-19 (Asia/Tokyo)
Schedule: after [Phase 15](phase-15.md), before [Phase 40.1](phase-40.1.md).
Checklist: [Phase 39 acceptance](phase-39-checklist.md)

## Goal

Provide one sm-workflow Operation, working name `publishProjectRelease`, to
formally publish a selected project release and its required publishable
dependencies to SimpleModeling.org, with a project-specific BoK as a future
publication destination. Reuse existing producer build, validation,
packaging and publication mechanisms. This is not RepositorySync, Phase 21 Git
catch-up, Phase 15 workspace upgrade, or a site-wide upload. Neither local
Phase closure nor Git synchronization authorizes publication.

## Operation options

Field names are provisional. Resolve and display effective values in the
preview and retained release plan. An omitted flag uses the documented
default; an explicit false is not treated as omission.

| Option | Default | Explicit alternatives |
| --- | --- | --- |
| `previewOnly` | `false`: output the full read-only preflight, then ask for one Human OK for the complete plan. | `true`: output the same preflight and exit without a prompt or any mutation. It is not unattended execution. |
| `autoCommit` | `true`: after the plan is approved, commit the listed in-scope changes without further per-project prompts. | `false`: require an explicit decision for each dirty project within the initial review; a generic OK does not supply a missing decision. |
| `publishDependencies` | `true`: prepare and publish required workspace dependencies recursively, dependency-first. | `false`: publish only the selected root; verify required dependency releases already exist without mutating dependency projects. |
| `stopOnUncommitted` | `false` | `true`: error if a selected input has pending changes; do not prompt or auto-commit. Takes precedence over `autoCommit`. |
| `stopOnUnpublishedDependency` | `false` | `true`: error if a required dependency release cannot be verified as already public; do not initiate recursive publication. Takes precedence over `publishDependencies`. |
| `onError` | `stop`: stop the operation on the first execution error and preserve receipts for explicit resumption. | `continue-independent`: continue only independent, already approved branches where safe. Never publish a failed project's consumers. Authorization, integrity and stale-plan errors always stop. |

These options do not authorize a release or publication outside the approved
destination and scope. In strict stop modes, detect the blocking condition
during read-only preflight before any relevant commit or upload. A verified
public dependency satisfies the root-only path; a missing dependency never
permits a broken release. With recursive publishing disabled, any dependency
discovery needed to verify the root remains read-only.

## P39-00A — Show the complete plan and get one OK up front

Before any commit, Git synchronization, release build, tag, upload or catalog
change, run read-only discovery. Output the complete release plan in human-readable
and retained structured form: root, recursive release order, every planned
project and artifact (including the already-public, verified-only or blocked
cases), exact versions, source refs and worktrees, destination and publication
route, pending changes per project (files/status and intended disposition),
and intended commit, merge, build, validation and publication steps. Include
effective option values and whether each came from a default or explicit
selection, release-pair treatment, blockers, decisions and any expected result
not knowable in preflight. Record exact inputs, a plan identifier and evidence
sufficient to detect changed refs or diffs. Do not fetch or write merely to make
a preview look complete; report anything not determinable.

In normal mode, show this plan once and ask for one Human OK covering the
listed preparation and public release effects. With `autoCommit=false`,
collect any explicit dirty-project selections in that same review; do not
apply a generic OK to unspecified changes. Decline, missing decisions or
a blocked plan cause no unauthorized effect. Once approved, execute the
listed steps without a routine second approval after synchronization. A
material deviation from the approved scope (changed pending diff, a different
release/dependency, destination, or unexpected merge requiring a new decision)
stops the affected release before further effects: regenerate the plan and
obtain a new OK if it is to proceed. Revision changes that are the expected
result of the listed commit or merge are verified and recorded, not a reason
to ask twice. Existing conflict and validation gates remain in force.

With `previewOnly=true`, return the same complete report and exit without
requesting OK and without commits, synchronization or publication. A subsequent
execution is a separate request and verifies that the reviewed inputs still match.

## P39-00 — Prepare approved local changes and merge before publication

Discover the root and its release dependencies recursively, then inspect each
participating project's source before mutation. By default, select the
registered main worktree on the machine running sm-workflow for each project
where a local main is available, and synchronize it with its configured GitHub
ref before publication. An explicitly supplied worktree selection overrides
this default; an explicit empty list selects GitHub only. Do not search
unregistered paths or silently ignore a configured worktree that is missing,
dirty, or on the wrong branch.

For uncommitted changes, the default is automatic commit through the existing
commit route for the participating projects and authorized change scope. If
`autoCommit` is false, apply only the per-project decisions collected in the
initial review. If `stopOnUncommitted` is true,
report an error without a commit or approval prompt. Preflight and log the
exact files/diff and commit per project. Ambiguous scope,
changed inputs, or lack of a safe commit stops that project and dependent
publication. Never sweep unrelated edits into a release commit. Auto-commit does
not authorize publication, extend synchronization permissions, or weaken
conflict and validation gates.

Invoke the existing `sm-repository-sync` merge route for each project with
a selected local worktree after its reviewed or explicitly authorized automatic
commit, if any. Reuse its authority, validation and
Continuation contracts for conflicts and synchronization. Read back the effective
remote and local release refs and record the verified result. A deferred, partial,
or failed sync is not a publication input, even if Phase closure succeeded.
Do not begin release publication or promote any artifact until this gate is
verified. With zero local worktrees, use the configured GitHub release inputs
without requiring a local commit or merge. Bind the verified synchronized
revisions to the approved initial plan and check the resulting release scope
before proceeding. Request another decision only for a material deviation.

## P39-01 — Plan the exact releases, without writes

Start from a selected registered root and release version. Resolve each release
input from the verified source selection and post-sync revisions from P39-00.
A local entry's branch name is not proof of identity. Record its canonical path,
repository identity, exact HEAD, worktree state and selected artifact provenance.
Never scan for, switch, or synchronize worktrees outside the resolved selection. Require an explicit source selection
when GitHub and a listed worktree still disagree after synchronization;
stop rather than publishing from either by precedence. Do not use dirty inputs.
Verify the selected input and artifact digest again before any public effects.

Traverse explicit release/build/assembly dependencies recursively;
reuse registered workspace relationships where applicable, but do not treat
a local checkout, local JAR or unrelated transitive library as a publication
instruction. Record version, source revision, dependency reason, artifact kind,
target coordinate or URL and destination per artifact. Traverse the same graph
for release execution when enabled, publishing required dependencies recursively before
their consumers and publishing the selected root last. Deduplicate shared
dependencies and identify newly required publication versus an already public
and verified artifact. A required dependency that is not verified blocks its
consumers; stop on a graph or revision change and recompute the plan. Verify external
dependencies as prerequisites; do not publish them. Report unresolved versions,
ownership, destinations, conflicting revisions and undeclared cycles before writes.
Run this discovery before the initial approval and reconcile it against the
verified post-sync results. Do not use a later plan to expand the scope of the
initial OK.

## P39-02 — Select the artifact-specific publisher

Classify each declared output from authoritative producer metadata, not file
extensions alone; a project may publish multiple kinds. Route component CAR
and subsystem SAR to their respective SimpleModeling.org Component Repository
paths and catalogs. A SAR must resolve its declared component releases. Route
ordinary JVM libraries to the configured SimpleModeling Maven-compatible release
repository with coordinates, descriptors and applicable checksums. Verify the
actual producer/destination configuration rather than inferring one storage
prefix from the public site navigation. Keep the destination selection separate
from source selection: qualify SimpleModeling.org first, without making a future
project BoK a prerequisite or an implicit alternate target. An unclassified or mismatched output
blocks rather than falling through to a generic upload. Reuse the
[Component Repository](https://www.simplemodeling.org/en/repository/index.html)
and existing producer tools as contracts to qualify, not as authority for a
particular production write.

## P39-03 — Treat CNCF and Cozy as a qualified release pair

Register an explicit joint release recipe for CNCF and Cozy, whose generator
and runtime dependencies may form a cycle. Do not teach the generic traversal
to ignore cycles. Pin the known compatible prior artifacts used to bootstrap
each build, the target pair of source revisions and versions, and the planned
build, compatibility and publication order. Use an isolated staging route and
verify the final pair can regenerate, build and load a representative output
without relying on the working tree or a hidden SNAPSHOT. Before updating
recommendation pointers, verify that the required artifacts for both sides are
available and that a clean consumer resolves the intended pair. Record any
artifact already published if the later step fails; do not call a partial pair
complete. Unproven bootstrap or mismatched pins blocks the pair. The recipe does
not prescribe unverified current release mechanics or change version policy.

## P39-04 — Execute, resume, and verify formal release

Before effects, verify the approved plan and the recorded synchronization results
still match revisions, artifacts and destinations and gate each publish on applicable producer validation.
Reuse an existing identical public version after readback; block same-version
content conflicts rather than overwrite. Record per-artifact receipts, digests
and published, already-present, blocked or partial status. On interruption,
reconcile actual remote state before continuing; avoid duplicate uploads, tags
or catalog promotion. Verify downloads, digests, catalog/metadata and clean
consumer resolution. Keep catalog changes and any cache invalidation scoped
to the approved plan; use no delete or broad invalidation. Use a non-production
target and simulated partial delivery for routine qualification. The normal path
from preview through verified completion uses deterministic operations and zero
AI calls. Stop for unresolved decisions instead of sending them to AI implicitly.
Measure build/validation time separately from orchestration waiting, repeated
work and AI calls when comparing against the manual multiple-project release.
Actual public
publication requires its own approved release, not this plan or a qualification run.
