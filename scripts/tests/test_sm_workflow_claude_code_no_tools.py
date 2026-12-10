import importlib.util
import hashlib
import io
import json
import pathlib
import tempfile
import unittest
from unittest.mock import patch


SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "sm-workflow-claude-code-no-tools.py"
SPEC = importlib.util.spec_from_file_location("claude_bridge", SCRIPT)
bridge = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(bridge)


class ClaudeBridgeTest(unittest.TestCase):
    def invoke(self, raw, executable="/fixed/claude"):
        error = io.StringIO()
        with patch.object(bridge.os.path, "isfile", return_value=True), \
             patch.object(bridge.os, "access", return_value=True), \
             patch.object(bridge.subprocess, "run") as run:
            run.return_value.returncode = 0
            status = bridge.main(["bridge", executable], io.BytesIO(raw), io.BytesIO(), error)
        return status, error.getvalue(), run

    def test_fixed_recipe_keeps_prompt_out_of_arguments(self):
        prompt = "--dangerous-option\nreview this"
        payload = json.dumps({"prompt": prompt, "schema": {"type": "object"}}).encode()
        status, _, run = self.invoke(payload)
        self.assertEqual(status, 0)
        command = run.call_args.args[0]
        self.assertEqual(command[0], "/fixed/claude")
        self.assertNotIn(prompt, command)
        self.assertEqual(run.call_args.kwargs["input"], prompt.encode())
        for flag in ("--tools", "--strict-mcp-config", "--no-session-persistence", "--disable-slash-commands"):
            self.assertIn(flag, command)
        self.assertEqual(command[command.index("--tools") + 1], "")
        self.assertEqual(command[command.index("--disallowed-tools") + 1], "mcp__*")
        self.assertIn("--no-chrome", command)
        self.assertEqual(json.loads(command[command.index("--mcp-config") + 1]), {"mcpServers": {}})
        self.assertEqual(command[command.index("--setting-sources") + 1], "")

    def test_invalid_input_or_untrusted_executable_never_starts(self):
        for raw, path in ((b'{"prompt":"x","prompt":"y","schema":{}}', "/fixed/claude"),
                          (b'{"prompt":"x","schema":{},"extra":1}', "/fixed/claude"),
                          (b'x' * (bridge.INPUT_LIMIT + 1), "/fixed/claude"),
                          (b'{"prompt":"x","schema":{}}', "claude")):
            with self.subTest(raw=raw[:50], path=path):
                status, _, run = self.invoke(raw, path)
                self.assertEqual(status, 2)
                run.assert_not_called()

    def test_assigned_edit_observes_only_staged_bytes_and_fixed_permissions(self):
        def entry(path, text, editable):
            return {"path": path, "text": text, "editable": editable,
                    "sha256": hashlib.sha256(text.encode()).hexdigest()}
        payload = {"prompt": "Repair the candidate", "schema": {"type": "object"},
                   "files": [entry("src/A.scala", "old", True), entry("src/B.scala", "read only", False)]}
        result = {"type": "result", "subtype": "success", "is_error": False,
                  "structured_output": {"outcome": "completed"}}
        output, error = io.BytesIO(), io.StringIO()
        with tempfile.TemporaryDirectory() as outside:
            external = pathlib.Path(outside, "A.scala")
            external.write_text("external")
            def run(command, **kwargs):
                root = pathlib.Path(kwargs["cwd"])
                self.assertNotEqual(root, pathlib.Path(outside))
                self.assertFalse((root / ".git").exists())
                self.assertEqual((root / "src/A.scala").read_text(), "old")
                self.assertEqual(kwargs["input"], b"Repair the candidate")
                self.assertIn("--restricted", command)
                self.assertEqual(command[command.index("--tools") + 1], "Read,Edit,Write")
                settings = json.loads(command[command.index("--settings") + 1])
                self.assertIn("--safe-mode", command)
                self.assertIs(settings["permissions"]["blockReadsOutsideWorkingDirectories"], True)
                self.assertIs(settings["permissions"]["blockWritesOutsideWorkingDirectories"], True)
                (root / "src/A.scala").write_text("new")
                kwargs["stdout"].write(json.dumps(result).encode())
                return type("Result", (), {"returncode": 0})()
            with patch.object(bridge.os.path, "isfile", return_value=True), \
                 patch.object(bridge.os, "access", return_value=True), \
                 patch.object(bridge.subprocess, "run", side_effect=run):
                status = bridge.main(["bridge", "/fixed/claude", "assigned-edit"],
                    io.BytesIO(json.dumps(payload).encode()), output, error)
            self.assertEqual(status, 0, error.getvalue())
            observed = json.loads(output.getvalue())
            self.assertEqual(observed["result"], result["structured_output"])
            self.assertEqual(observed["changes"], [{"path": "src/A.scala", "text": "new",
                "original_sha256": payload["files"][0]["sha256"]}])
            self.assertEqual(external.read_text(), "external")

    def test_assigned_edit_rejects_bad_inventory_and_unadmitted_effects(self):
        digest = hashlib.sha256(b"old").hexdigest()
        base = {"prompt": "repair", "schema": {}, "files": [
            {"path": "src/A", "text": "old", "sha256": digest, "editable": False}]}
        for path in ("../escape", "/absolute", "src/.git/config", "src/.claude/settings.json", "src//A", "src\\A"):
            data = dict(base, files=[dict(base["files"][0], path=path)])
            with self.subTest(path=path), patch.object(bridge.os.path, "isfile", return_value=True), \
                 patch.object(bridge.os, "access", return_value=True), patch.object(bridge.subprocess, "run") as run:
                self.assertEqual(bridge.main(["bridge", "/fixed/claude", "assigned-edit"],
                    io.BytesIO(json.dumps(data).encode()), io.BytesIO(), io.StringIO()), 2)
                run.assert_not_called()
        for files in ([base["files"][0], dict(base["files"][0], path="SRC/a")],
                      [dict(base["files"][0], sha256="0" * 64)]):
            with self.subTest(files=files), patch.object(bridge.os.path, "isfile", return_value=True), \
                 patch.object(bridge.os, "access", return_value=True), patch.object(bridge.subprocess, "run") as run:
                self.assertEqual(bridge.main(["bridge", "/fixed/claude", "assigned-edit"],
                    io.BytesIO(json.dumps(dict(base, files=files)).encode()), io.BytesIO(), io.StringIO()), 2)
                run.assert_not_called()
        for changed in ("readonly", "added", "symlink"):
            def run(command, **kwargs):
                root = pathlib.Path(kwargs["cwd"])
                if changed == "readonly":
                    (root / "src/A").chmod(0o600)
                    (root / "src/A").write_text("changed")
                elif changed == "added":
                    (root / "src/other").write_text("added")
                else:
                    (root / "src/link").symlink_to("A")
                kwargs["stdout"].write(b'{"type":"result","subtype":"success","is_error":false,"structured_output":{}}')
                return type("Result", (), {"returncode": 0})()
            with self.subTest(effect=changed), patch.object(bridge.os.path, "isfile", return_value=True), \
                 patch.object(bridge.os, "access", return_value=True), patch.object(bridge.subprocess, "run", side_effect=run):
                output = io.BytesIO()
                self.assertEqual(bridge.main(["bridge", "/fixed/claude", "assigned-edit"],
                    io.BytesIO(json.dumps(base).encode()), output, io.StringIO()), 2)
                self.assertEqual(output.getvalue(), b"")

    def test_assigned_edit_refusal_does_not_publish_staged_edits(self):
        payload = {"prompt": "repair", "schema": {}, "files": [
            {"path": "A", "text": "old", "sha256": hashlib.sha256(b"old").hexdigest(), "editable": True}]}
        def run(command, **kwargs):
            pathlib.Path(kwargs["cwd"], "A").write_text("changed")
            kwargs["stdout"].write(b'{"type":"result","subtype":"error_max_turns","is_error":true}')
            return type("Result", (), {"returncode": 0})()
        output = io.BytesIO()
        with patch.object(bridge.os.path, "isfile", return_value=True), \
             patch.object(bridge.os, "access", return_value=True), patch.object(bridge.subprocess, "run", side_effect=run):
            self.assertEqual(bridge.main(["bridge", "/fixed/claude", "assigned-edit"],
                io.BytesIO(json.dumps(payload).encode()), output, io.StringIO()), 0)
        self.assertNotIn(b"changes", output.getvalue())


if __name__ == "__main__":
    unittest.main()
