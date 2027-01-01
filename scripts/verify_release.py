#!/usr/bin/env python3
"""Validate release tag, APK metadata, package id and versionCode monotonicity.

Run before signing/publishing a tagged GitHub release. Uses aapt badging output
so the actual built APK (not just gradle source) is checked.
"""
import argparse
import re
import subprocess
import sys
from pathlib import Path

EXPECTED_PACKAGE = "id.notula.app"
TAG_RE = re.compile(r"^v(0|[1-9]\d*)(?:\.(0|[1-9]\d*))*$")
MAX_VERSION_COMPONENT = 2_147_483_647
BADGING_RE = re.compile(
    r"package:\s+name='([^']+)'\s+versionCode='(\d+)'\s+versionName='([^']*)'"
)


def version_tuple(tag):
    match = TAG_RE.match(tag)
    if not match:
        return None
    parts = tag[1:].split(".")
    values = tuple(int(part) for part in parts)
    if any(value > MAX_VERSION_COMPONENT for value in values):
        return None
    return values


def parse_badging(text):
    match = BADGING_RE.search(text)
    if not match:
        raise ValueError("could not parse package/version from aapt badging output")
    return {
        "package": match.group(1),
        "versionCode": int(match.group(2)),
        "versionName": match.group(3),
    }


def parse_gradle(text):
    code_match = re.search(r"\bversionCode\s*=\s*(\d+)", text)
    name_match = re.search(r'\bversionName\s*=\s*"([^"]+)"', text)
    if not code_match or not name_match:
        raise ValueError("could not parse versionCode/versionName from build.gradle.kts")
    return {"versionCode": int(code_match.group(1)), "versionName": name_match.group(1)}


def badging_via_aapt(apk, aapt):
    return subprocess.check_output(
        [str(aapt), "dump", "badging", str(apk)],
        text=True, stderr=subprocess.STDOUT,
    )


def baseline_version_code(tags, tag, loader):
    """Return highest versionCode among all other numeric tags; fail if any is higher."""
    current = version_tuple(tag)
    if current is None:
        return None
    others = []
    for item in tags:
        if item == tag:
            continue
        parsed = version_tuple(item)
        if parsed is None:
            continue
        if parsed > current:
            raise ValueError(f"tag {tag!r} is lower than existing release tag {item!r}")
        others.append(item)
    if not others:
        return None
    codes = []
    for other in others:
        try:
            code = loader(other)
        except Exception as exc:
            raise ValueError(f"cannot read versionCode from existing tag {other!r}: {exc}")
        codes.append(code)
    return max(codes)


def previous_version_code(root, tag, gradle_rel):
    tags = subprocess.check_output(
        ["git", "-C", str(root), "tag", "--list", "v*"], text=True
    ).splitlines()

    def load(previous_tag):
        source = subprocess.check_output(
            ["git", "-C", str(root), "show", f"{previous_tag}:{gradle_rel}"],
            text=True, stderr=subprocess.STDOUT,
        )
        return parse_gradle(source)["versionCode"]

    return baseline_version_code(tags, tag, load)


def validate(tag, badging, gradle, previous_code=None):
    errors = []
    parsed_tag = version_tuple(tag)
    if parsed_tag is None:
        errors.append(f"tag {tag!r} must be numeric like v1.58 (not v1.58-hardening)")
    if badging.get("package") != EXPECTED_PACKAGE:
        errors.append(f"unexpected package {badging.get('package')!r}")
    if badging.get("versionName") != gradle.get("versionName"):
        errors.append("APK versionName does not match build.gradle.kts")
    if badging.get("versionCode") != gradle.get("versionCode"):
        errors.append("APK versionCode does not match build.gradle.kts")
    if tag != "v" + str(badging.get("versionName")):
        errors.append(f"tag {tag!r} must equal v + APK versionName {badging.get('versionName')!r}")
    if previous_code is not None and badging.get("versionCode", 0) <= previous_code:
        errors.append(
            f"versionCode {badging.get('versionCode')} must be higher than previous {previous_code}"
        )
    if badging.get("versionCode", 0) <= 0:
        errors.append("versionCode must be positive")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--tag", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--aapt", type=Path, required=True)
    parser.add_argument("--gradle", default="app/build.gradle.kts")
    parser.add_argument("--previous-version-code", type=int)
    args = parser.parse_args()
    errors = []
    if not args.apk.is_file():
        print(f"APK not found: {args.apk}", file=sys.stderr)
        return 1
    try:
        gradle = parse_gradle((args.root / args.gradle).read_text())
        badging = parse_badging(badging_via_aapt(args.apk, args.aapt))
        previous = args.previous_version_code
        if previous is None:
            previous = previous_version_code(args.root, args.tag, args.gradle)
        errors = validate(args.tag, badging, gradle, previous)
        print(
            f"release APK: package={badging['package']} versionName={badging['versionName']} "
            f"versionCode={badging['versionCode']} previous={previous} tag={args.tag}"
        )
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        errors.append(str(exc))
    for error in errors:
        print(error, file=sys.stderr)
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
