# FixCheck and structured failures — 2026-12-16

[Phase 22](../../../phase/phase-22.md) owns the repository-wide cleanup and
the RepositorySync continuation. [Phase 29](../../../phase/phase-29.md)
owns the additional lint rule. The reasoning below guides both phases.

## Model absence and retain structured failure information

An `Option.get` makes absence an exception and loses the reason the value
was required. First make absence explicit in the model and control flow.
Use the domain's normal empty branch when absence is valid. If the operation
needs the value to proceed, express the failure at that boundary using a
typed `Consequence` with the applicable taxonomy, cause and facets. Prefer
an existing named error helper and extend the structured vocabulary when
the domain needs a new error category. Keep exceptions at contract or
unrecoverable boundaries described by the shared rules.
[Structured Failure Rule](../../../../RULE.md#structured-failure-rule)

The same reasoning applies to test setup and assertions. For example,
`getOrElse(fail("missing fixture"))` replaces one escape path with another
and leaves only prose about the cause. Have setup produce a typed value or
a structured failure with the relevant fixture identity. Have the executable
spec assert the expected result with existing matchers or specification
vocabulary. The lint extension should use resolved symbols and overloads
to detect string-only test `fail(...)` calls, including aliases, while
preserving valid structured builders and unrelated methods with the same
name. Reuse the existing `NoOptionGet` check for unsafe extraction.
[Scala lint profiles](../../../spec/scala-lint-profiles.md)

## Defer one failed FixCheck in RepositorySync

A RepositorySync run can encounter lint debt after it has resolved merge
conflicts and obtained valid check results. An explicit deferral at that
point lets the same Session keep the candidate and complete its remaining
obligations. The setting applied at Start is useful for new runs. Changing
it mid-run would make the stored check selection ambiguous.

Record the user's reason and decision against the current Session,
candidate and retained FixCheck failure through the existing public
validation continuation. The original result and diagnostics stay attached
to the attempt as a failure. The final validation summary shows that
FixCheck was deferred, while the other checks and review retain their normal
acceptance criteria. A different candidate needs its own decision. This
gives stabilization a traceable cleanup scope and keeps the normal FixCheck
policy in effect for later runs.
[RepositorySync validation continuation](../../../spec/repository-sync-validation-continuation.md)
