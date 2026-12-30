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

The four prebuilt libraries are located in `app/src/main/jniLibs/arm64-v8a/`; YAMNet is under `app/src/main/assets/`. The whisper.cpp source includes an MIT license file. The repository README identifies sherpa-onnx as Apache-2.0 and ONNX Runtime as MIT; exact upstream versions, corresponding licenses/notices, published digests, and the YAMNet model source/license still need corroboration. Do not infer upstream authenticity from Git identities or version strings.

## Reproducible release gate

After checking out a clean full repository:

```bash
python3 -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/verify_artifacts.py --report validation/vendored.json
```

GitHub Actions also checks the produced APK and AAB, verifies ELF architecture and 16 KiB PT_LOAD alignment, checks merged manifests for prohibited permissions and cleartext/backup flags, runs zipalign verification on the APK and uploads a machine-readable integrity report plus both resolved runtime dependency graphs. The native build requests flexible page sizes for NDK r27. Compatibility of third-party prebuilt libraries must still be verified, not assumed from that setting.

To finish upstream provenance, obtain the exact upstream build tags/commits and license notices for each artifact, compare build or published checksums to the CI SHA-256 values, record the evidence, and scan the resolved dependency versions for vulnerabilities. If the origin cannot be established, replace the artifact with a reproducible verified upstream build.
