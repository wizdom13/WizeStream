"""Keep profile-local preferences and private identities out of every platform backup mode."""

from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


XML = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "res" / "xml"
IDENTITY_PATHS = {
    "imported_notification_cutoffs.xml",
    "imported_notification_cutoffs.xml.bak",
    "share_shortcuts.xml",
    "share_shortcuts.xml.bak",
    "sponsorblock-contribution-identity.xml",
    "sponsorblock-contribution-identity.xml.bak",
}


class BackupPrivacyRulesTest(unittest.TestCase):
    def assert_identity_excluded(self, root):
        excluded = {
            item.get("path")
            for item in root.findall("exclude")
            if item.get("domain") == "sharedpref"
        }
        self.assertTrue(IDENTITY_PATHS <= excluded)

    def test_legacy_backup_rules(self):
        root = ET.parse(XML / "local_recommendation_backup_rules.xml").getroot()
        self.assert_identity_excluded(root)

    def test_modern_cloud_and_device_transfer_rules(self):
        root = ET.parse(XML / "local_recommendation_extraction_rules.xml").getroot()
        for mode in ("cloud-backup", "device-transfer"):
            with self.subTest(mode=mode):
                rules = root.find(mode)
                self.assertIsNotNone(rules)
                self.assert_identity_excluded(rules)


if __name__ == "__main__":
    unittest.main()
