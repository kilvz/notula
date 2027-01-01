import unittest
from pathlib import Path

from verify_release import baseline_version_code, parse_badging, parse_gradle, validate, version_tuple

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
        self.assertIsNone(version_tuple("v01.58"))
        self.assertIsNone(version_tuple("v1.058"))
        self.assertIsNone(version_tuple("v1.9999999999"))

    def test_higher_existing_tag_is_rejected_even_with_lower_numbers(self):
        tags = ["v1.40", "v1.60", "v1.58"]
        with self.assertRaises(ValueError):
            baseline_version_code(tags, "v1.58", lambda t: {"v1.40": 41, "v1.60": 61}[t])

    def test_baseline_uses_highest_code_among_other_tags(self):
        tags = ["v1.40", "v1.58", "v1.59"]
        self.assertEqual(
            baseline_version_code(tags, "v1.59", lambda t: {"v1.40": 41, "v1.58": 59}[t]),
            59,
        )
        self.assertIsNone(baseline_version_code(["v1.58"], "v1.58", lambda t: 59))

    def test_unreadable_baseline_fails_closed(self):
        def broken(_):
            raise RuntimeError("git show failed")
        with self.assertRaises(ValueError):
            baseline_version_code(["v1.40", "v1.58"], "v1.58", broken)


if __name__ == "__main__":
    unittest.main()
