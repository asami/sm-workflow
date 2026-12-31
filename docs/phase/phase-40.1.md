# Phase 40.1: GoalPhase Plan Intake and Checklist Updates

Status: planned; execution not started
Schedule: after [Phase 39](phase-39.md), before [Phase 38](phase-38.md).
Checklist: [Phase 40.1 acceptance](phase-40.1-checklist.md)

## Goal

Start and resume GoalPhase directly from ordinary project documents. Reuse
[Phase 40 restart](phase-40.md#p40-02--restart-from-current-state) with the
same mapping from source documents to execution obligations. This Phase owns
the former P40-05 scope and its independent acceptance.

## P401-01 — Start GoalPhase from ordinary development plans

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

Qualify P401-01 through installed `sm-goal-phase` from an unmodified external
plan through first Step issuance, both checklist routes and resume.
Qualify the CNCF Phase 126 migration against the legacy baseline.
Include compatibility and refusal cases from the [checklist](phase-40.1-checklist.md).
Measure manual steps and AI calls before and after adoption, including tokens and elapsed time where available.
