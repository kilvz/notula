#!/usr/bin/env python3
"""Upload AAB ke Google Play memakai Play Developer API (service account).

Alur: buat edit -> upload bundle (.aab) -> terbitkan ke track (default:
internal) -> perbarui listing per bahasa (dari folder metadata) -> commit.

Contoh:
    python3 scripts/play_upload.py --dry-run
    python3 scripts/play_upload.py --keyfile ~/.notula-play/play-api.json

File kunci service account JANGAN pernah masuk repo. Default lokasinya di
luar repo: ~/.notula-play/play-api.json
"""

import argparse
import base64
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://androidpublisher.googleapis.com/androidpublisher/v3"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def get_access_token(key_data: dict) -> str:
    from cryptography.hazmat.primitives import hashes
    from cryptography.hazmat.primitives.asymmetric import padding
    from cryptography.hazmat.primitives.serialization import load_pem_private_key

    now = int(time.time())
    header = {"alg": "RS256", "typ": "JWT"}
    claim = {
        "iss": key_data["client_email"],
        "scope": SCOPE,
        "aud": key_data["token_uri"],
        "iat": now,
        "exp": now + 3600,
    }
    msg = "{}.{}".format(
        b64url(json.dumps(header, separators=(",", ":")).encode()),
        b64url(json.dumps(claim, separators=(",", ":")).encode()),
    )
    private_key = load_pem_private_key(key_data["private_key"].encode(), password=None)
    signature = private_key.sign(msg.encode(), padding.PKCS1v15(), hashes.SHA256())
    jwt = "{}.{}".format(msg, b64url(signature))

    body = urllib.parse.urlencode(
        {
            "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
            "assertion": jwt,
        }
    ).encode()
    req = urllib.request.Request(
        key_data["token_uri"],
        data=body,
        headers={"Content-Type": "application/x-www-form-urlencoded"},
    )
    with urllib.request.urlopen(req) as resp:
        return json.load(resp)["access_token"]


def api(token, method, url, body=None, raw=None, content_type="application/json"):
    data = raw
    if data is None and body is not None:
        data = json.dumps(body).encode()
    req = urllib.request.Request(
        url,
        data=data,
        method=method,
        headers={
            "Authorization": "Bearer {}".format(token),
            "Content-Type": content_type,
        },
    )
    try:
        with urllib.request.urlopen(req) as resp:
            text = resp.read().decode()
            return json.loads(text) if text.strip() else {}
    except urllib.error.HTTPError as e:
        detail = e.read().decode(errors="replace")
        print("HTTP {} {} {}".format(e.code, method, url), file=sys.stderr)
        print(detail, file=sys.stderr)
        raise SystemExit(1)


def read_metadata(metadata_dir):
    listings = {}
    if not metadata_dir or not os.path.isdir(metadata_dir):
        return listings
    for lang in sorted(os.listdir(metadata_dir)):
        lang_dir = os.path.join(metadata_dir, lang)
        if not os.path.isdir(lang_dir):
            continue
        listing = {"language": lang}
        for field, filename in (
            ("title", "title.txt"),
            ("shortDescription", "short_description.txt"),
            ("fullDescription", "full_description.txt"),
        ):
            path = os.path.join(lang_dir, filename)
            if os.path.isfile(path):
                listing[field] = open(path, encoding="utf-8").read().strip()
        if len(listing) > 1:
            listings[lang] = listing
    return listings


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--keyfile",
        default=os.path.expanduser("~/.notula-play/play-api.json"),
        help="File JSON service account (default: ~/.notula-play/play-api.json)",
    )
    parser.add_argument(
        "--aab",
        default="/home/pplg/Notula-1.40-play.aab",
        help="Path file .aab yang akan diunggah",
    )
    parser.add_argument("--package", default="id.notula.app")
    parser.add_argument("--track", default="internal", help="internal | closed | production")
    parser.add_argument(
        "--status",
        default="completed",
        choices=["completed", "draft", "inProgress"],
        help="Status rilis di track (default: completed)",
    )
    parser.add_argument("--release-name", default="Notula 1.40")
    parser.add_argument("--release-notes", default="Notula 1.40")
    parser.add_argument(
        "--metadata-dir",
        default="play/metadata",
        help="Folder listing per bahasa (en-US/, id-ID/, ...)",
    )
    parser.add_argument("--skip-listings", action="store_true")
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Hanya validasi file & tampilkan rencana, tanpa menghubungi Google",
    )
    args = parser.parse_args()

    if not os.path.isfile(args.keyfile):
        print("Kunci service account tidak ditemukan: {}".format(args.keyfile), file=sys.stderr)
        print("Buat dulu mengikuti play/README_API.md, lalu taruh di path itu.", file=sys.stderr)
        return 2
    if not os.path.isfile(args.aab) or os.path.getsize(args.aab) == 0:
        print("Berkas AAB tidak ditemukan/kosong: {}".format(args.aab), file=sys.stderr)
        return 2
    key_data = json.load(open(args.keyfile, encoding="utf-8"))
    for field in ("client_email", "private_key", "token_uri"):
        if field not in key_data:
            print("File kunci tidak valid, field hilang: {}".format(field), file=sys.stderr)
            return 2

    listings = {} if args.skip_listings else read_metadata(args.metadata_dir)
    for lang, listing in listings.items():
        if len(listing.get("title", "")) > 30:
            print("PERINGATAN: judul {} melebihi 30 karakter".format(lang), file=sys.stderr)
        if len(listing.get("shortDescription", "")) > 80:
            print("PERINGATAN: deskripsi pendek {} melebihi 80 karakter".format(lang), file=sys.stderr)
        if len(listing.get("fullDescription", "")) > 4000:
            print("PERINGATAN: deskripsi penuh {} melebihi 4000 karakter".format(lang), file=sys.stderr)

    print("Service account : {}".format(key_data["client_email"]))
    print("AAB             : {} ({} byte)".format(args.aab, os.path.getsize(args.aab)))
    print("Package         : {}".format(args.package))
    print("Track           : {} ({})".format(args.track, args.status))
    print("Listing bahasa  : {}".format(", ".join(sorted(listings)) or "(tidak ada)"))
    if args.dry_run:
        print("DRY RUN: validasi selesai, tidak ada panggilan API.")
        return 0

    token = get_access_token(key_data)
    base = "{}/applications/{}".format(API, args.package)

    edit = api(token, "POST", "{}/edits".format(base), body={})
    edit_id = edit["id"]
    print("Edit dibuat    : {}".format(edit_id))

    with open(args.aab, "rb") as fh:
        aab_bytes = fh.read()
    uploaded = api(
        token,
        "POST",
        "{}/edits/{}/bundles?uploadType=media".format(base, edit_id),
        raw=aab_bytes,
        content_type="application/octet-stream",
    )
    bundle_id = uploaded["bundleId"]
    version_code = uploaded.get("versionCode")
    print("Bundle diunggah: id={} versionCode={}".format(bundle_id, version_code))

    for lang, listing in listings.items():
        api(token, "PUT", "{}/edits/{}/listings/{}".format(base, edit_id, lang), body=listing)
        print("Listing diperbarui: {}".format(lang))

    release = {
        "name": args.release_name,
        "versionCodes": [bundle_id],
        "status": args.status,
    }
    if args.release_notes:
        release["releaseNotes"] = [{"language": "id-ID", "text": args.release_notes}]
    api(
        token,
        "PUT",
        "{}/edits/{}/tracks/{}".format(base, edit_id, args.track),
        body={"releases": [release]},
    )
    print("Track diperbarui : {}".format(args.track))

    committed = api(token, "POST", "{}/edits/{}/commit".format(base, edit_id), body={})
    print("SELESAI. Edit ter-commit: {}".format(committed.get("id", edit_id)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
