# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""Finite native workflow runtime_root actions; admission remains native-owned.

PHASE-6 / S6-01 / S6-01D3D and S6-01D3F, finite caller rules.
@since   Oct. 14, 2026
@version Oct. 15, 2026
@version Oct. 16, 2026
@version Oct. 19, 2026
@version Oct. 25, 2026
@version Oct. 29, 2026
@version Nov.  2, 2026
@version Nov.  3, 2026
@version Nov.  5, 2026
@version Nov. 12, 2026
@version Dec.  3, 2026
@author  ASAMI, Tomoharu
"""

from contextlib import ExitStack, contextmanager
from functools import cache
import json
import importlib.util
import os
from pathlib import Path
import re
import signal
import stat
import subprocess
import sys
import time
import unicodedata
from urllib.parse import unquote, urlsplit


BASE_OPTIONS = {"executable", "runtime-root", "task", "action", "output"}
ACTION_OPTIONS = {
    "start-standalone-fix": {"input", "approval"},
    "start-repository": {"input", "proposal"},
    "advance-repository": set(),
    "read-work": {"request"},
    "prepare-split-input": {
        "component-instance", "allocation-reference", "allocation", "source", "reference",
        "participant", "issuer", "occurred-at", "collection",
    },
    "start-split": {"input", "proposal"},
    "advance-split": set(),
    "submit-split-partition": {"request", "submission"},
    "submit-split-scope": {"request", "submission"},
    "submit-split-reasoning": {"request", "submission"},
    "prepare-information": {"request", "information-kind", "source-locator", "caller-identity"},
    "record-information": {"request", "information-request", "observation"},
    "prepare-execution": {"request", "mapping", "origin"},
    "record-execution": {"request", "execution-session", "observation", "reference"},
    "prepare-repository-input": {
        "input", "selection-id", "participant", "idempotency-key", "selection-collection",
    },
    "prepare-repository-effect": {
        "component-instance", "selection", "target", "effect", "reference",
        "participant", "issuer", "occurred-at", "collection",
    },
    "prepare-goal-input": {
        "input", "plan", "selection-id", "participant", "idempotency-key",
        "selection-collection", "plan-collection",
    },
    "prepare-review-input": {
        "request", "result", "reference", "execution-evidence", "issuer",
        "occurred-at", "collection",
    },
    "prepare-repository-review-input": {
        "request", "result", "reference", "execution-evidence", "issuer",
        "occurred-at", "collection",
    },
    "start": {"input", "proposal", "profile"},
    "advance": {"profile"},
    "claim-phase-design": {"input"},
    "report-phase-design": {"input"},
    "submit": {"request", "submission", "input-root"},
    "complete": {"request", "submission", "human-provenance", "review-provenance", "input-root"},
    "submit-repository-review": {"request", "submission"},
    "submit-repository-repair": {"request", "submission"},
    "submit-repository-conflict": {"request", "submission"},
}
FQN = "org.simplemodeling.textus.SmWorkflow.GoalPhaseService."
TASK_FQN = "org.simplemodeling.textus.SmWorkflow.GoalTaskService."
STANDALONE_FQN = "org.simplemodeling.textus.SmWorkflow.StandaloneFixService."
PREPARATION_FQN = "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService."
REPOSITORY_FQN = "org.simplemodeling.textus.SmWorkflow.RepositorySyncService."
SPLIT_FQN = "org.simplemodeling.textus.SmWorkflow.SplitPhaseService."
SPLIT_ROUTES = {
    "submit-split-partition": ("submitPartitionSemanticResult", "SplitPhasePartitionSemanticResult"),
    "submit-split-scope": ("submitHandoffScopeResult", "SplitPhaseScopeSemanticResult"),
    "submit-split-reasoning": ("submitReasoningResult", "SplitPhaseReasoningSemanticResult"),
}
REPOSITORY_ROUTES = {
    "submit-repository-review": ("submitNativeMergeReview", "RepositorySyncNativeMergeReviewResult"),
    "submit-repository-repair": ("submitNativeMergeRepair", "RepositorySyncNativeMergeRepairResult"),
    "submit-repository-conflict": ("submitRepositorySyncWorkResult", "RepositorySyncConflictResult"),
}
SESSION_FILE = "workflow-session.json"
EVENT_LINE_LIMIT = 16384
ROUTING_STATE_LIMIT = 16 * 1024 * 1024
REPAIR_EVENT_SCHEMA = "sm-workflow.repair-execution-event.v1"
AI_OPPORTUNITY_EVENT_SCHEMA = "sm-workflow.ai-opportunity-event.v1"
CODEX_OPPORTUNITY_EVENT_SCHEMA = "sm-workflow.codex-opportunity-event.v1"
CODEX_OPPORTUNITY_OUTCOMES = ("accept", "completed", "repair", "partial", "decision-needed", "returned")
AI_OPPORTUNITY_WORKFLOWS = {
    "GoalPhaseWorkResult": "goal-phase",
    "DelegateTaskWorkResult": "delegate-task",
    "StandaloneFixWorkResult": "standalone-fix",
    "GoalTaskWorkResult": "goal-task",
}
AI_OPPORTUNITY_SCOPE_FIELDS = ("workflow", "checkout", "workKind", "continuation", "opportunityId")
PHASE_ROUTING_KINDS = ("ImplementStep", "RepairStep", "ReviewStep", "ReviewPhase", "TriageStep")
ROUTING_DISPOSITIONS = frozenset({
    "completed", "declined", "failed", "uncertain", "not-dispatched", "returned", "returned-unusable",
    "caller-execution", "terminated-failure", "rejected", "blocked", "unknown", "accepted", "repair", "decision-needed",
    "selected", "inline", "delegated", "unspecified",
})
ROUTING_DETAIL_KEYS = ("encodedBytes", "minimumBytes", "maximumBytes", "elapsedMillis", "httpStatus")
ROUTING_FACT_TYPES = {
    "candidate": "candidate",
    "skip": "decision", "diagnostic-excluded": "decision", "selected": "decision", "deferred": "decision",
    "configuration-error": "decision", "configuration-continue": "decision", "not-dispatched": "decision",
    "not-started": "not-started", "dispatch": "dispatch-observed", "launched": "known-start",
    "launch-unconfirmed": "launch-unconfirmed",
}
CALLER_DISPATCH_SCHEMA = "sm-workflow.caller-dispatch.v1"
ROUTING_REASON_DETAILS = frozenset({
    "ai.input-budget",
    "ai.cost-budget",
    "incomplete-context: no attributable candidate and selected checks",
    "scope-unavailable: ownership",
    "scope-unavailable: candidate-identity",
    "scope-unavailable: selected-worktree",
    "scope-unavailable: selected-file-authority",
    "scope-unavailable: selected-file-content",
    "scope-unavailable: current-worktree",
    "unsupported-work-shape: nonordinary Step repair",
    "unsupported-work-shape: provider execution cannot satisfy the assigned completion contract",
})
CONFIGURATION_EVENT_PREFIX = b"[sm-workflow-configuration-event] "
LOCAL_REPAIR_EVENT_PREFIX = b"[sm-workflow-local-repair-event] "
BUDGET_FIELDS = frozenset({"launchTimeoutMillis", "executionTimeoutMillis", "terminationGraceMillis"})
CONFIGURATION_DIAGNOSTIC = re.compile(
    rb"\[Enum\(Error\):error\] status=500 statusText=Internal Server Error detailCode=[0-9]+ "
    rb"(?P<kind>system\.corrupted-exception:java\.lang\.IllegalStateException|configuration\.invalid-message):"
    rb"(?P<detail>[^\r\n]+)"
)
INVALID_PROVIDER_SETTING = re.compile(
    rb"Invalid (textus\.ai\.[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)*) for enabled (?:OpenAI|Ollama|local LLM)"
)
ROUTING_PROFILE_DIAGNOSTIC = re.compile(
    rb"AI routing profile '(mini-full|mini-local|mini-api|air-full|air-local-claude|"
    rb"textus\.ai\.bounded-task\.(?:provider-routing|phase-25\.4-routing))' requires an active "
    rb"(textus-ai\.(?:provider-routing|phase-25\.4-routing)\.v1) runner in assembly '([^'\r\n]+)'"
)
DISPLAY_KEYS = frozenset({
    "sessionId", "session_id", "submitSessionId", "submit_session_id", "kind", "outcome", "accepted", "message",
    "work", "step", "stepIdentity", "step_identity", "sourceRevision", "source_revision", "identity", "revision", "ordinal", "attempt",
    "repairProgress", "repair_progress", "generation", "repairCount", "repair_count", "repairLimit", "repair_limit",
    "current", "cumulative", "limit", "currentWindow", "current_window", "cumulativeRepairCount", "cumulative_repair_count",
    "automaticCount", "automatic_count", "ordinaryCount", "ordinary_count",
    "runtimePolicy", "runtime_policy", "selectedLimit", "selected_limit", "effectiveLimit", "effective_limit",
    "validation", "validationChecks", "validation_checks", "validationProgress", "validation_progress",
    "runtimeProgress", "runtime_progress", "checks", "checkIdentity", "check_identity", "checkOrdinal", "check_ordinal",
    "status", "exitCode", "exit_code", "termination", "elapsedMillis", "elapsed_millis", "durationMillis", "duration_millis",
    "selectedChecks", "selected_checks", "metadata", "scopeIdentity", "scope_identity", "sbt", "testSelection", "test_selection",
    "completedSuites", "completed_suites", "testsRun", "tests_run",
    "stdoutReference", "stdout_reference", "stderrReference", "stderr_reference", "outputReference", "output_reference",
    "evidenceRecording", "evidence_recording", "evidence", "observation", "journal", "entry",
    "sourceReference", "source_reference", "observedAt", "observed_at",
    "assessment", "assessmentJournal", "assessment_journal", "branch", "reason", "triage", "review",
    "validationReference", "validation_reference",
})


class CallerError(Exception):
    """A finite caller contract failure; never a retry instruction."""


def require(condition, message):
    if not condition:
        raise CallerError(message)


def nonblank(value):
    return isinstance(value, str) and bool(value.strip())


def native_field(value, name):
    """Read only consumed native fields, refusing contradictory spellings."""
    wire_name = {
        "sessionId": "session_id",
        "requestIdentity": "request_identity",
        "schemaVersion": "schema_version",
        "submitOperation": "submit_operation",
        "submitSessionId": "submit_session_id",
        "resultType": "result_type",
        "workResource": "work_resource",
        "resultResource": "result_resource",
        "issuedWorkContext": "issued_work_context",
        "continuationId": "continuation_id",
        "expectedRevision": "expected_revision",
        "nextSelection": "next_selection",
        "completionEvidence": "completion_evidence",
        "retainedWork": "retained_work",
        "retainedImport": "retained_import",
        "invocationMetrics": "invocation_metrics",
    }[name]
    require(name not in value or wire_name not in value or value[name] == value[wire_name],
            "contradictory native field aliases: " + name)
    return value[name] if name in value else value.get(wire_name)


def parse_options(argv):
    """Accept literal named pairs only, including no duplicate options."""
    require(len(argv) % 2 == 0, "arguments must be named value pairs")
    options = {}
    known = BASE_OPTIONS | {"presentation"} | set().union(*ACTION_OPTIONS.values())
    for key, value in zip(argv[::2], argv[1::2]):
        require(isinstance(key, str) and key.startswith("--"), "expected named argument")
        name = key[2:]
        require(name in known and name not in options, "unknown or duplicate argument")
        require(nonblank(value) and value == value.strip()
                and not any(ord(c) < 32 or ord(c) == 127 for c in value),
                "argument must be nonblank exact text")
        options[name] = value
    require(BASE_OPTIONS <= options.keys(), "missing common argument")
    action = options["action"]
    require(action in ACTION_OPTIONS, "unsupported action")
    permitted = BASE_OPTIONS | ACTION_OPTIONS[action] | {"presentation"}
    optional = {"proposal"} if action in {"start", "start-split", "start-repository"} else {"reference"} if action == "record-execution" else set()
    if action in {"start", "advance"}:
        optional.add("profile")
    if action == "complete":
        optional = {"human-provenance", "review-provenance"}
    if action in {"submit", "complete"}:
        optional.add("input-root")
    optional.add("presentation")
    require(options.get("presentation", "detail") in {"summary", "detail"}, "unsupported presentation")
    required = permitted - optional
    require(options.keys() <= permitted, "action-inapplicable argument")
    require(required <= options.keys(), "missing action argument")
    if action == "prepare-repository-effect":
        require(options["effect"] in {"CommitPending", "Push", "FinalFetch"},
                "unsupported Repository effect")
    preparation_collections = {
        "prepare-split-input": ("collection",),
        "prepare-repository-effect": ("collection",),
        "prepare-goal-input": ("selection-collection", "plan-collection"),
        "prepare-review-input": ("collection",),
        "prepare-repository-review-input": ("collection",),
        "prepare-repository-input": ("selection-collection",),
    }
    if action in preparation_collections:
        collections = preparation_collections[action]
        for name in collections:
            require(re.fullmatch(r"entity:[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*",
                                 options[name]) is not None, "collection must be a strict dotted entity address")
        if action == "prepare-goal-input":
            require(options["selection-collection"] != options["plan-collection"],
                    "selected collections must be distinct")
    return options


def explicit_path(value):
    require(os.path.isabs(value) and os.path.normpath(value) == value,
            "path must be absolute and normalized")
    return Path(value)


def existing_file(path):
    require(path.is_file(), "required file is unavailable")
    return path


@contextmanager
def selected_directory(path):
    """Pin an existing write directory through symlink-free ancestors."""
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    descriptor = os.open(path.anchor, flags)
    try:
        for part in path.parts[1:]:
            child = os.open(part, flags, dir_fd=descriptor)
            os.close(descriptor)
            descriptor = child
        yield descriptor
    finally:
        os.close(descriptor)


@contextmanager
def selected_input_root(override, runtime_root):
    """Pin the host input root, falling back only on an absent default."""
    root = explicit_path(override) if override is not None else runtime_root / "target/sm-workflow/host/inputs"
    with ExitStack() as stack:
        try:
            directory_fd = stack.enter_context(selected_directory(root))
        except FileNotFoundError:
            if override is not None:
                raise
            yield None
        else:
            yield root, directory_fd


@contextmanager
def selected_regular_file(path):
    """Pin an explicit input without following symlinks or opening a blocking reader."""
    with selected_directory(path.parent) as directory:
        descriptor = os.open(path.name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory)
        with os.fdopen(descriptor, "rb") as stream:
            info = os.fstat(stream.fileno())
            require(stat.S_ISREG(info.st_mode), "selected input must be a regular file")
            yield stream, info.st_size


@contextmanager
def selected_output_directory(task_fd, task, output, *, fresh_leaf=False):
    """Prepare output below the pinned task without following symlinks."""
    parts = output.relative_to(task).parts
    require(parts, "output must be beneath the selected task")
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    descriptor = os.dup(task_fd)
    try:
        try:
            for index, part in enumerate(parts):
                try:
                    os.mkdir(part, mode=0o700, dir_fd=descriptor)
                except FileExistsError:
                    if fresh_leaf and index == len(parts) - 1:
                        raise
                child = os.open(part, flags, dir_fd=descriptor)
                os.close(descriptor)
                descriptor = child
        except OSError as error:
            raise CallerError("cannot prepare output directory; native CLI was not launched") from error
        require(not os.listdir(descriptor), "output directory must be empty; native CLI was not launched")
        yield descriptor
    finally:
        os.close(descriptor)


@contextmanager
def generated_input_stage(select_input_root, task, output, stage, log_fd):
    input_root = select_input_root()
    if input_root is None:
        yield output / stage, log_fd
        return
    root, root_fd = input_root
    directory = root / task.name / output.relative_to(task) / stage
    with selected_output_directory(root_fd, root, directory, fresh_leaf=True) as directory_fd:
        yield directory, directory_fd


def strict_pairs(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "JSON contains duplicate keys")
        result[key] = value
    return result


def invalid_constant(_value):
    raise CallerError("JSON contains a nonfinite number")


def json_object(text):
    value = json.loads(text, object_pairs_hook=strict_pairs, parse_constant=invalid_constant)
    require(isinstance(value, dict), "expected a JSON object")
    return value


def read_object(path):
    text = existing_file(path).read_text(encoding="utf-8")
    return text, json_object(text)


def read_issued_request(path):
    """Select the original public Request from an explicit native detail read.

    Legacy full-body artifacts remain unchanged. This performs no lookup,
    reconstruction, admission, accepted Submit or workflow progression.
    """
    text, value = read_object(path)
    if "availability" not in value or "response" not in value:
        return text, value
    require(value.get("availability") == "available" and isinstance(value.get("reference"), dict)
            and isinstance(value.get("response"), dict), "retained work detail is unavailable")
    request, reference = value["response"], value["reference"]
    selected_session = reference.get("sessionId", reference.get("session_id"))
    require(request.get("kind") in {"Request", "Human"}
            and native_field(request, "submitSessionId") == selected_session,
            "detail response crosses its selected native Session")
    issued = native_field(request, "issuedWorkContext")
    if issued is not None:
        require(isinstance(issued, dict)
                and issued.get("continuationId", issued.get("continuation_id")) == reference.get("identity")
                and issued.get("expectedRevision", issued.get("expected_revision")) == reference.get("revision"),
                "detail response crosses its selected native identity or revision")
    return text, request


def retained_work_command(options, executable, runtime_root):
    _text, request = read_object(explicit_path(options["request"]))
    reference = native_field(request, "retainedWork")
    require(isinstance(reference, dict)
            and reference.get("schemaVersion", reference.get("schema_version")) == "sm-workflow.retained-work-reference.v1"
            and reference.get("readOperation", reference.get("read_operation")) == "WorkflowRetainedWorkService.readWorkflowRetainedWork",
            "read-work requires the actual supported retainedWork reference")
    return command_prefix(executable, runtime_root) + [
        "org.simplemodeling.textus.SmWorkflow.WorkflowRetainedWorkService.readWorkflowRetainedWork",
        "--input", json.dumps(reference, ensure_ascii=False, allow_nan=False), "--json"], None


def issued_request_resource(path):
    """Forward an exact native reference to preparation instead of its full body."""
    _text, value = read_object(path)
    if value.get("availability") == "available" and isinstance(value.get("reference"), dict):
        read_issued_request(path)  # preserve the selected identity/revision checks
        resource = value["reference"].get("resource")
        require(isinstance(resource, str) and resource.startswith("sm-workflow-work:"),
                "selected native detail has no supported owner resource")
        return resource
    return existing_file(path).as_uri()


def route_record(task_fd):
    descriptor = os.open(SESSION_FILE, os.O_RDONLY | os.O_NOFOLLOW, dir_fd=task_fd)
    with os.fdopen(descriptor, "r", encoding="utf-8") as stream:
        require(stat.S_ISREG(os.fstat(stream.fileno()).st_mode), "routing must be a regular file")
        value = json_object(stream.read())
    require(set(value) == {"family", "sessionId"} and value["family"] in {"GoalTask", "GoalPhase", "SplitPhase", "RepositorySync", "StandaloneFix"}
            and nonblank(value["sessionId"]), "invalid task routing")
    return value


def routing(task_fd, family="GoalPhase"):
    value = route_record(task_fd)
    require(value["family"] == family, "invalid " + family + " task routing")
    return value["sessionId"]


def routing_absent(task_fd):
    try:
        os.stat(SESSION_FILE, dir_fd=task_fd, follow_symlinks=False)
    except FileNotFoundError:
        return
    raise CallerError("task routing is already occupied")


def new_file(directory_fd, name):
    descriptor = os.open(name, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                         0o600, dir_fd=directory_fd)
    return os.fdopen(descriptor, "wb")


def command_prefix(executable, runtime_root):
    """The installed CNCF command accepts an Operation; native_call owns cwd."""
    return [str(executable)]


def installed_executable(path):
    require(path.is_file() and os.access(path, os.X_OK), "installed executable is unavailable or not executable")
    return path


def prepare_goal_input(options, executable):
    """Pass opaque selected URIs and finite metadata to the normal typed owner."""
    value = {"input": existing_file(explicit_path(options["input"])).as_uri(),
             "plan": existing_file(explicit_path(options["plan"])).as_uri(),
             "selectionId": options["selection-id"], "participant": options["participant"],
             "origin": "ExplicitHuman", "idempotencyKey": options["idempotency-key"],
             "selectionCollection": options["selection-collection"],
             "planCollection": options["plan-collection"]}
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.prepareGoalStart",
        "--input", json.dumps(value, ensure_ascii=False), "--json"], None


def prepare_repository_input(options, executable):
    """Forward one opaque selected URI and explicit metadata to the normal owner."""
    value = {"input": existing_file(explicit_path(options["input"])).as_uri(),
             "selectionId": options["selection-id"], "participant": options["participant"],
             "origin": "ExplicitHuman", "idempotencyKey": options["idempotency-key"],
             "selectionCollection": options["selection-collection"]}
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.prepareRepositoryStart",
        "--input", json.dumps(value, ensure_ascii=False), "--json"], None


def prepare_split_input(options, executable):
    """Forward the nine generated fields without acquiring native-owned content."""
    value = {"componentInstance": options["component-instance"]}
    for field, option in (("allocationReference", "allocation-reference"), ("allocation", "allocation"),
                          ("source", "source"), ("reference", "reference")):
        value[field] = existing_file(explicit_path(options[option])).as_uri()
    value.update(participant=options["participant"], issuer=options["issuer"],
                 occurredAt=options["occurred-at"], collection=options["collection"])
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.prepareSplitStart",
        "--input", json.dumps(value, ensure_ascii=False), "--json"], None


def prepare_repository_effect(options, executable):
    """Forward opaque effect sources and explicit metadata to the normal owner."""
    value = {"componentInstance": options["component-instance"]}
    for name in ("selection", "target", "reference"):
        value[name] = existing_file(explicit_path(options[name])).as_uri()
    value.update(effect=options["effect"], participant=options["participant"],
                 issuer=options["issuer"], occurredAt=options["occurred-at"],
                 collection=options["collection"])
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.prepareRepositoryEffect",
        "--input", json.dumps(value, ensure_ascii=False), "--json"], None


def start(options, task_fd):
    routing_absent(task_fd)
    input_text, _input = read_object(explicit_path(options["input"]))
    pairs = ["--input", input_text]
    if "profile" in options:
        pairs.extend(["--profile", options["profile"]])
    if "proposal" in options:
        pairs.extend(["--sessionId", options["proposal"]])
    operation = {"start": "startGoalPhase", "start-split": "startSplitPhase",
                 "start-repository": "startRepositorySync"}[options["action"]]
    return operation, pairs, None


def start_standalone_fix(options, executable, runtime_root, task_fd, output_fd):
    """Start and first Advance through the installed native host."""
    routing_absent(task_fd)
    intent_file = "standalone-start-intent.json"
    try:
        os.stat(intent_file, dir_fd=task_fd, follow_symlinks=False)
    except FileNotFoundError:
        pass
    else:
        raise CallerError("Standalone Start already attempted for this task; collect its retained result")
    source = explicit_path(options["input"])
    input_text, input_value = read_object(source)
    # The owning host selects its separate record of actual approval. A business
    # request or preparation result cannot serve as that record.
    approval_path = explicit_path(options["approval"])
    require(approval_path.is_file(), "Standalone Start requires a host-selected approval file")
    with selected_regular_file(approval_path) as (stream, _):
        approval = json_object(stream.read().decode("utf-8"))
    require(set(approval) == {"schema", "decision", "sourceReference", "input", "participant", "selectionCollection"}
            and approval["schema"] == "sm-workflow.standalone-start-approval.v1"
            and approval["decision"] == "approve"
            and json.dumps(approval["input"], sort_keys=True) == json.dumps(input_value, sort_keys=True),
            "Standalone Start requires the host's explicit approval of this exact input")
    provenance = approval["sourceReference"]
    require(isinstance(provenance, dict) and set(provenance) == {"identity", "revision"}
            and all(nonblank(value) for value in provenance.values()),
            "Standalone Start approval requires attributable source identity and revision")
    request_id = native_field(input_value, "requestIdentity")
    require(nonblank(request_id) and request_id == request_id.strip()
            and not any(ord(c) < 32 or ord(c) == 127 for c in request_id),
            "StandaloneFixInput requires an exact requestIdentity")
    selection_id = "standalone-fix:" + request_id
    participant = approval["participant"]
    collection = approval["selectionCollection"]
    require(nonblank(participant) and isinstance(collection, str) and re.fullmatch(
        r"entity:[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*", collection),
        "Standalone Start approval requires the host participant and selection collection")
    output = explicit_path(options["output"])
    prefix = command_prefix(executable, runtime_root)

    def invoke(stage, operation, arguments, interval, session=None):
        directory = output / stage
        with selected_output_directory(output_fd, output, directory) as stage_fd:
            command = prefix + [operation, *arguments, "--json"]
            context = exchange_context(command, runtime_root, directory, session)
            context["intervalPosition"] = interval
            if session is not None:
                context["sessionReference"] = str(explicit_path(options["task"]) / SESSION_FILE)
            try:
                _, response = native_call(command, runtime_root, stage_fd, context)
            except CallerError as error:
                raise CallerError(f"{stage}: {error}. See {directory / 'stderr.log'}") from error
            return response, context

    def body(value):
        return ["--input", json.dumps(value, ensure_ascii=False, allow_nan=False)]

    def report(response, context):
        display_response(response, context, options.get("presentation", "detail"))
        response_progress(response, context)

    preparation, _ = invoke("preparation", PREPARATION_FQN + "prepareStandaloneFixStart",
        body({"input": source.as_uri(), "selectionId": selection_id, "participant": participant,
              "origin": "ExplicitHuman", "idempotencyKey": selection_id, "selectionCollection": collection}),
        "opening")
    reference = native_field(preparation, "retainedImport")
    require(preparation.get("status") == "prepared" and isinstance(reference, dict)
            and native_field(reference, "schemaVersion") == "sm-workflow.prepared-import.v1"
            and reference.get("operation") == "prepareStandaloneFixStart"
            and reference.get("participantIdentity", reference.get("participant_identity")) == participant,
            "Standalone preparation did not return a retained importer for the selected participant")
    importer, _ = invoke("import", PREPARATION_FQN + "readPreparedImport", body(reference), "middle")
    datastore = importer.get("datastore")
    require(isinstance(datastore, list) and len(datastore) == 1 and isinstance(datastore[0], dict)
            and datastore[0].get("collection") == collection,
            "Standalone importer differs from the selected host collection")
    records = datastore[0].get("records")
    require(isinstance(records, list) and len(records) == 1 and isinstance(records[0], dict)
            and set(records[0]) == {"id", "selectionPayload"} and records[0]["id"] == selection_id
            and nonblank(records[0]["selectionPayload"]),
            "Standalone importer differs from the selected request")

    # Reserve the one Start even if the runtime's acknowledgement is lost.
    # Preparation and read failures occur before this reservation.
    routing_absent(task_fd)
    try:
        with new_file(task_fd, intent_file) as stream:
            stream.write(json.dumps({"selectionId": selection_id, "approvalSource": provenance,
                                     "output": str(output)}).encode("utf-8"))
    except FileExistsError as error:
        raise CallerError("Standalone Start already attempted for this task; collect its retained result") from error
    started, context = invoke("start", STANDALONE_FQN + "startStandaloneFix",
        ["--input", input_text, "--selectionId", selection_id, "--participant", participant,
         "--idempotencyKey", selection_id, "--textus.import.data.file=" + str(output / "import/response.json")], "middle")
    session = native_field(started, "sessionId")
    require(started.get("kind") == "Started" and nonblank(session) and nonblank(started.get("message")),
            "Standalone Start was not acknowledged; collect its retained result")
    with new_file(task_fd, SESSION_FILE) as stream:
        stream.write((json.dumps({"family": "StandaloneFix", "sessionId": session}) + "\n").encode("utf-8"))
    report(started, context)
    advanced, context = invoke("advance", STANDALONE_FQN + "advanceStandaloneFix",
        ["--sessionId", session], "closing", session)
    require(native_field(advanced, "sessionId") == session and nonblank(advanced.get("message"))
            and advanced.get("kind") in {"Request", "Human", "Wait", "Terminal", "Incomplete"},
            "Standalone Advance did not return control for the selected Session")
    report(advanced, context)


def advance(task_fd, family="GoalPhase"):
    session_id = routing(task_fd, family)
    operation = {"GoalPhase": "advanceGoalPhase", "SplitPhase": "advanceSplitPhase",
                 "GoalTask": "advanceGoalTask",
                 "RepositorySync": "advanceRepositorySync"}[family]
    return operation, ["--sessionId", session_id], session_id


def issued_split_route(options, task_fd):
    """Admit only the action-selected semantic route on its retained Split."""
    session_id = routing(task_fd, "SplitPhase")
    _text, request = read_issued_request(explicit_path(options["request"]))
    operation = native_field(request, "submitOperation")
    result_type = native_field(request, "resultType")
    require(request.get("kind") == "Request"
            and native_field(request, "sessionId") == session_id
            and native_field(request, "submitSessionId") == session_id
            and (operation, result_type) == SPLIT_ROUTES[options["action"]],
            "unsupported or contradictory issued Split Submit route")
    return operation, session_id


def issued_goal_route(options, task_fd):
    """Pin the selected task to the consumed fields of its issued Request."""
    family = route_record(task_fd)["family"]
    require(family in {"GoalPhase", "GoalTask"}, "invalid Goal Submit task routing")
    session_id = routing(task_fd, family)
    _text, request = read_issued_request(explicit_path(options["request"]))
    request_session_id = native_field(request, "sessionId")
    submit_operation = native_field(request, "submitOperation")
    submit_session_id = native_field(request, "submitSessionId")
    result_type = native_field(request, "resultType")
    require(request_session_id == session_id and request.get("kind") == "Request"
            and isinstance(request.get("work"), dict)
            and submit_operation == ("submitGoalTaskWorkResult" if family == "GoalTask" else "submitGoalPhaseWorkResult")
            and submit_session_id == session_id
            and result_type == ("GoalTaskWorkResult" if family == "GoalTask" else "GoalPhaseWorkResult"),
            "unsupported or contradictory issued Goal Submit route")
    return submit_operation, session_id


def issued_repository_review_route(options, task_fd):
    """Admit the fixed review pair under its retained Goal or Repository owner."""
    return issued_repository_route(options, task_fd, "submit-repository-review")


def issued_repository_route(options, task_fd, action, route=None):
    """Consume one private finite pair with distinct-child or standalone IDs."""
    route = route_record(task_fd) if route is None else route
    owning_id = route["sessionId"]
    _text, request = read_issued_request(explicit_path(options["request"]))
    request_id = native_field(request, "sessionId")
    operation = native_field(request, "submitOperation")
    child_id = native_field(request, "submitSessionId")
    result_type = native_field(request, "resultType")
    owner = ((route["family"] == "GoalPhase" and nonblank(child_id) and child_id != owning_id)
             or (route["family"] == "RepositorySync" and child_id == owning_id))
    require(request.get("kind") == "Request" and request_id == owning_id and owner
            and (operation, result_type) == REPOSITORY_ROUTES[action],
            "unsupported or contradictory issued Repository route")
    return operation, child_id


def review_input_command(options, executable, session_id, family="GoalPhase"):
    """Forward whole opaque files to the normal typed preparation Operation."""
    value = {"family": family, "kind": "review",
             "request": issued_request_resource(explicit_path(options["request"])),
             "result": existing_file(explicit_path(options["result"])).as_uri(),
             "reference": existing_file(explicit_path(options["reference"])).as_uri(),
             "executionEvidence": existing_file(explicit_path(options["execution-evidence"])).as_uri(),
             "issuer": options["issuer"], "occurredAt": options["occurred-at"],
             "collection": options["collection"]}
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.prepareEvidence",
        "--input", json.dumps(value, ensure_ascii=False), "--json"], session_id


def issued_repository_repair_route(options, task_fd):
    """Admit the fixed repair pair under its retained Goal or Repository owner."""
    return issued_repository_route(options, task_fd, "submit-repository-repair")


def prepare_review_input(options, executable, task_fd):
    """Prepare review evidence for the exact retained Goal family."""
    _operation, session_id = issued_goal_route(options, task_fd)
    return review_input_command(options, executable, session_id, route_record(task_fd)["family"])


def issued_repository_conflict_route(options, task_fd):
    """Admit the fixed conflict pair under its retained Goal or Repository owner."""
    return issued_repository_route(options, task_fd, "submit-repository-conflict")


def add_partial_work_reference(pairs, request, status):
    if status != "partial":
        return
    issued = native_field(request, "issuedWorkContext")
    require(native_field(request, "resultType") == "GoalPhaseWorkResult" and isinstance(issued, dict),
            "partial requires its actual issued GoalPhase context")
    identity = native_field(issued, "continuationId")
    revision = native_field(issued, "expectedRevision")
    require(nonblank(identity) and nonblank(revision),
            "partial requires the issued continuation and expected revision")
    flag = "--partialWorkReference"
    reference = {"identity": identity, "revision": revision}
    if flag in pairs[::2]:
        require(json_object(pairs[pairs.index(flag) + 1]) == reference,
                "partial work reference differs from the issued WorkOrder")
    else:
        pairs.extend([flag, json.dumps(reference)])


def submission_pairs(options, session_id, split=False, resource_result=False, issued_request=None, work_resource=None):
    """Forward supplied opaque values under the existing metadata contract."""
    _text, submission = read_object(explicit_path(options["submission"]))
    required = {"resultReference"} if resource_result else {"result"} if split else {"result", "resultReference"}
    transports = {"result", "resultResource"} if resource_result else set()
    require(required <= submission.keys()
            and submission.keys() <= required | transports | {"completionFacts", "executionEvidence", "callerRouteObservation",
                                                                  "partialWorkReference"},
            "invalid submission call metadata")
    if resource_result:
        require(("result" in submission) != ("resultResource" in submission),
                "requires exactly one of result or resultResource")
        require("resultResource" not in submission or nonblank(submission["resultResource"]),
                "resultResource must be a nonblank string")
    require(("result" not in submission or isinstance(submission["result"], dict))
            and (split or isinstance(submission["resultReference"], dict)),
            "result and resultReference must be objects")
    require("completionFacts" not in submission or isinstance(submission["completionFacts"], list),
            "completionFacts must be an array")
    require("executionEvidence" not in submission or isinstance(submission["executionEvidence"], dict),
            "executionEvidence must be an object")
    if "callerRouteObservation" in submission:
        require(not split and isinstance(issued_request, dict) and
                issued_request.get("resultType", issued_request.get("result_type")) == "GoalPhaseWorkResult" and
                isinstance(submission["callerRouteObservation"], dict),
                "callerRouteObservation requires a Phase work submission and an object")
    if issued_request is not None and "result" in submission:
        adapter_path = Path(__file__).resolve().with_name("goal-phase-dispatch.py")
        spec = importlib.util.spec_from_file_location("sm_workflow_dispatch_projection", adapter_path)
        adapter = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(adapter)
        try:
            submission["result"] = adapter.project_result(issued_request, submission["result"], work_resource)
        except ValueError as error:
            raise CallerError(str(error)) from error
    if "partialWorkReference" in submission:
        require(resource_result and isinstance(issued_request, dict) and
                native_field(issued_request, "resultType") == "GoalPhaseWorkResult"
                and isinstance(submission["partialWorkReference"], dict),
                "partialWorkReference requires issued GoalPhase work")
    pairs = ["--sessionId", session_id]
    for name in ("result", "resultResource", "resultReference", "completionFacts", "executionEvidence",
                 "callerRouteObservation", "partialWorkReference"):
        if name in submission:
            value = submission[name] if name == "resultResource" else json.dumps(submission[name], ensure_ascii=False, allow_nan=False)
            pairs.extend(["--" + name, value])
    if isinstance(issued_request, dict) and isinstance(submission.get("result"), dict):
        add_partial_work_reference(pairs, issued_request, submission["result"].get("outcome"))
    return pairs


def submit(options, task_fd):
    submit_operation, session_id = issued_goal_route(options, task_fd)
    _text, request = read_issued_request(explicit_path(options["request"]))
    pairs = submission_pairs(options, session_id, resource_result=True, issued_request=request,
                             work_resource=issued_request_resource(explicit_path(options["request"])))
    if submit_operation == "submitGoalTaskWorkResult":
        issued = native_field(request, "issuedWorkContext")
        require(isinstance(issued, dict) and bool(issued), "Task Submit requires the actual Request issuedWorkContext")
        pairs.extend(["--issuedWorkContext", json.dumps(issued, ensure_ascii=False, allow_nan=False)])
    return submit_operation, pairs, session_id


def execution_command(options, executable, task_fd):
    """Forward the whole issued DTO and explicitly selected runtime_root artifact URIs."""
    route = route_record(task_fd)
    session_id = route["sessionId"]
    _text, request = read_issued_request(explicit_path(options["request"]))
    request_id = native_field(request, "sessionId")
    operation = native_field(request, "submitOperation")
    target_id = native_field(request, "submitSessionId")
    result_type = native_field(request, "resultType")
    own = (route["family"] == "GoalPhase"
           and operation == "submitGoalPhaseWorkResult" and target_id == session_id
           and result_type == "GoalPhaseWorkResult" and isinstance(request.get("work"), dict))
    task = (route["family"] == "GoalTask" and operation == "submitGoalTaskWorkResult"
            and result_type == "GoalTaskWorkResult" and target_id == session_id and isinstance(request.get("work"), dict))
    child = (route["family"] == "GoalPhase" and (operation, result_type) in REPOSITORY_ROUTES.values()
             and nonblank(target_id) and target_id != session_id)
    repository = (route["family"] == "RepositorySync" and target_id == session_id
                  and (operation, result_type) in REPOSITORY_ROUTES.values())
    split = (route["family"] == "SplitPhase" and target_id == session_id
             and (operation, result_type) in SPLIT_ROUTES.values())
    require(request.get("kind") == "Request" and request_id == session_id and (own or task or child or split or repository),
            "unsupported or contradictory issued execution route under selected task")
    issued = native_field(request, "issuedWorkContext")
    require(isinstance(issued, dict) and bool(issued), "execution requires the actual issuedWorkContext object")
    value = {"issuedWorkContext": issued}
    if options["action"] == "prepare-execution":
        operation = "prepareExecution"
        fields = (("mapping", "mapping"), ("origin", "origin"))
    else:
        operation = "recordExecution"
        fields = (("session", "execution-session"), ("observation", "observation"))
        if "reference" in options:
            fields += (("reference", "reference"),)
    for field, option in fields:
        value[field] = existing_file(explicit_path(options[option])).as_uri()
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService." + operation,
        "--input", json.dumps(value, ensure_ascii=False), "--json"], session_id



def information_command(options, executable, task_fd):
    """Return to the existing caller; no source fetch, Submit or Advance."""
    route = route_record(task_fd)
    session_id = route["sessionId"]
    _text, request = read_issued_request(explicit_path(options["request"]))
    require(request.get("kind") == "Request" and native_field(request, "sessionId") == session_id,
            "information request must retain the actual issued task")
    issued = native_field(request, "issuedWorkContext")
    require(isinstance(issued, dict) and issued, "information requires actual issuedWorkContext")
    value = {"issuedWorkContext": issued}
    if options["action"] == "prepare-information":
        operation = "prepareCallerInformation"
        _text, source = read_object(explicit_path(options["source-locator"]))
        value.update(kind=options["information-kind"], source=source, callerIdentity=options["caller-identity"])
    else:
        operation = "recordCallerInformation"
        value.update(request=existing_file(explicit_path(options["information-request"])).as_uri(),
                     observation=existing_file(explicit_path(options["observation"])).as_uri())
    return command_prefix(executable, explicit_path(options["runtime-root"])) + [
        "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService." + operation,
        "--input", json.dumps(value, ensure_ascii=False), "--json"], session_id


def action_command(options, executable, runtime_root, task_fd):
    if options["action"] == "read-work":
        return retained_work_command(options, executable, runtime_root)
    action = options["action"]
    if action in {"claim-phase-design", "report-phase-design"}:
        route = route_record(task_fd)
        require(route['family'] == 'GoalPhase', 'Phase design requires the existing GoalPhase task')
        _text, value = read_object(explicit_path(options['input']))
        require(native_field(value, 'sessionId') == route['sessionId'], 'Phase design input crosses the existing Session')
        operation = ('claimGoalPhaseStrategicAttempt' if action == 'claim-phase-design'
                     else 'reportGoalPhaseStrategicObservation')
        return (command_prefix(executable, runtime_root) + [FQN + operation, '--input',
                json.dumps(value, ensure_ascii=False, allow_nan=False), '--json'], route['sessionId'])
    if action in {"prepare-information", "record-information"}:
        return information_command(options, executable, task_fd)
    if action in {"prepare-execution", "record-execution"}:
        return execution_command(options, executable, task_fd)
    if action == "prepare-repository-input":
        return prepare_repository_input(options, executable)
    if action == "prepare-repository-effect":
        return prepare_repository_effect(options, executable)
    if action == "prepare-goal-input":
        return prepare_goal_input(options, executable)
    if action == "prepare-split-input":
        return prepare_split_input(options, executable)
    if action == "prepare-review-input":
        return prepare_review_input(options, executable, task_fd)
    if action == "prepare-repository-review-input":
        route = route_record(task_fd)
        _operation, session_id = issued_repository_route(options, task_fd, "submit-repository-review", route)
        return review_input_command(options, executable, session_id, route["family"])
    service = FQN
    if action in {"start", "start-split", "start-repository"}:
        operation, pairs, session_id = start(options, task_fd)
        if action == "start-split":
            service = SPLIT_FQN
        elif action == "start-repository":
            service = REPOSITORY_FQN
    elif action == "advance":
        family = route_record(task_fd)["family"]
        require(family in {"GoalPhase", "GoalTask"}, "invalid Goal Advance task routing")
        operation, pairs, session_id = advance(task_fd, family)
        if "profile" in options:
            require(family == "GoalPhase", "profile requires a GoalPhase task")
            pairs.extend(["--profile", options["profile"]])
        if family == "GoalTask":
            service = TASK_FQN
    elif action == "advance-split":
        operation, pairs, session_id = advance(task_fd, "SplitPhase")
        service = SPLIT_FQN
    elif action == "advance-repository":
        operation, pairs, session_id = advance(task_fd, "RepositorySync")
        service = REPOSITORY_FQN
    elif action in SPLIT_ROUTES:
        operation, session_id = issued_split_route(options, task_fd)
        pairs = submission_pairs(options, session_id, split=True)
        service = SPLIT_FQN
    elif action == "submit-repository-review":
        operation, session_id = issued_repository_review_route(options, task_fd)
        pairs = submission_pairs(options, session_id)
        service = REPOSITORY_FQN
    elif action == "submit-repository-repair":
        operation, session_id = issued_repository_repair_route(options, task_fd)
        pairs = submission_pairs(options, session_id, resource_result=True)
        service = REPOSITORY_FQN
    elif action == "submit-repository-conflict":
        operation, session_id = issued_repository_conflict_route(options, task_fd)
        pairs = submission_pairs(options, session_id, resource_result=True)
        service = REPOSITORY_FQN
    else:
        operation, pairs, session_id = submit(options, task_fd)
        if operation == "submitGoalTaskWorkResult":
            service = TASK_FQN
    command = command_prefix(executable, runtime_root) + [service + operation]
    return command + pairs + ["--json"], session_id


def progress(event, context, **observed):
    """Display attributable caller observations, separate from business DTOs."""
    record = dict(recordType="native-command-progress", event=event, **context, **observed)
    record["presentation"] = command_activity_record(event, context, observed)["presentation"]
    display_observation(record)


def display_value(value, depth=0):
    """Bound display metadata; full native data remains in the raw response."""
    if isinstance(value, str):
        return value if len(value) <= 1024 else {"preview": value[:1024], "truncated": True}
    if value is None or isinstance(value, (bool, int, float)):
        return value
    if depth >= 6:
        return {"displayOmitted": "nested metadata; see raw response"}
    if isinstance(value, list):
        selected = [display_value(item, depth + 1) for item in value[:16]]
        return selected if len(value) <= 16 else {"items": selected, "truncated": True}
    if isinstance(value, dict):
        selected = {name: display_value(item, depth + 1) for name, item in value.items() if name in DISPLAY_KEYS}
        if "work" in selected and isinstance(value.get("work"), dict):
            selected["work"] = {name: display_value(value["work"][name], depth + 1)
                                for name in ("kind", "step", "stepIdentity", "step_identity", "sourceRevision", "source_revision") if name in value["work"]}
        return selected
    return {"displayOmitted": "unsupported metadata; see raw response"}


def observation_projection(value):
    selected = display_value(value)
    if len(json.dumps(selected, ensure_ascii=False, allow_nan=False).encode("utf-8")) > 16384:
        return {"displayOmitted": "large metadata; see raw response"}
    return selected


def exchange_context(command, runtime_root, output, outer_id, request=None):
    """Use only the actual selected invocation and optional issued DTO."""
    operation = command[1]
    target = command[command.index("--sessionId") + 1] if "--sessionId" in command else None
    context = {"operation": operation, "outerSessionId": display_value(outer_id),
               "targetSessionId": display_value(target), "runtimeRoot": str(runtime_root),
               "responseReference": str(output / "response.json"),
               "stderrReference": str(output / "stderr.log")}
    if request is not None:
        context["issuedObservation"] = observation_projection(request)
    return context


def display_response(response, context, presentation="summary"):
    """Display control information; the existing raw response remains lossless.

    This projection is presentation only, never worker input or a Submit DTO.
    It neither advances a waiting Session nor interprets transport as acceptance.
    """
    if presentation == "detail":
        display_observation(response)
        return
    summary = {"recordType": "native-command-summary",
               "detailResource": Path(context["responseReference"]).as_uri(),
               "outerSessionId": context.get("outerSessionId")}
    if "sessionReference" in context:
        summary["sessionResource"] = Path(context["sessionReference"]).as_uri()
    for field in ("sessionId", "kind", "outcome", "accepted", "message", "summary", "status", "repairProgress"):
        value = native_field(response, field) if field == "sessionId" else response.get(field, response.get("repair_progress") if field == "repairProgress" else None)
        if value is not None:
            summary[field] = display_value(value)
    for field in ("retainedWork", "retainedImport"):
        reference = native_field(response, field)
        if reference is not None:
            summary[field] = reference
    invocation_metrics = native_field(response, "invocationMetrics")
    if isinstance(invocation_metrics, dict):
        summary["invocationMetrics"] = invocation_metrics
    state = response.get("state")
    if isinstance(state, dict):
        summary["state"] = {name: display_value(state[name]) for name in
                            ("stage", "automaticCount", "ordinaryCount", "projectionWarning") if name in state}
    # Only expose operations actually issued by the runtime. Wait/UNKNOWN has no
    # invented retry or automatic wakeup operation; its raw boundary is retained.
    operation = native_field(response, "submitOperation")
    if operation is not None:
        summary["nextOperation"] = operation
        summary["submitSessionId"] = native_field(response, "submitSessionId")
        summary["resultType"] = native_field(response, "resultType")
    elif isinstance(summary.get("retainedWork"), dict):
        reference = summary["retainedWork"]
        operation = reference.get("readOperation", reference.get("read_operation"))
        if operation is not None:
            summary["nextOperation"] = operation
    display_observation(summary)


def metric_cell(value, full=False):
    if value is None:
        return "unknown"
    if isinstance(value, bool):
        return str(value).lower()
    if not isinstance(value, (str, int, float)):
        return "unknown"
    value = str(value) if full else str(value)[:160]
    return (" ".join(value.split()).replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\\", "\\\\").replace("|", "\\|")
            .replace("`", "\\`").replace("*", "\\*").replace("_", "\\_")
            .replace("[", "\\[").replace("]", "\\]"))


def phase_completion_markdown(response, context):
    """Render only the owning Phase terminal response from its typed metrics."""
    operation = context.get("operation", "")
    if (not isinstance(response, dict) or not isinstance(operation, str)
            or not operation.endswith("GoalPhaseService.advanceGoalPhase")
            or response.get("kind") != "Terminal" or response.get("outcome") != "completed"
            or native_field(response, "sessionId") != context.get("outerSessionId")
            or context.get("targetSessionId") != context.get("outerSessionId")):
        return ""
    # Read only fields used for presentation. Unrelated observations may be
    # large; they are neither normalized nor inspected here.
    def field(value, name):
        if not isinstance(value, dict):
            return None
        snake = re.sub(r"(?<!^)(?=[A-Z])", "_", name).lower()
        if name != snake and name in value and snake in value and value[name] != value[snake]:
            raise ValueError("ambiguous metric field")
        return value.get(name, value.get(snake))

    if "completion" in response:
        completion = response["completion"]
    else:
        completion = field(field(response, "controlSummary"), "completion")
    metrics = field(completion, "metrics")
    if isinstance(completion, dict) and metrics is None:
        return "**Completion metrics**\nNo completion metrics were retained for this Phase."
    if not isinstance(metrics, dict) or field(metrics, "phaseSession") != context.get("outerSessionId"):
        return ""

    def rows(value):
        return value[:33] if isinstance(value, list) else []

    def table(title, headers, rows):
        if not rows:
            return None
        heading = ("**" + title + "**\n| " + " | ".join(headers) + " |\n| " +
                   " | ".join(["---"] * len(headers)) + " |")
        limit = len(rows) if title == "Selection and outcomes" else 32
        rendered = ["| " + " | ".join(metric_cell(v, title == "Selection and outcomes") for v in row) + " |" for row in rows[:limit]]
        return {"title": title, "heading": heading, "rows": rendered,
                "more": len(rows) > limit, "shown": 0}

    def token(group, name):
        value = field(group, name)
        if not isinstance(value, dict):
            return "unknown"
        parts = [field(value, k) for k in ("value", "observed", "executions")]
        return "{} ({}/{})".format(*(str(v) if type(v) is int and v >= 0 else "unknown" for v in parts))

    def call_row(group):
        return [field(group, name) for name in ("engine", "provider", "route", "mode", "level", "executions",
                "retries", "unknownRetries", "fallbacks", "unknownFallbacks")] + [
                    token(group, name) for name in ("input", "output", "total")]

    sections = []
    calls = field(metrics, "calls")
    headers = ["Engine", "Provider", "Route", "Mode", "Level", "Calls", "Retries", "Retry unknown",
               "Fallbacks", "Fallback unknown", "Input", "Output", "Total"]
    if isinstance(calls, dict):
        groups = rows(field(calls, "groups"))
        sections.append(table("AI calls and tokens (observed/executions)", headers,
                              [call_row(g) for g in groups if isinstance(g, dict)]))
        session = field(calls, "session")
        sections.append(table("AI session totals (observed/executions)", headers,
                              [call_row(session if isinstance(session, dict) else {})]))
        sections.append(table("Call coverage", ["Unknown executions", "Not run"],
                              [[field(calls, "unknownExecutions"), field(calls, "notRun")]]))
    else:
        sections.append(table("Call coverage", ["Unknown executions", "Not run", "Evidence"],
                              [[None, None, "No attributable call observations. Provider selection and call counts are unknown."]]))
    sections.append(table("AI usage by destination",
                          ["Destination", "Input tokens", "Output tokens", "Total tokens", "Coverage", "Reason"],
                          [[field(u, name) for name in ("destination", "inputTokens", "outputTokens",
                                                        "totalTokens", "coverage", "reason")]
                           for u in rows(field(metrics, "usage")) if isinstance(u, dict)]))
    repairs = field(metrics, "deterministicRepairs")
    if isinstance(repairs, dict):
        sections.append(table("Retained edits", ["Tool", "Count", "Coverage", "Reason"],
            [[field(t, name) for name in ("tool", "count", "coverage", "reason")]
             for t in rows(field(repairs, "tools")) if isinstance(t, dict)]))
    for title, counts in (
        ("Selection and outcomes", field(metrics, "selectionCounts")),
        ("Work opportunities by project and route", field(field(metrics, "workOpportunities"), "rows")),
    ):
        if not isinstance(counts, list):
            continue
        sections.append(table(title, ["Scope", "Unit", "Total", "Selected", "Excluded",
                            "Started", "Completed", "Failed", "Skipped", "Unknown", "Coverage", "Reason"],
            [[field(row, name) for name in ("identity", "unit", "total", "selected", "excluded", "started",
                                             "completed", "failed", "skipped", "unknown", "coverage", "reason")]
             for row in counts if isinstance(row, dict)]))
    operations = field(metrics, "operations")
    if isinstance(operations, dict):
        coverage = field(operations, "coverage")
        names = ("resolvedWithoutAi", "attemptedWithKnownDisposition", "unresolvedAttempted", "unobservable")
        counts = [None if coverage == "unavailable" else field(operations, name) for name in names]
        sections.append(table("Resolution episodes", ["Resolved without AI", "Known disposition", "Unresolved", "Unobservable", "Coverage"],
                              [counts + [coverage]]))
        sections.append(table("Rework", ["Stage", "Cycles", "Coverage"],
            [[field(r, "stage"), field(r, "cycles"), field(r, "coverage")]
             for r in rows(field(operations, "rework")) if isinstance(r, dict)]))
        sections.append(table("Route switches", ["Role", "From", "To", "Reason"],
            [[field(r, "role"), field(r, "from"), field(r, "to"), field(r, "reason")]
             for r in rows(field(operations, "routeSwitches")) if isinstance(r, dict)]))
    timing = field(metrics, "operationalTime")
    if isinstance(timing, dict):
        time_rows = [["elapsed", field(timing, "elapsedMillis"), field(timing, "elapsedReason")]] + [
            [field(t, "category"), field(t, "millis"), field(t, "coverage")]
            for t in rows(field(timing, "totals")) if isinstance(t, dict)]
        sections.append(table("Time (ms; stages cumulative)", ["Measure", "Milliseconds", "Coverage"], time_rows))
    sections = [section for section in sections if section]

    def render():
        blocks = []
        for section in sections:
            lines = [section["heading"]] + section["rows"][:section["shown"]]
            if section["shown"] < len(section["rows"]) or section["more"]:
                lines.append("Additional rows omitted; see raw response.")
            blocks.append("\n".join(lines))
        return "\n\n".join(blocks)

    # Reserve complete rows for the small totals and coverage tables before
    # filling the remaining budget with variable-length detail tables.
    for section in sections:
        section["shown"] = len(section["rows"]) if section["title"] == "Selection and outcomes" else 1
        if section["title"] != "Selection and outcomes" and len(render()) > 16000:
            section["shown"] = 0
    detail_order = sorted(sections, key=lambda section: section["title"] ==
                          "AI calls and tokens (observed/executions)")
    for section in detail_order:
        while section["shown"] < len(section["rows"]):
            section["shown"] += 1
            if len(render()) > 16000:
                section["shown"] -= 1
                break
    return render()


def invocation_metrics_markdown(response, context):
    """Render the current invocation's retained rows without inferring totals."""
    metrics = native_field(response, "invocationMetrics") if isinstance(response, dict) else None
    if not isinstance(metrics, dict):
        return ""

    def table(title, names, values):
        if not isinstance(values, list) or not values:
            return ""
        lines = ["**" + title + "**", "| " + " | ".join(names) + " |",
                 "| " + " | ".join(["---"] * len(names)) + " |"]
        omitted = len(values) > 32
        for row in values[:32]:
            if isinstance(row, dict):
                values_for_row = [row.get(name) for name in names]
                rendered = "| " + " | ".join(metric_cell(value) for value in values_for_row) + " |"
                if len("\n".join(lines)) + len(rendered) > 7000:
                    omitted = True
                    break
                omitted |= any(isinstance(value, str) and len(value) > 160 for value in values_for_row)
                lines.append(rendered)
        if omitted:
            reference = context.get("responseReference")
            lines.append("Additional rows or truncated values; see raw response" +
                         (": " + metric_cell(reference) if isinstance(reference, str) else "") + ".")
        return "\n".join(lines)

    counts = table("Invocation work and check counts",
                   ["identity", "unit", "total", "selected", "excluded", "started", "completed",
                    "failed", "skipped", "unknown", "coverage", "reason"], metrics.get("counts"))
    opportunities = table("Invocation work by project",
                          ["identity", "project", "step", "purpose", "selection"],
                          metrics.get("opportunities"))
    return "\n\n".join(part for part in (counts, opportunities) if part)


def response_progress(response, context):
    """Expose actual work, Step, repair counts and checks without interpretation."""
    try:
        invocation = invocation_metrics_markdown(response, context)
    except Exception:
        invocation = ""
    try:
        completion = phase_completion_markdown(response, context)
    except Exception:
        completion = ""
    markdown = "\n\n".join(part for part in (invocation, completion) if part)
    progress("response", context, observation=observation_projection(response), completionMarkdown=markdown)


def runtime_configuration_error(line):
    """Project recognized provider startup diagnostics without forwarding their text."""
    match = CONFIGURATION_DIAGNOSTIC.fullmatch(line)
    if match is None:
        return None
    detail = match["detail"].lstrip(b" ")
    formal = match["kind"] == b"configuration.invalid-message"
    if formal:
        # The renderer's source suffix locates Scala code, not a configuration file.
        detail = re.sub(rb";source:[A-Za-z0-9_.$-]+\.scala\[[0-9]+,[0-9]+\]$", b"", detail)
    observed = {"sourceStage": "runtime-bootstrap"}
    setting = INVALID_PROVIDER_SETTING.fullmatch(detail)
    if setting is not None:
        return dict(observed, configurationKey=setting[1].decode("ascii"))
    if detail == b"Enabled local LLM requires native Ollama, a loopback textus.ai.gemma.endpoint, and a model":
        return observed
    profile = ROUTING_PROFILE_DIAGNOSTIC.fullmatch(detail) if formal else None
    if profile is None:
        return None
    subject = "configurationKey" if profile[1].startswith(b"textus.ai.") else "routingProfile"
    observed[subject] = profile[1].decode("ascii")
    observed["requiredCapability"] = profile[2].decode("ascii")
    assembly = profile[3]
    if assembly == b"SmWorkflow CAR assembly-descriptor.yaml" or re.fullmatch(
            rb"/[A-Za-z0-9_./ -]{1,1024}\.(?:yaml|yml|json)", assembly):
        observed["assemblySource"] = assembly.decode("ascii")
    return observed


def runtime_configuration_decision(line):
    try:
        value = json_object(line[len(CONFIGURATION_EVENT_PREFIX):])
    except (ValueError, CallerError, TypeError, UnicodeError, RecursionError):
        return None
    if value.keys() != {"operation", "requirement", "reason", "decision", "alternative"}:
        return None

    def label(item):
        return isinstance(item, str) and re.fullmatch(r"[A-Za-z][A-Za-z0-9._-]{0,127}", item)

    if not all(label(value[key]) for key in ("operation", "requirement", "reason")):
        return None
    if value["decision"] == "error" and value["alternative"] is None:
        return value
    if value["decision"] == "continue" and label(value["alternative"]):
        return value
    return None


def local_repair_outcome(line):
    try:
        value = json_object(line[len(LOCAL_REPAIR_EVENT_PREFIX):])
    except (ValueError, CallerError, TypeError, UnicodeError, RecursionError):
        return None
    if value.keys() != {"step", "outcome"}:
        return None
    step, outcome = value["step"], value["outcome"]
    if (isinstance(step, str) and step == ai_activity_identity(step) and isinstance(outcome, str)
            and re.fullmatch(r"[a-z-]+(?:=[a-z-]+)?(?:, (?:metals|scalafix)=[a-z-]+)?", outcome)
            and len(outcome) <= 256):
        return value
    return None


def native_call(command, runtime_root, output_fd, context):
    """Wait for one actual runtime response; only the runtime owns termination."""
    require(os.name == "posix" and hasattr(os, "setsid"),
            "native calls require an owned POSIX runtime process")
    with new_file(output_fd, "response.json") as stdout:
        with new_file(output_fd, "stderr.log") as stderr:
            descriptor = os.open("stderr.log", os.O_RDONLY | os.O_NOFOLLOW, dir_fd=output_fd)
            with os.fdopen(descriptor, "rb") as reader:
                pending = b""
                discarding = False
                process = None
                configuration_error = None
                cancellation = {"requested": False, "attempted": False, "forwarded": False, "alreadyExited": False}
                cancellation_displayed = False

                def request_termination():
                    cancellation["requested"] = True
                    if process is not None and not cancellation["attempted"]:
                        cancellation["attempted"] = True
                        if process.poll() is not None:
                            cancellation["alreadyExited"] = True
                            return
                        try:
                            os.kill(process.pid, signal.SIGTERM)
                            cancellation["forwarded"] = True
                        except ProcessLookupError:
                            cancellation["alreadyExited"] = True

                def on_sigterm(_signal, _frame):
                    request_termination()

                def observe_cancellation():
                    nonlocal cancellation_displayed
                    if cancellation["attempted"] and not cancellation_displayed:
                        cancellation_displayed = True
                        progress("cancellation-requested", context, pid=process.pid, signal="SIGTERM",
                                 forwarded=cancellation["forwarded"], runtimeAlreadyExited=cancellation["alreadyExited"])

                def forward(final=False):
                    nonlocal pending, discarding

                    def emit(line):
                        nonlocal configuration_error
                        if line.startswith(CONFIGURATION_EVENT_PREFIX):
                            decision = runtime_configuration_decision(line)
                            if decision is not None:
                                decision["affectedOperation"] = decision.pop("operation")
                                progress("configuration-decision", context, **decision)
                            return
                        if line.startswith(LOCAL_REPAIR_EVENT_PREFIX):
                            local = local_repair_outcome(line)
                            if local is not None:
                                progress("local-repair-outcome", context, **local)
                            return
                        if configuration_error is None and line.startswith(b"[Enum(Error):error] "):
                            configuration_error = runtime_configuration_error(line)
                            if configuration_error is not None:
                                progress("configuration-error", context, **configuration_error)
                                return
                        if line.startswith(b"[cncf-runtime-event] ") and len(line) <= EVENT_LINE_LIMIT:
                            try:
                                raw = line.decode("utf-8")
                                event = json_object(raw[len("[cncf-runtime-event] "):])
                                if not ({"state", "pid"} <= event.keys() <= {"state", "pid", "elapsedMillis"}
                                        and event["state"] in {"runtime-started", "cancellation-requested", "settled", "uncertain"}
                                        and type(event["pid"]) is int and event["pid"] > 0
                                        and ("elapsedMillis" not in event or type(event["elapsedMillis"]) is int
                                             and 0 <= event["elapsedMillis"] <= 9223372036854775807)):
                                    return
                            except (ValueError, CallerError, UnicodeError, TypeError, RecursionError):
                                return
                            sys.stderr.write(raw + "\n")
                            sys.stderr.flush()
                            progress("runtime-event", context, rawEvent=raw)
                            return
                        if not line.startswith(b"[cncf-sbt-event] ") or len(line) > EVENT_LINE_LIMIT:
                            return
                        try:
                            raw = line.decode("utf-8")
                            event = json_object(raw[len("[cncf-sbt-event] "):])
                            required = {"operation", "workspaceId", "programIdentity", "state"}
                            optional = {"pid", "termination", "exitCode", "elapsedMillis"} | BUDGET_FIELDS
                            budgets = BUDGET_FIELDS & event.keys()
                            if not (required <= event.keys() <= required | optional
                                    and event["operation"] in {"compile", "test", "test-only", "fix-check"}
                                    and event["state"] in {"launching", "started", "waiting", "terminal", "uncertain"}
                                    and all(nonblank(event[name]) and len(event[name]) <= 1024
                                            for name in ("workspaceId", "programIdentity"))
                                    and all(type(event[name]) is int for name in ("pid", "exitCode", "elapsedMillis") if name in event)
                                    and ("pid" not in event or event["pid"] > 0)
                                    and ("elapsedMillis" not in event or event["elapsedMillis"] >= 0)
                                    and ("termination" not in event or nonblank(event["termination"]))
                                    and (not budgets or (budgets == BUDGET_FIELDS and event["state"] == "launching"
                                        and all(type(event[name]) is int and 0 < event[name] <= 9223372036854775807
                                                for name in BUDGET_FIELDS)))):
                                return
                        except (ValueError, CallerError, UnicodeError, TypeError, RecursionError):
                            return
                        sys.stderr.write(raw + "\n")
                        sys.stderr.flush()
                        progress("sbt-event", context, rawEvent=raw)

                    available = max(0, os.fstat(reader.fileno()).st_size - reader.tell()) if final else 65536
                    while available > 0:
                        chunk = reader.read(min(65536, available))
                        if not chunk:
                            break
                        available -= len(chunk)
                        for fragment in chunk.splitlines(keepends=True):
                            complete = fragment.endswith(b"\n")
                            if not discarding:
                                pending += fragment
                                if len(pending) > EVENT_LINE_LIMIT:
                                    pending = b""
                                    discarding = True
                            if complete:
                                line = pending[:-1] if not discarding else None
                                pending = b""
                                discarding = False
                                if line is not None:
                                    emit(line)
                        if not final:
                            break
                    if final and pending and not discarding:
                        line = pending
                        pending = b""
                        emit(line)

                started = time.monotonic()
                progress("invocation", context)
                previous = signal.signal(signal.SIGTERM, on_sigterm)
                try:
                    process = subprocess.Popen(command, cwd=str(runtime_root), stdout=stdout, stderr=stderr, start_new_session=True)
                    if cancellation["requested"]:
                        request_termination()
                    last_activity = started
                    while True:
                        try:
                            process.wait(timeout=0.1)
                        except subprocess.TimeoutExpired:
                            pass
                        observe_cancellation()
                        forward()
                        now = time.monotonic()
                        if process.returncode is not None:
                            break
                        if now - last_activity >= 5:
                            progress("running", context, elapsedSeconds=round(now - started, 1))
                            last_activity = now
                    stdout.flush()
                    stderr.flush()
                    forward(final=True)
                    progress("process-terminated", context, pid=process.pid, exitCode=process.returncode,
                             elapsedSeconds=round(time.monotonic() - started, 1))
                except BaseException as error:
                    if process is None:
                        progress("launch-failed", context)
                    if process is not None:
                        try:
                            request_termination()
                        except OSError as termination_error:
                            error.add_note("Runtime termination request failed: " + type(termination_error).__name__)
                        # Runtime owns cancellation, persistence and shutdown.
                        # Observation errors and Ctrl-C never introduce an outer kill timer.
                        while process.poll() is None:
                            try:
                                process.wait(timeout=0.1)
                            except (subprocess.TimeoutExpired, KeyboardInterrupt):
                                pass
                        try:
                            observe_cancellation()
                            stdout.flush()
                            stderr.flush()
                            forward(final=True)
                            progress("process-terminated", context, pid=process.pid, exitCode=process.returncode,
                                     elapsedSeconds=round(time.monotonic() - started, 1))
                        except BaseException as observation_error:
                            error.add_note("Final runtime observation unavailable: " + type(observation_error).__name__)
                    raise
                finally:
                    signal.signal(signal.SIGTERM, previous)
    if configuration_error is not None:
        setting = configuration_error.get("configurationKey", configuration_error.get("routingProfile"))
        subject = " for " + setting if setting else ""
        raise CallerError("runtime configuration error" + subject + ". Retain output and stop")
    require(process.returncode == 0, "native process exited unsuccessfully; retain output")
    try:
        descriptor = os.open("response.json", os.O_RDONLY | os.O_NOFOLLOW, dir_fd=output_fd)
        with os.fdopen(descriptor, "r", encoding="utf-8") as stream:
            text = stream.read()
        response = json_object(text)
    except (OSError, ValueError, CallerError, RecursionError, TypeError):
        progress("response-invalid", context, exitCode=process.returncode)
        raise
    if cancellation["requested"]:
        display_observation(response)
        response_progress(response, context)
        raise CallerError("termination requested; actual result retained; no following Advance")
    return text, response


def completion_commands(options, executable, runtime_root, task_fd):
    """Select a closed issued Submit pair and retain its explicit outer Advance."""
    route = route_record(task_fd)
    _text, request = read_issued_request(explicit_path(options["request"]))
    pair = (native_field(request, "submitOperation"), native_field(request, "resultType"))
    family = route["family"]
    preparation = None
    if request.get("kind") == "Human":
        require(family == "GoalPhase"
                and native_field(request, "sessionId") == route["sessionId"]
                and native_field(request, "submitSessionId") == route["sessionId"]
                and pair == ("submitGoalPhaseOrderedDecision", "GoalPhaseOrderedDecisionAnswer"),
                "unsupported or contradictory issued Human completion route")
        require("human-provenance" in options, "Human completion requires human-provenance")
        _text, submission = read_object(explicit_path(options["submission"]))
        require(set(submission) == {"answer", "resultReference", "executionEvidence"}
                and all(isinstance(value, dict) for value in submission.values()),
                "Human submission requires exactly answer, resultReference and executionEvidence objects")
        _text, provenance = read_object(explicit_path(options["human-provenance"]))
        require(set(provenance) == {"participant", "issuer", "occurredAt", "collection"}
                and all(nonblank(value) and value == value.strip()
                        and not any(ord(c) < 32 or ord(c) == 127 for c in value)
                        for value in provenance.values()), "invalid Human provenance fields")
        require(re.fullmatch(r"entity:[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*",
                             provenance["collection"]) is not None,
                "collection must be a strict dotted entity address")
        submit_id = route["sessionId"]
        pairs = ["--sessionId", submit_id]
        for name in ("answer", "resultReference", "executionEvidence"):
            pairs.extend(["--" + name, json.dumps(submission[name], ensure_ascii=False, allow_nan=False)])
        command = command_prefix(executable, runtime_root)
        command.extend([FQN + pair[0], *pairs, "--json"])
        preparation = (submission, provenance)
    elif family == "GoalPhase" and pair == ("submitGoalPhaseWorkResult", "GoalPhaseWorkResult"):
        action = "submit"
    elif family == "GoalTask" and pair == ("submitGoalTaskWorkResult", "GoalTaskWorkResult"):
        action = "submit"
    else:
        routes = SPLIT_ROUTES if family == "SplitPhase" else REPOSITORY_ROUTES
        action = next((name for name, candidate in routes.items() if candidate == pair), None)
        require(action is not None, "unsupported issued completion route")
    if preparation is None:
        require("human-provenance" not in options, "semantic completion rejects human-provenance")
        command, submit_id = action_command(dict(options, action=action), executable, runtime_root, task_fd)
    advance_action, service, operation = {
        "GoalPhase": ("advance", FQN, "advanceGoalPhase"),
        "GoalTask": ("advance", TASK_FQN, "advanceGoalTask"),
        "SplitPhase": ("advance-split", SPLIT_FQN, "advanceSplitPhase"),
        "RepositorySync": ("advance-repository", REPOSITORY_FQN, "advanceRepositorySync"),
    }[family]
    outer_id = route["sessionId"]
    following = command_prefix(executable, runtime_root) + [service + operation, "--sessionId", outer_id, "--json"]
    return command, submit_id, following, outer_id, advance_action, preparation, family


def display_observation(response):
    """Flush one actual strict JSON observation before any following native call."""
    sys.stdout.write(json.dumps(response, ensure_ascii=False, allow_nan=False) + "\n")
    sys.stdout.flush()


def ai_activity_text(value):
    """Bound structured scalars without changing their printable characters."""
    if not isinstance(value, str):
        return "unknown"
    text = "".join(c for c in value[:8192] if not unicodedata.category(c).startswith("C")
                   and c not in "\n\r\u2028\u2029").strip()
    return text[:512] or "unknown"


def ai_activity_selection(value, observed=False):
    """Selection labels never imply observable execution or inherited settings."""
    if not isinstance(value, dict):
        return {"value": "unknown", "provenance": "unknown"}
    provenance = value.get("provenance")
    permitted = {"observed"} if observed else {"configured", "requested", "observed"}
    text = ai_activity_text(value.get("value"))
    if provenance not in permitted or text == "unknown":
        return {"value": "unknown", "provenance": "unknown"}
    return {"value": text, "provenance": provenance}


def ai_activity_identity(value):
    """Keep exact reusable identity or unknown; never truncate into a match."""
    if (not isinstance(value, str) or not value.strip() or len(value) > 512
            or any(unicodedata.category(c).startswith("C") or c in "\u2028\u2029" for c in value)):
        return "unknown"
    return value


def ai_activity_commentary_text(value):
    """Escape dynamic Markdown/HTML syntax only at presentation formatting."""
    return re.sub(r"([\\`*_{}\[\]()<>#!|~:.+\-/=])", r"\\\1", value)


def command_activity_record(event, context=None, observation=None):
    """Render owned command observations only; never execute, poll or store state.

    Direct callers use the same events as progress(), after actual transport
    observations. Empty commentary deliberately suppresses heartbeat narration.
    """
    context = context if isinstance(context, dict) else {}
    observation = observation if isinstance(observation, dict) else {}
    record = {"recordType": "native-command-progress", "event": event,
              "presentation": {"commentary": ""}}
    try:
        position = context.get("intervalPosition", "single")
        heading, control = None, "sm-workflow"
        details = []
        if event == "invocation" and position in {"single", "opening"}:
            heading, control = "⚙️ sm-workflow 呼び出し準備", None
        elif event in {"runtime-event", "sbt-event"}:
            prefix = "[cncf-runtime-event] " if event == "runtime-event" else "[cncf-sbt-event] "
            raw = observation.get("rawEvent", "")
            value = json_object(raw[len(prefix):]) if isinstance(raw, str) and raw.startswith(prefix) else {}
            state = value.get("state")
            if event == "runtime-event" and state == "runtime-started":
                if position in {"single", "opening"}:
                    heading = "⚙️ 🔵 ▶ sm-workflow 実行開始 ━━━━━━━━━━━"
            elif state == "uncertain" or not state:
                heading, control = "⚙️ 🟡 │ sm-workflow 実行状態不明", None
            elif state in {"started", "terminal", "cancellation-requested"}:
                heading = "⚙️ 🔵 │ sm-workflow 実行中"
                details = [(key, value[key]) for key in ("state", "programIdentity", "exitCode", "termination")
                           if key in value]
        elif event == "response":
            if position in {"opening", "middle"}:
                heading = "⚙️ 🔵 │ sm-workflow 実行中"
            else:
                heading, control = "⚙️ 🔵 ◀ sm-workflow 応答受信・制御返却 ━━━━━━━━━━━", "親チャット"
            response = observation.get("observation", {})
            response = response if isinstance(response, dict) else {}
            details = [(key, response.get(key, "unknown")) for key in ("kind", "outcome", "accepted", "message")]
        elif event == "configuration-error":
            heading = "⚙️ 🔴 │ sm-workflow 設定エラー"
            details = [(key, observation[key]) for key in (
                "sourceStage", "configurationKey", "routingProfile", "requiredCapability", "assemblySource"
            ) if key in observation]
        elif event == "configuration-decision":
            if observation.get("decision") == "continue":
                heading = "⚙️ 🟡 │ sm-workflow 設定不足・回避策を選択"
            elif observation.get("reason") == "invalid-executable-configuration":
                heading = "⚙️ 🔴 │ sm-workflow 実行先の設定エラー"
            else:
                heading = "⚙️ 🔴 │ sm-workflow 設定不足"
            details = [(key, observation[key]) for key in ("affectedOperation", "requirement", "reason", "alternative")
                       if observation.get(key) is not None]
        elif event == "local-repair-outcome":
            heading = "⚙️ 🔵 │ sm-workflow ローカル修復の判定"
            details = [(key, observation[key]) for key in ("step", "outcome") if key in observation]
        elif event == "process-terminated" and type(observation.get("exitCode")) is int and observation["exitCode"] != 0:
            heading, control = "⚙️ 🔴 ◀ sm-workflow 呼び出し終了・エラー", "親チャット"
            details = [("exitCode", observation["exitCode"])]
        elif event == "response-invalid":
            heading, control = "⚙️ 🔴 ◀ sm-workflow 呼び出し終了・エラー", "親チャット"
            details = [("outcome", "unknown"), ("reason", "response unavailable or invalid")]
        elif event == "launch-failed":
            heading, control = "⚙️ 🔴 sm-workflow 起動前エラー", "親チャット"
        elif event == "unknown":
            heading, control = "⚙️ 🟡 │ sm-workflow 実行状態不明", None
        if heading is None:
            return record

        def text(value):
            if isinstance(value, bool):
                value = str(value).lower()
            elif isinstance(value, (int, float)):
                value = str(value)
            return ai_activity_commentary_text(ai_activity_text(value))

        issued = context.get("issuedObservation", {})
        work = issued.get("work", {}) if isinstance(issued, dict) else {}
        work = work if isinstance(work, dict) else {}
        step = context.get("stepIdentity", work.get("stepIdentity", work.get("step_identity", "unknown")))
        fields = [("operation", context.get("operation")),
                  ("Session", context.get("outerSessionId")), ("Step", step)]
        fields += [(key, context[key]) for key in ("purpose", "targetSessionId", "responseReference", "stderrReference")
                   if key in context and context[key] is not None]
        fields += details
        line = "; ".join(key + "=" + text(value) for key, value in fields)
        if control is not None:
            line = "制御：" + control + "; " + line
        record["presentation"]["commentary"] = "**" + heading + "**\n" + line
        if event == "response" and observation.get("completionMarkdown"):
            record["presentation"]["commentary"] += "\n\n" + observation["completionMarkdown"]
    except Exception:
        # Presentation failure never changes a business result or execution.
        record["presentation"]["commentary"] = "**⚙️ 🟡 │ sm-workflow 実行状態不明**\npresentation=unknown"
    return record


def ai_activity_commentary(record):
    """Generate the canonical AI actor heading, separate from command progress."""
    context = record["activityContext"]
    observation = record["observation"]
    actor, event = context["actor"], record["event"]
    if record["identityConflict"] or (event == "result" and actor in {"subagent", "chat"}
                                       and record["pairing"] != "matched"):
        event = "unknown"
    markers = {
        "parent": {"working": "🤖 🛠️ 親AI作業中", "waiting": "🤖 ⏳ 親AI待機中",
                   "dispatch": "🤖 ▶ 親AI呼出し", "result": "🤖 ◀ 親AI結果受領",
                   "failed": "🤖 🔴 親AI作業失敗", "unknown": "🤖 🟡 親AI状態不明"},
        "subagent": {"dispatch": "🤖 ▶ subagent 呼出し", "working": "🤖 ✨ AI作業中",
                     "waiting": "🤖 ⏳ subagent 待機中", "result": "🤖 ◀ subagent 結果受領",
                     "failed": "🤖 🔴 subagent 呼出し失敗", "unknown": "🤖 🟡 subagent 状態不明"},
        "chat": {"dispatch": "💬 📨 別チャットへ依頼中", "working": "💬 ✨ 別チャット作業中",
                 "waiting": "💬 ⏳ 別チャット待機中", "result": "💬 ◀ 別チャット結果受領",
                 "failed": "💬 🔴 別チャット依頼失敗", "unknown": "💬 🟡 別チャット状態不明"},
    }
    heading = markers.get(actor, {}).get(event, "🤖 🟡 AI状態不明")
    fields = ["purpose=" + ai_activity_commentary_text(context["purpose"]),
              "role=" + ai_activity_commentary_text(context["role"])]
    if actor == "chat":
        fields.append("chat=" + ai_activity_commentary_text(context["chatTitle"]))
    else:
        fields.append("agentId=" + ai_activity_commentary_text(context["agentId"]))
    fields.extend(["Session=" + ai_activity_commentary_text(context["sessionId"]),
                   "Step=" + ai_activity_commentary_text(context["stepId"])])
    for name in ("model", "reasoningEffort"):
        selection = record[name]
        fields.append(name + "=" + ai_activity_commentary_text(selection["value"])
                      + " (" + ai_activity_commentary_text(selection["provenance"]) + ")")
    if context["action"] != "unknown":
        fields.append("action=" + ai_activity_commentary_text(context["action"]))
    fields.extend(["pairing=" + ai_activity_commentary_text(record["pairing"]),
                   "started=" + ai_activity_commentary_text(str(record["started"]).lower())])
    if record["event"] in {"dispatch", "result", "failed"}:
        fields.extend(["outcome=" + ai_activity_commentary_text(record["outcome"]),
                       "accepted=" + ai_activity_commentary_text(str(record["accepted"]).lower())])
    for name in ("summary", "reason"):
        if observation[name] != "unknown":
            fields.append(name + "=" + ai_activity_commentary_text(observation[name]))
    if context["reference"] != "unknown":
        fields.append("reference=" + ai_activity_commentary_text(context["reference"]))
    if context["runtimeControl"] == "sm-workflow":
        # Workflow ownership is not evidence of a live runtime invocation.
        # Command progress owns gear intervals; AI activity keeps its own actor.
        fields.insert(0, "進行管理：sm-workflow")
    return "**" + heading + "**\n" + "; ".join(fields)


def ai_activity_record(event, context=None, observation=None):
    """Build bounded presentation data only; no execution, admission or persistence."""
    try:
        context = context if isinstance(context, dict) else {}
        observation = observation if isinstance(observation, dict) else {}
        event = event if isinstance(event, str) and event in {
            "dispatch", "working", "waiting", "result", "failed", "unknown"} else "unknown"
        scope = {name: ai_activity_text(context.get(name)) for name in (
            "purpose", "role", "sessionId", "stepId", "agentId", "chatTitle", "reference")}
        for name in ("agentId", "chatTitle"):
            scope[name] = ai_activity_identity(context.get(name))
        for name, permitted in (("actor", {"parent", "subagent", "chat"}),
                                ("action", {"start", "resume"}),
                                ("runtimeControl", {"sm-workflow", "parent", "unknown"})):
            value = context.get(name)
            scope[name] = value if isinstance(value, str) and value in permitted else "unknown"
        for name in ("model", "reasoningEffort"):
            scope[name] = ai_activity_selection(context.get(name))
        actual = {name: ai_activity_text(observation.get(name)) for name in (
            "agentId", "chatTitle", "outcome", "summary", "reason")}
        for name in ("agentId", "chatTitle"):
            actual[name] = ai_activity_identity(observation.get(name))
        for name in ("accepted", "started"):
            actual[name] = observation.get(name) if type(observation.get(name)) is bool else "unknown"
        for name in ("model", "reasoningEffort"):
            actual[name] = ai_activity_selection(observation.get(name), observed=True)
        # Exact bounded structured identities remain reusable; Markdown is
        # neutralized only at commentary formatting, never in pairing data.
        def identity(name, source):
            value = ai_activity_identity(source.get(name))
            return value if value != "unknown" else None
        conflict = any(identity(name, context) is not None
                       and identity(name, observation) is not None
                       and identity(name, context) != identity(name, observation)
                       for name in ("agentId", "chatTitle"))
        identity_name = "chatTitle" if scope["actor"] == "chat" else "agentId"
        original, observed = identity(identity_name, context), identity(identity_name, observation)
        pairing = "matched" if original is not None and original == observed and not conflict else "unknown"
        # A contradictory identity has no winner; callers retain the original
        # context separately rather than reusing an arbitrarily attributed ID.
        if conflict:
            scope["agentId"] = scope["chatTitle"] = "unknown"
        elif event == "dispatch":
            for name in ("agentId", "chatTitle"):
                if actual[name] != "unknown":
                    scope[name] = actual[name]
        record = {"kind": "native-ai-activity", "event": event, "activityContext": scope,
                  "observation": actual, "pairing": pairing, "identityConflict": conflict,
                  "started": actual["started"], "accepted": actual["accepted"],
                  "outcome": actual["outcome"], "delivery": "not-attempted"}
        for name in ("model", "reasoningEffort"):
            record[name] = dict(actual[name] if actual[name]["provenance"] == "observed" else scope[name])
        record["presentation"] = {"commentary": ai_activity_commentary(record)}
        return record
    except Exception:
        # Invalid presentation input/renderer failure is never a business error.
        return {"kind": "native-ai-activity", "event": "unknown", "activityContext": {},
                "pairing": "unknown", "delivery": "not-attempted",
                "presentation": {"commentary": "**🤖 🟡 AI状態不明**\npresentation=unknown"}}


def observe_ai_activity(event, context=None, observation=None):
    """Attempt one existing display sink, never retry or claim chat visibility."""
    record = ai_activity_record(event, context, observation)
    record["delivery"] = "attempted"
    try:
        display_observation(record)
        record["delivery"] = "sink-returned"
    except Exception:
        record["delivery"] = "failed"
    return record


def ai_activity_main(argv):
    """Optional finite local transport; it cannot invoke any business command."""
    try:
        require(len(argv) == 2 and argv[0] == "--observation", "invalid display arguments")
        path = explicit_path(argv[1])
        with selected_regular_file(path) as (stream, size):
            require(size <= 65536, "invalid display input")
            raw = stream.read(65537)
        require(len(raw) <= 65536, "oversized display input")
        value = json.loads(raw, parse_constant=lambda _value: None)
        require(isinstance(value, dict), "invalid display input")
        observe_ai_activity(value.get("event"), value.get("context"), value.get("observation"))
    except Exception:
        observe_ai_activity("unknown")
    return 0


def routing_text(value):
    return value if (isinstance(value, str) and 0 < len(value) <= 1024
                     and value.strip() == value and value.isprintable()) else None


def routing_fields(value, keys):
    return {key: selected for key in keys if (selected := routing_text(value.get(key))) is not None}


def routing_alias(value, camel, snake):
    if camel in value and snake in value and value[camel] != value[snake]:
        return None
    return value.get(camel, value.get(snake))


def routing_log_rows(path, session_id):
    """Read bounded JSON lines from the retained session's current file prefix."""
    with selected_regular_file(path) as (stream, remaining):
        discarding = False
        while remaining > 0:
            line = stream.readline(min(remaining, EVENT_LINE_LIMIT + 1))
            if not line:
                break
            remaining -= len(line)
            accepted = not discarding and len(line) <= EVENT_LINE_LIMIT
            discarding = not line.endswith(b"\n")
            if not accepted:
                continue
            try:
                row = json_object(line)
            except (ValueError, CallerError, RecursionError):
                continue  # A shared or actively written log can contain other output.
            if row.get("session") == session_id:
                yield row


def native_routing_events(path, session_id):
    """Project runtime-owned opportunities and their finite evidence."""
    keys = ("request", "attempt", "tool", "event", "reason", "evidence", "candidate", "alternative",
            "step", "checkout", "continuation", "workKind")
    for native in routing_log_rows(path, session_id):
        schema = native.get("schemaVersion")
        if schema not in (REPAIR_EVENT_SCHEMA, AI_OPPORTUNITY_EVENT_SCHEMA):
            continue
        historical = schema == REPAIR_EVENT_SCHEMA or "workflow" not in native
        event = routing_fields(native, (*keys, "timestamp"))
        if "tool" not in event or "event" not in event:
            continue
        if schema == AI_OPPORTUNITY_EVENT_SCHEMA:
            event.update(routing_fields(native, ("opportunityId",)))
            workflow = routing_text(native.get("workflow"))
            if not historical:
                checkout = event.get("checkout")
                if (workflow not in AI_OPPORTUNITY_WORKFLOWS.values() or checkout is None
                        or not Path(checkout).is_absolute() or os.path.normpath(checkout) != checkout
                        or "opportunityId" not in event):
                    continue
                event["workflow"] = workflow
            disposition = routing_text(native.get("disposition"))
            if disposition in ROUTING_DISPOSITIONS:
                event["disposition"] = disposition
            details = native.get("details")
            if isinstance(details, dict):
                selected = {key: number for key in ROUTING_DETAIL_KEYS
                            if type(number := details.get(key)) is int and 0 <= number <= 2**63 - 1}
                if selected:
                    event["details"] = selected
        opportunity_id = event.get("request") if schema == REPAIR_EVENT_SCHEMA else event.get("opportunityId")
        identity = tuple((key, tuple(value.items()) if key == "details" else value)
                         for key, value in event.items() if key != "timestamp")
        # Reason codes and retained process termination names are safe to display.
        reason = event.get("reason", "")
        if reason not in ROUTING_REASON_DETAILS and not re.fullmatch(r"[A-Za-z][A-Za-z0-9_-]*(?:\(-?[0-9]+\))?", reason):
            event.pop("reason", None)
        event["factType"] = ROUTING_FACT_TYPES.get(event["event"], "retained-event")
        partition = (None, None, opportunity_id) if historical else (event["workflow"], event["checkout"], opportunity_id)
        yield partition, identity, event


def add_routing_attempt(attempts, request, attempt, event, partition=None):
    report = attempts.setdefault((partition, request, attempt), {"events": []})
    if request is not None:
        report["request"] = request
    if attempt is not None:
        report["attempt"] = attempt
    if partition is not None:
        report["workflow"], report["checkout"], report["opportunityId"] = partition
    report["events"].append(event)


def routing_scope_partition(scope):
    workflow, checkout, _, _, opportunity_id = scope
    return workflow, checkout, opportunity_id


def native_routing_report(paths, session_id):
    attempts, opportunities, by_continuation, caller_issuances, seen = {}, {}, {}, {}, set()
    for path in paths:
        for partition, identity, event in native_routing_events(path, session_id):
            workflow, _, opportunity_id = partition
            continuation = event.get("continuation")
            if opportunity_id is not None and continuation is not None:
                if workflow is None:
                    by_continuation.setdefault(continuation, set()).add(partition)
                elif event["tool"] == "codex" and event.get("request") == opportunity_id:
                    observed = (event["event"], event.get("reason"), event.get("disposition"))
                    if observed in (("candidate", "caller-route-available", None),
                                    ("selected", "caller-route-issued", "selected")):
                        scope = tuple(event.get(key) for key in AI_OPPORTUNITY_SCOPE_FIELDS)
                        attempt = event.get("attempt")
                        if all(scope) and attempt is not None:
                            caller_issuances.setdefault(scope, set()).add(attempt)
            if (partition, identity) in seen:
                continue
            seen.add((partition, identity))
            request = event.pop("request", None)
            attempt = event.pop("attempt", None)
            add_routing_attempt(attempts, request, attempt, event, partition if workflow is not None else None)
            if opportunity_id is None:
                continue
            routes = opportunities.setdefault(partition, {})
            add_routing_attempt(routes.setdefault(event["tool"], {}), request, attempt, event)
    return list(attempts.values()), opportunities, by_continuation, caller_issuances


def routing_codex_log(paths, session_id, caller_issuances, known_caller_facts):
    """Project caller facts only through a unique runtime issuance of the same scope."""
    facts, seen = {}, set()
    for path in paths:
        for row in routing_log_rows(path, session_id):
            if row.get("schemaVersion") != CODEX_OPPORTUNITY_EVENT_SCHEMA or row.get("tool") != "codex":
                continue
            scope = tuple(routing_text(row.get(key)) for key in AI_OPPORTUNITY_SCOPE_FIELDS)
            if len(caller_issuances.get(scope, ())) != 1 or row.get("request") != scope[-1]:
                continue
            attempt = routing_text(row.get("attempt"))
            prefix = f"{scope[-2]}:codex:"
            if attempt is None or not attempt.startswith(prefix) or not re.fullmatch(r"(?:[1-9]|1[0-6])", attempt[len(prefix):]):
                continue
            event, reason, disposition = (routing_text(row.get(key)) for key in ("event", "reason", "disposition"))
            observed = (event, reason, disposition)
            if observed == ("launched", "caller-launch-observed", None) and row.get("disposition") is None:
                fact_type = "known-start"
            elif event == "result" and reason == disposition and reason in CODEX_OPPORTUNITY_OUTCOMES:
                fact_type = "known-return"
            elif observed in (("outcome-unknown", "caller-result-unconfirmed", "uncertain"),
                              ("outcome-unknown", "caller-launch-unconfirmed", "uncertain")):
                fact_type = "outcome-unknown"
            elif observed in (("not-dispatched", "model-effort-unavailable", "not-dispatched"),
                              ("skip", "model-effort-unavailable", "not-dispatched")):
                fact_type = "decision"
            else:
                continue
            identity = (scope, attempt, observed)
            covered = (scope, attempt, event, disposition if event == "result" else None)
            if identity in seen or covered in known_caller_facts:
                continue
            timestamp = routing_text(row.get("timestamp"))
            if timestamp is None or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,6})?Z", timestamp):
                continue
            seen.add(identity)
            fact = dict(zip(AI_OPPORTUNITY_SCOPE_FIELDS, scope), attempt=attempt, tool="codex",
                        event=event, reason=reason, factType=fact_type, timestamp=timestamp)
            if disposition is not None:
                fact["disposition"] = disposition
            facts.setdefault(routing_scope_partition(scope), []).append(fact)
    return facts


def routing_opportunities(opportunities, joined, codex_facts):
    reports = []
    for partition, routes in opportunities.items():
        workflow, checkout, opportunity_id = partition
        report = {"opportunityId": opportunity_id,
                  "routes": [{"tool": tool, "attempts": list(attempts.values())}
                             for tool, attempts in routes.items()]}
        if workflow is not None:
            report.update(workflow=workflow, checkout=checkout)
        if partition in joined:
            report["callerWork"] = routing_caller_work(joined[partition])
        if partition in codex_facts:
            report["callerEvents"] = codex_facts[partition]
        reports.append(report)
    return reports


def caller_routing_scope(state, request, issued, work, session_id, continuation, kind):
    """Distinguish an absent historical projection from a malformed explicit scope."""
    keys = ("aiOpportunity", "ai_opportunity")
    profiles = (work.get("operatingProfile"), work.get("operating_profile"))
    nested = any(isinstance(profile, dict) and any(key in profile for key in keys) for profile in profiles)
    direct = any(key in work for key in keys)
    if not nested and not direct:
        return False, None
    if nested and direct:
        return True, None
    owner = routing_alias(work, "operatingProfile", "operating_profile") if nested else work
    scope = routing_alias(owner, *keys) if isinstance(owner, dict) else None
    if not isinstance(scope, dict) or len(scope) != 8:
        return True, None
    result_type = routing_text(routing_alias(request, "resultType", "result_type"))
    workflow = AI_OPPORTUNITY_WORKFLOWS.get(result_type)
    issued_type = routing_alias(issued, "resultType", "result_type")
    if (workflow is None or scope.get("workflow") != workflow or nested != (workflow == "goal-phase")
            or (("resultType" in issued or "result_type" in issued) and issued_type != result_type)):
        return True, None
    checkout = routing_text(scope.get("checkout"))
    if (checkout is None or not Path(checkout).is_absolute() or os.path.normpath(checkout) != checkout
            or checkout != state.get("repository")
            or scope.get("session") != session_id or scope.get("continuation") != continuation
            or kind is None or routing_alias(scope, "workKind", "work_kind") != kind
            or routing_text(scope.get("step")) is None
            or (scope.get("candidate") != "" and routing_text(scope.get("candidate")) is None)):
        return True, None
    opportunity = routing_text(routing_alias(scope, "opportunityId", "opportunity_id"))
    return True, (workflow, checkout, kind, continuation, opportunity) if opportunity is not None else None


def caller_routing_observation(state, session_id):
    if state.get("schema") != CALLER_DISPATCH_SCHEMA:
        return None
    request = state.get("request")
    if not isinstance(request, dict) or request.get("kind") != "Request":
        return None
    issued = routing_alias(request, "issuedWorkContext", "issued_work_context")
    if not isinstance(issued, dict) or routing_alias(issued, "runId", "run_id") != session_id:
        return None
    continuation = routing_text(routing_alias(issued, "continuationId", "continuation_id"))
    if continuation is None:
        return None
    work = request.get("work")
    work = work if isinstance(work, dict) else {}
    kind = routing_text(work.get("kind"))
    explicit, scope = caller_routing_scope(state, request, issued, work, session_id, continuation, kind)
    if explicit and scope is None:
        return None
    status = state.get("status")
    observation = {}
    if kind is not None:
        observation["kind"] = kind
    step = routing_text(routing_alias(work, "stepIdentity", "step_identity"))
    if step is not None:
        observation["step"] = step
    candidate = work.get("candidate")
    if isinstance(candidate, dict):
        observation.update(routing_fields(candidate, ("tree",)))
    revision = routing_text(routing_alias(issued, "expectedRevision", "expected_revision"))
    if revision is not None:
        observation["revision"] = revision
    if status in ("INLINE", "READY", "PREPARED", "STARTED", "RETURNED", "UNCERTAIN", "STOPPED",
                  "UNAVAILABLE", "CAPABILITY_UNKNOWN"):
        observation["status"] = status

    decision = state.get("routeSelection")
    selected = ("selected", "candidate-available")
    disposition_by_status = {
        "PREPARED": selected, "STARTED": selected, "RETURNED": selected, "UNCERTAIN": selected, "STOPPED": selected,
        "UNAVAILABLE": ("excluded", "all-candidates-unavailable"),
        "CAPABILITY_UNKNOWN": ("unknown", "capability-unknown"),
    }
    launch_identity = None
    if (isinstance(decision, dict) and kind is not None and isinstance(status, str)
            and decision.get("schema") == "sm-workflow.caller-route-selection.v1"
            and (decision.get("session"), decision.get("continuation"), decision.get("kind"), decision.get("route"))
                == (session_id, continuation, kind, "codex")
            and (decision.get("disposition"), decision.get("reason")) == disposition_by_status.get(status)):
        observation["routeSelection"] = routing_fields(decision, ("route", "disposition", "reason"))
        launch_states = ("STARTED", "RETURNED", "UNCERTAIN") if explicit else ("STARTED", "RETURNED")
        if status in launch_states and isinstance(state.get("launch"), dict) and state["launch"]:
            launch_return = state.get("launchReturn")
            executor = routing_text(state.get("executorIdentity"))
            if isinstance(launch_return, dict) and executor is not None:
                identities = [launch_return[key] for key in ("task_name", "agent_id") if key in launch_return]
                if identities and all(identity == executor for identity in identities):
                    launch_identity = executor
    if explicit:
        if "routeSelection" not in observation:
            return None
        if status in ("STARTED", "RETURNED", "UNCERTAIN"):
            if launch_identity is None or (status == "RETURNED" and not isinstance(state.get("semanticResult"), dict)):
                return None
            observation["factType"] = "known-return" if status == "RETURNED" else "known-start"
            if status == "RETURNED":
                result = state["semanticResult"]
                outcome = result.get("outcome")
                if kind == "DeliveryAcceptance" and outcome == "accept" and result.get("unresolvedQuestions"):
                    outcome = "returned"
                observation["outcome"] = outcome if outcome in CODEX_OPPORTUNITY_OUTCOMES else "returned"
        observation["workflow"], observation["checkout"] = scope[:2]
    return continuation, observation, launch_identity, scope


def retain_routing_caller_work(groups, key, continuation, observation, executor):
    work = groups.setdefault(key, {"continuationId": continuation, "observations": [], "knownLaunches": {}})
    if observation not in work["observations"]:
        work["observations"].append(observation)
    if executor is not None:
        launch = work["knownLaunches"].setdefault(executor, {"executorIdentity": executor, "states": []})
        if observation["status"] not in launch["states"]:
            launch["states"].append(observation["status"])


def routing_caller_work(groups):
    return [dict(work, knownLaunches=list(work["knownLaunches"].values())) for work in groups.values()]


def routing_evidence_main(argv):
    message = ("routing-evidence requires --session-id and at least one --log, "
               "with optional repeated --caller-state and --caller-log")
    require(len(argv) >= 4 and len(argv) % 2 == 0, message)
    session_id, logs, states, caller_logs = None, [], [], []
    for flag, value in zip(argv[::2], argv[1::2]):
        if flag == "--caller-state":
            states.append(explicit_path(value))
        elif flag == "--caller-log":
            caller_logs.append(explicit_path(value))
        elif flag == "--log":
            logs.append(explicit_path(value))
        else:
            require(flag == "--session-id" and session_id is None, message)
            session_id = routing_text(value)
            require(session_id is not None, message)
    require(session_id is not None and logs, message)
    attempts, opportunities, by_continuation, caller_issuances = native_routing_report(logs, session_id)
    caller_work, joined, known_caller_facts = {}, {}, set()
    for path in states:
        with selected_regular_file(path) as (stream, size):
            require(size <= ROUTING_STATE_LIMIT, "caller state exceeds the read bound")
            raw = stream.read(ROUTING_STATE_LIMIT + 1)
        require(len(raw) <= ROUTING_STATE_LIMIT, "caller state exceeds the read bound")
        state = json_object(raw)
        result = caller_routing_observation(state, session_id)
        if result is None:
            continue
        continuation, observation, executor, scope = result
        partition = None
        key = continuation
        if scope is not None:
            if len(caller_issuances.get(scope, ())) != 1:
                continue
            key, partition = scope, routing_scope_partition(scope)
            prior = state.get("attempts")
            if (executor is not None and isinstance(prior, list) and len(prior) < 16
                    and all(isinstance(item, dict) and item.get("status") == "UNAVAILABLE"
                            and item.get("executionStarted") is False for item in prior)):
                attempt = f"{continuation}:codex:{len(prior) + 1}"
                known_caller_facts.add((scope, attempt, "launched", None))
                if observation["status"] == "RETURNED":
                    known_caller_facts.add((scope, attempt, "result", observation["outcome"]))
                elif observation["status"] == "UNCERTAIN":
                    known_caller_facts.add((scope, attempt, "outcome-unknown", None))
        elif observation.get("kind") in PHASE_ROUTING_KINDS and "routeSelection" in observation:
            request = state["request"]
            result_type = routing_alias(request, "resultType", "result_type")
            matching = by_continuation.get(continuation, ())
            if len(matching) == 1 and (result_type == "GoalPhaseWorkResult"
                                       or not any(key in request for key in ("resultType", "result_type"))):
                partition, = matching
        retain_routing_caller_work(caller_work, key, continuation, observation, executor)
        if partition is not None:
            retain_routing_caller_work(joined.setdefault(partition, {}), key, continuation, observation, executor)
    codex_facts = routing_codex_log(caller_logs, session_id, caller_issuances, known_caller_facts)
    display_observation({"recordType": "routing-evidence", "sessionId": session_id,
                         "coverage": "retained-observations", "nativeAttempts": attempts,
                         "opportunities": routing_opportunities(opportunities, joined, codex_facts),
                         "callerWork": routing_caller_work(caller_work)})
    return 0


def project_before_submit(command, options, executable, runtime_root, task_fd, output_fd, output, select_input_root,
                          family, outer_id, request, interval_position="single"):
    """Resolve every semantic transport using the retained owner and complete public reader."""
    work_resource = issued_request_resource(explicit_path(options["request"]))
    if work_resource.startswith("file:"):
        # Legacy full-body Request artifacts already carry the public work; keep
        # their established direct Submit route without retained-work projection.
        return False
    require(work_resource.startswith("sm-workflow-work:"), "projection requires retained issued work")
    result_type = native_field(request, "resultType")
    issued = native_field(request, "issuedWorkContext")
    require(result_type == {"GoalPhase": "GoalPhaseWorkResult", "GoalTask": "GoalTaskWorkResult"}[family]
            and isinstance(issued, dict) and bool(issued)
            and native_field(issued, "resultType") == result_type,
            "semantic Submit requires the actual issued result type and context")
    require(("--result" in command) != ("--resultResource" in command), "exactly one semantic result is required")
    directory = output / "projection"
    task = explicit_path(options["task"])
    with (selected_output_directory(output_fd, output, directory, fresh_leaf=True) as projection_fd,
          generated_input_stage(select_input_root, task, output, "projection", projection_fd) as (material_dir, material_fd)):
        if "--result" in command:
            index = command.index("--result")
            value = json_object(command[index + 1])
            if set(value) == {"outcome", "summary", "resultType", "resultResource"}:
                require(value["resultType"] == result_type and all(nonblank(value[k]) for k in ("outcome", "summary", "resultResource")),
                        "compact result differs from issued type")
                source = value["resultResource"]
            else:
                with new_file(material_fd, "input.json") as stream:
                    stream.write(json.dumps(value, ensure_ascii=False, allow_nan=False).encode("utf-8"))
                source = (material_dir / "input.json").as_uri()
            command[index:index + 2] = ["--resultResource", source]
        else:
            index = command.index("--resultResource")
            source = command[index + 1]
        projection_command = command_prefix(executable, runtime_root) + [
            "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.projectSemanticWorkResult",
            "--input", json.dumps({"workResource": work_resource, "resultResource": source,
                                   "format": "public-result"}, ensure_ascii=False), "--json"]
        context = exchange_context(projection_command, runtime_root, directory, outer_id, request)
        context["intervalPosition"] = interval_position
        _text, projection = native_call(projection_command, runtime_root, projection_fd, context)
        projected_json = projection.get("resultJson", projection.get("result_json"))
        require(isinstance(projected_json, str) and isinstance(json_object(projected_json), dict)
                and native_field(projection, "resultType") == result_type
                and native_field(projection, "workResource") == work_resource
                and native_field(projection, "resultResource") == source
                and native_field(projection, "submitSessionId") == native_field(request, "submitSessionId")
                and projection.get("nextOperation", projection.get("next_operation")) == native_field(request, "submitOperation"),
                "projection does not match the issued work and source")
        with new_file(material_fd, "public-result.json") as stream:
            stream.write(projected_json.encode("utf-8"))
        command[index + 1] = (material_dir / "public-result.json").as_uri()
        if projection.get("status") == "partial":
            pairs = command[2:]
            add_partial_work_reference(pairs, request, projection["status"])
            command[2:] = pairs
        require(route_record(task_fd) == {"family": family, "sessionId": outer_id}, "task routing changed after projection")
    return True



def prepare_completion_evidence(options, executable, runtime_root, task_fd, output_fd, output, select_input_root,
                                outer_id, request, kind, provenance, materials, interval_position):
    """Prepare and reopen the typed host importer for the exact issued result."""
    directory = output / "preparation"
    task = explicit_path(options["task"])
    with selected_output_directory(output_fd, output, directory, fresh_leaf=True) as preparation_fd:
        value = dict(provenance, family="GoalPhase", kind=kind,
                     request=issued_request_resource(explicit_path(options["request"])))
        with generated_input_stage(select_input_root, task, output, "preparation", preparation_fd) as (material_dir, material_fd):
            for field, filename, material in materials:
                if filename is None:
                    value[field] = material
                    continue
                with new_file(material_fd, filename) as stream:
                    stream.write(json.dumps(material, ensure_ascii=False, allow_nan=False).encode("utf-8"))
                value[field] = (material_dir / filename).as_uri()
        prepare_command = command_prefix(executable, runtime_root) + [
            PREPARATION_FQN + "prepareEvidence",
            "--input", json.dumps(value, ensure_ascii=False, allow_nan=False), "--json"]
        prepare_context = exchange_context(prepare_command, runtime_root, directory, outer_id, request)
        prepare_context["intervalPosition"] = interval_position
        _text, prepared = native_call(prepare_command, runtime_root, preparation_fd, prepare_context)
        retained_import = native_field(prepared, "retainedImport")
        importer_path = directory / "response.json"
        if retained_import is not None:
            require(prepared.get("status") == "prepared" and isinstance(retained_import, dict),
                    "preparation requires a confirmed retained importer reference")
            detail = directory / "detail"
            os.mkdir("detail", mode=0o700, dir_fd=preparation_fd)
            with selected_output_directory(preparation_fd, directory, detail) as detail_fd:
                detail_command = command_prefix(executable, runtime_root) + [
                    PREPARATION_FQN + "readPreparedImport",
                    "--input", json.dumps(retained_import, ensure_ascii=False, allow_nan=False), "--json"]
                detail_context = exchange_context(detail_command, runtime_root, detail, outer_id, request)
                detail_context["intervalPosition"] = "middle"
                _detail_text, importer = native_call(detail_command, runtime_root, detail_fd, detail_context)
                require(isinstance(importer.get("datastore"), list) and importer["datastore"],
                        "selected retained importer detail is unavailable")
            importer_path = detail / "response.json"
        else:
            require("status" not in prepared and isinstance(prepared.get("datastore"), list)
                    and (kind == "human" or prepared["datastore"]),
                    "preparation requires confirmed detail or historical complete importer output")
        display_response(prepared, prepare_context, options.get("presentation", "detail"))
        response_progress(prepared, prepare_context)
        require(route_record(task_fd) == {"family": "GoalPhase", "sessionId": outer_id},
                "task routing changed after preparation; retain output and stop")
        return "--textus.import.data.file=" + str(importer_path)


def review_completion_provenance(options, family, request):
    work = request.get("work")
    review = (family == "GoalPhase" and request.get("kind") == "Request"
              and native_field(request, "submitOperation") == "submitGoalPhaseWorkResult"
              and native_field(request, "resultType") == "GoalPhaseWorkResult"
              and isinstance(work, dict) and work.get("kind") in {"ReviewStep", "ReviewPhase"})
    if not review:
        require("review-provenance" not in options, "review-provenance requires issued GoalPhase review work")
        return None
    require("review-provenance" in options, "GoalPhase review completion requires review-provenance")
    _text, provenance = read_object(explicit_path(options["review-provenance"]))
    require(set(provenance) == {"issuer", "occurredAt", "collection"}
            and all(nonblank(value) for value in provenance.values())
            and re.fullmatch(r"entity:[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*\.[A-Za-z][A-Za-z0-9_]*",
                            provenance["collection"]) is not None,
            "review-provenance requires issuer, occurredAt and a dotted entity collection")
    return provenance


def complete(options, executable, runtime_root, task_fd, output_fd, select_input_root):
    """Submit once, then explicitly Advance once only after actual acceptance."""
    command, submit_id, following, outer_id, advance_action, preparation, family = completion_commands(
        options, executable, runtime_root, task_fd)
    _request_text, request = read_issued_request(explicit_path(options["request"]))
    review_provenance = review_completion_provenance(options, family, request)
    if review_provenance is not None:
        require("--executionEvidence" in command[2::2],
                "GoalPhase review completion requires actual executionEvidence")
    # Keep the validated original family across Submit; its actual response must
    # remain visible even if routing is removed or corrupted during the call.
    task_completion = family == "GoalTask"
    os.mkdir("advance", mode=0o700, dir_fd=output_fd)
    advance_fd = os.open("advance", os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=output_fd)
    output = explicit_path(options["output"])
    submit_context = exchange_context(command, runtime_root, output, outer_id, request)
    advance_context = exchange_context(following, runtime_root, output / "advance", outer_id)
    for context in (submit_context, advance_context):
        context["sessionReference"] = str(explicit_path(options["task"]) / SESSION_FILE)
    submit_context["intervalPosition"] = "opening" if preparation is None else "middle"
    advance_context["intervalPosition"] = "closing"
    try:
        if preparation is not None:
            submission, provenance = preparation
            importer = prepare_completion_evidence(
                options, executable, runtime_root, task_fd, output_fd, output, select_input_root,
                outer_id, request, "human", provenance,
                (("result", "answer.json", submission["answer"]),
                 ("reference", "resultReference.json", submission["resultReference"]),
                 ("executionEvidence", "executionEvidence.json", submission["executionEvidence"])), "opening")
            command.insert(2, importer)
        goal_pair = {"GoalPhase": ("submitGoalPhaseWorkResult", "GoalPhaseWorkResult"),
                     "GoalTask": ("submitGoalTaskWorkResult", "GoalTaskWorkResult")}.get(family)
        if request.get("kind") == "Request" and goal_pair == (
                native_field(request, "submitOperation"), native_field(request, "resultType")):
            projected = project_before_submit(command, options, executable, runtime_root, task_fd, output_fd, output,
                                              select_input_root, family, outer_id, request, submit_context["intervalPosition"])
            if projected:
                submit_context["intervalPosition"] = "middle"
        if review_provenance is not None:
            pairs = dict(zip(command[2:-1:2], command[3:-1:2]))
            result = (("result", None, pairs["--resultResource"]) if "--resultResource" in pairs
                      else ("result", "result.json", json_object(pairs["--result"])))
            importer = prepare_completion_evidence(
                options, executable, runtime_root, task_fd, output_fd, output, select_input_root,
                outer_id, request, "review", review_provenance,
                (result, ("reference", "resultReference.json", json_object(pairs["--resultReference"])),
                 ("executionEvidence", "executionEvidence.json", json_object(pairs["--executionEvidence"]))),
                submit_context["intervalPosition"])
            command.insert(2, importer)
            submit_context["intervalPosition"] = "middle"
        _text, response = native_call(command, runtime_root, output_fd, submit_context)
        require(native_field(response, "sessionId") == submit_id and nonblank(response.get("message")),
                "Submit response ID or message mismatches the selected route")
        if task_completion:
            require(response.get("kind") == "Submitted", "Task Submit was not retained as Submitted")
        else:
            require(isinstance(response.get("accepted"), bool) and nonblank(response.get("outcome")),
                    "Submit response lacks boolean accepted or outcome")
        display_response(response, submit_context, options.get("presentation", "detail"))
        response_progress(response, submit_context)
        require(task_completion or (response["accepted"] is True and response["outcome"] == "accepted"),
                "Submit was not acknowledged as accepted")
        require(route_record(task_fd) == {"family": {"advance": "GoalTask" if task_completion else "GoalPhase", "advance-split": "SplitPhase",
                               "advance-repository": "RepositorySync"}[advance_action],
                "sessionId": outer_id}, "task routing changed after accepted Submit; retain output and stop")
        _text, response = native_call(following, runtime_root, advance_fd, advance_context)
        acknowledge(advance_action, response, outer_id, task_fd, advance_fd)
        display_response(response, advance_context, options.get("presentation", "detail"))
        response_progress(response, advance_context)
    finally:
        os.close(advance_fd)



def acknowledge(action, response, session_id, task_fd, output_fd):
    if action in {"claim-phase-design", "report-phase-design"}:
        require(native_field(response, 'sessionId') == session_id, 'Phase design response crosses the selected Session')
        if action == 'claim-phase-design':
            require(native_field(response, 'schemaVersion') == 'sm-workflow.phase-design-claim-ack.v1'
                    and response.get('status') == 'claimed', 'Phase design claim was not acknowledged')
        else:
            require(response.get('kind') == 'Wait', 'Phase design report did not return native control')
        return
    if action == "read-work":
        require(response.get("availability") == "available" and isinstance(response.get("reference"), dict)
                and isinstance(response.get("response"), dict), "native retained work detail is unavailable")
        return
    if action in {"prepare-information", "record-information"}:
        requested = response if action == "prepare-information" else response.get("request")
        require(isinstance(requested, dict) and isinstance(native_field(requested, "issuedWorkContext"), dict),
                "information response must retain issuedWorkContext")
        if action == "record-information":
            require(response.get("outcome") in {"available", "partial", "unavailable"},
                    "information response must retain actual availability")
        filename = "caller-information-request.json" if action == "prepare-information" else "caller-information-result.json"
        with new_file(output_fd, filename) as stream:
            stream.write(json.dumps(response, ensure_ascii=False, allow_nan=False).encode("utf-8"))
        return
    if action in {"prepare-execution", "record-execution"}:
        session = response.get("session")
        selection = native_field(response, "nextSelection")
        evidence = native_field(response, "completionEvidence")
        require(nonblank(session), "execution response requires an opaque session string")
        require(selection is None or nonblank(selection), "execution selection must be an opaque string")
        require(evidence is None or isinstance(evidence, dict), "execution evidence must be structured")
        with new_file(output_fd, "execution-session.json") as stream:
            stream.write(session.encode("utf-8"))
        if selection is not None:
            with new_file(output_fd, "execution-selection.json") as stream:
                stream.write(selection.encode("utf-8"))
        if evidence is not None:
            with new_file(output_fd, "execution-evidence.json") as stream:
                stream.write(json.dumps(evidence, ensure_ascii=False, allow_nan=False).encode("utf-8"))
        return
    if action in {"prepare-goal-input", "prepare-review-input", "prepare-repository-input",
                  "prepare-repository-review-input", "prepare-split-input", "prepare-repository-effect"}:
        require(isinstance(response.get("datastore"), list), "preparation must return a datastore array")
        return
    response_session_id = native_field(response, "sessionId")
    require(nonblank(response_session_id) and nonblank(response.get("message")),
            "native response lacks sessionId or message")
    if action in {"start", "start-split", "start-repository"}:
        require(response.get("outcome") == "started", "Start was not acknowledged as started")
        payload = {"family": {"start": "GoalPhase", "start-split": "SplitPhase",
                              "start-repository": "RepositorySync"}[action],
                   "sessionId": response_session_id}
        with new_file(task_fd, SESSION_FILE) as stream:
            stream.write((json.dumps(payload, ensure_ascii=False) + "\n").encode("utf-8"))
        return
    require(response_session_id == session_id, "native response ID mismatches the selected route")
    if action in {"advance", "advance-split", "advance-repository"}:
        kinds = {"Request", "Human", "Wait", "Terminal"}
        if route_record(task_fd)["family"] == "GoalTask":
            kinds.add("Incomplete")
        require(response.get("kind") in kinds,
                "unsupported Advance kind")
    else:
        require((route_record(task_fd)["family"] == "GoalTask" and action == "submit" and response.get("kind") == "Submitted")
                or (response.get("accepted") is True and response.get("outcome") == "accepted"),
                "Submit was not acknowledged as accepted")


def execute(options):
    executable, runtime_root, task, output = (explicit_path(options[name])
                                   for name in ("executable", "runtime-root", "task", "output"))
    require(task.parent == runtime_root / "target/sm-workflow/tasks", "task must be a direct owned runtime_root task")
    require(output != task and task in output.parents, "output must be beneath the selected task")
    installed_executable(executable)
    with selected_directory(runtime_root), selected_directory(task) as task_fd, ExitStack() as inputs:
        override = options.get("input-root")

        @cache
        def select_input_root():
            return inputs.enter_context(selected_input_root(override, runtime_root))

        if override is not None:
            select_input_root()
        with selected_output_directory(task_fd, task, output) as output_fd:
            if options["action"] == "start-standalone-fix":
                start_standalone_fix(options, executable, runtime_root, task_fd, output_fd)
                return
            if options["action"] == "complete":
                complete(options, executable, runtime_root, task_fd, output_fd, select_input_root)
                return
            command, session_id = action_command(options, executable, runtime_root, task_fd)
            request = read_issued_request(explicit_path(options["request"]))[1] if "request" in options else None
            context = exchange_context(command, runtime_root, output,
                                       route_record(task_fd)["sessionId"] if session_id is not None else None,
                                       request)
            if session_id is not None:
                context["sessionReference"] = str(task / SESSION_FILE)
            if options["action"] == "submit":
                route = route_record(task_fd)
                projected = project_before_submit(command, options, executable, runtime_root, task_fd, output_fd, output,
                                                  select_input_root, route["family"], route["sessionId"], request, "opening")
                if projected:
                    context["intervalPosition"] = "closing"
            text, response = native_call(command, runtime_root, output_fd, context)
            acknowledge(options["action"], response, session_id, task_fd, output_fd)
            response_progress(response, context)
            if options.get("presentation", "detail") == "detail":
                sys.stdout.write(text)
                sys.stdout.flush()
            else:
                display_response(response, context)


def main(argv=None):
    """Return 0 only for the selected actual acknowledgement; errors return 2."""
    arguments = list(sys.argv[1:] if argv is None else argv)
    if arguments and arguments[0] == "ai-activity":
        return ai_activity_main(arguments[1:])
    try:
        if arguments and arguments[0] == "routing-evidence":
            return routing_evidence_main(arguments[1:])
        if arguments and arguments[0] == "phase-completion":
            require(len(arguments) == 5 and arguments[1] == "--response"
                    and arguments[3] == "--session-id" and nonblank(arguments[4]),
                    "phase-completion requires --response and --session-id")
            _, response = read_object(explicit_path(arguments[2]))
            session_id = arguments[4]
            context = {"operation": FQN + "advanceGoalPhase",
                       "outerSessionId": session_id, "targetSessionId": session_id}
            markdown = phase_completion_markdown(response, context)
            require(nonblank(markdown), "response is not a completed GoalPhase for the selected Session")
            print(markdown)
            return 0
        execute(parse_options(arguments))
        return 0
    except CallerError as error:
        diagnostic = str(error)
    except KeyboardInterrupt:
        print("native-goal-command: native process interrupted; business outcome remains unknown; retain output and stop", file=sys.stderr)
        return 130
    except (OSError, ValueError, RecursionError, TypeError):
        diagnostic = "invalid file, JSON or response contract; retain available output and stop"
    safe = "".join(c for c in diagnostic if c.isprintable())[:512]
    print("native-goal-command: " + safe, file=sys.stderr)
    return 2


if __name__ == "__main__":
    exit_code = main()
    if sys.argv[1:2] == ["ai-activity"]:
        # A broken display pipe may otherwise fail again during interpreter
        # shutdown and replace the display-only zero status with exit 120.
        try:
            sys.stdout.flush()
        except Exception:
            sys.stdout = None
    sys.exit(exit_code)
