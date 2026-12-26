# Phase 40: Shared Routine-Work Intake and Delivery

Status: planned; execution not started
Planned: 2026-12-19 (Asia/Tokyo)
Schedule: after [Phase 14](phase-14.md), before [Phase 38](phase-38.md).
Checklist: [Phase 40 acceptance](phase-40-checklist.md)

## Goal

Give repeated work discovered during ordinary development one place to be
captured, triaged and, when selected, turned into a reusable sm-workflow
Operation. Intake can start during earlier phases; the scheduled Phase delivers
a bounded first batch, not every future candidate. Do not hold the originating
Phase open merely because a reusable improvement was noticed.

## Intake and selection

- Record the originating project, Phase or Session, one concrete example,
  repeat frequency or evidence, manual and AI effort if known, inputs, outputs,
  authority and effects, and any existing Operation or possible owner. Separate
  what was observed from estimates.
- Deduplicate with the existing owner. If work is required for the current
  acceptance contract, keep it with that owner. Route runtime defects and
  difficult continuations to their existing owner, including [Phase 22](phase-22.md)
  where appropriate; do not transfer them by default. Keep publishing in
  [Phase 39](phase-39.md). Retain open items with a clear disposition.
- Select the first batch by recurrence, avoided AI or human work, and tractable
  verification. Reuse typed Operations, existing adapters and authority gates
  first; expose a skill only if it helps normal use. Use deterministic logic
  where rules are known and invoke AI only for a bounded judgment with an
  explicit handoff. Carry other candidates forward without broadening the batch.

## First batch — explicit Session cancellation and restart

Selected on 2026-12-22 for delivery before [Phase 25.6](phase-25.6.md).
Implement the shared Operations `cancelSession` and `restartSession` through
ordinary `sm-*` entry points. Start with `sm-repository-sync`, then qualify
`sm-goal-phase` and `sm-goal-task` with their respective owners. These are
planned Operations. [Phase 37](phase-37.md) supplies reconstruction both for
ordinary Advance and for a new Session. An unsuccessful Advance, elapsed time or repair limit never
selects cancellation or restart automatically.

Use Phase 37 for safe, bounded rework despite incomplete information.
Offer an explicit choice when the runtime cannot reliably determine how
to proceed or when continuing recovery would cost disproportionately more
than restarting. A missing temporary file or receipt alone does not require
a restart. The user decides whether to cancel or start again.

Users may also explicitly request a full redesign of a healthy GoalPhase
through sm-goal-phase at any point. No Phase 37 failure, cost threshold or
prior plan revision in the old Session is required.

### P40-01 — Cancel the selected Session

Resolve the target, expected revision, caller authority, reason and affected
children. Show completed work, active operations and unresolved effects.
On an explicit request, prevent new work and settle outstanding operations
through their owners. Reconcile Git, publication and other external effects
before releasing ownership. When an outcome remains unknown, report exactly
what needs reconciliation and prevent conflicting execution.

Record cancellation as a durable terminal outcome distinct from success.
Preserve available history, accepted results, unfinished work, working tree, index
and existing commits. Reject stale or unauthorized requests. Repeating the
same request returns its recorded outcome. Late results cannot reopen the
Session. Keep unrelated Sessions and sibling repositories independent.

### P40-02 — Restart from current state

After a [Phase 37 recovery error](phase-37.md#p37-03--resume-atomically-on-ordinary-advance),
show what survived, what is missing, what must be repeated and any effects
still awaiting reconciliation. Explain the unresolved decision or compare
remaining recovery effort with a fresh start. Identify estimates separately
from measured costs. Keep the current Session unchanged until the user
chooses an action. The explicit restart request can accept
loss of transient Session information such as intermediate reasoning,
temporary candidate paths or unavailable validation receipts. Preserve all
available evidence. Do not require a complete predecessor history or a
second confirmation for the same disclosed loss.

Start a fresh execution from the current authoritative inputs. Where progress
cannot be established, repeat the affected safe work from the earliest
unverified prerequisite, including the first Step if necessary. Missing proof
cannot count as success. Accepting gaps never authorizes loss of source edits,
duplicate external effects or bypassing required checks or authority.

One explicit restart request may include cancellation of the old Session.
Also support restart after confirmed cancellation. Once the old owner has
settled, use the workflow's normal Start checks to admit a linked successor
with a new ID. Re-evaluate current inputs, authority and outstanding work.
Reuse only evidence that still applies. Preserve available history and
enforce applicable budgets. Never repeat a completed commit, push or publication to reconstruct
progress. A rejected Start leaves the predecessor closed with an actionable
diagnostic. Repeating the request after interruption must find or finish
the same transition and create at most one successor.

For ordinary recovery, use the [Phase 37 assessment](phase-37.md#p37-01--reconstruct-obligations-from-retained-facts)
before issuing the successor's first work. For GoalPhase, reconstruct from
the selected plan, its checklist and execution options when supplied, Git and current work, available
checks, reviews and effect records. Revalidate the selection and repository
snapshot at admission. Carry forward verified work and open findings, then
start at the earliest unmet dependency. If only proof is missing, issue the
missing validation or review. Record why each item was reused or reopened.

### P40-02 — Full redesign with selective reuse

Give restartSession an explicit GoalPhase redesign mode. Record the user's
revised goals, constraints and rejected design choices. Apply the same
settlement, authority, accounting and single-successor rules above. Start
from the current checkout by default. An explicitly selected earlier base
requires a separate working copy that preserves all original edits and
commits. Restart alone never authorizes destructive rollback.

Begin with fresh Phase strategy and plan selection, then design the first
Step of the new plan even when old Step IDs and checklist marks match.
Use Phase 37 to inventory available work and effects. Do not import the
old strategy, prompts, Step completion or overall approval as decisions.

During redesign, map useful committed and unfinished work to new acceptance
criteria. For each relevant component, test, fixture or document, record
whether to reuse it directly, adapt it or leave it behind and why. Include
selected references, applicable findings and remaining checks in Step
implementation and review instructions. Keep rejected design assumptions
out of the replacement, including assumptions embedded in existing tests.
Preserve excluded work in history or the original checkout and check the
new candidate for dependencies on discarded parts.

Credit prior checks and scoped review findings only where their inputs,
dependencies and obligations still apply. Validate changed behavior and
new connections, and independently review the replacement design as a
whole. Decide reuse as part of planning without per-item user prompts.
An interruption must resume the successor's recorded redesign and reuse
decisions without creating another Session.

When the predecessor record is unavailable, accept an explicit request
against the selected work even if its former Session ID is unknown. Verify
ownership and outstanding effects through the responsible systems. Preserve
any known predecessor reference and mark missing history explicitly. Never
invent cancellation or an ID. This includes a host without a runtime definition,
which is the standard configuration: there an ordinary Advance cannot name the Phase of a lost
Session, and the explicit restart supplies it. The user assigned this case here
on 2026-12-25 as an accepted exception of Phase 37. Deduplicate by the restart request and work
identity. If exclusive ownership or effect settlement remains uncertain,
return the reconstructed progress and the precise unresolved condition
before allowing conflicting work.

### P40-03 — Qualify the ordinary entry points

Reproduce the Cozy case in an isolated repository. Accept a three-file
classification, lose the temporary candidate root before commit, revise the
documents and add a fourth file. Cancel the obsolete synchronization and
restart from the current inventory. Verify parent and child dispositions,
fresh classification of all four files and preservation of an existing
unpushed commit. Complete synchronization against a test remote exactly
once without editing stored Session data or restoring temporary paths by hand.

Exercise the same lifecycle through Goal Phase and Task with current plan
or task inputs. Demonstrate cancellation alone, restart, interrupted restart
and refusal while an effect is unresolved. Preserve normal workflow-specific
review, validation and closure. Keep storage cleanup in [Phase 22](phase-22.md).

## P40-04 — Commit selected changes locally

Add `LocalCommitService` to sm-workflow with two Operations available through
the normal CLI. The caller selects the checkout, literal paths and commit
message. The two Operations share runtime-owned Git selection, commit
execution and result collection.
The runtime observes the branch, HEAD and index through the existing typed
CNCF Git operations. Caller skills can use the same public entry point.

### `LocalCommitService.commitCheckpoint`

Save the selected changes as a Git checkpoint. Run only the deterministic Git
checks needed to verify the selection and the resulting commit. Skip AI review,
tests, build, lint, formatting and source normalization. Record review and
tests as `not-run`.

### `LocalCommitService.commitWithReview`

Inspect the selected changes before committing. Use retained review results
from the invoking or explicitly linked Session, when available. Reuse an
accepted review that still covers the selected changes and their relevant
inputs. The runtime checks applicability from the recorded review scope and
current Git facts.
Run an independent review for changes that lack applicable review evidence.
If some evidence remains applicable, carry it forward and review only the
uncovered or changed scope. Return blocking findings and hold the commit. The
receipt distinguishes reused and newly run reviews and references the results
that justified the commit.

### Shared behavior

- Save the selected changes as they are. For staged selections, commit the
  selected index content. For unstaged or untracked selections, commit the
  selected working-tree content, including explicitly selected deletions. If a
  path has both staged and unstaged changes, require an explicit choice of
  content. Preserve unrelated staged and unstaged changes and untracked files.
  Keep the working-tree contents intact, including on refusal.
- Keep the Git effect local and report the actual commit ID, parent and
  committed paths. Formal Step and Phase acceptance follow their existing
  requirements.
- Check caller authority and the selected repository and branch before staging.
  Refuse empty or stale selections, unresolved Git conflicts, and overlapping
  work owned by an active Session. Recollect the original commit on repeated
  delivery. If the result of a commit attempt is unknown, reconcile the
  original Git effect before any retry.

## P40-05 — Start GoalPhase from ordinary development plans

Accept any development plan that `sm-goal-phase` can interpret. Keep the
original plan and any supplied checklist authoritative for intent and
acceptance. A prose document, a table or an existing project outline can
stand alone. Require no particular headings, Step IDs, companion checklist,
embedded execution Plan or conversion of repository files.

Keep the Phase readable and usable without sm-workflow. Describe the goal,
design decisions and delivery sequence in the plan. Use the optional
checklist for acceptance criteria and progress. Store the generated Plan,
Session IDs, validation receipts and execution history in runtime storage.
Never append these records to either document, including at closure.
The installed `sm-goal-phase` skill interprets the meaning of both documents
in every format. The Scala runtime may fetch and retain sources and detect
changes. It handles structural parsing and progress updates for standard
Markdown checklists only. The skill handles both tasks for other formats.

1. Have the skill interpret the Phase and optional checklist in their
   original formats and produce a structured execution Plan. Identify the
   objectives, ordered work, dependencies and acceptance criteria. Map each
   criterion to its source passages even without checkboxes or IDs. Reuse explicit
   Step labels. For an unlabeled plan, let the runtime assign stable identities
   and retain their source mapping. Derive proposed checks from the intended
   outcomes. Ask only about unresolved choices that affect execution or
   acceptance, without inventing requirements.
2. Accept at most one same-stem companion file for overrides to project
   defaults, e.g. `phase-126.conf` (HOCON), `phase-126.yaml` or
   `phase-126.json`. Decode dependencies, scope and named checks into one
   typed option model. Report competing files together before Start.
   Treat examples and product settings in Markdown as documentation.
   Apply project defaults to omitted settings.
   Options can refine execution within the approved scope. Report malformed
   values, unknown references and conflicts with their source locations before
   Start. Never treat document text as permission to run arbitrary commands.
3. Submit the semantic proposal through the normal caller. Apply the
   [Phase 17](phase-17.md) rule for runtime-owned data. Resolve paths, check
   registrations, identities and authority from the live project and host.
   Validate order, dependencies, allowed scope and acceptance coverage before
   admitting a Session. Retain the effective Plan, source references and
   resolved options internally. Leave source files unchanged during intake.
4. Reuse the admitted Plan on unchanged Advance and resume. Have the skill
   distinguish progress edits from changes to obligations. Submit changed
   obligations through existing Plan revision rules before affected work.
   Use the same source mapping for [Phase 37](phase-37.md) reconstruction
   and P40-02 restart, including when no checklist exists.
5. Keep the Session authoritative for execution. The runtime decides Step
   completion and returns structured Step and acceptance-criterion results
   keyed to the admitted Plan revision. Document marks never prove completion.
   With no checklist, skip progress updates and create no document.

### Checklist parsing and progress updates

Use the existing CNCF and Cozy Markdown convention as the optional standard.

```markdown
- [ ] P126-01: Resolve the integration contract questions.
- [x] P126-01.b: Map the SalesOrder acceptance criteria.
```

- **Standard Markdown.** Scala extracts each unique stable ID, description
  (including indented continuation lines) and checkbox state (`[ ]`, `[x]`
  or `[X]`). Ignore fenced examples. Pass the parsed items and source
  references to the skill for interpretation. Once the Session confirms
  all obligations bound to an item, Scala changes only its checkbox mark.
  Preserve all other bytes, including line endings.
- **Other formats.** For prose, tables, mixed formats or incomplete matches,
  route the entire checklist to the skill for parsing and in-place progress
  updates. Detect duplicate IDs and report them to the skill for resolution.
  Never reject Start solely for format or partially update a matched subset.
- **Both routes.** Use one writer per update. When updates are enabled,
  recheck the latest source against the admitted mapping before writing.
  Preserve unrelated edits and report ambiguous or changed obligations
  without overwriting them. Retry interrupted updates from retained results
  without repeating accepted work or duplicating progress entries.

### Obsolete embedded formats

Mark both [`sm-workflow-plan` and `sm-workflow-progress`](../spec/goal-phase-document-plan.md)
obsolete. New Sessions must neither depend on nor generate either block.
Restrict legacy handling to continuing existing Sessions and migrating
their sources. Report invalid legacy data explicitly during migration.
Retire the legacy readers and progress writer once no dependent Sessions
or migrations remain. Keep explicit full Plan import available through a
separately selected raw JSON file, distinct from the optional settings file.

Update the installed skill and caller guidance with a plain plan, both
checklist routes and equivalent examples of the three optional settings formats.

### Migration reference — CNCF Phase 126

Use isolated copies of `cloud-native-component-framework` at `c3d01683`,
including `docs/phase/phase-126.md` and `docs/phase/phase-126-checklist.md`.
Capture the legacy Plan as the comparison baseline. In the migrated copy,
retain the SalesOrder acceptance criteria and express the work behind all
11 Steps in human-readable form before removing the embedded block and
runtime startup instructions. Keep only necessary overrides in one optional
file. Compare Step order, dependencies, owned paths, checks and all 11
checklist bindings against the baseline. Resolve `PHASE-126` and
`goldenport-cncf` through the registered project context and prepare the
business selection before Start. Distinguish missing selection from document
errors. Exercise Start, Scala checkbox updates and resume on the original
29-item checklist. Compare with skill updates on an equivalent table in a
second isolated copy. Leave the live CNCF Session unchanged.

## Acceptance

Qualify the selected Session lifecycle through P40-01 to P40-03 with evidence
from the originating workflow. Qualify both P40-04 commit choices through the
normal installed CLI with real local Git commits and evidence for selection,
preservation, review applicability and recovery.
Qualify P40-05 through installed `sm-goal-phase` from an unmodified external
plan through first Step issuance, both checklist routes and resume.
Qualify the CNCF Phase 126 migration against the legacy baseline.
Include compatibility and refusal
cases from the [checklist](phase-40-checklist.md).
Record the before/after human steps and AI calls, and tokens or elapsed time
when observable. Verify the result, retained evidence and effect scope. Measure
savings when possible. Close on the selected first batch and keep the intake
available for later triage and explicit delivery decisions.
