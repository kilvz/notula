#!/usr/bin/env python3
"""Kirim formulir Data Safety ke Play Console via API (applications.dataSafety).

CSV harus mengikuti format template resmi (kolom: Question ID (machine
readable), Response ID (machine readable), Response value, Answer
requirement, Human-friendly question label). Default: play/data-safety.csv.
"""

import argparse
import importlib.util
import json
import os
import sys

spec = importlib.util.spec_from_file_location(
    "play_upload", os.path.join(os.path.dirname(__file__), "play_upload.py")
)
pu = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pu)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--keyfile", default=os.path.expanduser("~/.notula-play/play-api.json"))
    parser.add_argument("--package", default="id.notula.app")
    parser.add_argument("--csv", default="play/data-safety.csv")
    args = parser.parse_args()

    csv_text = open(args.csv, encoding="utf-8").read()
    if not csv_text.strip():
        print("CSV kosong: {}".format(args.csv), file=sys.stderr)
        return 2
    key_data = json.load(open(args.keyfile, encoding="utf-8"))
    token = pu.get_access_token(key_data)
    url = "{}/applications/{}/dataSafety".format(pu.API, args.package)
    resp = pu.api(token, "POST", url, body={"safetyLabels": csv_text})
    print("Data Safety terkirim. Respons:", json.dumps(resp)[:300])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
