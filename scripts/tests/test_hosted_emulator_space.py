import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "hosted-emulator-space.sh"


class HostedEmulatorSpaceTest(unittest.TestCase):
    def run_step(self, mode, runner="github-hosted", available=12 * 1024 * 1024):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name, body in {
                "sudo": 'echo "$*" >> cleanup',
                "df": 'echo "Filesystem Blocks Used Available"; echo "disk 0 0 $AVAILABLE"',
            }.items():
                command = root / name
                command.write_text("#!/bin/sh\n" + body + "\n")
                command.chmod(0o755)
            result = subprocess.run(
                ["bash", SCRIPT, mode], cwd=root, capture_output=True, text=True,
                env=dict(os.environ, PATH=tmp + ":" + os.environ["PATH"], HOME=tmp,
                         RUNNER_ENVIRONMENT=runner, RUNNER_OS="Linux", AVAILABLE=str(available)),
                timeout=10,
            )
            return result, (root / "cleanup").exists()

    def test_cleanup_is_exclusive_to_hosted_runners(self):
        for runner in ("", "self-hosted"):
            result, cleaned = self.run_step("prepare", runner)
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(cleaned)
        result, cleaned = self.run_step("prepare")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(cleaned)

    def test_preflight_requires_space_without_deleting_anything(self):
        for available in (4631 * 1024, 12 * 1024 * 1024 - 1, "unknown"):
            result, cleaned = self.run_step("check", available=available)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("::error::", result.stdout)
            self.assertFalse(cleaned)
        result, cleaned = self.run_step("check")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(cleaned)
