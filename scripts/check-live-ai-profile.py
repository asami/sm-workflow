#!/usr/bin/env python3
"""Opt-in check of an ordinary GoalPhase review's provider route.

Run the positive structured diagnostic separately, then run the small checked
candidate through the installed workflow and pass its inline CallTree to this
check. This script does not perform provider calls or participate in SBT test
discovery.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path


EXPECTED_ROUTE = {
    "mini-local": "local-ollama",
    "mini-openai-api": "openai-daily",
    "mini-claude-cli": "claude-code",
    "mini-full": "local-ollama",
}

_OWNER = "org.simplemodeling.textus.SmWorkflow"
_CLAUDE_CAPABILITY = "sm-workflow-claude-code-no-tools-v1"
_FIXTURES = Path(__file__).resolve().parents[1] / "examples" / "ai-profiles"


def claude_process_plan(executable, base):
    if not executable.is_absolute() or not executable.is_file() or not os.access(executable, os.X_OK):
        raise ValueError("Supply the absolute installed Claude Code executable")
    bridge = Path(__file__).resolve().with_name("sm-workflow-claude-code-no-tools.py")
    environment = {key: os.environ[key] for key in (
        "HOME", "USER", "LOGNAME", "SHELL", "TERM", "TMPDIR", "LANG",
    ) if key in os.environ}
    environment["PATH"] = "/usr/bin:/bin"
    program = {
        "identity": "live-profile-claude-review",
        "capability": _CLAUDE_CAPABILITY,
        "executable": str(bridge),
        "fixedArguments": [str(executable)],
        "argumentTemplates": [[]],
        "limits": {
            "launchTimeoutMillis": 10000, "executionTimeoutMillis": 180000,
            "terminationGraceMillis": 1000, "stdinBytes": 524288,
            "stdoutBytes": 1048576, "stderrBytes": 65536,
            "argumentCount": 1, "argumentBytes": len(str(executable).encode("utf-8")),
            "artifactCount": 1,
            "artifactBytes": 1, "workAreaBytes": 4194304,
        },
        "environment": environment,
        "allowedArtifacts": [],
        "allowedInputFiles": {},
        "allowsWorkingDirectory": False,
    }
    if any(item.get("capability") == _CLAUDE_CAPABILITY for item in base["programs"]):
        raise ValueError("The fixture already declares a Claude process; inspect it before running")
    owners = [grant for grant in base["grants"] if grant["componentId"] == _OWNER]
    if len(owners) != 1:
        raise ValueError("The fixture needs exactly one SmWorkflow process grant")
    base["programs"].append(program)
    owners[0]["capabilities"].append(_CLAUDE_CAPABILITY)
    return base


def configuration(profile, origin_context, host, claude_executable):
    profiles = json.loads((_FIXTURES / "live-review-profiles.json").read_text(encoding="utf-8"))
    settings = profiles[profile]
    if not origin_context or origin_context != origin_context.strip():
        raise ValueError("Supply the active test caller's actual context identity")
    settings["sm-workflow.goal-phase.dispatch-policy"] = "standard-2026-11-01"
    settings["sm-workflow.goal-phase.origin-context"] = origin_context
    policy_key = "textus.ai.bounded-task.provider-routing"
    if policy_key in settings:
        settings[policy_key] = json.dumps(settings[policy_key], separators=(",", ":"))
    if profile == "mini-claude-cli":
        if not host or not claude_executable:
            raise ValueError("Claude profile requires the fixture host config and installed executable")
        raw = json.loads(host.read_text(encoding="utf-8"))
        key = "textus.subsystem.process-execution.plan"
        plan = claude_process_plan(claude_executable, json.loads(raw[key]))
        settings[key] = json.dumps(plan, separators=(",", ":"))
    return settings


def check_diagnostic(document):
    response = document.get("data", document)
    if (response["target"], response["workKind"], response["disposition"]) != (
        "local", "independent-review", "api-completed"
    ):
        raise ValueError("The pinned local review diagnostic did not complete")
    attempts = [(attempt["route"], attempt["disposition"]) for attempt in response["attempts"]]
    if attempts != [("local-ollama", "completed")]:
        raise ValueError(f"Expected one completed Ollama diagnostic, observed {attempts}")
    verdict = response["output"]
    if verdict["outcome"] != "accept" or verdict["findings"] != []:
        raise ValueError("The known-good Minutes.scala candidate did not receive accept")
    report = verdict["acceptance"]
    observed = [(item["identity"], item["status"]) for item in report["conditions"]]
    if observed != [("hours-to-minutes", "satisfied")]:
        raise ValueError(f"The diagnostic did not satisfy hours-to-minutes: {observed}")
    return {"diagnosticRequestId": response["requestId"], "route": "local-ollama",
            "verdict": "accept", "condition": "hours-to-minutes"}


def matched_diagnostic_request(request):
    messages = request["messages"]
    schema = request["format"]
    if (len(messages) != 1 or messages[0]["role"] != "user"
            or not isinstance(messages[0]["content"], str) or not messages[0]["content"]
            or not isinstance(schema, dict) or schema.get("type") != "object"):
        raise ValueError("Expected one Ollama user prompt and an object output schema")
    return {"target": "local", "workKind": "independent-review",
            "prompt": messages[0]["content"], "schema": schema}


def compare_ollama_requests(ordinary, diagnostic):
    if matched_diagnostic_request(ordinary) != matched_diagnostic_request(diagnostic):
        raise ValueError("Ollama prompt or output schema differs")
    if ordinary != diagnostic:
        raise ValueError("Ollama model or generation options differ")
    return {"model": ordinary["model"], "promptSha256": digest(ordinary["messages"][0]["content"]),
            "requestMatched": True}


def digest(value):
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def calltree_routes(documents):
    for document in documents:
        tree = document.get("debug", {}).get("calltree", {})
        nodes = list(reversed(tree.get("nodes", [])))
        while nodes:
            node = nodes.pop()
            if node.get("label") == "sm-workflow:ai-opportunity":
                prefix = "ai.route."
                if node.get(prefix + "schema") == "sm-workflow.ai-opportunity-event.v1":
                    yield {name[len(prefix):]: value for name, value in node.items() if name.startswith(prefix)}
            nodes.extend(reversed(node.get("flow", [])))
            nodes.extend(reversed(node.get("observations", [])))


def check_profile(documents, profile, session, candidate, continuation):
    expected_route = EXPECTED_ROUTE[profile]
    run_digest = digest(session)
    work_digest = digest(continuation)
    review = [event for event in calltree_routes(documents) if (
        event.get("workflow") == "goal-phase"
        and event.get("run.sha256") == run_digest
        and event.get("candidate") == candidate
        and event.get("work.sha256") == work_digest
        and event.get("workKind") == "ReviewStep"
    )]
    if not review:
        raise ValueError("CallTree contains no route events for the selected review")

    provider_routes = set(EXPECTED_ROUTE.values()) | {
        "openai", "openai-complimentary-monthly", "openai-prepaid-credit", "codex",
    }
    launches = [event for event in review if (
        event.get("tool") in provider_routes and event.get("event") in ("launched", "launch-unconfirmed")
    )]
    if not launches:
        reasons = sorted({event["reason"] for event in review if (
            event.get("event") in ("not-dispatched", "skip", "not-started") and event.get("reason")
        )})
        raise ValueError(f"No provider launch for {expected_route}: {', '.join(reasons) or 'no launch receipt'}")
    if len(launches) != 1 or launches[0]["tool"] != expected_route:
        observed = [(event["tool"], event["event"]) for event in launches]
        raise ValueError(f"Expected one {expected_route} launch, observed {observed}")

    launch = launches[0]
    if launch["event"] != "launched":
        raise ValueError(f"{expected_route} launch was unconfirmed: {launch.get('reason')}")
    attempt = launch.get("attempt.sha256")
    if not attempt:
        raise ValueError("Provider launch has no native attempt identity")
    route_events = [event for event in review if (
        event.get("tool") == expected_route and event.get("attempt.sha256") == attempt
    )]
    terminal = [event for event in route_events if event.get("event") == "route-result"]
    if len(terminal) != 1 or not terminal[0].get("evidence.sha256"):
        raise ValueError("Expected one attributable provider result")

    result = terminal[0]
    if expected_route == "claude-code":
        accepted = [event for event in route_events if (
            event.get("event") == "result-admitted" and event.get("reason") == "accept"
            and event.get("evidence.sha256") == result["evidence.sha256"]
        )]
    else:
        if result.get("disposition") != "completed":
            raise ValueError(f"Provider review did not complete: {result.get('reason')}")
        completion = [event for event in review if (
            event.get("tool") == "included-ai" and event.get("event") == "result"
            and event.get("disposition") == "completed"
            and event.get("evidence.sha256") == result["evidence.sha256"]
            and event.get("attempt.sha256")
        )]
        if len(completion) != 1:
            raise ValueError("The provider result is missing its completed native review attempt")
        accepted = [event for event in review if (
            event.get("tool") == "included-ai" and event.get("event") == "result-admitted"
            and event.get("attempt.sha256") == completion[0]["attempt.sha256"]
            and event.get("reason") == "accept" and event.get("evidence.sha256")
        )]
    if len(accepted) != 1:
        raise ValueError("The selected independent review was not admitted as accept")

    return {
        "profile": profile,
        "session": session,
        "candidate": candidate,
        "continuation": continuation,
        "route": expected_route,
        "attemptSha256": attempt,
        "providerResultSha256": result["evidence.sha256"],
        "admissionSha256": accepted[0]["evidence.sha256"],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    config = commands.add_parser("configuration", help="Print the fixture host's configuration overlay")
    config.add_argument("profile", choices=EXPECTED_ROUTE)
    config.add_argument("--origin-context", required=True, help="The active test caller's actual context identity")
    config.add_argument("--host-config", type=Path)
    config.add_argument("--claude-executable", type=Path)
    request = commands.add_parser("diagnostic-request", help="Print the pinned local diagnostic input")
    request.add_argument("--ollama-request", type=Path,
                         help="Replay the prompt and schema captured from ordinary ReviewStep")
    diagnostic = commands.add_parser("check-diagnostic", help="Verify the known-good diagnostic result")
    diagnostic.add_argument("response", type=Path)
    match = commands.add_parser("compare-ollama-requests", help="Compare ordinary and diagnostic Ollama requests")
    match.add_argument("ordinary", type=Path)
    match.add_argument("diagnostic", type=Path)
    check = commands.add_parser("check", help="Verify one actual provider launch and result")
    check.add_argument("profile", choices=EXPECTED_ROUTE)
    check.add_argument("--calltree", type=Path, action="append", required=True,
                       help="JSON response from an ordinary Advance with --debug.calltree (repeatable)")
    check.add_argument("--session", required=True)
    check.add_argument("--candidate", required=True)
    check.add_argument("--continuation", required=True)
    check.add_argument("--diagnostic-response", type=Path,
                       help="Successful pinned local response from the Minutes.scala diagnostic (mini-local)")
    args = parser.parse_args()
    try:
        if args.command == "configuration":
            observation = configuration(args.profile, args.origin_context, args.host_config, args.claude_executable)
        elif args.command == "diagnostic-request":
            if args.ollama_request is None:
                observation = json.loads((_FIXTURES / "live-review-diagnostic.json").read_text(encoding="utf-8"))
            else:
                observation = matched_diagnostic_request(json.loads(args.ollama_request.read_text(encoding="utf-8")))
        elif args.command == "check-diagnostic":
            observation = check_diagnostic(json.loads(args.response.read_text(encoding="utf-8")))
        elif args.command == "compare-ollama-requests":
            observation = compare_ollama_requests(json.loads(args.ordinary.read_text(encoding="utf-8")),
                                                  json.loads(args.diagnostic.read_text(encoding="utf-8")))
        else:
            if (args.profile == "mini-local") != (args.diagnostic_response is not None):
                raise ValueError("--diagnostic-response is required for mini-local and only applies to mini-local")
            diagnostic_id = None
            if args.diagnostic_response is not None:
                diagnostic_id = check_diagnostic(json.loads(
                    args.diagnostic_response.read_text(encoding="utf-8")
                ))["diagnosticRequestId"]
            observation = check_profile(
                (json.loads(path.read_text(encoding="utf-8")) for path in args.calltree),
                args.profile, args.session, args.candidate, args.continuation,
            )
            if diagnostic_id is not None:
                observation["diagnosticRequestId"] = diagnostic_id
    except (KeyError, OSError, TypeError, ValueError) as error:
        parser.exit(1, f"{getattr(args, 'profile', args.command)}: {error}\n")
    print(json.dumps(observation, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
