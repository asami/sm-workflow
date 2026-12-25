# Bounded AI evidence

This specification describes the evidence that reviews and repairs give to an
AI. [Phase 36](../phase/phase-36.md) delivers it in Steps. This version covers
the shared form (P36-06). Collection, size limits and the connection to the
workflows follow in later Steps. No workflow uses the form yet.

## Shared form

`WorkflowEvidenceForm` describes evidence without naming a language, a build
tool, BSP or LSP. It reads nothing, runs nothing and grants no authority.

| Part | Content |
| --- | --- |
| Request | The task kind (review, failed test or compiler error), the candidate and the requirements. |
| Requirement | One acceptance condition or failure, and the provider roles that can answer it. |
| Item | One fact, the requirements it serves, its origin and its candidate. |
| Gap | A requirement without complete evidence, with a reason. |

- A candidate is a workspace and a revision.
- A location has a source, 1-based lines and optional columns. Columns name
  their unit.
- Types, signatures and excerpts carry the name of their language.
- An origin separates a tool fact, a tool suggestion and an inference.
- An item may carry native data for a named owner. Shared decisions do not
  read it.

## Provider roles

Each role is enabled on its own.

| Role | Supplies |
| --- | --- |
| BuildProvider | Check verdicts and test failures that the runtime's validation retained. It starts no build. |
| DiagnosticProvider | Compiler, lint, static and runtime diagnostics. |
| SemanticProvider | Symbols with their signature and definition. |
| CodeActionProvider | Proposed edits. It applies none. |
| RewriteProvider | Edits of a deterministic rule. It applies none. |

Excerpts of the candidate need no provider.

## Incomplete answers

| Reason | Meaning |
| --- | --- |
| Unsupported | No provider is enabled, or the provider lacks this function. |
| Unknown | The provider could not determine the answer. |
| Partial | Some facts are supplied and others are missing. |
| Stale | The provider knows only another candidate. Its facts are not passed on. |
| Absent | The provider answered and has nothing for the requirement. |
| Unreadable, Ambiguous, Withheld | Reasons for collectors of candidate text. |

A requested role without a complete answer always leaves a gap.

## Collection

Collection refuses a crossed candidate, an unknown requirement, a fact of
another role, an item for a requirement that does not name its role, an invalid
item, two different items with one identity and two answers for one role.
Repeated identical items count once. The encoded text does not depend on the
order of arrival, so its size can be measured before a route is chosen.

## Languages

The form is exercised with a synthetic adapter in
`WorkflowEvidenceFormSpec`. It exists only in the specification.

| Language | State |
| --- | --- |
| Scala | Adapters follow from P36-01. The existing repair and review paths are unchanged. |
| TypeScript, Python, Java | Deferred. See [deferred language support](../phase/phase-36.md#deferred-language-support). |

No non-Scala route is operational. No AI route is qualified with this form yet.
