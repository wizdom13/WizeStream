"""Validate the source manifest before Android merges duplicate declarations."""

from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


class AndroidAutoManifestTest(unittest.TestCase):
    def test_single_automotive_descriptor(self):
        main = Path(__file__).resolve().parents[2] / "app" / "src" / "main"
        android = "{http://schemas.android.com/apk/res/android}"
        manifest = ET.parse(main / "AndroidManifest.xml")
        resources = [
            item.get(android + "resource")
            for item in manifest.findall("application/meta-data")
            if item.get(android + "name") == "com.google.android.gms.car.application"
        ]
        self.assertEqual(["@xml/automotive_app_desc"], resources)
