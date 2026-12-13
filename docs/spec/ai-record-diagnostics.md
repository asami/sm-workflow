# Structured AI diagnostics

An authenticated local operator can run a structured prompt through the
installed SmWorkflow and AiRuntime components. The operation uses the effective
thinking-model mapping for the supplied work kind and the existing provider
admission, sizing, timeout and usage accounting. It creates no workflow Session.
`AiRuntime.Diagnostics.ping` remains the fixed provider connectivity probe.

Use `AiRecordDiagnosticService.generateRecord --input <json> --json` on
`org.simplemodeling.textus.SmWorkflow`. Supply these four input fields. The optional repair follow-up is described below.

| Field | Meaning |
|-------|---------|
| `target` | One routing selection from the table below |
| `workKind` | A generic workflow work kind such as `program-repair` or `independent-review` |
| `prompt` | Nonempty text sent to the selected provider |
| `schema` | An object JSON Schema for the structured output |

| Target | Eligible routes |
|--------|-----------------|
| `local` | Configured local LLM |
| `api-daily-1m` | Verified OpenAI daily 1,000,000-token group |
| `api-daily-10m` | Verified OpenAI daily 10,000,000-token group |
| `api-prepaid` | Configured OpenAI prepaid balance |
| `normal` | Configured local route, eligible verified daily models in their usual order, then configured prepaid |
| `claude-code` | The admitted no-tools Claude Code program |

For `claude-code`, `workKind=preflight` accepts only `target` and `workKind`.
It resolves the same fixed recipe as the `ping` probe and returns its program
identity without starting Claude or any provider request.

A pinned target stays on that route and allowance group if it cannot run. The
normal selection respects the existing host configuration and work-kind
eligibility. The separate complimentary monthly route and caller dispatch
are outside the diagnostic. A daily pin on a host with no eligible share or
group cannot debit another group.

The response reports the disposition, considered route attempts and available
execution facts, including the actual model, daily group, configured reasoning
effort when it was sent, observed token count when available and reservation
basis. It includes the structured output only on completion. The output keeps
explicit JSON nulls and applies the declared field and array constraints.
Prompts and schemas are supplied for the current call. The operator should
use inputs suitable for every provider eligible under the selected target.
OpenAI uses strict schema output for eligible closed objects. If a schema uses
open objects or optional fields, OpenAI returns a JSON object and the runtime
validates it against the original schema before accepting it.

The focused executable specifications are `WorkflowAiDispatchSpec` in
sm-workflow and `AiDispatchContractSpec` in Textus AI. Both use offline fixtures.

## One repair follow-up

For `program-repair` or `compiler-repair`, optionally add an exact input
such as this to the diagnostic request.

```json
{
  "followUp": {
    "editId": "S1",
    "documents": [
      { "id": "PickContract", "text": "Return the first nonempty program when enabled." }
    ]
  }
}
```

Supply at most 32 unique document IDs and the approved inline text for each.
The ID catalog and one edit ID accompany the original prompt. Initially the
provider receives no document bodies. A valid `need_context` response has null
`edit_id` and `replacement`, a reason, and one or two distinct exact IDs in
`needed`.

The diagnostic can follow up when an actual completed OpenAI result identifies
the selected daily group or prepaid route. The three explicit OpenAI targets
remain pinned. If `normal` selects OpenAI, the second round is pinned to its
recorded route and daily group. Both rounds use the same original prompt,
output schema, work kind and edit ID. The second adds only the bodies of
requested approved documents. Unknown IDs, a selected local provider or an
oversized follow-up produce `defer` without another call. An unresolved
provider effect remains unresolved.

If a completed second response still needs context, the effective `output`
is `defer` with `followUpReason` equal to `context-still-insufficient`.
A patch can name only the original edit ID. The diagnostic returns the
proposal without writing a source file. The `rounds` array retains provider
outputs and execution facts separately, with distinct request identities and
observed usage for each round. Top-level execution facts describe the final
observed round; the top-level target is the original selection.
When the follow-up returns an operation error, `disposition` is
`followup-error`, `output` is null, and `rounds` preserves the completed first
response. `followUpError` reports ordered cause codes and distinguishes a
confirmed pre-send error from an unconfirmed outcome.

`AiRecordDiagnosticRepairSpec` qualifies the bounded exchange in offline
fixtures, including the two daily groups and prepaid.
