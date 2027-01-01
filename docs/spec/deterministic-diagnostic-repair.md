# Deterministic diagnostic repair: initial admission boundary

A producer supplies a diagnostic with its identity, source URI, candidate revision,
UTF-16 range and document version. Before source reaches a transport, the caller
must supply an exact owner-authorized URI selection and the current document text;
the adapter checks that selection against the diagnostic and validates its range.
A URI prefix alone does not authorize a file. The resulting patch retains the exact
snapshot, revision and diagnostic. The caller must recheck the current candidate
and authority at application and preserve normal admission, validation and rollback.

An explicitly registered rule must attest the diagnostic and proposed edit shape
against that snapshot. A title alone grants no authority. Multiple admissible
actions are ambiguous and yield no patch.
Edit count, action count, replacement size, UTF-16 positions and overlapping edits
are bounded. Unsupported command, disabled or unresolved alternatives are ignored;
malformed protocol responses are distinct from no usable action. A fixture rule
in the executable specification demonstrates the boundary only.

The Scala adapter negotiates literal code actions, versioned document changes and
UTF-16 over an injected transport. It accepts one matching TextDocumentEdit or a
single-document legacy change bound to the opened snapshot. It rejects resource
operations, mixed representations, wrong document versions, annotations, snippets,
commands and unresolved actions. Host transport owns deadlines and frame-size
limits. The adapter does not launch or install Metals, import a build, apply edits,
or authorize a process. Disabled, unavailable and unsupported services return a
fallback outcome. The fixture is not evidence of an installed Metals server.
Other language adapters are deferred. See the [Metals editor integration guide](https://scalameta.org/metals/docs/integrations/new-editor/)
and [LSP 3.17 specification](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/).

`validation.metals` in `project.yaml` is an optional mapping; unknown and null
fields are invalid. `enabled` defaults to true; `timeoutMillis` defaults to 30000
(1–60000), `maxEdits` to 32 (1–256), `maxActions` to 64 (1–256), and
`maxReplacementChars` to 65536 (0–1048576). Optional `serverIdentity` is a logical
registration name, not a path or execution authority. Enabling policy grants no
execution or workspace authority. An explicit `enabled: false` disables the route.
The ordinary Phase repair route consumes this policy as described below. Host
registration remains separate from project configuration.

## Fixed Metals process and ordinary repair

Ordinary Step repair uses the retained formal compiler failure. A Compile,
TestCompile, or proven compiler-only Test/TestOnly failure can supply multiple
concrete Scala diagnoses. The runtime checks the selected receipts, complete
capture, diagnosis locations, Step-owned staged source and the current source
bytes before invoking a tool. The existing deterministic compiler recipe has
priority. Metals then requests a bounded quick fix for one admitted diagnostic
and gives preference to the production repair recipe when applicable. The
recipe decides which returned edits are safe to apply. A concrete diagnostic
outside that recipe can still receive a Metals request.

### Order of compile repairs

Each means of repair is followed by its own compilation, so its effect is known.
AI receives only the errors that the tools leave.

1. The candidate passes the ordinary Scala cleanup and is compiled.
2. After a compile error, the fixed rules correct what the compiler message
   alone determines, and the source is compiled again.
3. Metals proposes an edit for one admitted diagnostic, and the source is
   compiled again.
4. The local model does the same, then the free allowance, then the caller.
5. When the source compiles, the other checks and the review follow.

The fixed rules cover an invalid literal import, unused imports on complete
ordinary lines, and procedure syntax whose signature is on one line. All
messages of one file are corrected in one edit. Scalafix has no stage between
Metals and the local model, because its rules do not address type errors.
Retained Scalafix attempts of earlier builds are still read and completed.

A repair is kept when it reduces the errors, also when some remain:

- fewer errors remain than before; or
- every earlier error is gone, and the edited files have no error, although
  other files show their first errors; or
- the earlier errors were syntax errors, they are gone, and the compiler now
  reports type errors that they had hidden.

After any other repair, the runtime restores the source to its state right
before that repair and records `ordered-compile-repair-restore`. This covers
edits by AI and by the caller. When a file has changed since the
check, nothing is taken back, and the repair goes on from the current source. The next request names the routes whose edits were taken back.
The runtime does not ask an automatic route again for that failure. An edit whose
parts came from the local model and the free allowance counts for both. A repair
that adds or deletes a file or changes a file mode stays, and the next repair
continues from it.
A failure other than a compile error keeps the existing rollback.

The Scala cleanup, with Scalafmt when it is on, runs for every candidate and so
also before the compilation of a repair. The checks therefore run on the formatted
source, and formatting needs no compilation of its own. The next repair receives the
formatted source, and the lines of a compile error refer to it. A file with a syntax
error is left as written, and it is formatted in the run after its correction.

A workspace bind refusal before BSP discovery retains the cause and records
that the tool was unavailable before launch. Version 3 Metals records can carry
the exact prelaunch snapshot refusal as `unknown`. With no recorded process,
discovery or edit effects, ordinary Advance preserves that receipt and continues
with the original diagnostic through the remaining repair routes after verifying
the retained check, current candidate and staged source scope. It skips Metals
for that retained failure. Missing receipts and unconfirmed process termination
or file effects still pause the attempt.

If linear Phase-planning commits move HEAD after that specific prelaunch
refusal, Advance can bind a new RepairStep to the current HEAD and index.
Each intervening commit must stay outside the selected Step and its bound
documents, and the staged Step changes must retain the same paths, modes
and bytes. The original failed check and tool receipt keep their original
candidate. The new assignment uses that diagnostic with the proven current
workspace. It proceeds to normal candidate inspection and validation after
repair.

The checkout's `target/sm-workflow/logs/ai-opportunities.jsonl` records the
routing evidence for diagnostic repair, semantic repair and review. Each event
carries a Session, an opportunity ID derived from the originating validation or
assigned work, a route and an attempt. The candidate tree identifies the source
seen by that event. Events from different validations can refer to the same
tree and still belong to different opportunities.

Candidate, selection, skip, dispatch, observed launch and result are distinct
facts. Provider results retain the disposition and a bounded reason when the
provider supplies one that can be classified. A route may never be evaluated
if an earlier route succeeds. The report includes only retained observations.
For a fixed compiler tool, a process launch proves that the companion ran.
Its result and subsequent revalidation establish what happened to the repair.

| Decision | Examples of retained reasons |
|----------|------------------------------|
| Retained validation | `unsupported-check-kind`, `selected-receipt-mismatch`, `dependency-validation`, `validation-outcome-not-repair-required` |
| SBT capture | `process-capture-missing`, `process-capture-truncated`, `process-capture-incomplete-or-invalid` |
| Diagnostic evidence | `executed-test-failure`, `test-compilation-block-not-proven`, `no-scala-compiler-diagnostic`, `non-concrete-compiler-location` |
| Candidate and material | `compiler-source-not-owned`, `compiler-source-not-staged`, `candidate-validation-lineage-mismatch`, `compiler-position-invalid`, `compiler-material-too-large` |
| Current staged source | `candidate-branch-changed`, `candidate-index-observation-unavailable`, `candidate-index-changed`, `compiler-source-not-staged-regular-file`, `compiler-source-preflight-rejected`, `compiler-source-not-utf8`, `compiler-worktree-source-changed` |
| Metals policy and process | `project-policy-disabled`, `fixed-provider-unavailable`, `fixed-process-admission-rejected`, `no-action` |
| Scalafix settings | `scalafix-disabled`, `scalafix-configuration-read-rejected`, `scalafix-context-override`, `scalafix-rule-selection-invalid`, `scalafix-configuration-too-large`, `unsupported-scala-dialect`, `procedure-syntax-removed` |
| Scalafix process and edit | `fixed-process-admission-rejected`, `no-actionable-edit`, `edit-outside-allowed-diagnostic-recipe` |

When another diagnostic is eligible, a single diagnostic's source rejection
is retained as `diagnostic-excluded`. Dispatch admission, observed launch,
eventual outcome, application and revalidation are separate facts.

The standard assembly requests the CNCF fixed Metals and Scalafix recipes.
An explicit host binding has precedence. Otherwise CNCF selects the named
executable from the launcher environment PATH for its packaged recipe.
The PATH recipe retains the admitted program identity and leaves the installed
tool version unreported when the tool response does not supply it.
`sm-workflow.configuration.missing` accepts `error` (the default) or `continue`.
An enabled, applicable tool missing from PATH is a known prelaunch configuration
gap. `continue` permits the already available ordered Scalafix or ordinary
repair route. If there is no available alternative, the operation returns an
error. This policy does not cover Metals, Scalafix and Scalafmt; see the next section.
The same policy applies to an unavailable fixed publication program or
workspace needed for artifact applicability, which has no fallback. Explicit
disablement, untrusted input, permission denial, observed tool failure and
unknown execution are handled by their existing rules. The runtime emits the
configuration decision and available alternative before executing it.

To inspect a retained run, use the caller's Python runner:

```sh
scripts/native-goal-command.py routing-evidence --session-id <session> \
  --log <checkout>/target/sm-workflow/logs/ai-opportunities.jsonl
```

The `opportunities` view groups the route attempts and events by opportunity.
Use `--caller-state` with a retained caller snapshot to include Codex launch
receipts and in-flight observations. To read older events, pass
`repair-events.jsonl` through `--log`. Repeat `--log` if a Session spans both
files. Older events carry the associations and launch evidence available at
the time of recording.

The production rule selects the Scala action introduced in
[Metals 1.5.3](https://scalameta.org/metals/blog/2025/05/13/strontium/#remove-invalid-imports-code-action)
and implemented by [RemoveInvalidImportQuickFix](https://github.com/scalameta/metals/pull/7416).
The admitted subset is one unindented, simple qualified import, such as
`import scala.DoesNotExist`, followed immediately by LF. A complete Scala 2
diagnostic must identify `object DoesNotExist is not a member of package scala`,
echo that exact line and point its caret at either the package owner start or
the missing final name start. The original diagnostic range must match that
observed caret; the LSP range separately covers the missing final name. Only blank,
simple package, simple import and closed header comments can precede it. Aliases, selector groups,
wildcards, comments, CRLF and other source shapes use ordinary repair. The action
must have kind `quickfix`, title `Remove invalid import of 'DoesNotExist'`, one
edit deleting exactly that import line including LF, and no command, unresolved
data, annotation, resource operation or other edit. Scala 3.3.8 also admits the literal missing qualifier form
`import MissingPackage.Member` only when the E006 header, URI, source echo,
caret span and missing-name message authenticate that exact qualifier. Its
normalized Metals selection covers the missing qualifier; the same exact
whole-line deletion and candidate-bound transaction apply. Competing eligible actions
yield no proposal. The diagnostic, title and edit are checked together; the
title alone is insufficient. Java-only missing-override actions are excluded.

Omitting `serverIdentity` selects the fixed `scala-metals-1-5-3` provider.
An explicit identity must match that provider.
The host must separately register capability `sm-workflow-metals` for this
Component with one fixed executable recipe, the shipped
`sm-workflow-metals-bridge.py` companion itself as the absolute `executable`,
with `fixedArguments: []`, `argumentTemplates: [[]]`, no caller working
directory, input files, resource trees or output artifacts. The companion's
explicit `#!/usr/bin/python3` shebang and installed mode 0755 are part of this
fixed payload contract. Registering a generic Python interpreter with the
companion as an argument is rejected by CNCF's direct-effect policy. The host
fixes `SM_WORKFLOW_METALS_SERVER` to an absolute executable wrapper for its
chosen provider. The wrapper receives no caller arguments. The companion is
included in the component's `META-INF/sm-workflow` source distribution; this does
not install it or change a shared CLI. Host registration and deployment are
explicit prerequisites, and no direct process fallback bypasses admission.

The component submits one finite JSON input through protected CNCF
`process_exec`. Input and stdout are limited to 1 MiB each, stderr to 64 KiB and
the WorkArea to 4 MiB. The whole LSP exchange shares `timeoutMillis`; CNCF adds a
bounded launch and termination allowance. The companion starts the host-fixed
provider with an isolated temporary directory inside the CNCF WorkArea. It writes
only the selected source as `Main.scala`, opens that URI, negotiates UTF-16 and
literal code actions, and requests only quick fixes. It never copies a build or
imports a repository. Server requests, including `workspace/applyEdit` and command
execution, receive an unsupported-operation response. Frame size, cumulative
provider output, frame count and JSON fields are bounded. Provider edits must
name the isolated opened URI before translation; an edit naming the original
candidate URI directly is incompatible. Scala then applies its exact rule and
native source admission to the translated proposal.

The companion closes the document, sends shutdown and exit within the same
deadline, terminates and waits for the provider process group, closes pipes and
removes its isolated directory. CNCF retains ownership of the outer process
lifecycle and WorkArea. A missing provider, deadline, incompatible encoding or
framing, unsupported action or disabled configuration produces no patch.
Admission rejection is distinct from an uncertain process effect. Native intent
and result receipts retain the candidate/check relationship, typed outcome and
bounded actual captures. An intent without a result, or unconfirmed termination,
pauses the original attempt and cannot redispatch it.

An eligible proposal passes the existing native file update, candidate admission
and revalidation. Replay checks the same pure allowlisted transformation against
the original authenticated diagnostic and bytes without contacting the provider.
Failed revalidation uses the existing exact rollback and ordinary repair route.
`DeterministicRepairSpec` contains controlled-LSP subprocess cases using the
production companion and CNCF admission, including normal lifecycle, timeout,
encoding and framing failures, direct candidate URI, unowned edits, commands,
ambiguity and unavailable provider. These fixtures do not establish a deployed
Metals build connection; qualification against real projects is post-release.

## Native terminal LF proposal

The `terminalLf` recipe proposes removal of extra terminal LF characters in a
handwritten, owned Scala document, preserving one final LF and every preceding
character. Nonempty content, no NUL, a matching range and an exact revision and
version are required. This narrowly follows the byte-level correction described
in [the normal typed Git workflow](normal-typed-git-workflow.md); application
still requires its own byte, file-mode, ownership and validation checks.

`phase-review` and `terminal-lf` are internal normalized identities, not external
compiler or Git diagnostic codes. A trusted caller must project an actual review
finding, supply its retained evidence reference, determine handwritten ownership,
and bind the exact range to the snapshot. The data constructor does not verify
those claims. The returned action separately records the native recipe and evidence
reference and passes the existing admission boundary; it neither applies a patch
nor proves a check succeeded.

Ordinary Step repair selects this recipe only from a retained, admitted original
independent `ReviewStep` repair verdict with `completionConditions.kind` equal to
`terminal-lf`, exactly one finding and exactly one literal owned handwritten Scala
path. Its original candidate, passed selected checks, retained result reference,
repair generation and single open review issue must agree. The runtime preserves
the original candidate/check context only for that eligible completion shape,
then authenticates the staged regular UTF-8 file and current worktree bytes through
the shared source proof. Multi-file completion conditions retain their ordinary
semantic repair path. Other unresolved findings prevent the automatic edit.

The edit uses the existing compare-and-set transaction, fresh candidate admission
and selected checks. A failed revalidation restores only the exact applied blob
through the existing rollback. A successful edit requires a fresh independent
Step review. The original verdict does not accept the changed candidate.
## Scala 3 Circe error member

`circeErrorMessage` proposes replacing only the member `message` with
`getMessage` on the exact line `.fold(error => fail(error.message), identity)`.
The trusted caller must bind a Scala 3 `E008`, its exact diagnostic text and
`io.circe.Error` receiver type to the same owned handwritten snapshot and member
range, together with the actual compiler receipt. The implementation rejects
different line shapes and a line inside a comment or string. Its conservative
lexical scan can reject valid Scala containing uncertain character literals.
The diagnostic retains the compiler identity; separate native provenance records
the recipe, compiler major version, receiver type and evidence reference. A caller
must authenticate the receipt and type: constructing the projection is not proof.

The retained Phase 6.11 evidence contains the actual [E008 diagnostic](../../target/sm-workflow/runtime-phase-6.11-restart-20261106/target/sm-workflow/tasks/phase-6.11-restart-20261106-01a1aee5/298-b5-advance-after-artifact296/response.json)
and the [authored replacement](../../target/sm-workflow/runtime-phase-6.11-restart-20261106/target/sm-workflow/tasks/phase-6.11-restart-20261106-01a1aee5/302-b5-circe-diagnostic-compile-repair/result.json).
The [subsequent run](../../target/sm-workflow/runtime-phase-6.11-restart-20261106/target/sm-workflow/tasks/phase-6.11-restart-20261106-01a1aee5/309-b5-advance-after-artifact307/response.json)
passed compilation and ran 11 tests, with 10 successes and one separate fixture
failure. A [later candidate](../../target/sm-workflow/runtime-phase-6.11-restart-20261106/target/sm-workflow/tasks/phase-6.11-restart-20261106-01a1aee5/314-b5-advance-after-artifact312/response.json)
also included another repair and passed all 11 tests. These observations do not
establish live execution of this recipe.

### Bounded Task and FIX repair

`sm-test-fix`, `sm-review-fix`, `sm-goal-task` and `sm-delegate-task` apply the
same Circe recipe to their own failed compiler receipt. The candidate, ownership,
echoed line and exact member position must match. The runtime records the write
intent, installs the edit and returns to candidate inspection. It uses no
provider, reports no condition as satisfied and changes no repair counter. The
original checks then run on the new candidate.

### Ordered Phase Step repair

After the normal repair reservation, the Phase attempts the initial compiler
recipe before issuing semantic repair. It requires a completed typed failing
SBT receipt, both complete output streams, a single matching diagnostic and
compilation failure, and exact agreement between the compiler's echoed line,
the staged UTF-8 blob and the same file in the worktree. The file must be an
owned regular Scala source in the selected Step, with the checkout, index and
validation bound to the retained candidate. Missing evidence leaves the normal
RepairStep available.

The runtime records the file-update intent before invoking the managed File
compare-and-set and records the returned outcome separately. An applied edit
goes through normal candidate inspection and the selected validation chain. If
that revalidation formally fails, rollback compares the changed blobs with the
recorded diagnostic patch and any subsequent managed Scalafix, source-history,
or Scalafmt writes. Each subsequent write must extend the previous exact bytes
for that file. The resulting set of paths and byte digests must match the
failed index. Rollback restores the original bytes with conditional writes,
stages those files through their selected Git programs and verifies the original
index and HEAD. The failed
diagnostic and validation remain available to the normal RepairStep or Human
decision. A missing effect result or a rollback conflict retains the actual
state for resolution. The runtime makes at most one automatic compiler
correction attempt per Step in this initial route and preserves the normal
repair budget and independent review.

The local compiler route runs before semantic repair on the supported retained
compiler failure. The retained lint and terminal-LF recipes also remain
available for their respective ordinary repair stops. All routes retain their
original receipts and bounded transaction accounting.

## Retained read-only Scalafix correction

A normal typed SBT `FixCheck` already runs the host-admitted check program.
`GoalPhaseNativeValidation` retains an optional per-check attestation from that
actual observed target's `SbtLintInput`; it never rereads current configuration to
authorize an older result. The supported recipe requires the shared lint input
identity/revision, the exact Git base, a selected `RedundantSyntax` rule,
`RedundantSyntax.finalObject = true` and
`RedundantSyntax.stringInterpolator = false`. Historical receipts without an
attestation retain their previous meaning and use ordinary repair. The native
attempt chain permits an attestation only beside its own newly observed receipt
and preserves the exact previous attestations during reconstruction.

Only one complete, failed ordinary FixCheck with complete nontruncated stdout and
stderr, a successful check prefix and no unresolved execution uncertainty can
supply a proposal. The accepted tool output is one unified diff naming the exact
absolute source path and `<expected fix>`, with one hunk and three context lines.
The parser binds every old/context line and hunk count to the original candidate's
staged UTF-8 text. It accepts a single deletion of the `final ` prefix from a
simple `final object Name {` or `final object Name {}` declaration, including
optional space indentation; all other characters remain exact. The source must
be at a lexical code position, an exact Step-owned handwritten regular Scala file
under `src/main/scala` or `src/test/scala`, and match current worktree bytes.
Generated path segments, additional edits/diffs, unknown error lines, clipping,
stale bytes and absent or disabled rule configuration yield no proposal.

This route launches no additional formatter or process and copies no checkout.
The existing transaction records intent/result, performs the byte-checked update,
and uses ordinary candidate admission, selected revalidation and exact rollback.
When only a durable reference to the check output is kept, the parser reads the
complete output once, at receipt, and stores its bounded proposal with that
reference. Replay derives the same token deletion from the retained original
output or stored proposal and the attestation, without rerunning FixCheck. An
ineligible proposal retains ordinary repair and the normal AI fallback. A failed
revalidation retains its actual failure before restoring the applied edit.

`DeterministicRepairSpec` defines isolated normal runtime fixtures with pinned
`sbt-scalafix` 0.12.1, actual typed FixCheck output, successful revalidation and
independent compiler failure followed by rollback. Separate terminal-LF fixtures
cover an admitted original independent verdict, fresh checks, rollback and the
unchanged multi-file fallback. Pure capture fixtures cover unavailable rule
configuration, clipped output, extra edits, stale bytes and historical decoding.
These executable specifications require execution to establish qualification;
production project qualification remains a separate post-release activity.

## Switches of the source tools

`project.yaml` switches each tool separately:

| Setting | Default |
|---|---|
| `validation.metals.enabled` | `true` |
| `validation.scalafix.enabled` | `true` |
| `validation.scalafmt.enabled` | `false` |

When a tool is on and does not work, the command ends with an error. The error
names the tool, the reason and the setting that switches the tool off. No work is
issued. After the repair of the tool, or with the tool off, the next Advance
continues at the same place.

- Before a candidate is recorded, Scalafix and Scalafmt each run once on a fixed
  correct source. A failure there is therefore a failure of the tool. Scalafix
  takes part when a [rewrite applies](#ordinary-scala-cleanup). A rewrite that the
  project selects needs `build.scalaVersion`.
- Metals is tried when a compile error reaches it. A missing program or grant, a
  refused build connection and a failed start are such errors. An answer without
  an edit, a proposal that sm-workflow does not accept, a timeout for one source,
  a source without a single build target and a source with a syntax error are not.

A project without `project.yaml` has selected no tool. There an unavailable tool
is recorded and the next means of repair follows. Scalafmt formats only the
files that a candidate changes; no whole repository is formatted.

## Ordinary Scala cleanup

Candidate inspection can run allowlisted Scalafix rewrites, the existing
source-history normalizer, and Scalafmt before staging and final validation.
It uses selected, changed, handwritten Scala files. The formatter uses the
resolved project configuration and a second preview of the proposed bytes
to confirm idempotence. The existing history selection governs normalization
and conformance, including an explicit `none` override.

The host registers the fixed `sm-workflow-scalafix-preview` and
`sm-workflow-scalafmt-preview` capabilities. The CAR contains their shared
companion at `META-INF/sm-workflow-runtime/sm-workflow-scala-tool-bridge.py`
inside `component/main.jar`. Install the executable from that resource and
register the fixed Java executable and pinned tool classpath file in the host's
recipe. The bridge previews one isolated file with Scalafix 0.12.1 or Scalafmt
3.8.6.

Set `validation.scalafix.enabled: false` in `project.yaml` to disable the
workflow's Scalafix previews and rewrites.
`validation.sharedScalaLint: false` continues to suppress these previews.
FixCheck has its own policy.

Scalafix has three uses. Each has its own default:

| Use | Default | Setting |
|---|---|---|
| Rewrite before a compilation: `RedundantSyntax` | on | `validation.scalafix.enabled` |
| Check of the own rules: FixCheck | on | `sm-workflow.fix-check` and its [narrower settings](goal-phase-validation-recovery.md) |
| Rewrite of a whole code base by a dedicated rule | off | select only that rule in `.scalafix.conf`; it runs inside FixCheck |

- sm-workflow owns the default rewrites in its packaged `scala-lint/scalafix/v1/default.conf`:
  `RedundantSyntax` with `finalObject` on and `stringInterpolator` off. Each item in the
  project's `.scalafix.conf` overrides it. FixCheck does not read this file.
- A rule that only the default selects runs for Scala 3.3.8 and 2.12.18, and does nothing for
  another or an unstated version. When the project itself selects the rule, that is an error.
- `OrganizeImports` runs only when a project selects it, and `RemoveUnused` has no
  stage of its own. Both need compiled information.

For `OrganizeImports`, the Phase route currently admits Scala 3.3.8, explicit
`OrganizeImports.removeUnused = false`, and a region of distinct named
`java` or `scala` imports. Declare the project's existing workspace-relative
compiler output roots as `validation.scalaLint.semanticdbRoots.compile` and,
where applicable, `validation.scalaLint.semanticdbRoots.test`. The Plan must
select the corresponding existing Compile or TestCompile program. The runtime
reuses an attributable successful compiler result with matching source and
SemanticDB digests. Otherwise it invokes the selected compiler once for that
scope and captures the result and any matching metadata separately. An
unconfirmed compiler termination stops the attempt for recovery; unavailable
metadata supplies no edit. It checks the candidate again before applying any
proposal and admits only import reordering with the surrounding bytes preserved.

## Source-local nullable boundary evidence

The baseline standalone Scalafix profile includes `NullableBoundarySemantics` and
`NullableBoundarySuppression`. The former recognizes a deliberately narrow
method boundary: one direct method-body `if` testing a stable parameter against
`null`, or a semantically resolved `java.util.Objects.nonNull(parameter)`, an
explicit `T | Null` parameter and a null branch that throws. The marker must be
the immediately preceding source line, for example:

```scala
// nullable-boundary: rule=NullableBoundarySemantics target=value boundary=interop normalization=reject-null justification=java-api
def length(value: String | Null): Int = if (value == null) throw new IllegalArgumentException() else value.length
```

`justification` is a nonempty author-supplied token; no tool creates or assesses
its truth. A recognized shape emits `VerifiedBoundary` at Info severity. This is
only evidence of the bounded syntax and resolved parameter/predicate, not proof
that the producer is nullable, the reason is correct, or the behavior meets the
contract. Unsupported, invalid, stale and misplaced cases emit warnings for
judgment. Other normalization shapes and nullable types are unresolved, not
accepted. The suppression audit reports a rule-specific suppression as a warning;
it uses the same Scalafix engine, which still owns its ordinary suppression
mechanism. A disabled rule, global suppression, missing SemanticDB or an absent
`VerifiedBoundary` record is not affirmative evidence. Workflow exception admission
must fail closed on absent, stale or unbound evidence; no runtime exception
admission is implemented by this step.

The existing changed-scope reporter emits a redacted structured diagnostic record
with rule, severity, exact one-based start and end positions, disposition, unknown
age and Scalafix provenance. It retains the previous text fields and blocking
policy. It does not itself establish historical age or prove that an exception is
admissible.

### Local qualification boundary

`DeterministicRepairSpec` defines disposable native CLI scenarios using Scala
3.3.8 and the current test classpath's Circe error class location. Both executed
typed SBT Test and observed an initial E008 failure. The pass fixture adopted
`getMessage`, revalidated Test with exit 0 and reached ReviewStep. In the rollback
fixture the same correction was followed by an independent ProductCheck failure
(exit 1), restoration of the original bytes and ordinary RepairStep. Retained
typed stdout and stderr evidence is under
`target/sm-workflow/work/native-cli/circe-native-pass-5034042719722502189/logs`
and `target/sm-workflow/work/native-cli/circe-native-rollback-4631855445124332056/logs`
(`10.stdout.json`, `10.stderr`, and `11.stdout.json`). Child SBT elapsed times
were 3290/2434 ms for pass and 3248/2443 ms for rollback; they describe only
these fixtures. Selected validation 1022 on tree
`7034b3bdf01efb2b48720dc54a5b7c0813f0cf3c` passed Compile, TestOnly (8 tests),
and FixCheck.

The standalone terminal-LF proposal test establishes only pure patch admission;
the ordinary-runtime fixtures above define its application and rollback checks.
A fixed, admitted provider seam is implemented above; the controlled
transport fixture does not establish actual deployed server behavior. The adopted
Plan defers qualification against deployed tools and real Scala 2.12/3 projects,
and production latency and AI-avoidance measurements. No Phase completion is
claimed by this local qualification.

Projects using managed ScalaDoc history can explicitly configure Scalafmt with
`docstrings.style = keep` to preserve that metadata. A formatter preview that
changes managed history or cannot be interpreted as valid history is rejected;
the workflow does not rewrite the header or override the project formatter.

### Retained Metals response

Each attempt retains the bounded provider stream in its private process receipt.
The capture records the exact received frame bytes as Base64 and the number of
bytes received and retained. It records the cutoff reason when the complete
response could not be preserved. The short diagnostic reports the failing LSP
stage and JSON-RPC code when available. Timing, sanitized server stderr and
negotiated capabilities are separate fields. Ordinary progress and route logs
refer to the attempt and do not include its private response.

BSP source discovery records workspace, candidate and source membership separately
from compiler-check configuration. A receipt without same-invocation compiler
evidence cannot establish correspondence to the failed check's module, source set,
Scala version, compiler options and classpath. Such observations retain membership
with receipt binding unavailable and do not authorize an edit. Historical v4
observations retain their original encoding; their `bound` field establishes only
the recorded source/candidate checks.

Goal Phase requests same-invocation compiler evidence for eligible local Compile,
TestCompile, Test and TestOnly checks, including ADMISSION. The managed intent
keeps its actual operation and selection. The CNCF completion identifies the
failing compiler configuration within that invocation. Executed test failures
and ambiguous compiler results do not authorize compiler repair. Legacy receipts
remain readable and require attributable compiler evidence and resolved outputs
for project-aware BSP binding.

The workflow verifies the receipt workspace and current candidate, then compares
the diagnostic source, physical build and module, project and source set, Scala
version, compiler options and ordered dependencies. Only the unique matched
configuration's class output can differ in position or presence. Both recorded
classpaths are preserved. BSP discovery is read-only.

After a confirmed pre-edit discovery failure, the workflow rechecks the retained
candidate and compiler inputs, retains the specific failure and continues ordinary
repair once. Changed inputs require current validation, and uncertain application
effects require reconciliation before another repair.

### Direct project-aware Metals application

An admitted V10 BSP discovery registration selects the project-aware repair route.
After deterministic recipes, the runtime saves the existing native Metals intent
and discovers the target for the actual owned staged source. A unique target is
eligible only after the failed compiler receipt and current workspace pass the
comparison above. Missing or ambiguous targets, unsupported diagnostics and an
unavailable compiler binding leave explicit evidence without an application.
The legacy companion and preview routes retain their original registrations and
wire formats.

After the failed compiler configuration binds to a unique BSP target, the
workflow checks the two fixed sbt meta-build inputs if `metals-prepare` is
registered. An admitted setup may prepare missing inputs once for this candidate
before Metals can apply a source edit. Preparation records its own outcome and any
created files. The completed check prefix in this route uses one primary sbt
build. Creating a meta-build file changes that build's inputs, so the workflow
refreshes the affected checks before selecting a diagnostic again. Pending checks
keep their original order and selection. The old
validation and the already charged repair remain visible. The fresh validation
uses the observed prepared files and stops if they change. A refreshed failure of
the same check reuses that repair. An unconfirmed preparation effect pauses the
workflow.

The runtime passes the verified opaque discovery selection and its matching
diagnostic to CNCF `metals_apply_attempt`, authorizing only that source path.
The host must separately register and grant `metals-apply`; discovery grants no
write authority. CNCF uses the actual worktree and fixed provisioned tools,
waits for a current matching Metals diagnostic and applies only a unique text
QuickFix. The consumer does not guess an import or resolve competing actions
by selecting the first item. Missing-type and missing-value messages retain
their compiler wording so that the selected diagnostic matches Metals.

The v6 native result retains the original compiler diagnostic, project policy,
available action titles and edits, exact pre-edit workspace/source/BSP evidence,
each actual process termination and capture, protocol failure and the observed
filesystem effect. Each changed file retains its original bytes as Base64,
original and post-application SHA-256 and the full applied diff. Unreadable
post-states retain the known original bytes separately. These serialized
observations cannot reconstruct a CNCF capability or opaque restoration receipt.

A completed application requires agreement between the supported diagnostic
recipe, single QuickFix, original staged bytes, observed preimage, full diff
and postimage hash. Project-dependent missing imports use the existing bounded
import-insertion rule. An empty action result, competing suggestions, a single
advisory alternative, unavailable context, timeout and execution failure remain
distinct outcomes. A failed, interrupted, out-of-scope or otherwise unqualified
changed result remains `unknown`, preserving its effects and preventing automatic
redispatch. An intent without a result also remains unknown.

For a verified application, the following deterministic transaction observes the
already-applied postimage through the managed File reader. It never invokes the
patch writer. Replay rechecks the original native validation, candidate and
diagnostic/action proof; a concurrent source edit is preserved as a conflict or
an admission stop. The existing candidate, formatting, validation and conditional
rollback chain then owns adoption. CNCF's application is not evidence that
Compile or TestCompile succeeded. A failed revalidation with a strict subset of
the original compiler diagnostics retains verified progress
and selects from the fresh residual diagnostics. Unchanged or regressed compile
failures are restored as described under the order of compile repairs. Other
failures enter conditional rollback, which restores only matching postimages, including
attributable subsequent cleanup, and preserves conflicting edits. The original
diagnostic and tool evidence remain available.

`DeterministicRepairSpec` specifies the direct evidence classifier and historical
codec compatibility. The explicit-only `P34MetalsRepairLiveSpec` consumes
`SM_P34_METALS_REPAIR_FIXTURE`, runs a real failed Compile and the production
discovery/application helper, observes the postimage twice without reapplication,
recompiles those bytes and checks an untouched second checkout. It retains its
actual receipts under `target/p34-metals-consumer/` when executed. This helper
qualification does not establish an ordinary installed Session's acceptance or
Phase closure.


### Explicit project-aware Scalafix qualification

`P34ScalafixRepairLiveSpec` is an explicitly selected executable specification.
`SM_P34_SCALAFIX_REPAIR_FIXTURE` supplies its disposable two-worktree manifest
(plan, workspace IDs, validation aliases, source, candidate, published CNCF
artifact SHA-256 and SemanticDB path). An optional
`warmValidationWorkspaceAlias` records a separate successful same-source
Compile that produces SemanticDB; it does not replace the strict failed Compile.
`SM_P34_E172_RECEIPT` supplies the retained P117-C2 response for the archived
replay. The specification checks mixed diagnostics, missing and stale actual
metadata, a real selected semantic correction, recompilation of the changed
bytes and preservation of the second checkout. These are consumer qualification
receipts; independent review and native Phase acceptance remain separate.

## Diagnostic evidence in ordinary repair work

When the tools cannot finish a repair, ordinary `RepairStep` work can
include `repairToolEvidence`. The record identifies the failed candidate tree
and validation source revision. Each observation identifies the retained
result, selected check, tool and outcome. It can include the original
diagnostic, an explanation or skipped rule, and observed suggestion titles.
The action titles and reason distinguish an empty list from rejected suggestions.

The workflow projects an earlier candidate's tool result only when the
retained application produced the candidate that failed revalidation. That
observation includes the new check reference, recorded exit code and whether
the workflow restored the source. The projection checks the current validation
revision, deduplicates by retained observation reference and caps the list.

Local LLM, verified free OpenAI API and eligible Claude Code requests receive
this record as context, and it is also available on the caller's typed work.
The ordinary provider admission and source checks still decide what can run
and which changes can apply. The next candidate goes through the usual Scala
formatting and validation. The v10 work request encodes the optional record.
Retained requests from prior wire versions keep their original payloads.
