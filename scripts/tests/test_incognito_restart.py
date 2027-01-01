"""Run the restart check with socket-backed stderr, as used by hosted emulators."""

import os
from pathlib import Path
import socket
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "check-incognito-restart.sh"
ADB = r"""#!/bin/bash
case "$*" in
    "shell getprop ro.kernel.qemu") echo 1 ;;
    "shell pm path "*) exit 1 ;;
    "install -t "*|"uninstall "*|"shell am force-stop "*) ;;
    "shell am instrument "*)
        case "$*" in
            *"incognitoRestart seed "*) phase=seed ;;
            *"incognitoRestart private "*) phase=private ;;
            *"incognitoRestart verify "*) phase=verify ;;
            *) exit 2 ;;
        esac
        echo "$phase" >> "$PHASE_LOG"
        printf 'running %s\r\n' "$phase"
        if [[ "$phase" == private ]]; then
            printf '%s\r\n' "$RESULT"
            exit "$STATUS"
        fi
        printf 'OK (1 test)\r\n'
        ;;
    *) exit 2 ;;
esac
"""


class IncognitoRestartTest(unittest.TestCase):
    def run_check(self, result="OK (1 test)", status=0):
        with tempfile.TemporaryDirectory() as directory:
            adb = Path(directory) / "adb"
            adb.write_text(ADB)
            adb.chmod(0o755)
            phases = Path(directory) / "phases"
            env = dict(os.environ, PATH=directory + os.pathsep + os.environ["PATH"],
                       PHASE_LOG=str(phases), RESULT=result, STATUS=str(status))
            # Reopening /dev/stderr fails on Linux when the descriptor is a socket.
            reader, writer = socket.socketpair()
            with reader, writer:
                process = subprocess.run(["bash", SCRIPT], env=env, stdout=subprocess.PIPE,
                                         stderr=writer, timeout=10)
                writer.close()
                with reader.makefile() as output:
                    return process.returncode, phases.read_text().splitlines(), output.read()

    def test_all_phases_accept_crlf_and_keep_the_instrumentation_output(self):
        code, phases, log = self.run_check()
        self.assertEqual(code, 0, log)
        self.assertEqual(phases, ["seed", "private", "verify"])
        self.assertEqual(log.count("OK (1 test)"), 3)
        self.assertIn("running private", log)

    def test_nonmatching_result_fails_and_stops_before_verify(self):
        code, phases, log = self.run_check("not OK (1 test)")
        self.assertNotEqual(code, 0)
        self.assertEqual(phases, ["seed", "private"])
        self.assertIn("not OK (1 test)", log)

    def test_adb_error_is_fatal_even_with_a_success_marker(self):
        code, phases, log = self.run_check(status=42)
        self.assertEqual(code, 42, log)
        self.assertEqual(phases, ["seed", "private"])
