#!/usr/bin/env python3
"""Unggah ikon, feature graphic, dan screenshot ke listing Play via API.

Memakai service account yang sama dengan play_upload.py. Urutan file
screenshot mengikuti nama berkas (01-, 02-, ...). Gambar diunggah untuk
listing en-US dan id, lalu edit di-commit.
"""

import argparse
import importlib.util
import json
import os
import sys
import urllib.error
import urllib.request

spec = importlib.util.spec_from_file_location(
    "play_upload", os.path.join(os.path.dirname(__file__), "play_upload.py")
)
pu = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pu)


def upload_image(token, package, edit_id, language, image_type, path):
    # v3 edits.images.upload: POST .../upload/.../listings/{language}/{imageType}?uploadType=media
    upload_base = "{}/applications/{}".format(
        pu.API.replace(
            "https://androidpublisher.googleapis.com/androidpublisher/v3",
            "https://androidpublisher.googleapis.com/upload/androidpublisher/v3",
        ),
        package,
    )
    url = "{}/edits/{}/listings/{}/{}?uploadType=media".format(
        upload_base, edit_id, language, image_type
    )
    with open(path, "rb") as fh:
        data = fh.read()
    req = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={
            "Authorization": "Bearer {}".format(token),
            "Content-Type": "image/png",
        },
    )
    try:
        with urllib.request.urlopen(req) as resp:
            body = resp.read().decode()
            return json.loads(body) if body.strip() else {}
    except urllib.error.HTTPError as e:
        print("HTTP {} upload {} {}: {}".format(e.code, language, image_type, e.read().decode(errors="replace")[:500]), file=sys.stderr)
        raise SystemExit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--keyfile", default=os.path.expanduser("~/.notula-play/play-api.json"))
    parser.add_argument("--package", default="id.notula.app")
    parser.add_argument("--graphics-dir", default="play/graphics")
    parser.add_argument("--languages", default="en-US,id")
    args = parser.parse_args()

    key_data = json.load(open(args.keyfile, encoding="utf-8"))
    token = pu.get_access_token(key_data)
    base = "{}/applications/{}".format(pu.API, args.package)
    edit = pu.api(token, "POST", "{}/edits".format(base), body={})
    edit_id = edit["id"]
    print("Edit dibuat:", edit_id)

    icon = os.path.join(args.graphics_dir, "icon-512.png")
    feature = os.path.join(args.graphics_dir, "feature-graphic-1024x500.png")
    shots_dir = os.path.join(args.graphics_dir, "screenshots")
    shots = sorted(
        os.path.join(shots_dir, f) for f in os.listdir(shots_dir) if f.endswith(".png")
    )
    for lang in [l.strip() for l in args.languages.split(",") if l.strip()]:
        # Listing harus ada di edit ini sebelum gambar bisa ditambahkan.
        listing = pu.read_metadata("play/metadata").get(lang)
        if listing:
            pu.api(token, "PUT", "{}/edits/{}/listings/{}".format(base, edit_id, lang), body=listing)
        upload_image(token, args.package, edit_id, lang, "icon", icon)
        print("icon:", lang)
        upload_image(token, args.package, edit_id, lang, "featureGraphic", feature)
        print("featureGraphic:", lang)
        for shot in shots:
            upload_image(token, args.package, edit_id, lang, "phoneScreenshots", shot)
            print("phoneScreenshot:", lang, os.path.basename(shot))

    committed = pu.api(token, "POST", "{}/edits/{}:commit".format(base, edit_id), body={})
    print("SELESAI. Edit ter-commit:", committed.get("id", edit_id))

    # Verifikasi jumlah gambar di server (edit baru hanya untuk membaca).
    edit2 = pu.api(token, "POST", "{}/edits".format(base), body={})
    for image_type in ("icon", "featureGraphic", "phoneScreenshots"):
        images = pu.api(
            token,
            "GET",
            "{}/edits/{}/listings/en-US/{}".format(base, edit2["id"], image_type),
        )
        for img in images.get("images", []):
            print("server image:", image_type, img.get("size", {}).get("width"), "x", img.get("size", {}).get("height"))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
