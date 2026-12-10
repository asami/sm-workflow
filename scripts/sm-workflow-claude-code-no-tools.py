#!/usr/bin/env python3
"""Fixed host-registered Claude Code recipe; all work input arrives on stdin."""
import json
import hashlib
import os
import pathlib
import stat
import subprocess
import sys
import tempfile
import unicodedata

INPUT_LIMIT = 524288
OUTPUT_LIMIT = 1048576
FILE_LIMIT = 262144
FILE_COUNT_LIMIT = 128


def _unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate JSON key")
        result[key] = value
    return result


def _assigned_files(value):
    if not isinstance(value, list) or not value or len(value) > FILE_COUNT_LIMIT:
        raise ValueError("invalid file inventory")
    files = {}
    aliases = set()
    for item in value:
        if not isinstance(item, dict) or set(item) != {"path", "sha256", "text", "editable"}:
            raise ValueError("invalid file declaration")
        path, digest, text, editable = (item[k] for k in ("path", "sha256", "text", "editable"))
        if not isinstance(path, str) or not path or len(path.encode("utf-8")) > 4096 or "\\" in path or "\x00" in path:
            raise ValueError("invalid path")
        parts = path.split("/")
        if any(not part or part in (".", "..") or part.casefold() in (".git", ".claude") for part in parts):
            raise ValueError("path crosses the staged workspace")
        if any(unicodedata.normalize("NFKC", part) != part or any(ord(ch) < 32 for ch in part) for part in parts):
            raise ValueError("ambiguous path")
        alias = path.casefold()
        if alias in aliases or not isinstance(editable, bool):
            raise ValueError("duplicate path or invalid access")
        aliases.add(alias)
        if text is None:
            if digest is not None or not editable:
                raise ValueError("invalid new-file declaration")
        elif (not isinstance(text, str) or not isinstance(digest, str) or len(text.encode("utf-8")) > FILE_LIMIT
              or hashlib.sha256(text.encode("utf-8")).hexdigest() != digest):
            raise ValueError("invalid source bytes or digest")
        files[path] = item
    for path in files:
        parts = path.split("/")
        if any("/".join(parts[:i]).casefold() in aliases for i in range(1, len(parts))):
            raise ValueError("file and directory conflict")
    return files


def _assigned_edit(executable, value, stdout, stderr):
    files = _assigned_files(value["files"])
    with tempfile.TemporaryDirectory(prefix="sm-workflow-claude-assigned-") as root:
        os.chmod(root, 0o700)
        for path, item in files.items():
            if item["text"] is not None:
                destination = pathlib.Path(root, *path.split("/"))
                destination.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                with destination.open("xb") as stream:
                    stream.write(item["text"].encode("utf-8"))
                destination.chmod(0o600 if item["editable"] else 0o400)
        # The host recipe fixes the executable and the capability set. The
        # workspace contains no project settings or credentials.
        settings = {"permissions": {"allow": ["Read(./**)", "Edit(./**)", "Write(./**)"],
            "blockReadsOutsideWorkingDirectories": True, "blockWritesOutsideWorkingDirectories": True,
            "deny": ["Bash", "Agent", "Task", "mcp__*"]}}
        schema = json.dumps(value["schema"], ensure_ascii=False, separators=(",", ":"))
        command = [executable, "--print", "--output-format", "json", "--json-schema", schema,
                   "--safe-mode", "--restricted", "--tools", "Read,Edit,Write", "--disallowed-tools", "Bash,Agent,Task,mcp__*",
                   "--settings", json.dumps(settings, separators=(",", ":")), "--no-chrome", "--strict-mcp-config",
                   "--mcp-config", '{"mcpServers":{}}', "--setting-sources", "", "--disable-slash-commands",
                   "--no-session-persistence"]
        with tempfile.TemporaryFile() as capture:
            result = subprocess.run(command, input=value["prompt"].encode("utf-8"), cwd=root,
                                    stdout=capture, stderr=stderr, check=False)
            capture.seek(0)
            raw = capture.read(OUTPUT_LIMIT + 1)
        if len(raw) > OUTPUT_LIMIT:
            raise ValueError("response exceeds limit")
        if result.returncode != 0:
            stdout.write(raw)
            return result.returncode if result.returncode >= 0 else 128 - result.returncode
        response = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique,
                              parse_constant=lambda _: (_ for _ in ()).throw(ValueError("invalid constant")))
        if (not isinstance(response, dict) or response.get("type") != "result" or response.get("subtype") != "success"
                or response.get("is_error") is not False or not isinstance(response.get("structured_output"), dict)):
            stdout.write(raw)
            return 0
        observed = {}
        allowed_dirs = {"/".join(path.split("/")[:i]) for path in files
                        for i in range(1, len(path.split("/")))}
        def walk_error(error):
            raise error
        for directory, dirs, names in os.walk(root, followlinks=False, onerror=walk_error):
            for name in dirs + names:
                full = pathlib.Path(directory, name)
                if full.is_symlink():
                    raise ValueError("symlink in staged workspace")
            for name in dirs:
                if pathlib.Path(directory, name).relative_to(root).as_posix() not in allowed_dirs:
                    raise ValueError("unexpected staged directory")
            for name in names:
                full = pathlib.Path(directory, name)
                path = full.relative_to(root).as_posix()
                info = full.lstat()
                if path not in files or not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
                    raise ValueError("unexpected staged file")
                data = full.read_bytes()
                if len(data) > FILE_LIMIT:
                    raise ValueError("staged file exceeds limit")
                observed[path] = data.decode("utf-8")
        changes = []
        for path, item in files.items():
            now = observed.get(path)
            if now != item["text"]:
                if not item["editable"]:
                    raise ValueError("readonly file changed")
                changes.append({"path": path, "original_sha256": item["sha256"], "text": now})
        output = {"type": "assigned-edit-result", "schema_version": "sm-workflow.claude-assigned-edit.v1",
                  "result": response["structured_output"], "changes": changes}
        encoded = json.dumps(output, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        if len(encoded) > OUTPUT_LIMIT:
            raise ValueError("result exceeds limit")
        stdout.write(encoded)
        return 0


def main(argv, stdin, stdout, stderr):
    if (len(argv) not in (2, 3) or (len(argv) == 3 and argv[2] != "assigned-edit") or
            not os.path.isabs(argv[1]) or not os.path.isfile(argv[1]) or not os.access(argv[1], os.X_OK)):
        stderr.write("Claude Code executable must be a registered absolute executable path\n")
        return 2
    try:
        raw = stdin.read(INPUT_LIMIT + 1)
        if len(raw) > INPUT_LIMIT:
            raise ValueError("input exceeds limit")
        value = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique,
                           parse_constant=lambda _: (_ for _ in ()).throw(ValueError("invalid constant")))
        assigned = len(argv) == 3
        if (not isinstance(value, dict) or set(value) != ({"prompt", "schema", "files"} if assigned else {"prompt", "schema"})
                or not isinstance(value["prompt"], str) or not value["prompt"]
                or not isinstance(value["schema"], dict)):
            raise ValueError("expected prompt and object schema")
        schema = json.dumps(value["schema"], ensure_ascii=False, separators=(",", ":"))
        if assigned:
            return _assigned_edit(argv[1], value, stdout, stderr)
    except (UnicodeError, ValueError, json.JSONDecodeError, OSError):
        stderr.write("Invalid bounded Claude Code input\n")
        return 2
    command = [argv[1], "--print", "--output-format", "json", "--json-schema", schema,
               "--tools", "", "--disallowed-tools", "mcp__*", "--no-chrome",
               "--strict-mcp-config", "--mcp-config", '{"mcpServers":{}}',
               "--setting-sources", "", "--disable-slash-commands", "--no-session-persistence"]
    try:
        result = subprocess.run(command, input=value["prompt"].encode("utf-8"),
                                stdout=stdout, stderr=stderr, check=False)
        return result.returncode if result.returncode >= 0 else 128 - result.returncode
    except OSError:
        stderr.write("Claude Code executable could not be started\n")
        return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv, sys.stdin.buffer, sys.stdout.buffer, sys.stderr))
