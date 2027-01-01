# Notula — speech to text, instantly

**English** | [Bahasa Indonesia](README.id.md)

[![GitHub stars](https://img.shields.io/github/stars/kilvz/notula?style=flat)](https://github.com/kilvz/notula/stargazers)
[![Latest release](https://img.shields.io/github/v/release/kilvz/notula?style=flat)](https://github.com/kilvz/notula/releases)

An Android app (Kotlin + Jetpack Compose) that displays speech as text in real time, from the microphone or other apps' audio (video, voice notes, music) — with local **or** cloud transcription engines. Especially useful for Deaf and hard-of-hearing users following conversations, calls on speaker, classes, meetings, and videos.

## Download

- **Google Play:** https://play.google.com/store/apps/details?id=id.notula.app
- **Direct APK:** latest public build from [GitHub Releases](https://github.com/kilvz/notula/releases)

Free, no account needed. The Play version updates through Google Play; the GitHub APK updates from GitHub Releases.

## Issues & feature requests

Found a bug or have an idea (especially an accessibility improvement)? Please open an issue — the templates will guide you:
- [Bug report](https://github.com/kilvz/notula/issues/new?template=bug_report.md)
- [Feature request](https://github.com/kilvz/notula/issues/new?template=feature_request.md)

Please don't include API keys or personal data in reports.

## Features

- **Three audio sources**
  - Microphone (including calls played on speaker).
  - Other apps' audio via `AudioPlaybackCapture` (Android 10+).
  - Microphone + app audio at the same time, each line labelled by source.
- **First-run wizard** — an 8-step setup (starting with the spoken language) that walks through output language/translation, engine, model storage, audio source, permissions, and display options before first use.
- **Per-app filtering** — restrict playback capture to selected application UIDs. No Accessibility service is required. If no apps are selected, filtered capture is blocked. When several UIDs play together, captions are labelled mixed app audio; Android may assign a shared UID to multiple packages.
- **Floating captions (overlay)** — a bubble + caption panel on top of films/videos/other apps.
  - Turning on the overlay **starts recording immediately**.
  - **REC/STOP buttons on the overlay panel** (and long-pressing the bubble) to start/stop without opening Notula.
  - Appears automatically when switching from Notula to another app; hides automatically when Notula is opened.
  - **Panel size is resizable** by dragging the bottom-right corner (◢); the size is saved.
  - **Direct controls on the overlay**: **A− / A+** buttons (font smaller/bigger), **Aa** (next font), and **STOP/REC**.
  - **Text and panel background colors** can be chosen, plus background opacity, line count, text alignment, and drag position.
- **Transcription engines**
  - Local/offline: Whisper via whisper.cpp (99 languages). Choices: Tiny, Base Q5, Base, Small Q5, Small, Medium Q5, **Turbo Q5 (large-v3-turbo, best)**, Turbo FP16; you can also import your own `.bin`.
  - **Qwen3-ASR 0.6B (experimental)** via sherpa-onnx: 30+ languages including Indonesian, 0.6B int8 decoder (±940 MB, arm64, RAM ≥6 GB). It is heavier and slower than smaller Whisper models; Notula has not published a phone-specific Indonesian WER benchmark for this package. Marked **Experimental** in the UI; manual download, not part of auto-tuning.
  - **Device recommendation**: picks a model from RAM/SoC/performance without a long speed test.
  - Android on-device (`SpeechRecognizer`) — microphone only, Android 12+ and an installed on-device recognition service; never falls back to a network recognizer.
  - Cloud APIs with **your own key**: Groq, **Gemini 3 Flash** (limited free tier), OpenAI `gpt-transcribe`, ElevenLabs `scribe_v3`, Deepgram `nova-3`, and any OpenAI-compatible endpoint.
  - **Automatic model picker**: after you paste an API key, the model list is fetched directly from the provider (labelled Free/Recommended) — no manual typing needed.
- **Sound detection (on-device)** — YAMNet sound events (rain, doorbell, applause, dog barking, …) appear in the transcript as small sound markers with timing instead of confusing words. Toggleable, with a sensitivity slider.
- **Speaker recognition (opt-in)** — Notula labels voices as Male/Female from pitch, groups unknown speakers (Man 1, Woman 2, …), and lets you name recurring voices; named profiles are recognized in later sessions. Embeddings stay on-device.
- **App language (output)** — transcripts can be translated into your display language (Indonesian/English/Malay). Translation defaults to ML Kit on-device (language models require a one-time download). Choosing Google or Automatic explicitly enables transmission of text to Google Translate. Non-Latin text (Chinese, Russian, Arabic, Thai) is automatically converted to Latin script.
- **Audio file import** (wav/mp3/m4a/ogg/opus) for voice notes that cannot be captured directly.
- **Transcript typography**: 14 font choices (Inter, Poppins, Plus Jakarta, Space Grotesk, Lexend, Rubik, Nunito, Quicksand, JetBrains Mono, Lora, Merriweather, Playfair, Caveat + system) with size, weight, letter-spacing, and line-height controls.
- Automatic session history, copy/share, edge-to-edge dark mode, waveform animation, and a foreground-service notification.
- The overlay template can be accessed from the **Overlay** chip on the Transcript screen or the *Floating captions* section in Settings.

## Quick start

1. On first launch, complete the **wizard** (it starts with the spoken language), or go to **Settings → Transcription engine** and pick an engine.
   - **Local**: download a model (Base ±142 MB) once, then transcription runs without internet.
   - **API**: paste your API key; the model can be changed.
2. Pick a source mode on the Transcript screen: **Microphone / App audio / Mic + app**.
3. For app audio, Android shows a "record or cast" consent dialog — approve it.
4. To restrict app audio: enable **Filter apps** and choose them. Accessibility permission is not required.
5. Press the mic button to start/stop. Transcripts are saved automatically in **History**.

## Automatic fallback

While recording, Notula picks an engine that is actually available:

1. **Chosen engine** (e.g. a cloud engine) if the internet is available.
2. **Local Whisper** if the internet is down/unstable and a local model exists.
3. **Built-in Android on-device** (supported microphone-only devices) if no local model exists yet.

The fallback is shown as a **“Fallback mode”** banner on the Transcript screen and stays visible for the whole session. The default source mode is **Microphone**; for app-audio mode, falling back to Android is not used because Android can only recognize the microphone.

## Recommended engines (as of December 2026)

| Need | Choice |
| --- | --- |
| Free & fast | **Groq** `whisper-large-v3-turbo` (your own API key, free tier) — 20 req/min, 2,000/day, 8 hours of audio/day |
| Free, context-aware | **Gemini 3 Flash** (`gemini-3-flash-preview`) — free daily quota |
| Highest accuracy | **ElevenLabs Scribe v3** (`scribe_v3`) or **OpenAI** `gpt-transcribe` |
| Experimental local option | **Qwen3-ASR 0.6B** (experimental, ±940 MB, arm64 + RAM ≥6 GB) — slower/heavier, not phone-benchmarked |
| Offline/privacy | **Whisper large-v3-turbo Q5** (574 MB) on fast phones; Small Q5 (190 MB) for mid-range phones |
| No download | **Android on-device** (microphone only) |

## Automatic local model

On first launch on an unmetered network (Wi-Fi), Notula picks a model based on the **device profile**, not guesswork:

- Total **RAM**, **CPU core count**, **maximum frequency** (`cpufreq`), **SoC name** (`Build.SOC_MODEL`), **Media Performance Class** (Android 12+), and **dot-product/i8mm** instruction support (ARM64).
- Score 0–100 → Low/Fair/Medium/High class → starting model Tiny / Base Q5 / Small Q5 / Turbo Q5.
- That starting model is **downloaded then speed-tested** (±6 seconds of audio, two inference runs). If one chunk takes more than 7 seconds, the app automatically **falls back to the next model down**, tests again, and keeps only the chosen model.
- The result can be viewed in **Settings → Local model** (device profile, score, chosen model) and repeated via **Speed test & auto-pick**.

Can be turned off with the **Automatically download the best model** switch.

## Model storage location (survives updates)

- In the GitHub build, if the user grants **All files access**, models are stored in **`/sdcard/Notula/models`** (public).
  This folder is **not deleted** when the app is updated **or uninstalled**, so you never need to re-download.
- Without that permission, models are stored in the app's internal storage (lost if app data is cleared).
- Previously used locations are still detected; there is an **Allow** button on the Local card and automatic migration to the public folder after permission is granted.

## Background model downloads

- Whisper/Qwen downloads run in a **`dataSync` foreground service** with a **progress notification** (percent, MB, file name, Cancel button). Switching apps or locking the screen does not stop the download.
- Downloads use **HTTP Range** so they can be resumed (`Resume`) after a network drop; `.part` files are kept.
- Catalog model files are verified with **SHA-256** after download and before native loading. On mismatch the file is deleted and the status becomes “Checksum mismatch — download again”.
- The **Check model checksums** button re-verifies all installed models (Whisper + Qwen).
- Storage space is checked before downloading.

## Local model protection (anti-hang)

- Before using a local model, the app checks **available RAM** (model weight × 1.6 + 450 MB). Models that do not fit are skipped automatically and the best installed model that fits is chosen.
- Model files are validated against their **official size and SHA-256**; truncated or changed downloads are rejected before loading (prevents native aborts/app closures).
- Inference uses at most **2–3 threads** with background priority, and 1–2 second chunks are **merged** into 4–12 seconds so the CPU is not invoked repeatedly for 30-second windows.
- If RAM gets low while recording, the session is stopped with a clear message instead of crashing.

## Android system limitations (important)

- Recording other apps' audio requires **Android 10+** and the screen-capture permission. This is Android's official API; there is no other way without root.
- Source apps **may refuse** to share their audio (`allowAudioPlaybackCapture=false`). WhatsApp and some DRM players do this. The workaround: export/save the voice note as a file, then use **File → import audio**.
- **Voice calls** cannot be recorded directly by third-party apps. Use **Microphone** mode with the loudspeaker.
- Local transcription runs on-device: speed ±1–3× realtime depending on the phone's CPU. API mode is faster and more accurate for mixed languages.
- API mode sends audio chunks to the chosen provider over HTTPS. Local speech recognition does not upload audio. Translation sends text only when Google or Automatic is explicitly selected. Model downloads and update checks use the network.

## Build

Prerequisites: JDK 17, Android SDK Platform 37.2, Build Tools 37.0.0, NDK 27.3, CMake 3.22.1.

```bash
./gradlew :app:assembleGithubDebug -Pabi=arm64-v8a
./gradlew :app:assembleGithubRelease -Pabi=arm64-v8a
./gradlew :app:bundlePlayRelease -Pabi=arm64-v8a
```

Signing settings are read from an optional local `keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) — never commit keystores (`*.jks` is git-ignored). Tagged GitHub releases require `CI_KEYSTORE_B64`, `CI_KEYSTORE_PASSWORD`, `CI_KEY_PASSWORD`, and `CI_KEY_ALIAS` repository secrets. Use the existing signing identity to preserve upgrade compatibility. Play builds use the Play upload key and Play distribution.

Build output: `app/build/outputs/apk/github/release/` and `app/build/outputs/bundle/playRelease/`. Play flavor uses private model storage and removes broad package/storage permissions and GitHub update checks. See [validation and release checklist](docs/hardening-validation.md).

## Structure

```
app/src/main/
  cpp/                     whisper.cpp + JNI (whisper_jni.cpp)
  java/id/notula/app/
    capture/               Legacy app-detection code; capture now uses UID filtering
    core/                  models, preferences, state bus, session storage
    service/               recording & transcription foreground service
    stt/                   STT engines (local Whisper, APIs, VAD, file decoder)
    ui/                    Compose: Live, History, Settings, sheets
    util/                  WAV, resampler, time formatting
```

## ⭐ Star this repo

If Notula helps you — following conversations, calls, classes, or videos through live captions — please give the repo a ⭐ [star on GitHub](https://github.com/kilvz/notula/stargazers). It costs nothing, helps other people discover the project, and motivates continued development. Thank you!

## v1.58 privacy and release changes

- ML Kit offline is the default; Google/Automatic only after the user explicitly selects it. Upgrading from an older version resets saved legacy translation and speaker-matching choices once to ML Kit/off; users can opt back in deliberately and those new choices persist.
- App-audio filtering uses Android UIDs, with no Accessibility service. An empty selection blocks capture; packages sharing a UID are captured together.
- Custom servers require HTTPS; API keys and speaker embeddings are encrypted with Android Keystore. Imported custom model files are user-trusted and are not catalog-verified.
- History uses transactional SQLite checkpoints; legacy JSON is imported atomically and malformed legacy files are preserved without blocking new saves. Active sessions are read-only until final save. Explicit delete-all records its discard decision transactionally with the SQLite delete and reports partial legacy-file cleanup honestly.
- Cloud backup is disabled and backup/transfer exclusion rules are declared; some OEM phone-to-phone migration tools may still copy app data.
- Play builds use private model storage and omit broad storage/package permissions. GitHub builds keep optional public model storage.
- Test and release checklist: [hardening-validation.md](docs/hardening-validation.md).

## Component licenses

- whisper.cpp — MIT.
- sherpa-onnx — Apache-2.0.
- ONNX Runtime — MIT (including its ThirdPartyNotices).
- Google ML Kit — Google APIs Terms of Service.
- TensorFlow Lite / LiteRT and YAMNet (sound detection) — Apache-2.0.
- Google Fonts fonts — SIL Open Font License 1.1.
- This app's code was created specifically for the Notula project.
- Full consolidated notice texts are bundled in the app (`app/src/main/assets/third_party_notices.txt`) and shown under Settings → About → Component licenses.
- Native libraries: whisper.cpp is vendored from source under `app/src/main/cpp/whisper.cpp` (v1.7.6 / a8d002c retained subset); sherpa-onnx v2.0.3 and ONNX Runtime v1.28.2 ship as prebuilt binaries in `app/src/main/jniLibs/` (see `docs/native-provenance.md`).
