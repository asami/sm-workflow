# Phase 28.3 acceptance checklist

Status: planned; all items open.
Plan: [Phase 28.3](phase-28.3.md).

- [ ] P283-01: Reproduce the Phase 25.3 `n.toString == parts(1)` double blocker and P254-01 production `steps.map(_.workClassification.map(_.repair)).distinct` unresolved key. Bind the observations to their saved candidates and record the counts before changing any rules.
- [ ] P283-02: Qualify the explicit module flag first as an existing-setting fixture, then qualify import-first use in production-style fixtures. In one source file, exercise `==` and `!=` inside and outside a local import's lexical scope, including a comparison before the import and one in a sibling scope. No file-wide inference from a local import. Verify settings and successful compilation match the candidate; missing or mismatched evidence must not suppress lint. Accept intended same-enum equality with bounded comparability and reject mismatched IDs through the strict compiler. With strict mode off, retain a provably incompatible-type lint control. With strict mode on, retain an applicable `.equals` lint control.
- [ ] P283-03: With `parts: Array[String]`, accept the original String comparison to `parts(1)` unchanged in both modes; flag actual array reference comparisons in both. Resolve the non-array P254-01 collection key and retain a real array-key or membership warning. An intentionally unresolved key retains reason and location as incomplete analysis, issues no source-repair Request, and by itself does not block Step or RepositorySync or count as a pass.
- [ ] P283-02: Compile an ordinary consumer against the resolved Goldenport Core artifact. Verify `StrictEquality.sameRef` distinguishes an alias from a separate equal object and rejects value operands; `equalValueBy` compares the explicitly selected value; `scalaEquals` matches Scala `==`, including null and object equality, without changing array comparison to element equality; `withCatsEq` follows a supplied instance that disagrees with `==`. Reject mismatched and sibling operand types without common-supertype widening. Verify ordinary strictly compiled `==` remains supported without requiring the utility.
- [ ] P283-02: Qualify receiver-bound Vector `strictContainsEq` and `strictIndexOfEq` against the same Core artifact: wrong-type query rejection, Cats Eq semantics, membership, first match, empty/no match and parity through both legacy names.
- [ ] P283-03: After Core qualification, verify the installed allowlisted repair emits `strictContainsEq` and the repaired candidate compiles and passes revalidation; verify CommitHygiene uses `strictIndexOfEq` with the original ordering behavior. Confirm unresolved or meaning-changing substitutions are not made and rollback still works.
- [ ] P283-04: On the installed Step and merge paths, retain executed checks, diagnostic counts by rule, affected source locations, repair Requests and outcomes. Confirm zero false blockers on the reproduced valid expressions and continued detection of each positive control. Compare an actual production candidate before/after and account for residual findings. Obtain independent review before closure.
- [ ] P283-01: Reconcile all 446 production findings in Phase 25.3 capture 335. Independently review the valid/invalid/unresolved disposition of its 241 blocked spans before scoring; retain the 24 outside-scope spans separately.
- [ ] P283-04: Publish the [paired replay result](phase-28.3.md#phase-acceptance-on-the-phase-253-repair) with false-blocked expressions before and after, count and percentage removed, newly blocked expressions, type-resolution coverage, unresolved counts and any lost detections. Require zero confirmed false blockers after replay and detection of every confirmed invalid case and every specified invalid control at the expected site.

## P283-05 — Repair data collection

- [ ] Capture the initial claim, actual application, independent outcome and final disposition separately. Exercise a false completion followed by a successful retry, a correct claim, absent claim, unapplied edit and stale or missing recheck. Preserve each attempt once after resume.
- [ ] Compare identical checks before and after the edit and the complete loop. Demonstrate a persistent error, a fix with a new regression and an unrelated failure. Attribute each to the correct diagnostic and candidate.
- [ ] Run the independent valid and invalid equality controls even when the author's tests pass. Verify that editing a proposed test, weakening a rule or omitting a control cannot turn a miss into verified success. Supply matched records to P256-15.

- [ ] Trace compiler and lint cases from validation to outcome using existing references. Include multiple diagnostics for one cause, a test-source compile failure, fixed-rule and Metals outcomes and a case completed without AI.
- [ ] Check records for local LLM, OpenAI API, Claude Code CLI and Codex using retained or controlled examples. Resolve the actual prompt, evidence and additions per attempt. Distinguish skipped, failed, fallback and admitted attempts. Verify model, effort, tokens and elapsed time, including missing values.
- [ ] Follow one ordinary installed repair through the applied diff and candidate change to revalidation. Confirm that an admitted edit with a failing recheck stays unresolved. Recover repair count, final disposition and all attempts without double counting after resume.
- [ ] Confirm large inputs use readable file references, credentials are excluded and a missing observation leaves a visible gap without stopping work. Verify the records support Phase 25.6 evaluation and Phase 25.5 template tuning.

## P283-06 — Operational FixCheck activation

- [ ] Reconcile all 1.0.0 Scalafix ignores with the release record. Execute each original assertion and its valid control with the current Scalafix and real Scala 3.9 inputs. Record versions and outcomes.
- [ ] Re-enable recovered cases. For each remaining ignore, verify the upstream limitation, affected version, issue and retry condition. Report passed, failed and ignored counts separately. Verify switch/configuration tests and P283-04 invalid controls actually ran.

- [ ] Confirm P283-04 replay and invalid controls passed and P283-05 collection is available. Verify normal publishLocal and actual installed artifact selection. Record previous and effective master, site and project settings.
- [ ] Step — verify an actual FixCheck execution for the current Step delta.
- [ ] Phase close — verify an actual FixCheck execution for the cumulative Phase delta, including an earlier Step change.
- [ ] RepositorySync — verify an actual FixCheck execution for the sync candidate delta. Confirm independent sync ignores the Phase master and Phase-owned sync honors it.
- [ ] Compare effective rule sets and severities across the three sites for the same project. Verify scope, findings and repair decisions, excluding unrelated files. Incomplete analysis alone causes neither a blocker nor a repair and remains distinguishable from success.
- [ ] Require all three operational execution records for closure. Report skips separately. Verify FixCheck remains enabled for Phase 40 and subsequent development.

## P283-07 — Early CAR ABI compatibility

- [ ] Pin a published CAR by component and stable version at Phase start. Confirm first publication runs structural checks. Simulate a failed lookup and recover the missing comparison without reporting compatibility or treating the project as new.
- [ ] Record expected exports and target version in Step design. On the installed generation/Compile path, detect a changed CML operation before tests and review with FixCheck disabled. Include a generator-only ABI change and a non-CAR control.
- [ ] From 0.1.2, verify proposed next versions 0.1.3 for unchanged ABI, 0.2.0 for an added operation or optional field and 1.0.0 for a removed operation, changed input or new required field. Exercise a SNAPSHOT candidate and retain its actual identity.
- [ ] Replay the published sm-workflow 0.1.1 and 0.1.2 manifests under the original comparison policy. Reconcile 80 breaking and 385 additive differences, including the three LocalPublicationService input changes. Show the first affected Step in a staged replay. Exclude the historical exception from new releases.
- [ ] Verify an accidental break enters normal repair and disappears on recheck. Inspect independent review input for changed symbols, reason and version impact. Resume after a design decision without repeating the question. A new break must remain visible.
- [ ] Measure comparison invocations across an unchanged build, a source-only edit, resume and Phase close. Reuse the same result with zero redundant comparisons or extra FULL runs. Verify cumulative differences survive an unchanged final Step and reverted changes disappear.
- [ ] Verify the packaged CAR against the reviewed contract and current predecessor. Exercise a changed packaged signature, a newer stable baseline and a version-only change. Recompute affected decisions and prevent release on unresolved incompatibility.
