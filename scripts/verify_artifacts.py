#!/usr/bin/env python3
"""Inventory vendored inputs and validate native payloads in built APK/AAB files.

Uses only Python's standard library and Git. Run after a release build.
This checks repository integrity and page-size compatibility, not upstream trust.
"""
import argparse
import hashlib
import json
import re
import struct
import subprocess
import sys
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

# Git blob/tree IDs observed at the audited repository revision. Updating a
# vendored dependency requires intentionally reviewing and updating this pin.
VENDORED = {
    "app/src/main/cpp/whisper.cpp": "9672a4a0fbc3552ec51a320b22692c2602d948af",
    "app/src/main/assets/yamnet.tflite": "76e86277b1a1a08c64a89420fcdcf25efed02ead",
    "app/src/main/jniLibs/arm64-v8a/libonnxruntime.so": "54cfdff59e598932663c9d77d20d773241e93a4d",
    "app/src/main/jniLibs/arm64-v8a/libsherpa-onnx-c-api.so": "1b2503d48d2b09723dde37b656d5744f93cdeabb",
    "app/src/main/jniLibs/arm64-v8a/libsherpa-onnx-cxx-api.so": "2fc477da12ebdbd66eb4c99a0c321aee7e8707a1",
    "app/src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so": "05dd2bb41d3ee2748d499403fba1ed8f771abb7f",
    "app/src/main/java/com/k2fsa/sherpa/onnx": "c4c4b2345aa9db18c166631dd4901e8d08356396",
}
ABI_MACHINE = {"arm64-v8a": 183, "x86_64": 62, "armeabi-v7a": 40, "x86": 3}
PAGE_SIZE = 16384


def sha256_file(path):
    digest = hashlib.sha256()
    with path.open("rb") as src:
        for block in iter(lambda: src.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def elf_info(data):
    """Return machine and PT_LOAD alignment checks for 32/64-bit ELF."""
    if len(data) < 52 or data[:4] != b"\x7fELF" or data[5] not in (1, 2):
        raise ValueError("invalid ELF header")
    endian = "<" if data[5] == 1 else ">"
    machine = struct.unpack_from(endian + "H", data, 18)[0]
    if data[4] == 2 and len(data) >= 64:
        phoff = struct.unpack_from(endian + "Q", data, 32)[0]
        entry_size, count = struct.unpack_from(endian + "HH", data, 54)
        fmt = endian + "IIQQQQQQ"
        fields = lambda row: (row[0], row[2], row[3], row[7])
    elif data[4] == 1:
        phoff = struct.unpack_from(endian + "I", data, 28)[0]
        entry_size, count = struct.unpack_from(endian + "HH", data, 42)
        fmt = endian + "IIIIIIII"
        fields = lambda row: (row[0], row[1], row[2], row[7])
    else:
        raise ValueError("unknown ELF class")
    if not count or entry_size < struct.calcsize(fmt) or phoff + count * entry_size > len(data):
        raise ValueError("invalid ELF program header table")
    loads = []
    for i in range(count):
        kind, offset, vaddr, align = fields(struct.unpack_from(fmt, data, phoff + i * entry_size))
        if kind == 1:
            loads.append({"alignment": align, "aligned_16k": (
                align >= PAGE_SIZE and align & (align - 1) == 0
                and (offset - vaddr) % PAGE_SIZE == 0
            )})
    if not loads:
        raise ValueError("no PT_LOAD segments")
    return {"machine": machine, "load_segments": loads}


def verify_library(data, abi, label, errors):
    info = elf_info(data)
    if ABI_MACHINE.get(abi) != info["machine"]:
        errors.append(f"{label}: ELF machine does not match {abi}")
    if not all(segment["aligned_16k"] for segment in info["load_segments"]):
        errors.append(f"{label}: PT_LOAD not 16 KiB aligned")
    return info


def inventory(root, errors):
    result = {}
    for relative, expected in VENDORED.items():
        path = root / relative
        try:
            actual = subprocess.check_output(
                ["git", "rev-parse", f"HEAD:{relative}"], cwd=root, text=True
            ).strip()
            item = {"git_id": actual, "expected_git_id": expected}
            if actual != expected:
                errors.append(f"{relative}: vendored Git ID changed; review provenance")
            # Check working-tree content as well as the committed object.
            if path.is_file():
                working_blob = subprocess.check_output(
                    ["git", "hash-object", str(path)], cwd=root, text=True
                ).strip()
                if working_blob != actual:
                    errors.append(f"{relative}: working tree does not match Git blob")
                item.update(sha256=sha256_file(path), size=path.stat().st_size)
                if relative.endswith(".so"):
                    abi = path.parent.name
                    item["elf"] = verify_library(path.read_bytes(), abi, relative, errors)
            elif path.is_dir():
                changed = subprocess.check_output(
                    ["git", "status", "--porcelain", "--", relative], cwd=root, text=True
                )
                if changed.strip():
                    errors.append(f"{relative}: dirty vendored directory")
                digest = hashlib.sha256()
                for file in sorted(p for p in path.rglob("*") if p.is_file()):
                    # Canonical manifest of path + content; digest isn't an upstream release hash.
                    digest.update(f"{file.relative_to(path).as_posix()}\0{sha256_file(file)}\n".encode())
                item["tree_manifest_sha256"] = digest.hexdigest()
            else:
                errors.append(f"{relative}: missing from checkout")
            result[relative] = item
        except (OSError, subprocess.SubprocessError, ValueError, struct.error) as exc:
            errors.append(f"{relative}: {exc}")
    return result


def package_report(path, expected_abi, errors):
    report = {"path": str(path), "sha256": sha256_file(path), "size": path.stat().st_size, "libraries": {}}
    with zipfile.ZipFile(path) as archive:
        entries = [name for name in archive.namelist() if re.search(r"(?:^|/)lib/[^/]+/[^/]+\.so$", name)]
        if not entries:
            errors.append(f"{path}: no native libraries")
        for name in entries:
            abi = name.split("/")[-2]
            if abi != expected_abi:
                errors.append(f"{path}:{name}: unexpected ABI (expected {expected_abi})")
            data = archive.read(name)
            try:
                info = verify_library(data, abi, f"{path}:{name}", errors)
                report["libraries"][name] = {"sha256": hashlib.sha256(data).hexdigest(), **info}
            except (ValueError, struct.error) as exc:
                errors.append(f"{path}:{name}: {exc}")
        required = {"libnotula_whisper.so"}
        if expected_abi == "arm64-v8a":
            required.update(Path(p).name for p in VENDORED if p.endswith(".so"))
        names = {Path(name).name for name in entries}
        if required - names:
            errors.append(f"{path}: missing {', '.join(sorted(required - names))}")
        notices = [n for n in archive.namelist() if n.endswith("assets/third_party_notices.txt")]
        if not notices:
            errors.append(f"{path}: missing assets/third_party_notices.txt")
        else:
            text = archive.read(notices[0]).decode("utf-8", errors="ignore")
            for phrase in ("whisper.cpp", "sherpa-onnx", "ONNX Runtime",
                           "ThirdPartyNotices", "Apache License", "MIT License",
                           "SIL Open Font License"):
                if phrase not in text:
                    errors.append(f"{path}: third-party notices missing {phrase!r}")
    return report


ANDROID = "{http://schemas.android.com/apk/res/android}"
PLAY_DENIED = {
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.QUERY_ALL_PACKAGES",
}


def manifest_report(path, flavor, errors):
    manifest = ET.parse(path).getroot()
    permissions = {
        element.get(ANDROID + "name")
        for element in manifest
        if element.tag in ("uses-permission", "uses-permission-sdk-23")
        and element.get(ANDROID + "name")
    }
    app = manifest.find("application")
    if app is None:
        raise ValueError("manifest has no application")
    for flag in ("usesCleartextTraffic", "allowBackup"):
        if app.get(ANDROID + flag) != "false":
            errors.append(f"{flavor}: android:{flag} must be false")
    if flavor == "play":
        for permission in sorted(permissions & PLAY_DENIED):
            errors.append(f"play: forbidden permission {permission}")
    for service in app.findall("service"):
        if service.get(ANDROID + "permission") == "android.permission.BIND_ACCESSIBILITY_SERVICE":
            errors.append(f"{flavor}: obsolete accessibility service")
    return {"permissions": sorted(permissions), "path": str(path),
            "allow_backup": app.get(ANDROID + "allowBackup"),
            "uses_cleartext_traffic": app.get(ANDROID + "usesCleartextTraffic")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--abi", choices=ABI_MACHINE, default="arm64-v8a")
    parser.add_argument("--play-manifest", type=Path)
    parser.add_argument("--github-manifest", type=Path)
    parser.add_argument("packages", nargs="*", type=Path)
    args = parser.parse_args()
    errors = []
    report = {
        "scope": "Repository integrity and ELF alignment; upstream authenticity not established",
        "vendored": inventory(args.root.resolve(), errors),
        "packages": [],
        "manifests": {},
        "errors": errors,
    }
    for path in args.packages:
        try:
            report["packages"].append(package_report(path, args.abi, errors))
        except (OSError, zipfile.BadZipFile, ValueError) as exc:
            errors.append(f"{path}: {exc}")
    for flavor, path in (("play", args.play_manifest), ("github", args.github_manifest)):
        if not path:
            continue
        try:
            report["manifests"][flavor] = manifest_report(path, flavor, errors)
        except (OSError, ET.ParseError, ValueError) as exc:
            errors.append(f"{flavor}: {exc}")
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2) + "\n")
    for error in errors:
        print(error, file=sys.stderr)
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
