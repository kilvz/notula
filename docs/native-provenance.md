# Native and model provenance inventory

Audited repository revision: `f23884e32e066d2edc27994df5666cee5dbc6d0f`.
These IDs are Git content fingerprints of the repository's vendored artifacts, not independently verified upstream SHA-256 checksums.

| Artifact | Git blob/tree SHA-1 | Bytes |
|---|---|---:|
| whisper.cpp source tree (CMake version 1.7.6) | `9672a4a0fbc3552ec51a320b22692c2602d948af` | tree |
| sherpa-onnx Kotlin bindings | `c4c4b2345aa9db18c166631dd4901e8d08356396` | tree |
| libonnxruntime.so | `54cfdff59e598932663c9d77d20d773241e93a4d` | 22,249,560 |
| libsherpa-onnx-c-api.so | `1b2503d48d2b09723dde37b656d5744f93cdeabb` | 5,055,368 |
| libsherpa-onnx-cxx-api.so | `2fc477da12ebdbd66eb4c99a0c321aee7e8707a1` | 277,632 |
| libsherpa-onnx-jni.so | `05dd2bb41d3ee2748d499403fba1ed8f771abb7f` | 5,386,920 |
| YAMNet TFLite asset | `76e86277b1a1a08c64a89420fcdcf25efed02ead` | 4,126,810 |

Repository history associates the native inputs with Notula 1.23 (commit `e65393956cfb16a2cd9698d7b1a09fd9f31e54af`) and the YAMNet asset with Notula 1.24 (commit `b1b9ae86f58fa332f1aa157a89d478ac50dad06a`). These are repository import commits, not upstream build tags.

The four prebuilt libraries are located in `app/src/main/jniLibs/arm64-v8a/`; YAMNet is under `app/src/main/assets/`.

## Independent provenance comparisons (30 December 2026 audit)

- **whisper.cpp** — retained source subset matches upstream **v1.7.6 / `a8d002cfd879315632a579e73f0148d06959de36`** (six retained top-level Git object IDs/modes agree, including recursive directories for `cmake`, `ggml`, `include`, `src`, top-level CMake and MIT LICENSE). The tree is deliberately trimmed and is not the full upstream repository.
- **YAMNet** — the 4,126,810-byte vendored `yamnet.tflite` matches the official TensorFlow example's versioned Google Storage asset (`SHA-256 10c95ea3eb9a7bb4cb8bddf6feb023250381008177ac162ce169694d05c317de`); embedded metadata identifies TensorFlow, `yamnet/classification` and Apache 2.0.
- **sherpa-onnx** — all four vendored ARM64 `.so` files match the standard **v2.0.3** Android AAR (`SHA-256 4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50`). Eight of ten retained Kotlin bindings match upstream; `OnlineStream` and `Speaker` contain intentional local differences and must be tested separately.
- **ONNX Runtime** — matches the **1.28.2** Android ZIP pinned by sherpa's tagged CMake (`SHA-256 01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d`) and vendored `libonnxruntime.so` (`33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1`). CI packaging can alter the ELF section-header offset by 8 bytes; loadable regions remain identical. Do not claim byte-identical packaging without rerunning the comparison.
- **Optional downloaded models** — per-file checksum pins are present. Qwen ONNX hashes/sizes match upstream repository metadata; the download URL is pinned to revision `68818b2313fe77bd06f6a7c5068ff3ef59d02b8a` and tokenizer hashes were checked against that revision. CAM++ / DPDFNet2 / VoxLock GitHub asset digests corroborate pins; GTCRN size corroborates, upstream metadata lacked a digest.

Applicable license texts and notices are consolidated in `app/src/main/assets/third_party_notices.txt` and exposed in Settings → About → Component licenses; CI checks the asset is present in both APK and AAB. Do not infer upstream authenticity from repository Git identities or version strings alone.

## Reproducible release gate

After checking out a clean full repository:

```bash
python3 -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/verify_artifacts.py --report validation/vendored.json
```

GitHub Actions also checks the produced APK and AAB, verifies ELF architecture and 16 KiB PT_LOAD alignment, checks merged manifests for prohibited permissions and cleartext/backup flags, checks that consolidated third-party notices are bundled, runs zipalign verification on the APK and uploads a machine-readable integrity report plus both resolved runtime dependency graphs. The native build requests flexible page sizes for NDK r27. Compatibility of third-party prebuilt libraries must still be verified on a real ARM64 16 KiB device, not assumed from that setting.

Resolved Maven graphs are pinned with constraints for the two advisories found by the audits: Guava `33.8.0-android` (CVE-2026-102554 fixed in 33.7.2+, plus additional hash-flooding hardening in 33.8.0) and Commons Lang `3.18.0` (CVE-2025-48924). Re-run dependency/advisory review and native review after future updates; this does not establish that the full app has no vulnerabilities. Dependency lock/verification metadata is still a reproducibility hardening item. If an origin cannot be established, replace the artifact with a reproducible verified upstream build.
