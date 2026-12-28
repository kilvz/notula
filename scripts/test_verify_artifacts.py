import struct
import unittest
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

from verify_artifacts import elf_info, verify_library, manifest_report


def elf64(align=16384, offset=0, address=0, machine=183):
    ident = b"\x7fELF\x02\x01\x01" + bytes(9)
    header = struct.pack("<HHIQQQIHHHHHH", 3, machine, 1, 0, 64, 0, 0, 64, 56, 1, 0, 0, 0)
    phdr = struct.pack("<IIQQQQQQ", 1, 5, offset, address, address, 1, 1, align)
    return ident + header + phdr


class ElfTests(unittest.TestCase):
    def test_aligned(self):
        errors = []
        verify_library(elf64(), "arm64-v8a", "fixture", errors)
        self.assertEqual(errors, [])

    def test_rejects_four_kib_alignment(self):
        errors = []
        verify_library(elf64(4096), "arm64-v8a", "fixture", errors)
        self.assertIn("16 KiB", errors[0])

    def test_rejects_incongruent_segment(self):
        info = elf_info(elf64(offset=4096))
        self.assertFalse(info["load_segments"][0]["aligned_16k"])

    def test_rejects_wrong_machine(self):
        errors = []
        verify_library(elf64(machine=62), "arm64-v8a", "fixture", errors)
        self.assertIn("machine", errors[0])

    def test_rejects_truncation(self):
        with self.assertRaises(ValueError):
            elf_info(elf64()[:-1])


class ManifestTests(unittest.TestCase):
    def test_restricted_permissions_declared_only_in_github_source(self):
        app = Path(__file__).resolve().parents[1] / "app" / "src"
        android_name = "{http://schemas.android.com/apk/res/android}name"
        restricted = {
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.QUERY_ALL_PACKAGES",
        }

        def declared(flavor):
            path = app / flavor / "AndroidManifest.xml"
            if not path.exists():
                return set()
            return {
                node.get(android_name)
                for node in ET.parse(path).getroot()
                if node.tag in ("uses-permission", "uses-permission-sdk-23")
            }

        self.assertFalse(declared("main") & restricted)
        self.assertFalse(declared("play") & restricted)
        self.assertTrue(restricted <= declared("github"))

    def test_play_rejects_sensitive_permissions_and_cleartext(self):
        xml = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
          <uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />
          <application android:usesCleartextTraffic="true" android:allowBackup="false">
            <service android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE" />
          </application></manifest>"""
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "manifest.xml"
            path.write_text(xml)
            errors = []
            manifest_report(path, "play", errors)
            self.assertEqual(len(errors), 3)

    def test_play_accepts_restricted_manifest(self):
        xml = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
          <uses-permission android:name="android.permission.RECORD_AUDIO" />
          <application android:usesCleartextTraffic="false" android:allowBackup="false" />
          </manifest>"""
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "manifest.xml"
            path.write_text(xml)
            errors = []
            manifest_report(path, "play", errors)
            self.assertEqual(errors, [])


if __name__ == "__main__":
    unittest.main()
