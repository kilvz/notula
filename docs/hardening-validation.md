# v1.58 hardening validation (release gate)

This checklist describes tests to run, not test results. Do not tag or publish until all applicable gates pass.

## Build, signing and distribution

- Build uses Gradle 9.9.4, AGP 9.6.0-rc02, built-in Kotlin 2.5.0, compileSdk 37.2, targetSdk 37.
- Run `./gradlew :app:testGithubDebugUnitTest :app:testPlayDebugUnitTest :app:lintGithubDebug :app:lintPlayDebug -Pabi=arm64-v8a`.
- Build `assembleGithubRelease` and `bundlePlayRelease` with the same ABI flag.
- CI runs isolated database and Keystore instrumentation tests on an Android 35 x86_64 emulator. The app’s ARM64-specific native engines are not exercised by that job. Run `./gradlew :app:connectedGithubDebugAndroidTest -Pabi=arm64-v8a` on an ARM64 test phone with synthetic/non-sensitive data.
- Inspect merged manifests: Play must not declare MANAGE_EXTERNAL_STORAGE, QUERY_ALL_PACKAGES, or the legacy Accessibility service. Both must reject cleartext.
- Configure the four CI signing secrets using the **existing** GitHub signing identity: CI_KEYSTORE_B64, CI_KEYSTORE_PASSWORD, CI_KEY_PASSWORD, CI_KEY_ALIAS. Do not rotate the key merely because its old password was public.
- Verify certificate identity against the installed prior release before tagging; GitHub APK and Play upload signing are separate.
- **Private signed candidates must be signed locally or in a genuinely access-restricted private CI destination, never uploaded as a normal Actions artifact from this public repository** (signed-in users with read access can download public workflow artifacts). Create a local `keystore.properties` with the existing authorized release identity (never commit it), build `assembleGithubRelease`, sign locally with `apksigner`, verify the certificate SHA-256 equals `311c0178048e310e38c2bf210e23ff4f1921868a4e7a0d0175980644cc5e2cde`, keep the APK private, and never push a tag until all release gates pass. CI only signs on a pushed tag for publication.
- Before signing/publishing a tag, CI runs `scripts/verify_release.py`: the tag must be numeric (`v1.58`, not `v1.58-hardening`), equal to `v` + APK versionName, match package `id.notula.app`, match gradle versionName/versionCode, have a higher versionCode than the previous numeric release tag, and there must be exactly one built APK.
- Verify the final signed APK and SHA-256 artifact. Ensure a previous APK upgrades without deleting history. CI verifies the signer SHA-256 against the verified v1.40 baseline and hashes the final signed file.
- Gradle wrapper distribution is pinned by SHA-256 and GitHub Actions are pinned to commit SHAs. The consolidated third-party notice asset must be present in both artifacts (checked by `verify_artifacts.py`). Dependency constraints resolve Guava 33.8.0-android and Commons Lang 3.18.0 in both flavors; re-run dependencyInsight and advisory checks after changes.

## Device and regression matrix

Android 10/11, 12/13, 14/15 and 16 on representative arm64 hardware, including 4 GB and 8 GB RAM:

- Stop mid-word, stop with pending recognition, rapidly stop/start, rotate, lock screen, revoke screen-capture permission, deny notifications, revoke microphone, and force-stop after a checkpoint. Verify no silent disappearance; incomplete sessions show an error.
- Allow playback only from app A while app B plays foreground and background audio. Test empty selection, app removed after selection, shared UID/mixed playback and mic+app mode.
- Import short and hour-long WAV, MP3, M4A, Ogg/Opus, damaged files and cancel during decoding/API request. Check original media offsets, partial history and error status.
- Disconnect network during cloud capture. Check fallback when local model fits, and explicit error when unavailable. On older devices, no network recognizer should start as Android offline fallback.
- Verify real phrases such as "Terima kasih", "Silakan" and "Thank you." survive. Verify model templates are removed.
- Test plaintext migration on a device with old history and voice profiles. Kill the process during migration/checkpoint; verify no duplication, deletion resurrection or corrupted history. Malformed legacy JSON and failed post-import cleanup must leave the old bytes intact while new SQLite saves still work; active writer sessions reject delete/stale edits until final release. Test Keystore reset and low disk.
- Test explicit Delete all history with a malformed legacy file and with an injected deletion failure: delete rows + discard marker commit in one SQLite transaction; the app must report partial failure when the old file remains, must not import a repaired file later even across crash/restart, must report blocked-by-active separately, and must allow explicit confirmed discard from the persistent recovery banner.
- Test voice profile storage failures: failed Keystore encryption of legacy plaintext keeps the original and reports recovery; failed AtomicFile write on delete keeps the profile visible and returns failure; retry/discard are explicit and confirmed; after restart the actual persisted state matches UI. Mutations before explicit load or after decrypt failure are rejected by the store and keep the original file byte-identical; only retry or confirmed discard changes recovery state.
- Test a rejected stale rename/delete: deleting a session while its detail is open closes the detail; a rejected rename must not create or change voice profiles; completed-session rename from the Live screen persists to SQLite.
- Verify one-time privacy migration from v1.40: legacy Auto/on and deliberately chosen Google/on both start at ML Kit/off; deliberate post-migration opt-ins persist after relaunch; unrelated prefs/history/profiles remain.
- Verify Qwen and Whisper resume with partial files, exact-size partials, invalid old targets, HTTP 200/206/416, Content-Range mismatch and insufficient space; verify Android 15+ data-sync timeout stops foreground promptly with partials retained, the timeout reason is preserved, double-cancel keeps cleanup state, immediate Resume waits for the old writer to unwind, and service destruction cancels the active HTTP call. Test cancellation at the check→Call registration boundary, during blocked body/checksum/finalize, double-start explicit rejection/Toast, stale cancel intent with old request ID, queued cancel, and verify stale notifications/terminal dwell cannot overwrite or stop a newer generation.
- Verify model migration: copy skips `.part`/temp/custom files, preserves mtime, uses temp+atomic rename, aborts if a session starts, and complete hash-valid public/internal installations are selected over partial/corrupt same-size shadows (including Qwen verified fingerprint and multi-root hash fallback); custom Whisper import enforces >5 MB, size cap, ggml header magic, temp cleanup, and only then commits prefs.
- Rename/recovery timing: Stop during a live speaker rename still persists the completed session row; injected SQLite failure restores the previous voice-profile snapshot; stale dialog after clear/new session makes no profile/transcript changes; seek/gap boundaries reset SoundDetector buffering/cooldowns along with VAD.
- Verify Android on-device speech with missing language pack, installed pack, unsupported/fallback language, delayed support query, stop during preflight, repeated client/network/busy errors, airplane mode and Javanese/Sundanese locale selection (API 31–32 and 33+): deterministic failures and bounded retries terminate with clear messages; watchdog recovers hung providers; no cloud recognizer fallback; translation/output language behavior matches other engines.
- Android speech Stop race: speak then Stop before final callback; verify delayed final onResults is still saved/checkpointed before History final save. Test Stop during translation (success, timeout fallback original raw text, failure), duplicate callbacks, no active listener, and new session isolation after drain.
- Verify import timeline boundaries at 249/251/275/301 ms, backward PTS and sample-rate changes: decoder emits `discontinuity`, VAD flushes at the same boundary, offsets remain monotonic; test real AAC/Opus/WAV 44.1/48 kHz fixtures.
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

