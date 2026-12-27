# Changelog

## 1.58 (unreleased)
- Private translation defaults and HTTPS-only cloud endpoints; no network Android speech fallback.
- UID filtering, bounded audio queue, final VAD flush, cancellation and capture-time offsets.
- Incremental SQLite history, streaming imports and encrypted voice embeddings.
- Catalog model checksum validation and separate GitHub/Play builds.
- Pull request tests, lint and verified signing.

## 1.23
- Public build without an embedded API key.
- Update checker from GitHub Releases.
- Changelog on the About screen.

## 1.22
- App (output) language setting + on-device ML Kit translation.
- Non-Latin (Chinese/Russian/Arabic) text automatically becomes Latin script.

## 1.21
- Delete button in the chip row; clearing history also clears the transcript screen.
- File-import section removed from Settings (the File chip is enough).

## 1.20
- Fixed the wrong Qwen banner; replaced a broken character (ñ).

## 1.19
- Models stored in /Notula/models (survives updates & uninstall).
- Removed the automatic speed test.

## 1.18
- One combined model list (Whisper + Qwen); clearer Qwen status.

## 1.17
- Background downloads + progress notification; Range resume; SHA-256 verification.

## 1.43
- Fixed: a model stored in the chosen folder is now actually used for transcription instead of silently falling back to Android speech recognition.
- Storage switching while a session is running no longer risks a crash.

## 1.42
- Fixed crashes when changing/downloading models while transcription is running - the app now asks you to stop first.
- Device profile is cached so tapping around during a session no longer stalls the UI.
- Overlay service hardened: no crash if the overlay permission is revoked or the app is in the background.

## 1.41
- Fixed: models that already exist in the chosen folder (including a models/ subfolder) are detected instead of downloaded again.
- Choosing the model folder now scans it and stops a download that is already running.
- Clearer warning when the folder permission was lost (e.g. after uninstall), with a rescan button.

## 1.40
- The selected language is now truly forced through to Whisper, Qwen, and the cloud APIs.
- Clear markers for non-speech sounds in history and exported text.
- Warning when trying to switch mode while transcription is running.
- Engine card can be collapsed - only the active engine is shown.
- Tapping the language chip on the main screen opens Settings directly at the Audio language card.
- System bar icons are always light over the app's dark background.
- 8-step onboarding wizard on first launch (starting with language choice).

## 1.39
- Overlay captions follow the newest line automatically; resize grip stays attached.
- Speaker recognition more tolerant for short segments; duplicate-profile fix.

## 1.38
- More tolerant diarization + adjustable grouping sensitivity.

## 1.37
- Fixed a native crash in speaker recognition; diagnostics screen added.

## 1.36
- Fixed crash when recording a voice profile during transcription; safer overlay resize.

## 1.35
- Light diarization: unknown speakers are split and labelled automatically.

## 1.34
- Speaker recognition: male/female labels from pitch + named voice profiles.

## 1.33
- Overlay circle transparency is adjustable.

## 1.32
- New overlay with a small floating circle and expanding caption panel.

## 1.31
- Default translation via Google + sound-label fixes.

## 1.29
- Always-translate default + Indonesian sound labels.

## 1.27
- Model selection downgrade-only + RAM monitor.

## 1.26
- Automatic permission checks.

## 1.25
- Full-width single-row source chips.
