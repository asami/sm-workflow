"""Exercise the fixed Scala tool companion contract with an isolated fixture."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


BRIDGE = Path(__file__).resolve().parents[1] / "sm-workflow-scala-tool-bridge.py"


class ScalaToolBridgeSpec(unittest.TestCase):
    def test_formatter_reports_observed_engine_and_rejects_an_incompatible_engine(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            java = root / "java"
            classpath = root / "classpath"
            classpath.write_text(str(root / "fixture.jar"))
            java.write_text(f"#!{sys.executable}\n"
                            "from pathlib import Path\nimport sys\n"
                            "if '--version' in sys.argv: print('scalafmt 3.8.6')\n"
                            "else: print(Path(sys.argv[-1]).read_text(), end='')\n")
            java.chmod(0o700)
            request = {"schemaVersion": "sm-workflow.scalafmt-preview-input.v1", "path": "src/A.scala",
                       "source": "object A {}\n", "configFiles": {".scalafmt.conf": '{"version":"3.8.6"}'}}
            command = [sys.executable, str(BRIDGE), "--java", str(java), "--classpath-file", str(classpath)]
            result = subprocess.run(command, input=json.dumps(request), cwd=root, capture_output=True,
                                    text=True, check=True, timeout=10)
            self.assertEqual(json.loads(result.stdout)["engineVersion"], "3.8.6")
            java.write_text(java.read_text().replace("scalafmt 3.8.6", "scalafmt 3.7.0"))
            rejected = subprocess.run(command, input=json.dumps(request), cwd=root, capture_output=True,
                                      text=True, timeout=10)
            self.assertNotEqual(rejected.returncode, 0)
            self.assertIn("engine version", rejected.stderr)

    def test_admitted_scalafix_executable_receives_only_the_fixed_preview_arguments(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            executable = root / "scalafix"
            witness = root / "invocation.json"
            executable.write_text(f"#!{sys.executable}\n"
                                  "from pathlib import Path\nimport json, sys\n"
                                  f"Path({str(witness)!r}).write_text(json.dumps(sys.argv[1:]))\n"
                                  "print(Path(sys.argv[-1]).read_text().replace('def run {', 'def run: Unit = {'))\n")
            executable.chmod(0o700)
            request = {"schemaVersion": "sm-workflow.scalafix-preview-input.v1", "path": "src/A.scala",
                       "source": "object A { def run { println(1) } }\n", "configFiles": {},
                       "rule": "ProcedureSyntax", "scalaVersion": "3.3.8"}
            command = [sys.executable, str(BRIDGE), "--tool", "scalafix", "--scalafix-executable", str(executable)]
            result = subprocess.run(command, input=json.dumps(request), cwd=root, capture_output=True,
                                    text=True, check=True, timeout=10)
            self.assertEqual(json.loads(witness.read_text()),
                             ["--stdout", "--scala-version", "2.12.18", "--config", ".scalafix.conf", "--files", "src/A.scala"])
            self.assertEqual(json.loads(result.stdout)["source"], "object A { def run: Unit = { println(1) } }\n")
            witness.unlink()
            rejected = subprocess.run([*command, "--java", str(executable)], input=json.dumps(request), cwd=root,
                                      capture_output=True, text=True, timeout=10)
            self.assertNotEqual(rejected.returncode, 0)
            self.assertFalse(witness.exists())
