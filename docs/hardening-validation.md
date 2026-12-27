# v1.58 hardening validation (release gate)

This checklist describes tests to run, not test results. Do not tag or publish until all applicable gates pass.

## Build, signing and distribution

- Run `./gradlew :app:testGithubDebugUnitTest :app:testPlayDebugUnitTest :app:lintGithubDebug :app:lintPlayDebug -Pabi=arm64-v8a`.
- Build `assembleGithubRelease` and `bundlePlayRelease` with the same ABI flag.
- CI runs isolated database and Keystore instrumentation tests on an Android 35 x86_64 emulator. The app’s ARM64-specific native engines are not exercised by that job. Run `./gradlew :app:connectedGithubDebugAndroidTest -Pabi=arm64-v8a` on an ARM64 test phone with synthetic/non-sensitive data.
- Inspect merged manifests: Play must not declare MANAGE_EXTERNAL_STORAGE, QUERY_ALL_PACKAGES, or the legacy Accessibility service. Both must reject cleartext.
- Configure the four CI signing secrets using the **existing** GitHub signing identity: CI_KEYSTORE_B64, CI_KEYSTORE_PASSWORD, CI_KEY_PASSWORD, CI_KEY_ALIAS. Do not rotate the key merely because its old password was public.
- Verify certificate identity against the installed prior release before tagging; GitHub APK and Play upload signing are separate.
- Verify the final signed APK and SHA-256 artifact. Ensure a previous APK upgrades without deleting history.

## Device and regression matrix

Android 10/11, 12/13, 14/15 and 16 on representative arm64 hardware, including 4 GB and 8 GB RAM:

- Stop mid-word, stop with pending recognition, rapidly stop/start, rotate, lock screen, revoke screen-capture permission, deny notifications, revoke microphone, and force-stop after a checkpoint. Verify no silent disappearance; incomplete sessions show an error.
- Allow playback only from app A while app B plays foreground and background audio. Test empty selection, app removed after selection, shared UID/mixed playback and mic+app mode.
- Import short and hour-long WAV, MP3, M4A, Ogg/Opus, damaged files and cancel during decoding/API request. Check original media offsets, partial history and error status.
- Disconnect network during cloud capture. Check fallback when local model fits, and explicit error when unavailable. On older devices, no network recognizer should start as Android offline fallback.
- Verify real phrases such as "Terima kasih", "Silakan" and "Thank you." survive. Verify model templates are removed.
- Test plaintext migration on a device with old history and voice profiles. Kill the process during migration/checkpoint; verify no duplication, deletion resurrection or corrupted history. Test Keystore reset and low disk.
- Inspect device network traffic with consent and synthetic speech. Verify ML Kit mode does not upload audio or text; explicitly chosen Google mode sends text only; cleartext custom endpoints are refused.
- Run TalkBack on start/stop, overlay controls, permission prompts, history and settings, with large fonts and display scaling. Confirm controls have names, large touch areas and status feedback.

## Performance measurement (record the results)

For each engine in the matrix use the same public-domain or user-supplied synthetic speech, 10 minutes and 60 minutes, both mic and dual capture:

| Measure | Method | Target / action |
|---|---|---|
| Caption latency | Speech end to displayed line, p50/p95 | Record by device/engine; investigate p95 > 5 s |
| Real-time factor | Inference wall time / audio duration | < 1 for sustainable live captioning |
| Peak memory | adb shell dumpsys meminfo id.notula.app | No OOM or system kill |
| Battery | 1 h, same brightness/settings, before/after | Report percentage and thermal state |
| Data integrity | Compare synthetic utterances and original offsets | Never silently lose a queued segment |

## Dependency and native provenance gate

The CI release-validation artifact includes SHA-256 fingerprints, ELF machine and 16 KiB PT_LOAD alignment for shipped libraries, merged manifest permissions, and resolved Gradle dependency reports. `scripts/verify_artifacts.py` pins the vendored Git object IDs from the audited revision; deliberate dependency upgrades must update these pins after review. The vendored whisper.cpp CMake metadata declares version 1.7.6, but this does not establish the exact upstream commit. See `native-provenance.md`.

Record exact upstream release/commit, license, published digest and locally computed SHA-256 for the vendored whisper.cpp tree, bundled ONNX Runtime and sherpa-onnx .so files, and YAMNet asset. Git blob identities alone do not establish upstream provenance. Inspect native binaries (ABI, target-page alignment, exported symbols), review Gradle dependency lock/verification metadata, and run dependency vulnerability scanning against the resolved graph. Do not claim these artifacts are vulnerability-free without this evidence.

