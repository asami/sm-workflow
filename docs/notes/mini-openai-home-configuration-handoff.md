# Mac mini handoff for sm-workflow OpenAI configuration

2026-12-16 · Owner — Mac mini sm-workflow development · Pending verification

Establish the working Home configuration on Mac mini first. Leave Air unchanged
until Mini passes and the operator selects the allocation for both hosts.
Use the same provider policy on both machines. Only the daily share should
vary by policy. Resolve local executable paths, installed components and ledger
paths on each machine. Keep project and worktree settings out of this repair.

## What prompted the investigation

Air failed during RepositorySync initialization with the following diagnostic.

> Prepaid fallback requires an explicit daily project and a distinct prepaid project and API key, with a model, in the trusted Home configuration

This happened before inference. It establishes neither daily exhaustion nor
a prepaid billing failure. The seven Air daily completion records matched
test request IDs. Exclude them from operational evidence. Both supplied
examples showed a 100% share. Mini's effective settings remain unverified.

## Establish one source for each setting

1. Identify the installed sm-workflow and textus-ai-runtime versions and
   actual launcher used on Mini. Check effective Home origins under that
   launcher, including overrides. Report credential presence only.
2. Keep API keys together in the private, owner-only `~/.cncf/config.yaml`.
   Preserve unrelated settings and existing keys. Never include secrets in
   Git, logs, command arguments, screenshots or the Air handoff.
3. Keep non-secret OpenAI settings in `~/.textus/config.json`. Resolve
   duplicate model definitions. Air's legacy YAML says `gpt-5.5` and its
   JSON says `gpt-5.6-terra`. CNCF can apply YAML from the compatibility
   directory last. Verify the chosen model in the effective configuration
   and remove only the redundant YAML model. Check group eligibility and
   request sizing separately, since the supplied sizing lists Terra alone.

| Home file | Key | Purpose |
|---|---|---|
| YAML | `textus.ai.openai.api-key` | Daily credential |
| YAML | `textus.ai.bounded-task.openai-prepaid.api-key` | Separate prepaid credential |
| JSON | `textus.ai.openai.{endpoint,organization,project,model}` | Base connection and daily project |
| JSON | `textus.ai.bounded-task.openai-prepaid.{project,model}` | Separate project in the same organization and explicit prepaid model |
| JSON | `textus.ai.bounded-task.openai-credit-mode` | `prepaid-no-auto-recharge` |
| JSON | `textus.ai.bounded-task.openai-daily-{local-policy,machine-share-percent,margin-percent}` | Shared policy, host share and safety margin |

Braces abbreviate separate keys. Confirm the installed runtime accepts the
split fields as trusted Home settings. Daily plus prepaid requires different
projects and credentials. If either is unavailable, report the missing item.
Do not reuse the daily key or disable a route to claim success.

## Verify on Mini

Use the [structured diagnostics](../spec/ai-record-diagnostics.md) through
the installed runtime. Use small synthetic inputs and existing spending
authorization. Status checks and real inference have different costs.

1. Check the UTC validity window, organization and project match, local
   ledger access and current shares before any live probe. The supplied
   policy expires at `2027-01-01T00:00:00Z`. Coordinate shares so their sum
   stays at or below 100%. Account for usage already incurred that UTC day.
   If Air still has 100%, coordinate a non-overlapping test window before
   live daily probes. A zero share disables daily and cannot validate fallback.
2. Query `api-free-daily-1m-status` and `api-free-daily-10m-status` using
   AiRuntime diagnostics. Check each pool independently. The 10% margin
   precedes the machine share. Sol and Astra share the 1M pool.
3. Pin each target below with `AiRecordDiagnosticService.generateRecord`.
   Require a completed, schema-valid result on that exact route. Record
   UTC time, actual model, pool or receipt basis, disposition and available
   usage in a sanitized operation record. Report any untested route explicitly.

| Target | Expected evidence |
|---|---|
| `api-daily-1m` | Group 1, eligible Sol or Astra, daily accounting |
| `api-daily-10m` | Group 2, eligible Terra, daily accounting |
| `api-prepaid` | `openai-prepaid-credit`, `provider-prepaid-balance`, no daily debit |

4. Check `normal` with a representative work kind and inspect attempted
   routes. Verify fallback under controlled exhaustion in an isolated test
   without spending down a real pool. Confirm an unverified failure cannot
   authorize prepaid fallback. A pinned prepaid success alone proves only
   connectivity. Verify the original launcher initializes without the Air
   configuration error, without starting a repository sync.

## Return to Air

Deliver a redacted configuration template, verified runtime versions,
effective models and evidence for both pools, prepaid and fallback. Identify
any remaining blockers. After Mini passes, apply the verified non-secret
settings on Air, provision credentials locally, coordinate the two shares
and repeat the checks for enabled routes. Never copy a live ledger or the
whole Mini Home directory. Keep the distinction between a disabled route
and a verified route in the report.
