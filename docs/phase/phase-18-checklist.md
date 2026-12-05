# Phase 18 Acceptance Checklist

Status: in progress; checklist items remain pending formal acceptance.
Plan: [Phase 18](phase-18.md)
Delivery order: after Phase 9; 7 -> 11.1 -> 8 -> 8.1 -> 9 -> 18 (2026-11-11).
Producer: CNCF Phase 117

- [ ] P18-01 (W1): Define common purpose, selection, attempt/result/evidence and exact mappings for existing SBT Compile/Test/TestOnly/FixCheck behavior.
- [ ] P18-02 (W1): Keep CNCF DSLs tool-specific and separate process termination from validation verdict, including non-execution, uncertainty and unverified results.
- [ ] P18-03 (W2): Adapt SBT and GoalPhase progression/acceptance to common results without weakening selected-test checks, diagnostics or repair behavior.
- [ ] P18-04 (W3): Connect RepositorySync, StandaloneFix and affected shared Task/FIX consumers; preserve their distinct completion policies and qualified behavior.
- [ ] P18-05 (W3): Historical SBT records retain their meaning; new common results preserve tool-specific evidence and roundtrip correctly without invented defaults.
- [ ] P18-06 (W3): Qualify public continuation/adoption as needed, including lost acknowledgement and unconfirmed termination, while preserving Session/Check identities, history, counts and accepted work without replay.
- [ ] P18-07 (W4): Receive the usable CNCF Phase 117 C5 artifact/revision and its validation/review/usage evidence; producer work is independently completed, not a nested parent Workflow.
- [ ] P18-08 (W4): Connect Flutter analyze/test/build to the declared workspace/profile/SDK/target/mode and explicit test selection; unsupported conditions remain explicit.
- [ ] P18-09 (W4): Common results preserve diagnostics, artifacts and observed coverage; zero/all-skipped tests, unverified selection and incomplete evidence do not automatically pass.
- [ ] P18-10 (W5): Real Flutter success and failure/repair/revalidation/review/acceptance plus interruption/resume are evidenced on the selected project/SDK/build target.
  Observed on candidate `b8dcb48f33a8201729606a2249cce98e38e3872b`,
  tree `ee5fb671a32441289656a310024e313a610fa28b`: Flutter 3.47.5 / Dart
  3.13.4 with seven pinned offline inputs, selected widget tests and Web/Release.
  Failed analysis, repair, revalidation, independent fixture review and commit
  `a7f0af6a854b5f69fd1f7072added2b0298c1bd2` were retained through reopening.
  Receipt `89e4bda039abf49c3e4246388219974a:ordered-validation:2011:validation`
  records Compile success, ADMISSION 103/103 and TestOnly 3/3. This is a managed
  fixture, not separately installed consumer CAR or production evidence. Other
  SDKs/platforms and broader migration remain unqualified; the later doc-only
  update is outside the tested tree.
- [ ] P18-11 (W5): Required SBT regression and independent integrated review pass; fixture results and producer operation results are not substituted for consumer acceptance.
- [ ] P18-12 (W5): Deliver matching runtime/configuration/usage guidance, qualified SDK/targets, old-Session handling, revision and actual evidence with remaining limitations.
- [ ] P18-13 (W1/W3): Define project-declared check applicability, registered execution binding, workspace/environment, targets and success conditions; explicit project settings override documented defaults and mixed Python/TOML/skill checks enter common Workflow acceptance.
- [ ] P18-14 (W3): Qualify Python's initial `python -m unittest discover` default and explicitly selected `python -m pytest` in the project environment, including project discovery/selection overrides and unavailable interpreter/framework without silent fallback or installation.
- [ ] P18-15 (W3): Retain discovered/executed/skipped counts and requested coverage; zero/all-skipped tests, unverified selection and incomplete evidence are not automatic success, including zero-exit cases, without explicit project acceptance policy.
- [ ] P18-16 (W3): Qualify a mixed Python/TOML/skill RepositorySync through project-specific schema/reference/behavior checks, failure -> repair -> revalidation -> independent review -> purpose commit and interrupted public continuation; preserve accepted evidence/history/counts without fake SBT checks or successful-check replay.

Record actual revision and evidence on completion. Remaining obligations, including
whole-Phase FULL, independent review and terminal acceptance, remain open.
