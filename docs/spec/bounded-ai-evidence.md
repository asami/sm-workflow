# Bounded AI evidence

This specification describes the evidence that reviews and repairs give to an
AI. [Phase 36](../phase/phase-36.md) delivers it in Steps. This version covers
the shared form (P36-06), the baselines (P36-01), the selection of evidence
(P36-02), its sufficiency and size limits (P36-03), and its use by the
workflows (P36-04). Routing, splitting and the adoption of answers follow in
later Steps.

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
| Missing member | Name and receiver type | The receiver and its members with their signatures, closest name first |
| Unresolved symbol | Name | Imports in scope and definitions of the name |
| Overload | Argument types or expected type, and alternatives | Nothing |
| Implicit or given | Required type and reported candidates | Imports in scope and matching givens |

The families cover the messages of Scala 2.12 and Scala 3. A message of another
kind stays complete and leaves an `Unknown` gap. Every error has its enclosing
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
- An edit is admitted only inside an issued range and on its exact text.
- The attempt keeps the decision: the reason, the sizes, the conditions and the
  requested IDs. It also keeps it when no request is sent. Earlier attempts and
  packages without a decision keep their meaning.
- Every Scala source of the candidate can supply facts, also one that the work
  may not change. The ownership of the work limits its edits only.

`sm-workflow.goal-phase.evidence-selection` is `enabled` by default. The value
`disabled` gives exactly the input that was sent before this evidence existed.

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
- `sm-workflow.goal-phase.review-package-max-bytes` is the one setting of the
  free route. Preparation, dispatch, follow-up and splitting read it. Without
  it, the limit is 524,288 bytes.
- textus-ai-core refuses more than 524,288 bytes for one round. A larger value
  is therefore refused with this reason. Raising the limit needs a change of
  textus-ai-core first.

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

## Replay of the first input

The frozen cases were replayed again on December 28, 2026 without sending them.
The sizes are bytes of the first input with 4,000 bytes of instructions.
Contract text is again not included. Real inputs are therefore larger.

| Cases | Median before a reduction | Largest | Fit the free route | Fit the local model |
| --- | ---: | ---: | ---: | ---: |
| 76 Step reviews | 240,046 | 853,646 | 61 | 3 |
| 17 repairs with failed tests | 176,713 | 1,442,639 | 15 | 7 |
| 11 failed compilations | 14,103 | 57,668 | 11 | 11 |

- A case fits if its first input also leaves the reserve free.
- In 70 reviews and in all repairs every condition is sufficient. The other six
  reviews have no check result in the replay.
- Seven compilations have a gap, because they need a fact of a library and no
  tool was available.
- The other 15 reviews need to be split. A later Step does this.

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

No non-Scala route is operational. No AI route is qualified with this form yet: no
answer to a selected input has been adopted in real work.
