"""Guard the signing and publication workflows against mutable action references."""

from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ("release.yml", "nightly.yml")


class ReleaseActionPinsTest(unittest.TestCase):
    def test_release_actions_use_full_commit_pins(self):
        for name in WORKFLOWS:
            with self.subTest(workflow=name):
                text = (ROOT / ".github" / "workflows" / name).read_text(encoding="utf-8")
                refs = re.findall(r"^\s*(?:-\s*)?uses:\s*([^\s#]+)", text, re.MULTILINE)
                self.assertTrue(refs, "Expected action references")
                for ref in refs:
                    self.assertRegex(ref, r"^[^@]+@[0-9a-f]{40}$")

    def test_release_checkout_does_not_persist_credentials(self):
        for name in WORKFLOWS:
            with self.subTest(workflow=name):
                text = (ROOT / ".github" / "workflows" / name).read_text(encoding="utf-8")
                checkout = re.search(
                    r"uses:\s*actions/checkout@[0-9a-f]{40}[^\n]*\n"
                    r"(?P<options>(?:[ \t]+(?:with:|[\w-]+:[^\n]*)\n)*)",
                    text,
                )
                self.assertIsNotNone(checkout)
                self.assertIn("persist-credentials: false", checkout.group("options"))


if __name__ == "__main__":
    unittest.main()
