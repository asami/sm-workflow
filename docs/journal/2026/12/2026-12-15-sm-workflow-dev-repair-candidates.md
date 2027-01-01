# sm-workflow-dev repair candidates — 2026-12-15

This journal covers design problems exposed by the development checkout's
own build and fixtures. A shared dependency may own part of the correction.

## 1. P17-07 — BSP discovery can invalidate its own workspace

### Why this build exposes the problem

The root [build.sbt](../../../../build.sbt) declares `scalaLintConsumerInput`
under `scala-lint-rules/consumer-input`. Both source sets come from the
sibling `fixtures/no-project-config` tree. The module therefore needs
neither a tracked local `src/` nor its own `build.sbt`.

CNCF's scope-v7 module detection in `3e3183e2` infers module roots from
tracked source and build paths. It misses this layout. An sbt refresh of
`consumer-input/target/` can then change the workspace fingerprint through
the update cache or dependency-position metadata alone. BSP discovery can
therefore stop the [Metals repair path](2026-12-10-worktree-scala-repair.md)
before a Quick Fix is requested.

This is a plausible explanation for `stale-workspace-after-bsp-discovery`.
The current result does not identify the differing paths. A failed
observation also produces the same status. Check these possibilities
separately before attributing the failure to a particular cache file.

### Proposed correction

Keep this fixture representative of projects with external source roots.
Adding a dummy source or hard-coding two cache filenames would conceal the
missing module information. Ignoring every directory named `target` could
hide real sources.

Have CNCF use resolved sbt module bases and output roots for the same
checkout in both compiler capture and BSP discovery. Bind the same output
mapping before comparing observations. Exclude transient output while
retaining tracked inputs, source and build files, links and workspace
boundaries. Report changed relative paths and the kind of difference, or
the observation error when comparison was impossible.

In sm-workflow, distinguish a failed discovery before Metals launch from
an uncertain edit. Preserve the compiler diagnostics and attempt history.
When the candidate is confirmed unchanged and no edit started, allow the
same Step to continue to the next applicable repair route. Recheck actual
input changes before applying any suggestion.

### How to qualify the correction

1. Exercise the real consumer module layout with a failed compile. Compare
   the compiler observation, the pre-discovery observation and the
   post-discovery observation separately. Include a refresh of
   `target/sbt-cozy/generation-state.properties` as a separate case.
2. Refresh only the consumer module's sbt update caches. Verify stable
   candidate identity, correct BSP target selection and a Metals request
   for an eligible diagnostic.
3. Change a fixture source or the root build definition and verify that
   stale edits are rejected. Simulate an unreadable observation and verify
   that the failure reason distinguishes it from an actual input change.
