# 2026-12-09: Cozy Phase 95 — Multi-provider Structured Outputs

## Status and handoff

Design proposal from the ChatGPT discussion, for sm-workflow developers implementing Phase 31. Read this before designing provider-specific response parsers or Claude Code integration. This journal is not an implementation completion record or a change to phase scheduling. CML syntax and Scala names below are illustrative; reconcile with actual implementations and current official provider specifications before coding.

## Architecture

CML is the single semantic contract. Cozy compiles its normalized Value/Powertype/Variant model into Scala Value Objects, standard JSON Schema (proposed Draft 2020-12), provider generation schemas, wire codecs, manifest and transformation diagnostics. Textus AI handles execution and transport. sm-workflow owns domain contracts, prompts, routing policy, evidence retrieval, repair execution and independent Admission. Do not hand-code provider-specific domain schemas in sm-workflow.

```mermaid
flowchart TD
 CML --> Cozy
 Cozy --> StandardSchema
 Cozy --> ScalaValueAndCodec
 Cozy --> OpenAISchema
 Cozy --> ClaudeSchema
 OpenAISchema --> TextusAI
 ClaudeSchema --> TextusAI
 TextusAI --> Workflow
 StandardSchema --> Workflow
 ScalaValueAndCodec --> Workflow
 Workflow --> Admission
```

## Schema compilation

Separate presence, nullability and multiplicity. Standard schema retains all expressible semantic constraints. Provider capability profiles are versioned by model/API/execution route; do not assume all models support the same keywords.

| Feature | Standard | OpenAI strict | Claude JSON outputs |
|---|---|---|---|
| Optional non-null | omit property | required nullable; null maps to absent | omit property |
| Required nullable | explicit null allowed | same | same |
| Optional nullable | three states | tagged absent/null/value encoding or reject | native omission/null/value |
| Enum | enum | enum | enum subject to limits |
| Variant | oneOf | disjoint tagged anyOf nested in object | disjoint tagged anyOf subject to limits |
| Recursion | internal ref | supported subject to limits | reject initially; verify current support |
| Constraints | full dialect | supported subset, model dependent | supported subset; defer unsupported bounds/lengths |
| Dynamic map | supported | reject initially | reject initially |

Use stable Powertype identifiers, not display names. Closed objects use additionalProperties:false. All OpenAI strict object fields required. A 0..* collection is normally a required array allowing []; unknown/unexamined is not equivalent to empty. Preserve absent vs explicit null in domain codecs; ordinary Option alone cannot represent three states. Initially diagnose unsupported three-state definitions if necessary.

Variants must have unique kind tags so oneOf -> anyOf preserves exclusivity. Wrap root unions in a required result property when needed. Generate complete local refs/defs. Reject ambiguous unions. For recursion, initially diagnose unsupported targets; future bounded expansion only with explicit depth semantics, or flatten to rootId/nodes/edges with order, unique IDs, valid references, single parent, reachability and acyclicity checks.

Classify each transformation Native, Transformed, Deferred or Unsupported. Deferred constraints remain in standard schema or semantic validators, with descriptive guidance in generation schema. Never silently weaken admission. Fail compilation if no safe mapping or validator exists. Suggested diagnostics SC001 optional-as-null, SC002 root wrapper, SC003 disjoint union, SC101 deferred constraint, SC102 profile limit, SC201 recursion, SC202 presence collision, SC203 ambiguous variant, SC204 dynamic map.

## Fixtures

### Review verdict

Illustrative model: decision: ReviewDecision (accept/reject/need_evidence), summary: nonempty String, findings: ReviewFinding*, recommendation: optional non-null String. Prefer tagged Accepted(summary), Rejected(findings), NeedEvidence(requests) variants where decision-dependent fields matter.

Standard schema requires decision, summary, findings; recommendation is optional. OpenAI additionally requires recommendation with type ["string","null"]. Claude leaves it optional. Standard schema retains minLength:1 on summary; conservative provider profiles may defer this. All objects closed.

```json
{"decision":"accept","summary":"Acceptance criteria satisfied","findings":[],"recommendation":null}
```

Claude may omit recommendation. Both decode to the same domain value with None. A reject verdict is not a provider refusal.

### Evidence request (Phase 30 connection)

```json
{"kind":"source_range","target":"src/main/scala/ReviewEngine.scala","reason":"Inspect call conditions","range":{"startLine":420,"endLine":480},"priority":"required"}
```

Kinds: source_file, source_range, compiler_diagnostic, test_result, specification. Priority: required/supplementary. Range optional except for source_range. Validate startLine >= 1, endLine >= startLine, target existence and authorization. A request is not an I/O command. sm-workflow controls retrieval, local 100,000-byte and API 512 KiB context budgets, continuation and fallback. Measure retransmission and validation costs per accepted task.

### Repair proposal (Phase 25.5 / 28.3 connection)

Tagged variants deterministic(strategy,target,reason), single_file(target,diagnosis,changes+), multi_file, escalation(reason,requiredCapability).

```json
{"kind":"deterministic","strategy":"scalafix","target":"src/main/scala/ReviewEngine.scala","reason":"Known lint repair rule"}
```

Use registered strategy IDs/capabilities, not arbitrary shell commands. Validate strategy applicability and authorization, then execute deterministic or AI repair, compile/test/lint and independently admit. Escalation requests do not themselves select or authorize a provider.

## Generated artifacts and runtime

Per contract: standard.schema.json, openai.schema.json, claude.schema.json, contract.json, transformations.json, Scala Value Object and Codec. Manifest records contract ID/version, CML hash, generator revision, profile version, schema hash, codec version, deferred validators and wire mapping. Keep artifacts reproducible.

Textus AI adapter builds OpenAI Responses API text.format = {type:json_schema,name,strict:true,schema}; Claude Messages API output_config.format = {type:json_schema,schema}. Use Cozy artifacts rather than runtime ad hoc schema rewriting. Validate exact model capabilities.

Claude Code is a separate process adapter/profile, even if it can reuse Claude API schema. Candidate invocation (not executed):
```bash
claude -p --model sonnet --output-format json --json-schema "$(cat claude.schema.json)" "Review the supplied code"
```
Extract structured payload from CLI envelope, not the entire envelope. Verify installed CLI version, authentication route, structured output field, exit status, timeout, cancellation, usage metadata and tool permissions. Restrict tools and I/O for pure inference. Keep API and CLI routes distinct in measurements.

Normalize execution outcomes Completed(payload,metadata), Refused(reason), Incomplete(reason), ExecutionFailed(error). Do not turn refusal/truncation/transport failure into a domain reject. Provider routing and retries remain workflow policy.

## Validation and acceptance

Pipeline: provider constrained generation -> transport completion/envelope checks -> independent wire schema validation -> wire-to-domain JSON normalization -> standard schema validation -> typed decode and semantic validation -> workflow Admission. For supported domain values d, decode_p(encode_p(d)) == d. Bind responses to originating contract version/hash and candidate identity via trusted execution metadata. Reject invalid responses; never execute repair or evidence actions before authorization.

Tests:
- Golden schemas, standard meta-schema, profile limits, Scala compilation, reproducible regeneration.
- Property-based codec round trips for optional/null/empty collection/variants.
- Negative cases: required null, unknown enum/tag, missing variant fields, extra fields, numeric/string constraint violation, invalid references, ambiguous union, unsupported recursion.
- Provider refusal, truncation, malformed envelope, stale contract, wrong candidate and nonexistent evidence.
- Live OpenAI and Claude schema acceptance and CLI integration tests separately from offline tests; record costs and model/route versions.
- End-to-end ReviewStep/ReviewPhase and repair Admission regression.

## Phase 31 developer guidance

Consume Cozy Phase 95 generated contracts and codecs. Coordinate P95-01 contract semantics/fixtures, P95-02 standard and provider schemas/diagnostics/codecs, P95-03 verification and handoff. Textus AI adapters can proceed in parallel. Do not change phase schedule merely because of this journal.

Initial scope: basic types, optional/nullable, multiplicity, Powertype, tagged variants, standard/OpenAI/Claude schemas, deferred validation, recursion diagnostics. Defer general graph conversion, dynamic map conversion, local grammar generation and complex constraint DSL until needed. Three-state presence can initially be rejected with a diagnostic.

Use common semantic contracts, inputs and Admission to compare Sol and Sonnet. Separate model-only API comparisons from end-to-end Codex/Claude Code comparisons because hidden context and tool execution differ. Track accepted-task cost, retries, context retrieval and validation; no unmeasured savings claims.

Longer-term: CNCF Domain Rule -> AI Rule SPI -> Textus AI -> typed result -> domain validation, for boolean, selection and value inference. This is an executable specification boundary, not merely JSON formatting.

## References and limitations

- https://github.com/asami/cozy/blob/main/docs/phase/phase-95.md
- https://github.com/asami/sm-workflow/blob/main/docs/phase/phase-31.md
- https://platform.openai.com/docs/guides/structured-outputs
- https://platform.claude.com/docs/en/build-with-claude/structured-outputs
- https://code.claude.com/docs/en/cli-reference
- https://json-schema.org/draft/2020-12

Provider capabilities must be rechecked against official documentation and live tests at implementation time. This is a condensed engineering handoff of the discussion, not a verbatim transcript. Actual CML parser, Textus AI code and live API/CLI compatibility have not been verified here.
