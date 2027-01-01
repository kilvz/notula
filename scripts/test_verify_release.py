import unittest
from pathlib import Path

from verify_release import parse_badging, parse_gradle, validate, version_tuple

BADGING = (
    "package: name='id.notula.app' versionCode='59' versionName='1.58' "
    "compileSdkVersion='36' platformBuildVersionName='16'\n"
    "sdkVersion:'26'\n"
)


class VerifyReleaseTests(unittest.TestCase):
    def test_parse_badging_and_gradle(self):
        parsed = parse_badging(BADGING)
        self.assertEqual(parsed, {
            "package": "id.notula.app",
            "versionCode": 59,
            "versionName": "1.58",
        })
        gradle = parse_gradle('versionCode = 59\nversionName = "1.58"\n')
        self.assertEqual(gradle, {"versionCode": 59, "versionName": "1.58"})

    def test_valid_tag_and_higher_version_code(self):
        badging = parse_badging(BADGING)
        gradle = {"versionCode": 59, "versionName": "1.58"}
        self.assertEqual(validate("v1.58", badging, gradle, previous_code=41), [])

    def test_rejects_non_numeric_or_mismatched_tag(self):
        badging = parse_badging(BADGING)
        gradle = {"versionCode": 59, "versionName": "1.58"}
        self.assertTrue(validate("v1.58-hardening", badging, gradle, 41))
        self.assertTrue(validate("v1.59", badging, gradle, 41))

    def test_rejects_wrong_package_lower_version_and_metadata_mismatch(self):
        badging = parse_badging(BADGING)
        self.assertTrue(validate("v1.58", {**badging, "package": "id.notula.app.test"},
                                 {"versionCode": 59, "versionName": "1.58"}, 41))
        self.assertTrue(validate("v1.58", badging,
                                 {"versionCode": 59, "versionName": "1.58"}, 59))
        self.assertTrue(validate("v1.58", badging,
                                 {"versionCode": 58, "versionName": "1.58"}, 41))

    def test_version_tuple_order(self):
        self.assertEqual(version_tuple("v1.58"), (1, 58))
        self.assertLess(version_tuple("v1.40"), version_tuple("v1.58"))
        self.assertIsNone(version_tuple("v1.58-hardening"))


if __name__ == "__main__":
    unittest.main()
