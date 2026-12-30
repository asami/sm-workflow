# Bounded AI evidence

This specification describes the evidence that reviews and repairs give to an
AI. [Phase 36](../phase/phase-36.md) delivers it in Steps. This version covers
the shared form (P36-06), the baselines (P36-01), the selection of evidence
(P36-02), its sufficiency and size limits (P36-03), its use by the workflows
(P36-04), the replay without sending (P36-05), the joined records of
earlier requests (P36-07), the routes with the reduced contract (P36-08), and
the splitting of reviews with the evidence requests and results of repairs
(P36-09), unusable answers (P36-10) and the results of the installed command (P36-11).

## AI Core WorkOrder routing

New GoalPhase reviews and repairs use the installed AI Core WorkOrder
capabilities when available. sm-workflow supplies the issued candidate and
revision, acceptance conditions, typed work purpose and execution class,
evidence, and the output schema. The existing AI Core work-purpose table
chooses the model. A verified-free policy remains in force unless the work
has the existing explicit prepaid authorization.

AI Core owns destination selection and byte limits. At most one external
destination can execute for an attempt. A confirmed pre-send decline can
leave another destination eligible. An unsuccessful or uncertain external
effect cannot. Above 524,288 UTF-8 WorkOrder bytes the caller uses AI Core's
file-referenced Claude WorkOrder operation when the installed runner advertises
that capability. Only the compact instruction, schema and reference envelope
counts against its 128 KiB limit. The reference names the issued workspace
and its selected files. Candidate source, diff and evidence are read through
the authorized file bridge. An in-process callback compares the bytes used by
the bridge with the issued text. AI Core checks later reads of an edited file
against its last confirmed write. A crossed read ends the attempt without
returning the crossed text. Review access is read-only. Repair can edit only
the issued editable source paths. sm-workflow compares the confirmed edits
with the actual worktree, then submits the semantic result to normal candidate
capture, validation and review. A possibly partial edit remains unresolved.
Evidence follow-up requires a recorded request for evidence and retains its
route and model. Existing inline records retain their original protocol.

The selected installed AiRuntime CAR exports the Sonnet and Opus bridge
programs in `claude-work-order`. The selected installed SmWorkflow CAR imports
those two capabilities. CNCF resolves the program and its execution grant from
these declarations and the file-backed Home settings. Existing workspace grants
define which workspaces are accessible. Enablement and the host environment
are set in Home, with no per-project program registration needed.
Explicit Home disablement also blocks a matching legacy registration. Review
remains read-only, and repair can edit only the exact source paths selected by
the issued WorkOrder within the authorized workspace.

## Shared form

`WorkflowEvidenceForm` describes evidence without naming a language, a build
tool, BSP or LSP. It reads nothing, runs nothing and grants no authority.

| Part | Content |
| --- | --- |
| Request | The task kind (review, failed test or compiler error), the candidate and the requirements. |
| Requirement | One acceptance condition or failure, and the provider roles that can answer it. |
| Item | One fact, the requirements it serves, its origin and its candidate. |
| Gap | A requirement without complete evidence, with a reason and an effect. |

- A candidate is a workspace and a revision.
- A location has a source, 1-based lines and optional columns. Columns name
  their unit.
- Types, signatures and excerpts carry the name of their language.
- An origin separates a tool fact, a tool suggestion and an inference.
- An item may carry native data for a named owner. Shared decisions do not
  read it.
- An item of a tool may name its basis: the source blobs, target, source set,
  compiler options, class path and tool versions.
- A requirement may name files that it concerns as a whole.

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

## Selection

Selection reads the text of one candidate and retained tool output. It writes
nothing, starts no compiler and keeps every verdict and diagnostic unchanged.
Each item names its path, blob, lines, origin and what it serves.

### Declarations

`WorkflowEvidenceSelection.scan` finds the declarations of a Scala source with
their signature and complete range. It follows braces and indentation, and it
skips comments and literals. A source that it cannot balance has no
declarations and leaves an `Unreadable` gap. Its changed lines are still
included.

A name in the text is matched with definitions by its complete path. The path
follows from the enclosing packages, the imports with their wildcards and
renames, the owners, the inherited types and the visibility. Such a match is an
inference with `confirmed: false`.

- Several remaining definitions, and a path that agrees only in part, are a gap
  or a possible match.
- A name that the candidate defines, but that the text does not connect with
  the definition, is a gap.
- A member that is reached through a value is a possible match, also after an
  import from the value. The stated type of the value limits the match.
- An inherited member is found through every path of its object: a longer or
  renamed path, an import from the object, and a self type. A type alias and an
  anonymous class are followed in the same way.
- Infix calls and names in backquotes are not matched.
- Code in another module is a possible match, because the text does not show the
  dependency between modules.
- A parameter, local value or pattern hides a name only inside the brackets that
  hold it. Code inside an interpolated string is read.

### Reviews

| Relation | Content |
| --- | --- |
| change | Each changed block as its complete enclosing declaration, with added line numbers and removed lines. The complete text of a deleted file. |
| definition | The signature of each definition that a changed line names. |
| use | Lines that name a changed member, a type with a changed header, or a removed or renamed declaration. Production code first. |
| possible | Lines that name such a member, but not its type or its module, if there are more than six. |
| outline | An unchanged owned file, or a changed file, as path, blob and signatures. |
| file | The complete text of a file, when excerpts cannot answer a condition. |
| contract | The document sections that a condition names. |
| check | Check verdicts and the reference of their output. |

The trace lists the items and gaps of every condition. No fact assigns a change
to one condition, so each condition keeps every change. A condition without
contract sections has an `Unknown` gap. A change that an excerpt cannot show is
a gap in reviews and in failed tests: a deleted, binary, renamed, copied or new
empty file, or another file mode.

### Failed tests

| Relation | Content |
| --- | --- |
| failure | The message, the expected and actual values, the place, the log reference and earlier repairs. |
| test | The complete body of the failed test. |
| fixture | Test members that the body names, over two steps. |
| subject | Production members that changed, that are in the call stack, or that the test names and that have fewer than 120 lines. |
| signature | Other production declarations that the test or a fixture names. |

A helper of a test file can have an abstract member and several implementations.
If the same file has at most four members of that name, they are supplied as
unconfirmed, and a gap still names them. With more than four, none is supplied.
Members of the name in other files are only named.

The body of one failed test can be a helper of another failed test. It is then
supplied once and serves both.

If several tests have the reported name, the failing line selects one.
Otherwise all of them are unconfirmed and a gap names them.

Changed declarations that no failed test names are listed in a gap. A test
that is reported twice is one requirement, and tests share equal excerpts.

### Compiler errors

The message of the compiler comes first, then the candidate text, then
SemanticDB files, and then a tool. Each step is used only for what is still
missing. Diagnostics with one cause share their evidence.

| Family | From the message | From the candidate or a tool |
| --- | --- | --- |
| Type mismatch | Expected and actual type | Nothing |
| Missing member | Name and receiver type | Imports in scope, and the receiver and its members with their signatures, closest name first |
| Unresolved symbol | Name | Imports in scope and definitions of the name |
| Overload | Argument types or expected type, and alternatives | Nothing |
| Implicit or given | Required type and reported candidates | Imports in scope and matching givens |

The families cover the messages of Scala 2.12 and Scala 3. A message of another
kind stays complete and leaves an `Unknown` gap. An ambiguous name belongs to no
family. It has the imports in scope beside its message. Every error has its enclosing
declaration with the lines that the change removed there. Proposed actions of
an earlier tool run are suggestions.

SemanticDB files are sought in the output directory that the compilation
reported and in the `meta` directory beside it. A document is used only when
its digest is that of the candidate text. It then gives the symbol of a
definition. An older, absent or damaged document is a gap.

The receiver is compared by its complete path, and an object differs from a
class. Only a member of exactly this type, with its symbol, is confirmed. Every
other definition rests on its name. Inherited members are a gap.

### Lookups

- One fact is searched once for each candidate and provider, also when it was
  missing.
- The caller sets the number of lookups and the elapsed time. A refused lookup
  is a `Withheld` gap.
- The search itself runs inside the lookup, so a refused lookup costs nothing. A
  search without a result is also recorded.
- Reviews and failed tests share the results of a search for a name.
- At most 40 definitions and 40 facts of a tool are listed for one error. Others
  are counted.
- The events record each call with its time, each reuse and each skip with its
  reason.

A compiler message of up to 16,384 characters is retained complete. Warnings
between or after its lines are not a part of it. They stay as empty lines, so
the line numbers still fit.

### Replay

The frozen cases were replayed on December 25, 2026 without sending them. The
sizes are encoded bytes of the selected evidence. Contract text is not
included, because these inputs name no sections for their conditions.

| Cases | Median | Largest | Below 524,288 | Below 100,000 |
| --- | ---: | ---: | ---: | ---: |
| 76 Step reviews | 402,831 | 1,511,123 | 55 | 0 |
| 17 repairs with failed tests | 149,807 | 1,467,420 | 14 | 6 |
| 11 failed compilations | 9,259 | 46,714 | 11 | 11 |

The other ten repairs of the baseline name no failed test in the retained
output. Nine of them ran `test-admission`, which prints only the suites, and
one failed to compile.

## Sufficiency

`WorkflowEvidenceForm.assess` judges every requirement on its own. It is
sufficient when no gap concerns it and each file that it needs as a whole is
present. Size is no reason: excerpts of a source above 512 KiB can be
sufficient.

| Effect of a gap | Meaning |
| --- | --- |
| Blocks | The requirement cannot be decided. |
| Names | It cannot be decided if its text mentions one of the names. |
| Note | The gap is shown and does not prevent a decision. |

A lower-case name such as `check` is also a common word. It counts only in
backquotes, after a dot or before a parenthesis. A file is also mentioned by
its name without the directory.

A complete file is required in these cases:

- The condition names a file, not a section of it.
- The declarations of a changed source are unknown.
- An unchanged source without known declarations names a changed member, so the
  impact is not bounded.

Every unchanged line that uses a changed member by name is supplied or can be
requested. None is only counted. The file before the change is rebuilt from the
diff, so removed names are found as well.

A name counts when the change touches its declaration, removes it or declares it
with another text. This includes the fields of case classes and enum cases,
parameters with `val`, the names of lists and patterns, and declarations that
share a line. Unchanged code cannot use a new name. A new member therefore
counts only if a parent type of the candidate has the name, or if it is marked
with `override`. The same holds for the members of a type that gets another
parent. A named argument can set a field. Many types have fields of the
same name. A value whose stated type cannot have the field is therefore no use.

These uses are not found, because the text does not show the name:

- calls of `apply`, `unapply` or a setter, and the use of a `given`
- infix calls and names in backquotes
- members that an `export` provides
- new members of an anonymous class or a `given`, and new fields of an enum case,
  that stand for a member of a parent type
- new members of a local class, and unchanged members of a subtype when only its
  parent gets another parent
- a changed field of a case class, if its class body or companion object declares
  the same name

Members of a class that holds tests are not searched, because other files do not
use them. Other test code is searched like production code.

If the declarations of a changed Scala source are not known, no text tells which
member changed or whom a line means. Then every line of another file that
contains a name declared in the source or in its removed lines can be requested,
also under the name that an import gives it. The complete text of the changed
source alone does not decide a condition that mentions such a name or a type of
the source.

## First input

`GoalPhaseBoundedContext.prepareFirst` writes the first input of a round. It
contains the decisive evidence, the facts that a condition mentions, and a
manifest. The manifest lists every changed path with its state, every condition
with its judgement, and all evidence that is not included. A listed entry has an
ID, its files, relation, conditions and size. The same input always gives the
same IDs. A changed file counts as shown when supplied text holds its added
lines and carries its removed lines. If only a part is supplied, the manifest
gives the number of the others.

Up to 20 files of one relation have their own entries. More files share entries.
An entry is small enough for a follow-up unless one relation has very much
evidence. Then it is larger, so that a relation has about 50 entries at most and
the list stays short. An input that does not fit otherwise gets a brief list:
the files of one relation share entries, without line numbers.

A condition can mention evidence that is not included: by the name of the
member, its owner or a file. It is then undecided. A `Withheld` gap names the
IDs to request, and the follow-up judges every condition again.

Decisive evidence always stays: the changed hunks, contract text, assertions,
failures, diagnostics, check verdicts and required files. For a failed test, the
hunks are those of the declarations that it reaches, and of the header of a type
that it names. Other changes are listed. If the input is too
large, the following steps are applied until it fits.

1. Text that other decisive evidence contains, and repeated log lines.
2. Complete unchanged files that no condition requires.
3. Added facts that no condition mentions, one relation after the other.
4. Context lines around changes outside declarations. The complete excerpt is
   listed.
5. The other added facts, one relation after the other.

If the decisive evidence alone is too large, the work is refused with its
measured size. Nothing is cut silently.

A follow-up names IDs of the manifest. Only its size limits their number. A
further follow-up receives the earlier ones: their evidence counts for the
judgement, and their text counts as carried context if it is sent again.
An unknown or already answered ID, another candidate, an item or an earlier
follow-up of another candidate or first input, and an excerpt, file, signature, outline or removed line that differs
from the candidate or its change are refused.

## Use by the workflows

The selected evidence replaces or joins the input of an existing request. The
workflow that owns the request keeps its scope, checks, independent review,
attempt counts, recovery and closure.

| Request | Ordinary input | With selected evidence |
| --- | --- | --- |
| Review of a Goal Phase | Complete files, or a bounded package | The first input, if the complete package is larger than the local target |
| Compiler repair of every entry point | The shared cause and its ranges | The same request with facts of the candidate beside the cause |
| Failed-test repair of a Goal Phase, `sm-test-fix`, `sm-goal-task` and `sm-delegate-task` | Complete files | Ranges and facts for the failed cases, if the complete files are larger than the local target |

- `sm-repository-sync` uses the evidence for compiler errors only. A failed
  test there, and a failed test of `sm-review-fix`, keep the ordinary input.
- Facts never move a repair from the local model to the free route. They are
  reduced until the request still fits the smaller limit.
- If the evidence cannot be collected, is not sufficient or does not fit, the
  ordinary request goes on. A compiler repair then also names the gap once. A
  failed collection never stops a repair.
- A verdict on selected evidence is admitted only for the conditions that it
  decides. For the others, the reviewer requests IDs of the manifest once. The
  runtime answers from the candidate of the same review.
- An edit is admitted only inside an issued range and on its exact text. See
  [Results of a repair](#results-of-a-repair).
- The attempt keeps the decision: the reason, the sizes, the conditions and the
  requested IDs. The bounded entries (`sm-goal-task`, `sm-delegate-task` and
  `sm-test-fix`) also keep it when no request is sent. A Goal Phase repair that
  is stopped by its size has no attempt and therefore no decision. Earlier
  attempts and packages without a decision keep their meaning.
- Every Scala source of the candidate can supply facts, also one that the work
  may not change. The ownership of the work limits its edits only.

`sm-workflow.goal-phase.evidence-selection` is `enabled` by default. The value
`disabled` sends the input without this evidence. It is not exactly the input of the time before this
Phase: since P36-08 a repair of ranges carries the reduced strategy and the present rules for its
answer with either value.

### Interruption

Collection reads the frozen candidate only: one Git listing, the worktree files
that equal the candidate, and at most 64 other files through Git. It writes
nothing and has no charge. If the runtime stops before the intent of a request is saved,
ordinary Advance collects again and gets the same input. After the intent, the
retained input is used, and an uncertain request or write is reconciled as
before. Neither case adds a repair count or a second charge.

## Limits

| | Local model | Free route |
| --- | ---: | ---: |
| Input bytes in one round | 100,000 | The configured value, at most 524,288 |
| Reserved for follow-up | 25,000 | A quarter |
| Context tokens | 131,072 | 1,050,000 |
| Reserved for the output | 22,000 | 22,000 |

- The complete text of a round is measured, with instructions and carried
  context. The sum of all rounds has no limit of its own.
- Tokens are estimated as one for three bytes. They are checked separately from
  the bytes.
- A repair input that decides every condition needs no follow-up. When it does not
  fit beside the reserve, it may use the reserve. A correction that then has no room is not sent.
- `sm-workflow.goal-phase.review-package-max-bytes` is the one setting of the
  free route. Preparation, dispatch, follow-up and splitting read it. Without
  it, the limit is 524,288 bytes.
- textus-ai-core refuses more than 524,288 bytes for one round. A larger value
  is therefore refused with this reason. Raising the limit needs a change of
  textus-ai-core first.

## Splitting a review

A review that is too large for the free route is divided into groups.
`WorkflowEvidenceSplit` builds the plan, and the review owner sends it. Splitting
changes the size of an input only. The candidate, the independence of the
reviewer, the scope and the verdict rules stay the same.

1. Each changed hunk with its evidence is one part. Parts are packed into groups
   that fit the first input of the route. Every hunk and every condition is in at
   least one group. A file, and one long hunk, can be divided between groups.
2. A link joins two groups when the change in one concerns the evidence of the other, for
   example a changed member and its use. The plan keeps each link.
3. The tokens of all groups, their possible evidence rounds and the joining review are
   estimated before the first send.
4. Each group is reviewed on its own. Its result is saved.
5. The joining review gets the results of all groups, the links and the changes
   that they join. It decides on interactions, and it alone gives the verdict.

| Case | Result |
| --- | --- |
| More than 12 groups, or a group that is not smaller than the complete input | No split. Nothing is sent. |
| The estimate is above the token limit | No split. Nothing is sent. |
| The answer of a group arrived, but was not admitted | No joining review, and nothing is sent again. The next route gets the undivided review. |
| The answer of a group may be lost | The review stops as unknown. |
| A group reports a finding, or a condition with another status than `satisfied` | An accepting verdict of the joining review is refused, also when the group itself accepts. |
| The host does not declare the `common_evidence` collection | No split, because a group result could not be saved. |

- `sm-workflow.goal-phase.review-split-max-tokens` is the limit of the estimate.
  It is 2,500,000 by default, and `0` turns the split off. The estimate counts
  every possible round. The remaining allowance of a day cannot be read here.
  textus-ai-core reserves each round before it is sent and refuses it otherwise.
- A result is saved under its content: the review, the group and its evidence. If
  the answer of a group is lost, the review stops as unknown. Advance sends nothing
  again. After a reissue, only the groups without a result are sent.
- The attempt keeps the plan, the sends, the tokens of each round and the reused results.
- All requests go through one common route. The workflow has one place that sends a repair and one
  that sends a review, and both use the same dispatch. This holds for the first send, a
  correction, an evidence round, a group, the joining review and a review that is
  released later. No kind of send has its own path. When prepaid credit is configured, the order is the
  daily allowance and then the credit, as for any other request. Automatic recharge stays off, so
  no send can cost more than the balance. The credit also holds the monthly free amount.

## Evidence requests

A review or a repair can ask for evidence once.

- A request names IDs of the manifest or of the list `available`, and a repair can also
  name lines of its files. Several IDs can be in one request.
- Every candidate file can be read. Text of a file that the work does not own is
  marked as read-only, and an edit of it is refused.
- A request with an unknown or repeated ID, lines that do not exist, another candidate or
  another form is refused as a whole. The request is then corrected once. It names
  the valid IDs and contains no evidence, and it does not count as the evidence round.
- The order of the routes belongs to textus-ai-core: the local model, the daily allowance, the credit.
  The workflow does not know which route is next and cannot start a request at a later one. A
  correction and requested evidence are ordinary requests that start at the first route.
- textus-ai-core goes on to the next route when a route declines, for example for the size, when it
  ends with a timeout, or when the workflow refuses its answer. See [Judging an answer](#judging-an-answer).
- A request of a review can be too large for the second input. It then gets the entries that fit, in the
  requested order, and the names of the others. A condition that needs one of the others
  stays open, so the candidate cannot be accepted on it.
- If the request stays unusable after its correction, the work goes to its caller.
- A call can return without a confirmed result. The request may then have arrived, so its allowance
  stays counted as used. The work stops and says so. Nothing is sent again by itself. The user can
  have an unknown review sent again with `--reissueUnknownReview`. A build of December 29, 2026 sent such a
  request again once. Its attempts stay readable.
- Every send has its own identity, tokens and outcome in the attempt. A resume
  repeats no send. Earlier attempts stay readable.

There is one evidence round, not two. In the retained work no route used a valid
first round and then named further evidence that would have been enough. A
second round costs one more complete input: about 6,000 tokens for a compiler
error on the local model, and up to 175,000 tokens on the free route. P36-10
found no retained case that stayed incomplete after a valid round, so one round
stays. The decision is made again when such a case appears.

## Judging an answer

The workflow gives textus-ai-core a function with each review and each repair. It judges the record of
an answer by the rules that later admit it. textus-ai-core calls it before it ends the request. The function
does not know the route and has no effect.

| Judgement | Meaning | What textus-ai-core does |
| --- | --- | --- |
| Accepted | A verdict, also a request for repair with its findings, or a repair that can be applied | It ends the request with this answer. |
| Needs context | A valid request for evidence, while an evidence round is left | It returns the request to the workflow. |
| Rejected, with a reason code | Every other answer | It keeps the answer and goes on to the next route. |

| End of a request | What the workflow does |
| --- | --- |
| `api-completed` | It admits the answer as before. |
| `needs-additional-context` | It prepares the evidence round. |
| `no-usable-answer` | Every route was used. An unusable request for evidence is corrected once. Otherwise the work goes to Claude or to its caller by the existing rules. |
| `api-uncertain` | It stops. Nothing is sent again by itself. |
| `evaluation-failed` | The function could not judge. The work goes to its caller. Nothing is sent again by itself. |
| `route-preparation-failed` | The configuration of a later route is invalid. The work goes to its caller, and the message gives the reason. |

- The function is sent only to a service with the capability `textus-ai.generic-result-evaluation.v1`.
  Any other service ends the request with the first answer, and the workflow judges it afterwards.
- The receipt of an attempt keeps every refused answer with its reason, route, attempt, receipt and time.
  This also holds when a later route succeeds. The log has the same data without the answer. The tokens of refused answers count.
- The design of a strategic task has one possible model. It is sent without the function.

## Time limits

- A request has a time limit of its own only when its work has one. Otherwise the settings of textus-ai-core
  decide: 90 s for the local model, 60 s for the daily allowance, 60 s for the credit and 240 s in all.
  They are `textus.ai.routing.timeout.{local,daily,credit,total}-seconds`.
- The diagnosis of the AI routes has the same limits as ordinary work.
- `sm-workflow.claude-code.large-review-timeout-seconds` is the time of the large Claude review. The default is
  600, and 1 to 86400 are possible. Another value is a configuration error.

## Results of a repair

| Rule | Before P36-09 |
| --- | --- |
| The lines of an edit are inside one issued range, and `expected` is inside these lines. | The lines had to be the first and last line of the range. |
| `expected` can occur several times in the file if it occurs once in the named lines. | It had to be unique in the file. |
| The schema requires every field that the admission reads. | The schema required the path and the new text only. |
| A report on acceptance conditions is needed only if a condition applies to a repair. | It was needed even without a condition. |
| An open issue that an earlier repair reported `FIXED` can be left out. It keeps that report, with the note that it was not judged again. | Every assigned issue had to be named. |
| The empty form of an evidence request in a completed result is ignored. | It refused the result. |

- An issue that a review or a check has judged since must be named. This includes a reopened,
  an unresolved and a not reviewed issue.
- Compiler errors for a missing name, a missing member, an implicit value and an
  ambiguous name can start in the imports. The imports of the failing file are therefore an
  issued range, if the request still fits.
- The path, the blob, the exact text and the ownership are checked as before.
  Compilation, tests and the independent review follow every edit.

## Routes

`WorkflowAiDispatch.RouteProperties` describes a route: identity, order, input
limit, deadline, follow-up support and billing class. `routeFits` measures one
request against each route in this order. A route that is too small does
not refuse the request for the next one.

- The Claude review selects its route with these properties. The order and the input limit
  select the route, follow-up support decides how the evidence is prepared, and
  the deadline and the limit bound the call. The billing class is a description.
- The local and the free route have no properties in the product yet. textus-ai-core
  selects them with its own limits and allowance, and `packageLimitC` bounds the input here.
- A further Claude recipe needs its properties and its entry in the list of recipes
  in `ClaudeCode`. The limits, the deadline and the accepted capabilities come from this
  list. An oversized review takes the first route above the ordinary limit, and no
  other one after it. A second larger recipe therefore also needs a change of
  `routeOfReview`, which must select the same route again when a review resumes. A route of another provider also needs an adapter and a place
  in the order of `GoalPhaseNativeWorkContinuation`. Neither changes the selection of
  evidence or the admission. `WorkflowAiRouteEligibilitySpec` judges a fixture route.

| Claude route | Input bytes | Deadline | Capability |
| --- | ---: | ---: | --- |
| `claude-code` | 524,288 | 180 s | The existing one |
| `claude-code-large` | 1,048,576 | 600 s, configurable | `sm-workflow-claude-code-large-review-v1` |

- The large route takes only a complete review that the free route refused for
  its size. It runs without tools, as the ordinary route does.
- It needs its own program in the process plan of the host. Without it, the review goes to the
  caller with the reason `claude-program-not-admitted`. No host has registered
  it yet, and the bridge script still stops at 524,288 bytes. Both have to change
  before an installed command can use it. This work moved to [Phase 25.6](../phase/phase-25.6.md).
- Claude records its own reason for each oversized review. The size limit of the free
  route is no longer its reason. The reviewer stays independent, the candidate is
  checked again, and a dependent reviewer is refused.

Both possible forms were measured on December 28, 2026 with one real review
above the limit (P17-09-10). The calls ran outside the workflow, and their
verdicts were not admitted.

| | Complete input | Reduced input and read-only files |
| --- | ---: | ---: |
| Request bytes | 674,302 | 68,059 |
| Files to read | none | 38 (2.4 MB), and the diff of 240 KB |
| Seconds | 43 | 42 |
| Turns | 2 | 8 |
| Input tokens, new | 285,000 | 82,000 |
| Input tokens, from the cache | 0 | 271,000 |
| List price in USD | 2.37 | 0.80 |
| Result | Verdict in the required form | Verdict in the required form |

The raw answers are in ignored local storage. The complete input was selected, because it needs no file access and therefore
no new permission. The other form costs less and stays an option. One case does
not show the quality of either form.

## Contract of the own Step

A Step review with selected evidence and a repair of ranges carry the strategy,
the plan entry and the acceptance contract of their own Step. The digest of the
complete strategy names what is left out. The issued work keeps the complete text.

- A review package with complete files, a repair with complete files, the units of a grouped
  repair and a Phase review keep the complete contract.
- Issued repair requests and complete review packages from before this rule stay valid. A Claude
  review that was started or refused with the earlier selected evidence no longer
  matches its package. It stops, and nothing is sent a second time.

The frozen cases of the [replay](#replay-with-real-inputs) were built again.
Nothing was sent.

| 524,288 bytes, first request and one follow-up | Before | Now |
| --- | ---: | ---: |
| 76 Step reviews, free route | 41 | 54 |
| 17 repairs with failed tests, free route | 16 | 16 |
| 17 repairs with failed tests, local model | 0 | 7 |
| 76 Step reviews, local model | 0 | 0 |
| Median contract of a Step review in bytes | 136,164 | 67,208 |

Lines of a warning are no longer the source of a repair. A request whose only
source lines came from a warning is not built.

## Unusable answers

An answer passes four points. Only the last one makes it an adopted result.

| Point | Meaning |
| --- | --- |
| Returned | The route has a receipt for the call. |
| Converted | Every typed field of the answer can be read. |
| Admitted | The answer fits the issued work: conditions, evidence, owned files and issues. |
| Adopted | A review verdict was recorded, or a repair was applied and its check passed. |

- A call that failed, timed out, was declined or is uncertain is not returned.
  Its answer is not judged, and it never counts as a completed answer.
- An admitted review can ask for a repair. This is an adopted verdict and not the
  acceptance of the candidate.
- A refused answer is kept with the point and the name of its reason. The reason
  holds no text of the answer. The original answer is kept apart as evidence.
- A refused review of the daily allowance or of the credit gets one correction, with the name of
  the field and its rule. A refused repair proposal gets none. Its reason goes to the next worker.
- An answer of the local model can be unusable: its proposal or verdict is refused, or it
  asks for evidence that cannot be supplied. textus-ai-core then goes on to the next route in the same
  request. After the last route the work goes to its caller with every reason. The workflow itself does
  not choose a later route. See [Judging an answer](#judging-an-answer).
- A correction or an evidence round is a second request. If it gives no answer, the message still names
  how the first request ended and which answers were refused in it.
- An answer of the free allowance can ask for evidence, but the provider does not keep that
  answer. The second send then has the complete input and the evidence. It keeps the work kind of the
  first. The daily route counts the tokens of a review, but takes one token for each byte of any other
  kind, and its limit is 491,808 tokens. Under another kind a second review of about 510,000 bytes was declined.
- A second send needs the tokens of the first. The daily route reports only the observed total,
  and that total is enough. An estimate, or parts that disagree with their total, is not.

**Reasons of a review.** Before P36-10 every failed conversion had the one reason
`typed-conversion`, and its correction named no field.

| Point | Reasons |
| --- | --- |
| Conversion | `invalid-review-observations`, `-fix-assessment`, `-issue-report`, `-plan-revision`, `-dependency-proposal`, `-completion-conditions`, `-finding-sources`, `-dependency-validation`, `-diagnostic-repair`, `-context-assessment`, `-review-followup` |
| Conditions | `missing-condition-ids`, `unexpected-condition-ids`, `missing-and-unexpected-condition-ids`, `repeated-condition-ids`, `invalid-condition-status`, `unexpected-acceptance-report` |
| Verdict and evidence | `invalid-public-outcome`, `unexpected-missing-evidence`, `insufficient-context-without-request`, `unusable-evidence-request` |

- The schema and the text now name the two categories of an observation. An unknown
  category had refused four of eight answers, and nothing had told the rule to the provider.
- A review without an issued condition gets a schema without the report on conditions, and
  the schema allows no other field. Claude gets the general schema, in which the report is
  optional. On every route a reported condition that was not issued refuses the
  answer with `unexpected-condition-ids`. An empty report
  refuses it too, with `unexpected-acceptance-report`. The request no longer offers the empty form.
- The reasons `insufficient-context-without-request` and `unusable-evidence-request` belong to
  a review with complete files. A review with selected evidence ends as `review-context-incomplete`
  after its own correction.
- A result that was admitted before the rules on repeated conditions and their status stays readable.

**Reasons of a repair.** The message to the next worker names the reason in parentheses.

- The form: `outcome-is-not-completed`, `missing-fields:…`, `unexpected-fields`,
  `evidence-request-in-completed-result`.
- The edits, with their number: `edit-N:fields-differ`, `edit-N:path-is-not-owned`,
  `edit-N:blob-differs`, `edit-N:lines-and-original-text-missing`,
  `edit-N:lines-are-outside-the-issued-ranges`,
  `edit-N:original-text-is-not-in-the-lines`. Also `no-edit`, `file-is-unchanged`,
  `mixed-edit-forms`, `invalid-edit`, `stale-edit`, `ambiguous-edit` and `overlapping-edits`.
- The issues: `issues-differ-from-the-assignment`, `issue-is-not-reported-fixed`,
  `invalid-issue-report`.

A replay compares a recorded repair with the forms that earlier rules wrote for
the same answer. A Session with an older repair therefore stays readable.

## Reasons of a repair without a request

- `repair-write-scope-unavailable`: the finding names no place in an owned file.
- `package-size-limit`: the complete scope is known and too large. Both sizes are kept.
- A refused proposal keeps the reason of its refusal.

A finding may name a source by the end of its path, such as `Example.scala:12`.
Exactly one owned file has to match. If two match, the place stays open. A name that
matches no owned file gives no range. If the finding also names an owned file, the
repair gets the range of that file only.

All 14 repairs of Phase 34 without a scope were built again with their real candidate.
Nothing was sent. 11 now have a scope, and their requests have 9,365 to 25,583
bytes, which fits the local model. In three repairs a finding names no line.
Whether the 60 lines around each place are enough for the repair was not tested.

## References of delegated work by state

Each reference that gives no context has a state. The state is kept with the attempt
and shown in its reason, without the reference's content.

| State | Meaning |
| --- | --- |
| absent | The named evidence or file does not exist. |
| unreadable | It exists and cannot be read. |
| stale | It exists in another revision. |
| out-of-scope | The runtime has no reader for this kind of reference, or it belongs to other work. |

This applies to reviews and repairs. [Phase 38](../phase/phase-38.md) (P38-06)
delivers the references.

The five logs hold 104 such delegated works from December 4 to 21 in 20 Sessions, and
the stores of all 20 are kept. Every Session names sources of the chat or files, such as
`codex-message:` and `file:`, and delegated work has no reader for them. The state is
therefore `out-of-scope` for all of them, including the 57 of December 12 to 18.
The single failures were not replayed, so a second reason behind this one is possible.

## Work that no route takes

The cohort of December 12 to 18 again, by what is missing and who owns it:

| Reason | Count | What is missing | Owner |
| --- | ---: | --- | --- |
| `unsupported-work-kind`, implementation | 14 | A route that writes new source without a failed check | Phase 38 |
| `unsupported-work-kind`, delivery acceptance | 11 | Nothing. The accepting actor has to decide this | The requester of the work |
| `native-retained-constraint`, repair | 20 | A repair without the constraint kept with the work | The delegated work that keeps it |

Claude gave no evaluation in 105 cases of that time. 52 of them are exits by size:

| Reason | Count | Now |
| --- | ---: | --- |
| `complete-review-package-too-large` | 47 | Claude judges the request by its own limit and records its own reason. |
| `claude-repair-has-no-admitted-bounded-recipe` | 2 | Unchanged. The repair needs a bounded request and a registered program. |
| `package-size-limit`, repair | 5 | The selected evidence is tried first. A repair that is still too large keeps this common reason, because the repair recipe of Claude has the same limit of 524,288 bytes. |
| Other reasons of an earlier route or of the scope | 51 | Unchanged. They do not depend on the size of the API input. |

The 21 oversized reviews of Phase 34 had complete inputs of 678,381 to
2,662,035 bytes or more. At most four of them fit the 1,048,576 bytes of the large route. Their size no longer stops the evaluation of Claude, and the selected evidence is tried first.

## Storage and reuse

The encoded evidence has the form `sm-workflow.evidence.v1`. Reading it returns
the same record. A request without evidence takes the baseline path. A damaged
or unknown record is refused.

Evidence of another candidate is never reused. If a source, the target, the
source set, the compiler options, the class path or a tool version changed,
every fact of the build or a tool becomes a `Stale` gap: check verdicts, test
failures, diagnostics, symbols of a tool and proposed edits. The same applies to
such a fact without a recorded basis. An excerpt, and a name that was found in
the text, belong to the candidate and need no basis.

## Replay with real inputs

The frozen cases and eleven failed compilations were replayed on December 28,
2026 with the complete issued work: instructions, contract, issues, checks and
evidence. **Nothing was sent.** The sizes and classes are therefore replayed, not
measured with a provider. `WorkflowEvidenceBaseline.place` gives each case one
class. The records of each case are in ignored local storage.

The local program `ReplayReal` read the retained work of each case and called the
connected preparation of reviews, failed tests and compiler errors. `real.sh` and
`real2.sh` start it in several processes. All 105 cases and all 11 compilations
ended without an error. The delivered limit accepts at most 524,288 bytes. The
values for 786,432 bytes come from a copy outside the repository in which only
that constant was larger.

### Classes

In real work, all 78 reviews and 27 repairs stopped because of their size. The
present ordinary request, which does not contain the selected evidence, fits
the free route for four of the repairs (240,340 to 450,444 bytes). That is no
gain: its only source lines come from a warning about `build.sbt`. It has the output
of the failed check, but no source of the failure. Three of the four now get selected evidence.

| Cases | Local model | Free route | Free route with one follow-up | Split | Outside |
| --- | ---: | ---: | ---: | ---: | ---: |
| 76 Step reviews | 0 | 37 | 4 | 35 | 0 |
| 17 repairs with failed tests | 0 | 16 | 0 | 0 | 1 |
| 11 failed compilations | 11 | 0 | 0 | 0 | 0 |
| 2 Phase reviews | 0 | 0 | 0 | 0 | 2 |
| 9 repairs that name only a failed suite | 0 | 0 | 0 | 0 | 9 |
| 1 repair of generated source | 0 | 0 | 0 | 0 | 1 |

- The 35 reviews need two to four requests. This is a calculation: each changed
  file with its evidence is one part, and each request carries the contract.
  The integration review of a split is not included.
- The remaining repair has 38 failed tests and needed 433,776 bytes. The first
  request had room for 393,216 bytes. Since P36-10 it may use the reserve and fits.
- The diff of a Phase review joins the diffs of its Steps. Their line numbers
  belong to different candidates, so the selection refuses it. It needs a split
  by Step or the diff of the whole Phase.
- The output of nine repairs names the failed suite and no test. Later checks
  read the test report for this. The report of these runs was not retained.
- One repair failed in generated source and has no diagnostic in an owned file.
  The connected preparation would still send its ordinary request with only the
  lines of `build.sbt`. P36-08 must stop such a request.

The smallest, median and largest complete input in bytes:

| Cases that fit | Smallest | Median | Largest |
| --- | ---: | ---: | ---: |
| 41 Step reviews, free route | 141,192 | 314,070 | 388,712 |
| 16 repairs with failed tests, free route | 113,755 | 193,864 | 363,048 |
| 11 failed compilations, local model | 34,916 | 60,536 | 66,731 |

### What widens the scope

| Means | Step reviews | Repairs with failed tests |
| --- | ---: | ---: |
| Selection, 524,288 bytes with a quarter in reserve | 37 | 16 |
| One follow-up | 41 | 16 |
| 786,432 bytes with a quarter in reserve, calculated | 61 | 17 |
| 524,288 bytes without a reserve, calculated | 60 | not calculated |
| Split at 524,288 bytes, calculated | 76 | 16 |

- Three quarters of 786,432 bytes are 589,824 bytes. Most of the gain of the
  larger limit is therefore room that the reserve takes from the smaller one.
- 786,432 bytes need a change of textus-ai-core first. The reserve needs none.
- A larger limit loses no case.

### Why the local model gets no review and no failed test

The contract without any evidence has a median of 136,164 bytes in a Step
review and 55,843 bytes in a repair with failed tests. The room of the local
model is 75,000 bytes. The largest part is the strategy application, with a median of
48,022 bytes in reviews and 50,012 bytes in these repairs. It holds the strategy of every
Step of the Phase. The plan of all Steps adds 23,556 bytes to a review, and two
forms of the same acceptance contract add 26,276 bytes.

With the own Step only and one acceptance contract, the contract of a review
would be about 50,500 bytes. Then 970 of the 1,292 changed files would fit
the local model as one part. No whole review would. Without the strategy, two of the 17
repairs would fit. These are calculations. P36-08 and P36-09 own the change.

### Known findings

Independent reviewers read only the selected input. They did not know that
findings existed, and the comparison was made afterwards.

| Sample | Result |
| --- | --- |
| 4 Step reviews with 11 known findings | All four gave the recorded verdict `repair`. They found five known findings and part of a sixth, and reported other defects. |
| 4 repairs with failed tests | One proposed the edit that really repaired the test. Three asked for more evidence and proposed nothing. No edit was wrong. |

- All four sampled reviews had really needed a repair, and one of them found
  neither of its two known findings. The equal verdicts therefore prove little.
  A later sample must contain accepted reviews.
- For 25 reviews that fit, the lines that 56 known findings cite were compared
  with the input. All 66 cited lines that the change touched are supplied. Of 91
  other lines, seven are supplied. These are unchanged code.
- Four of the five missed findings also depend on such unchanged code, for example a
  consumer that does not know a new outcome, or an operation that a test starts
  by its name. The cited code of the fifth was supplied.
- The first check of a failed test showed that helpers with several implementations
  were left out, although the real repair changed them. They are supplied now.
  This adds up to 40,697 bytes and changes no class. The repeated check of that
  case still asked for more evidence, mainly values that exist only when the
  test runs.

The sample shows that defects can be detected and that a missing fact leads to a
question instead of a wrong edit. It does not show that a review on selected
evidence finds as much as a review with the complete repository.

### Requests that were really sent

| Cohort | Eligible | Sent | Accepted first | Accepted | Tokens |
| --- | ---: | ---: | ---: | ---: | --- |
| Frozen cases, either route, complete input | 105 | 0 | 0 | 0 | none |
| Frozen cases, either route, selected input | 105 | 0 | 0 | 0 | none |
| Failed compilations, either route, with and without facts | 11 | 0 | 0 | 0 | none |

Other repairs were sent with the earlier bounded ranges and are in no cohort above:

- December 18 to 25: 22 repairs were sent, and none was adopted. In 13 the
  follow-up failed: six requested invalid ranges, five requested none and two
  had no evidence for the request. Eight proposals were refused, and one call
  failed at the provider. The log has no reason for these nine. The issued work
  has it. Tokens and time were not collected here.
- Phase 36: eight repairs were sent by the installed command, which does not have the
  selection yet. One was accepted.

| Repair | Request bytes | Route | Provider seconds | Tokens | Result |
| --- | ---: | --- | ---: | ---: | --- |
| P36-01, 122 | 69,134 | Local | 29.1 | not kept | Not admitted |
| P36-01, 167 | 81,225 | Local | 23.4 | 21,042 | Not admitted |
| P36-01, 217 | 267,280 | Free | 8.8 | 73,839 | Accepted |
| P36-01, 308 | 271,112 | Free | 32.0 | 76,741 | Not admitted |
| P36-03, 769 | 92,334 | Local, then free | 30.0 and 9.9 | not kept | Local timeout, then not admitted |
| P36-03, 1237 | 378,017 | Free | 10.1 | not kept | Not admitted |
| P36-03, 1320 | 378,597 | Free | 7.7 | not kept | Not admitted |
| P36-05, 1630 | 77,488 | Local | 27.1 | 20,576 | Not admitted |

These seconds are the calls of the provider only.

For the frozen cases, escalations, regressions, time and cost for each accepted
repair are not measured. This table is of P36-05. The later steps did not send these cases
with and without the selection either. The comparison moved to
[Phase 25.6](../phase/phase-25.6.md). Failed acquisition, stale
facts and several modules are covered by controlled specifications only:
`WorkflowEvidenceSelectionSpec`, `FailedTestEvidenceSpec` and
`ReviewEvidenceSelectionSpec`. A case that a deterministic tool settles is in no cohort.

### Paired compiler causes

The same eleven causes were built with and without facts on the same candidate.
Every request fits the local model in both forms.

| | Without facts | With facts |
| --- | ---: | ---: |
| Smallest | 29,340 | 34,916 |
| Median | 57,546 | 60,536 |
| Largest | 61,818 | 66,731 |

No answer was requested, so nothing shows yet whether the facts help.

### Splits, repairs and local times

These values are of December 28, 2026 (P36-09). Only the local model received a
request. The free route received none.

**Splits, calculated.** 78 retained reviews were divided for the free route:

| Result at 524,288 bytes | Reviews |
| --- | ---: |
| Fits without a split | 54 |
| 2 groups | 19 |
| 3 groups | 2 |
| 4 groups | 1 |
| Phase review, no request | 2 |

- Each joining review fits, with 102 to 384 KB. The largest review had 933,613 bytes. Its
  groups have 389, 391, 389 and 225 KB, with 268 links. The estimate is 632,532
  tokens, and one input for the same review would have 333,205. A split
  therefore costs about twice the tokens.
- For the local model, 4 of the 78 can be divided. The contract of the other
  reviews leaves no room, or they need more than 12 groups.
- The local model skipped six earlier Phase 34 reviews for their size. They are four different inputs of 145 to
  196 KB. All four can be divided for it, into 4 to 8 groups, and each joining review fits.

**Repairs that the local model did not get or did not finish.**

| Earlier result | Requests | Now |
| --- | ---: | --- |
| Incomplete after the first answer | 4 | All fit the local model, with 10 to 26 KB. |
| Skipped for the size, compiler error | 5 | All fit, with 27 to 50 KB. |
| Skipped for the size, review finding | 2 | Both fit, with 38 and 49 KB. |
| Skipped for the size, failed test | 1 | Fits the free route only, with 245 KB. |
| Skipped for the size, no diagnostic | 2 | No request. The build stopped before the compilation. |

**Recorded answers.** Twelve recorded answers of the free route had an edit and were
not admitted. They were judged again. Now eight are. Five of the eight correct a compiler
error, and four of these five compile at their candidate without an error.

**Answers of the local model.** The four incomplete repairs and the eleven failed
compilations were built with the present code and sent to the local model outside
the workflow. The edits were applied to a copy of their candidate, and the changed file
was compiled with the sources that it needs. No Session changed, and no test ran.

| | Requests | `insufficient-context` | Admitted | Compiled without an error |
| --- | ---: | ---: | ---: | ---: |
| Without the rules above | 15 | 15 | 0 | 0 |
| With them, first run | 15 | 2 | 8 | 1 |
| With them, second run | 17 | 5 | 5 | 2 |

- The second run adds the two repairs of a review finding, and its request explains the rule for
  issues that were already reported `FIXED`.
- `454e-3461` renamed a value that was declared twice. It compiled in both runs.
  `6ee0-278` corrected an import in the second run. Both had one error
  before the edit.
- The other admitted edits left errors or added some. The local model mostly guessed
  names and types there. Compilation has to follow each edit, and an edit that does not
  help must be removed again.

**Local times.** One request each, `gpt-oss:20b` on an Apple M5 Pro with 48 GB,
with the form of textus-ai-core 0.2.3 and a deadline of 180 s for the measurement:

| Input bytes | Requests | Seconds |
| --- | ---: | --- |
| 10,000 to 30,000 | 18 | 8.1 to 24.1 |
| 30,000 to 50,500 | 17 | 8.2 to 32.1 |
| 50,500 to 78,000 | 4 | 14.6 to 27.8 |
| 78,000 to 90,000 | 3 | 15.2 to 30.9 |
| 93,515 | 1 | 42.4 |

- The deadline was 30 s up to textus-ai-core 0.2.3. The output takes most of the time of a small
  request, and the largest permitted output of 2,048 tokens needs about 35 to 50 s.
- An input of 100,000 bytes with the largest output needs about 75 s, with the
  loading of the model. This is calculated. The local deadline is therefore 90 s since
  textus-ai-core 0.2.4.

### Refused answers

These values are of December 28, 2026 (P36-10). The retained answers were judged
again with the present code. Nothing was sent.

**Reviews.** Eight answers of the free route were refused by their type. They belong to
five reviews, because 470 was reissued as 475, 1224 as 1229, and 1706 as 1711.

| Review | Cause | With the cause corrected |
| --- | --- | --- |
| Phase 34, 470, 475 and 1224 | Unknown category of an observation | Admitted |
| Phase 34, 1229 | Evidence request that names the Step as condition and no blob | Refused, `unusable-evidence-request` |
| Phase 36, 33 and 63 | Report on conditions, although none was issued | Admitted |
| Phase 36, 1706 | Unknown category, and conditions that were not issued | Admitted |
| Phase 36, 1711 | Asks for evidence and names none | Refused, `insufficient-context-without-request` |

The number is the issued work. Six of the eight failed for their form only. The new
requests for 33 and 63 were adopted, one as a request for repair and one as
acceptance. Two further reviews of Phase 34, 390 and 516, asked for evidence that could not be supplied. The log
gave them the general label. Now it records `provider-context-incomplete`.

**Launches of Phase 34.** Both logs agree with the retained attempts:

| Route | Answered | Outcome |
| --- | ---: | --- |
| Local, repair | 3 | All stopped at the evidence follow-up. |
| Free, repair | 4 | Two invalid evidence requests and two refused proposals. |
| Free, review | 6 | Four refused by type and two evidence requests. |
| Local, no confirmed launch | 2 | One timeout and one failure. Neither has an answer. The free route took both. |

**Evidence requests, December 18 to 25.** Five local requests named no range, and two an
invalid one. On the free route four were invalid and two asked for evidence that could not be supplied.
All 13 kinds now end in a correction or in an answered request, except evidence
that the candidate does not have.

**Proposals, December 18 to 25.** Eight returned proposals were not adopted:

| Repair | Reason with the present rules |
| --- | --- |
| Phase 17, 4861 | `edit-1:fields-differ` |
| Phase 17, 4927, 5661 and 8252; Phase 37, 798 | None. They are proposals now. |
| Phase 17, 5309 | `issues-differ-from-the-assignment` |
| Phase 17, 8291 | `edit-4:original-text-is-not-in-the-lines` |
| Phase 37, 280 | `edit-1:lines-and-original-text-missing` |

**Inputs stopped by their size.** The 78 reviews and 27 repairs were built again:

| Work | Sent whole | Split | Not sent |
| --- | ---: | ---: | ---: |
| Step reviews | 54 | 22 | 0 |
| Phase reviews | 0 | 0 | 2 |
| Repairs with failed tests | 17 | 0 | 0 |
| Other repairs | 0 | 0 | 10 |

- Seven of the 17 repairs fit the local model. The largest has 38 failed tests and
  419,963 bytes, and it uses the reserve.
- Outside the scope are the two Phase reviews of Phase 17. Their diff joins the diffs of the Steps, and
  its line numbers belong to different candidates. P36-11 or the work on Phase
  reviews needs the diff of the whole Phase.
- Outside the scope are also ten repairs without a place in a source. The output of nine names the failed suite
  and no test, and no report of these runs was kept. One failed in generated source.

### One real case on the installed command

On December 28 and 29, 2026, ordinary work supplied no case for the local and the free
repair. A retained real case was therefore repeated in a disposable clone: the
first candidate of P17-16 in Phase 17, with error `E161` for a name that is defined twice in a spec.
Every repetition used a new Session, the installed command and the ordinary configuration, which has a
prepaid route. The local deadline was 30 seconds, and the request had 30,872 bytes in runs 3 to 6.

| Run | Local model | Free route | Result |
| --- | --- | --- | --- |
| 1 | No answer was requested | Not sent | BSP discovery in the fresh clone stayed unknown. The Session stopped. |
| 2 | 14 s, refused: `lines-are-outside-the-issued-ranges` | Not sent | The caller got the repair. |
| 3 | Timeout after 30 s | 5 s, adopted | Compile and test-admission passed. |
| 4 | 11 s, refused: `original-text-is-not-in-the-lines` | Not sent | The caller got the repair. |
| 5 | 24 s, refused: `evidence-request-in-completed-result` | Not sent | The caller got the repair. |
| 6 | 9 s, adopted | Not needed | Compile and test-admission passed. |

- An adopted answer was admitted by the route, admitted as a proposal and applied by the
  File effect. Both checks then ran on the new candidate.
- Both adopted repairs are the same edit. It renames the value, but not its one later use.
  The spec still compiles, because the use now names the method. Its suite is
  not part of test-admission, and the review did not report it.
- The three refused local answers were wrong or contradictory. They were not refused for their form only.
- In these runs the free route was not asked after a refused local proposal, and the caller
  got the repair instead. Since textus-ai-core 0.2.4 the next route gets it in the same request. See
  [Judging an answer](#judging-an-answer).
- The review of run 3 was 1,947,683 bytes as one package and went to the caller. It
  was not divided, because a prepaid route was configured. That is corrected.
- The review of run 6 was divided into groups of 389,861 and 193,328 bytes and a
  joining review of 160,320 bytes. All three went to the verified free route and took 40
  seconds together. The verdict `repair` with one finding was admitted.
- Making the whole enclosing test editable was measured with five requests for each form and
  not adopted. The answers took longer and named more wrong lines.

### Ordinary operation on the installed command

These results were obtained for P36-11 on December 28 and 29, 2026. Ordinary work supplied reviews
for the free route only. The other cells use retained real cases of Phases 17 and 36 in a
disposable clone, each with a new Session, the installed command and ordinary Advance.
The payloads were not changed by hand.

**Changed build of the clone.** The `build.sbt` of the clone was changed for the retained cases of
Phase 36, so their checks were not the ordinary ones:

- In the cases of P36-09 (commit `bff45e4b` of the clone), test-admission runs only
  `WorkflowEvidenceSplitSpec`. In those of P36-03 (`e5bd4b3b`), it runs only `WorkflowEvidenceSelectionSpec`.
- Both set the random seed 14 before the suite. A failure that depends on chance then repeats every time.
- Both change the reporter of the tests, so that it also prints the text of a failure.
- Both turn SemanticDB off for the tool modules and pin ScalaMeta, so that Metals can open the
  build. The clone of the compiler errors has only this change.

The sessions of P36-09 repeat one case. The four free failed-test repairs (`812be58c`, `68a22ed8`,
`8eac4d16` and `eb09e5fc`) all concern the same assertion of `WorkflowEvidenceSplitSpec`. The four local
verdicts and the free verdict of `68a22ed8` judge its correction in that one file. These are not
independent results. "The failed suite passed" means this one suite with the fixed seed, and the complete
test-admission did not run on these candidates.

The installed command was built from the maintained `main` of sm-workflow, which is ahead of
this Phase's code. Its later corrections come into `development` after this Phase closes. The
build is named where it matters: `a81576f7` uses textus-ai-core 0.2.3, and
`4968e264` uses 0.2.4-SNAPSHOT with a local deadline of 90 seconds.

| Cell | Session | Input in bytes | Model | Admission and checks |
| --- | --- | ---: | --- | --- |
| Review, local | `1a815372`, `812be58c`, `68a22ed8`, `8eac4d16` | 73,332 to 76,434 | `gpt-oss:20b` | Verdict `accept` was admitted, 16 to 20 seconds |
| Review, free | `68a22ed8` | 74,293 | `gpt-5.6-terra` | Verdict `accept` was admitted |
| Review, free, with requested evidence | `47e4bfef` | 361,919, then 512,553 | `gpt-5.6-terra`, then `gpt-6-astra` | Verdict `repair` with three findings was admitted |
| Compiler error, local | run 6 above | 30,872 | `gpt-oss:20b` | Applied. Compile and test-admission passed |
| Compiler error, free | run 3 above | 30,872 | `gpt-5.6-terra` | Applied. Compile and test-admission passed |
| Failed test, free | `812be58c`, `68a22ed8`, `8eac4d16`, `eb09e5fc` | 76,628 to 77,542 | `gpt-5.6-terra` | Applied. The failed suite and compile passed |
| Failed test, local | None | | `gpt-oss:20b` | No adopted result |

- **Evidence on request.** The review of `47e4bfef` asked for five evidence IDs in its first
  answer. The second input contained them, and its verdict was admitted. The two rounds took
  94,114 and 133,156 tokens, on two models of the verified allowance.
- **Failed test on the local model.** About 19 answers gave no usable repair: about 16 before
  the longer deadline and three with 90 seconds. The last three came within the deadline, all without
  naming the lines that they missed. One of them already described the right correction. The same request then went on to the free allowance, whose
  repair was applied and passed. No work went to Codex.
- **After a refused answer.** With 0.2.4-SNAPSHOT the request itself goes to the next route. The refused
  answer, its reason, its tokens and the time of the judgement stay in the receipt.
- **Independent check.** Another reviewer read the candidates of the adopted reviews, without running them.
  - The verdicts `accept` of `1a815372`, `812be58c`, `68a22ed8` and `8eac4d16` were justified. In the last
    two, the reviews did not mention that the corrected test no longer shows that a random case
    reaches a division. The loss is small, because fixed cases cover the division.
  - The verdict `repair` of `47e4bfef` was right. One of its findings is real and two are partly real,
    all of low severity. The review **missed four known defects** of medium severity, which a later
    review had reported: the list of available evidence has no size limit, the manifest
    counts partly shown files as shown, a condition with more than 20 withheld
    entries stays undecided, and outlines are not authorized.
    Commit `179b2b43` of this Phase had already corrected all four.
  - Whether the input of that review contained the evidence for these four was not checked.
- **Other quality limits.** The review of `54d1036a` accepted the candidate for which `47e4bfef` asked for a
  repair, so one `accept` does not prove a large candidate sound. One free repair,
  in `51dfe79d`, passed by weakening the test, and its review asked for a repair.
- **Day boundary.** A request at 23:59:31 UTC had no candidate on the daily route and went to the
  caller. The daily basis ends at midnight UTC, and less than the 60 seconds of the route
  were left. This reason is inferred from the times.
- **Paid use.** No request used the prepaid route.

**Record for tuning.** The first table counts the ordinary work of this Phase, without the
retained cases. Its local deadline was 30 seconds.

| | Repairs | Reviews |
| --- | ---: | ---: |
| Sent | 11 | 10 |
| Input in bytes: least, median, most | 47,908; 81,225; 378,597 | 142,533; 241,123; 414,750 |
| Returned with a result | 5 | 6 admitted: 4 `repair`, 2 `accept` |
| Not usable | 6 with incomplete context | 4 not admitted |
| Local model | 4 answers, 3 timeouts, 4 too large | 10 too large |
| Local time of an answer, median | 25.3 s | |
| Free route | 7 answers, median 9.9 s, most 32.0 s | 10 answers, median 31.1 s, most 46.1 s |
| Not sent because of its size | | 30 |
| Went to the caller | 26 | 31 |

The five last cases ran with 0.2.4-SNAPSHOT, a local deadline of 90 seconds and the same measurement.

| | Repairs | Reviews |
| --- | ---: | ---: |
| Sent | 5 | 9 |
| Local model | 3 refused answers, 2 too large | 4 answers, 2 refused answers, 3 too large |
| Free route | 4 answers, 1 without a candidate | 5 answers |

Settled tokens of the daily allowance by UTC day through December 28, for all work on this machine:

| Day | Pool | Requests | Tokens |
| --- | --- | ---: | ---: |
| December 25 | group 2 | 6 | 302,416 |
| December 27 | group 2 | 2 | 45,936 |
| December 28 | group 2 | 47 | 3,195,574 |
| December 28 | group 1 | 1 | 133,156 |

One reservation of 484,379 tokens from December 23 has no settlement, and its use is unknown.

### Decisions

**Now, after P36-11 (December 29, 2026).** The selection is on by default, and the installed command
uses it. The first route that fits the request is asked, and the caller gets the work that no route could do.

| Cause | Route | Decision | Reason |
| --- | --- | --- | --- |
| Compiler error | Local | Use | One retained case was adopted in one of five local requests. |
| Compiler error | Free | Use | The same case was adopted once, after a timeout of the local model. |
| Failed test | Local | Use, no result expected | About 19 answers gave no usable repair. The request then goes on by itself. Whether to keep this route is decided in Phase 25.6. |
| Failed test | Free | Use | Four adopted repairs, all of one assertion. |
| Step review | Local | Use | Four admitted verdicts, all on one small correction. Larger reviews do not fit. |
| Step review | Free | Use | Verdicts were admitted in ordinary work. Large reviews can miss known defects. |

These cases are few. They show that each route works, and not how often. Rates, matched comparisons and
tuning belong to [Phase 25.6](../phase/phase-25.6.md).

**Decision of P36-05 (December 28, 2026), before any answer existed.** No cohort was enabled by
the replay, and no installed command used the selection then.

| Cause | Route | Decision | Reason |
| --- | --- | --- | --- |
| Compiler error | Local | Investigate | All cases fit. No answer existed. |
| Compiler error | Free | Investigate | The next route after the local model. No answer existed. |
| Failed test | Local | Investigate | No case fitted before the contract was reduced. |
| Failed test | Free | Investigate | 16 of 17 fitted. One of four sampled inputs was enough for the repair. |
| Step review | Local | Investigate | Only parts of a review could fit, after the contract was reduced. |
| Step review | Free | Investigate | 41 of 76 fitted. Known findings were missed in the sample. |

The earlier input stays available through `sm-workflow.goal-phase.evidence-selection`.
P36-08 and P36-09 received these points:

1. Send the strategy, plan and acceptance contract of the own Step only.
2. Reserve room for a follow-up only if evidence is left that can be requested,
   or reserve less. This gains nearly as much as the larger limit.
3. Split a repair by failed test, and a Phase review by Step.
4. Send no ordinary request whose only source lines come from a warning.
5. Offer unchanged consumers of a changed value and operations that are started by
   name as evidence that can be requested.

## Baselines

The baselines were frozen on December 25, 2026, before any input was reduced.
The issued inputs, output and Git trees are in ignored local storage with a
dated local backup. This page holds counts only.

### Inputs stopped by their size

78 reviews and 27 repairs stopped between December 18 and 25. All of them were
available, and no case is missing. The table gives the median bytes of each
part. `WorkflowEvidenceBaseline.measure` defines the parts.

| Part | 76 Step reviews | 2 Phase reviews | 27 repairs |
| --- | ---: | ---: | ---: |
| Input when stopped | 1,369,392 | 2,702,105 | 1,481,268 |
| Diff | 120,497 | 2,129,445 | 120,431 |
| Changed files | 984,908 | 10,329,340 | 1,213,320 |
| Unchanged owned files | 298,540 | 1,263,222 | 276,164 |
| Contract | 132,701 | 312,937 | 133,684 |
| Check facts sent | 37,292 | 1,566 | |
| Check output sent | | | 136,370 |
| Check output kept outside | 129,129 | 2,293,518 | |

A review sends the facts of its checks: identity, termination, exit code and
the completed suites. The reviewer reads the output on request, so it does not
count toward the input.

- Without complete files, all 76 Step reviews and 19 repairs are below the
  524,288 bytes of the free allowance. No Phase review is.
- None is below the 100,000 bytes of the local model. In 59 of the 76 Step
  reviews the contract part alone is larger. It carries the issues of the whole
  Phase, with a median of 71,821 bytes in these reviews. The issues of the
  reviewed Step have a median of 5,216 bytes.

### Compiler failures

Twelve ordinary checks failed to compile between December 13 and 24. One of them
is a repair of the first table. It failed in generated source and has no
diagnostic in an owned file, so it is no candidate for a pair. Four of the other
eleven form the paired cases. Later comparisons use the same identities.

| Case | Check | Candidate tree | Diagnostics |
| --- | --- | --- | --- |
| compile-local | Compile | `3d8c781e` | One unsupported call in one method. |
| compile-shared | Compile | `2b1ac563` | Three uses of one function with the wrong type. Four diagnostics have other causes. |
| test-compile-local | TestCompile | `2f742387` | One missing type. |
| test-compile-shared | TestCompile | `3e4eeeda` | Two uses of one changed constructor. Two diagnostics have another cause. |

BSP discovery bound none of these eleven. One was refused before the start, four
found a changed workspace and six had no registered connection.

## Joined records

One request leaves rows in the opportunity log, issued work in the Session and
a settlement in the allowance ledger. `WorkflowEvidenceBaseline.reconcile` joins
the first two, and `WorkflowEvidenceBaseline.usage` the third.

- A row belongs to the work that it names. Otherwise it belongs to the first
  work that calls its request or attempt tried before. A row that names no work
  follows the first other row of its opportunity.
- Equal rows count once. A reissue adds an opportunity and an attempt to the
  same work, and the number of works stays the same.
- The first refusal explains a work. If the log has only the general label
  `provider-reason-unclassified`, the reason in the issued work is used.
- Rows of one opportunity with the same time keep the order of the input. Another
  order can then select another first refusal.
- An opportunity without a work and works without a row are listed. The works
  without a row are shown with the last time before them and the first after.
- The total usage is known only if every launched attempt was settled.
  A settlement without an attempt is listed apart.

### Phase 34

All 25 reviews and 29 repairs have rows, and every opportunity has its work.

| Reason that a work went to the caller | Reviews | Repairs |
| --- | ---: | ---: |
| Complete input too large | 21 | |
| Answer refused by its type | 2 | |
| Requested evidence not available | 2 | |
| No finite scope for a review finding | | 14 |
| Kind of work not supported | | 7 |
| Context incomplete after the first answer | | 5 |
| Proposal refused | | 2 |
| Worktree outside the scope | | 1 |

- The log calls 16 of the repairs and two reviews unclassified. The reviews are
  the two whose requested evidence was not available. 14 of the repairs have the reason
  `incomplete-context: review finding has no finite candidate scope within the
  package limit` in their issued work. `GoalPhaseRepairExecutionLog` knows three
  other texts of this kind and not this one. The replay in P36-08 shows that all
  14 had no scope, and none was too large. The findings of 12 name a line
  of a source without its full path, which the rule did not accept.
- The other two repairs are the extra events of checks 342 and 422. The provider answered
  both, and the proposal was refused.
- Two reviews were reissued: 470 as 475, and 1224 as 1229.
- 13 attempts were launched, three local and ten free. The ten equal the ten
  settlements of December 12: 850,454 input and 10,099 output tokens.

### December 12 to 18

The five logs of the
[earlier count](../journal/2026/12/2026-12-13-review-repair-routing.md#mini-follow-up-2026-12-18)
give the same numbers again: 57 missing references, 25 unsupported kinds, 20
constrained repairs, 105 cases without an evaluation by Claude, 29 unclassified
repairs, 13 local size skips and 247 admissions of Codex.

No log has a row between December 16, 07:28 and December 19, 23:14 UTC. The
Session of Phase 17 issued no work in this interval. One repair was issued
before it and submitted at its end, so nothing of this Session is missing. The stores of
the other four checkouts were not compared.

### All retained work

Eight Sessions of this checkout have retained reviews or repairs. Five of them
have rows in the log, from December 10 to 28.

| Work | Count | With rows |
| --- | ---: | ---: |
| Reviews and repairs of the five Sessions in the log | 343 | 343 |
| Reviews and repairs of Phases 6.4, 6.5 and 6.6 | 63 | 0 |

- The 63 belong to Sessions without any row. The Git history shows the work of
  Phases 6.4 to 6.6 in October 2026. The first row of the log is of December 3,
  so no row is expected.
- Two reviews of Phase 36, 33 and 63, have rows and no retained work. Both were
  answered, and their type was refused.
- All 78 reviews and 27 repairs that stopped by size, and all 22 repairs that
  were sent, have their work. No case is unavailable.

The counts were read on December 28, 2026, during P36-07. Later work adds
entries. The ledger had 73 entries. The five logs launched 58 of them, and one of these,
of December 23, has no settlement. The other 57 used 4,427,299 tokens. This is not
the total usage. Of the 15 entries without a launch, six have no settlement.

### References of delegated work

24 delegated opportunities in the CNCF checkout, 16 repairs and 8 reviews,
stopped from December 11, 15:00 to the end of December 12 (UTC) with
`reference-context-unavailable`. Five came before, 14 followed on December 13,
and 22 on December 20 and 21, after P17-07.

- The inputs of these works that are still kept name messages (`codex-message:`)
  and local files (`file:`) as sources.
- `BoundedWorkIncludedAi` reads a source file only for a goal task or a fix. For
  a delegated work, a reference must be evidence of the Session itself. Each
  other reference ends in the same reason. This applies to reviews and repairs.
- P17-07 did not change this rule for delegated work, so the failures can
  continue. The single failures were not replayed.

| Reference | Review | Repair |
| --- | --- | --- |
| Resolvable | `BoundedWorkIncludedAiSpec`, completed program repair and its review | The same case |
| Unavailable | `BoundedWorkIncludedAiSpec`, required external source | `WorkflowAiRouteEligibilitySpec`, by state |

The [states](#references-of-delegated-work-by-state) tell these failures apart from now on.

### Unknown causes

A failure without a known code was kept only as `unclassified`.
`WorkflowAiDispatch.conclusionEvidence` now adds three facts for the first such cause, and
`WorkflowAiDispatch.unknownCause` reads them:

- the stage, which is the first known operation that reported the failure;
- a code from the taxonomy, such as category, symptom and kind;
- a diagnostic reference, which is a digest of the code and the message.

The message is not kept. The facts have names that the retained reviews already
admit, so older readers accept them. A confirmed refusal before any dispatch
keeps its exact form.

## sbt and BSP diagnostics

The sbt check decides the verdict. BSP diagnostics are extra evidence, and
`WorkflowEvidenceBaseline.CompilerParity` compares them with the retained
sbt diagnostics.

- One run has one connection, request, candidate and list of targets.
  Notifications of another run are ignored and counted.
- A notification with a reset replaces the diagnostics of its source.
- A notification after the result is ignored and counted as late.
- A timeout, a missing result, changed targets or a changed candidate leave
  the BSP evidence unavailable.
- sbt 1.9.7 answers a failed BSP compilation with an error that ends with
  `Compilation failed`. Another error response is no verdict on the source.
- The comparison lists equal, moved, sbt-only and BSP-only diagnostics. It
  returns the sbt verdict and every sbt diagnostic in each case.

The current CNCF bridge asks for targets, sources and options. It starts no
BSP compilation and forwards no diagnostics. `CompilerDiagnosticParityLiveSpec`
therefore reads them through its own connection. Ordinary repair starts no
second compilation to obtain them.

## Languages

The form is exercised with a synthetic adapter in
`WorkflowEvidenceFormSpec`. It exists only in the specification.

| Language | State |
| --- | --- |
| Scala | Selection, sufficiency and first input for reviews, failed tests and compiler errors. The workflows use them as described above. |
| TypeScript, Python, Java | Deferred. See [deferred language support](../phase/phase-36.md#deferred-language-support). |

No non-Scala route is operational. For Scala, the adopted results of each route are listed in
[Ordinary operation](#ordinary-operation-on-the-installed-command). A failed test has no adopted
result of the local model.
