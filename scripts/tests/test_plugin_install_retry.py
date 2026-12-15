import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "connected-plugin-compatibility-tests.sh"
TIMEOUT = "com.android.ddmlib.ShellCommandUnresponsiveException\nFailed to install-write all apks"


class PluginInstallRetryTest(unittest.TestCase):
    def exercise(self, message, second_exit, expected_calls, expected_exit):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "scripts").mkdir()
            shutil.copy(SCRIPT, root / "scripts")
            for name, body in {
                "sleep": "exit 0",
                "adb": """case "$*" in
                    *get-state) echo device ;;
                    *sys.boot_completed) echo 1 ;;
                    *'pm path android') echo package:android ;;
                esac""",
                "gradlew": """echo "$*" >> calls
                if [ -f attempted ]; then exit "$SECOND"; fi
                touch attempted
                echo "$MESSAGE"
                exit 17""",
            }.items():
                path = root / name
                path.write_text("#!/bin/sh\n" + body + "\n")
                path.chmod(0o755)
            result = subprocess.run(
                ["bash", "scripts/" + SCRIPT.name], cwd=root, capture_output=True, text=True,
                env=dict(os.environ, PATH=tmp + ":" + os.environ["PATH"], MESSAGE=message, SECOND=str(second_exit)),
                timeout=12,
            )
            self.assertEqual(expected_exit, result.returncode, result.stdout + result.stderr)
            calls = (root / "calls").read_text().splitlines()
            self.assertEqual(expected_calls, len(calls))
            self.assertEqual(1, len(set(calls)))
            self.assertIn("requireNativePluginFixture=true", calls[0])

    def test_retries_transport_timeout_once(self):
        self.exercise(TIMEOUT, 0, 2, 0)
        self.exercise(TIMEOUT, 23, 2, 23)

    def test_zero_tests_after_install_write_timeout_is_not_a_test_start(self):
        summary = "\nStarting 0 tests on emulator-5554 - 7.0\nFinished 0 tests on emulator-5554 - 7.0"
        self.exercise(TIMEOUT + summary, 0, 2, 0)
        self.exercise(TIMEOUT + summary, 19, 2, 19)
        self.exercise(summary, 0, 1, 17)
        self.exercise("Failed to install-write all apks" + summary, 0, 1, 17)
        for marker in [
            "Starting 1 test", "Finished 2 tests", "1 test completed", "INSTRUMENTATION_FAILED",
            "Process crashed", "TestRunner: started: compatibility", "AssertionError", "Test failed",
        ]:
            with self.subTest(marker=marker):
                self.exercise(TIMEOUT + summary + "\n" + marker, 0, 1, 17)

    def test_never_retries_tests_or_other_install_errors(self):
        for result in ["AssertionError", "INSTALL_FAILED_INVALID_APK", "Starting 2 tests"]:
            self.exercise(TIMEOUT + "\n" + result, 0, 1, 17)
        self.exercise("Failed to install-write all apks", 0, 1, 17)
