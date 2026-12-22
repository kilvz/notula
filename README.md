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
- **Per-app filtering** — only transcribe audio from apps you choose. Foreground-app detection uses **Usage Access** (granted by you in system Settings; no Accessibility Service and no screen-content access). The picker lists launchable apps via scoped `<queries>` (the non-Play build also queries installed apps where Android package visibility permits) and is searchable.
- **Floating captions (overlay)** — a bubble + caption panel on top of films/videos/other apps.
  - Turning on the overlay from the transcript screen **starts recording immediately** (enabling it from Settings only shows the overlay).
  - **REC/STOP buttons on the overlay panel** (and long-pressing the bubble) to start/stop without opening Notula.
  - Appears automatically when switching from Notula to another app; hides automatically when Notula is opened.
  - **Panel size is resizable** by dragging the bottom-right corner (◢); the size is saved.
  - **Direct controls on the overlay**: **A− / A+** buttons (font smaller/bigger), **Aa** (next font), and **STOP/REC**.
  - **Text and panel background colors** can be chosen, plus background opacity, line count, text alignment, and drag position.
- **Transcription engines**
  - Local/offline: Whisper via whisper.cpp (99 languages). Choices: Tiny, Base Q5, Base, Small Q5, Small, Medium Q5, **Turbo Q5 (large-v3-turbo, best)**, Turbo FP16; you can also import your own `.bin`.
  - **Qwen3-ASR 0.6B (experimental)** via sherpa-onnx: 30+ languages including Indonesian, 0.6B int8 decoder (±940 MB, arm64, RAM ≥6 GB). 2026 benchmarks show Indonesian WER ±5.0% vs Whisper large-v3-turbo ±8.8%, but it is slower and heavier. Marked **Experimental** in the UI; manual download, not part of auto-tuning.
  - **Device recommendation**: picks a starting model from device RAM/SoC/performance class — no long synthetic benchmark is required.
  - Android on-device (`SpeechRecognizer`) — instant, free, microphone only; uses the device's offline on-device recognizer (Android 12+ capable devices only).
  - Cloud APIs with **your own key**: Groq, **Gemini 3 Flash** (limited free tier), OpenAI `gpt-transcribe`, ElevenLabs `scribe_v3`, Deepgram `nova-3`, and any OpenAI-compatible endpoint (HTTPS required; localhost/127.0.0.1/::1 may use HTTP).
  - **Automatic model picker**: after you paste an API key, the model list is fetched directly from the provider (labelled Free/Recommended) — no manual typing needed.
- **Sound detection (on-device)** — YAMNet sound events (rain, doorbell, applause, dog barking, …) appear in the transcript as small sound markers with timing instead of confusing words. Toggleable, with a sensitivity slider.
- **Noise reduction / voice isolation (experimental, optional)** — on-device GTCRN, DPDFNet, or VoxLock models can clean speech before recognition; downloads are verified and cancelled safely.
- **Microphone sensitivity (50–300%)** and speech-hallucination filtering (e.g. stray "system" on silence/noise).
- **Speaker recognition** — Notula labels voices as Male/Female from pitch, groups unknown speakers (Man 1, Woman 2, …), and lets you name recurring voices; named profiles are recognized in later sessions. Embeddings stay on-device.
- **Output language (translation)** — Indonesian/English/Malay, separate from the app display language (Indonesian/English). Transcripts can be translated with **Local model (ML Kit)** fully on-device (the language model downloads once over an unmetered network, such as Wi-Fi) or **Google (online)** (transcript text, never audio, is sent to Google Translate; local ML Kit is the fallback). With Always translate off, only non-Latin text (Chinese, Russian, Arabic, Thai) is translated into the Latin-script output language. If you choose the optional Gemini cloud engine, Gemini translates inside that same cloud request when translation is enabled.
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
4. To restrict to specific apps: enable **Restrict to specific apps** and choose them (requires **Usage Access**, which you grant in system Settings via the button in the app).
5. Press the mic button to start/stop. Transcripts are saved automatically in **History**.

## Automatic fallback

While recording, Notula picks an engine that is actually available:

1. **Chosen engine** (e.g. a cloud engine) if the internet is available.
2. **Local Whisper** if the internet is down/unstable and a local model exists.
3. **Built-in Android on-device** (microphone mode only) when an on-device speech recognizer is available and no local model exists yet.

The fallback is shown as a **“Fallback mode”** banner on the Transcript screen and stays visible for the whole session. The default source mode is **Microphone**; for app-audio mode, falling back to Android is not used because Android can only recognize the microphone.

## Recommended engines (as of December 2026)

| Need | Choice |
| --- | --- |
| Free & fast | **Groq** `whisper-large-v3-turbo` (your own API key, free tier) — 20 req/min, 2,000/day, 8 hours of audio/day |
| Free, context-aware | **Gemini 3 Flash** (`gemini-3-flash-preview`) — free daily quota |
| Highest accuracy | **ElevenLabs Scribe v3** (`scribe_v3`) or **OpenAI** `gpt-transcribe` |
| Best local accuracy | **Qwen3-ASR 0.6B** (experimental, ±940 MB, arm64 + RAM ≥6 GB) — Indonesian WER ±5.0% |
| Offline/privacy | **Whisper large-v3-turbo Q5** (574 MB) on fast phones; Small Q5 (190 MB) for mid-range phones |
| No download | **Android on-device** (microphone only; requires the device's offline on-device speech recognizer, Android 12+) |

## Automatic local model

On first launch on an unmetered network (Wi-Fi), Notula picks a model based on the **device profile**, not guesswork:

- Total **RAM**, **CPU core count**, **maximum frequency** (`cpufreq`), **SoC name** (`Build.SOC_MODEL`), **Media Performance Class** (Android 12+), and **dot-product/i8mm** instruction support (ARM64).
- Score 0–100 → Low/Fair/Medium/High class → starting model Tiny / Base Q5 / Small Q5 / Turbo Q5.
- The starting model recommended by that device profile is downloaded automatically when **Automatically download the best model** is enabled (unmetered network for the first auto-download).
- You can view the device profile and pick/replace models anytime in **Settings → Local model**.

Can be turned off with the **Automatically download the best model** switch.

## Model storage location (survives updates)

- Models are stored in the app's internal storage by default, in the app-specific folder on the SD card (`Android/data/id.notula.app/files`), or in a folder you pick yourself with the system folder picker (SAF). The Google Play build requests no All-files-access permission; the GitHub/non-Play APK declares `MANAGE_EXTERNAL_STORAGE` only to read/write the optional public `/sdcard/Notula/models` folder (you can still use internal, app-specific, or SAF storage).
- Internal/app-specific files survive app updates but are removed on uninstall; files in a folder you picked via SAF remain in that folder until you delete them.
- Downloads are staged internally first and copied to the chosen location with size + SHA-256 verification. For SAF storage, the verified internal staging copy is retained and used when supported (it also consumes internal space).

## Background model downloads

- Whisper/Qwen/speaker/noise-reduction model downloads run in a **`dataSync` foreground service** with progress notifications (percent, MB, file name, Cancel button). Switching apps or locking the screen does not stop these downloads.
- Downloads use **HTTP Range** so they can be resumed (`Resume`) after a network drop; `.part` files are kept.
- Every file is verified with **SHA-256** against the official checksum after completion. On mismatch the file is deleted and the status becomes “Checksum mismatch — download again”.
- The **Check model checksums** button re-verifies installed Whisper and Qwen models; speaker and noise-reduction models are verified when opened/downloaded.
- Storage space is checked before downloading.

## Local model protection (anti-hang)

- Before using a local model, the app checks **available RAM** (model weight × 1.6 + 450 MB). Models that do not fit are skipped automatically and the best installed model that fits is chosen.
- Model files are validated against their **exact official size** and **SHA-256**; truncated or modified downloads are rejected before loading (prevents native aborts/app closures).
- Inference uses at most **2–3 threads** with background priority, and 1–2 second chunks are **merged** into 4–12 seconds so the CPU is not invoked repeatedly for 30-second windows.
- If RAM gets low while recording, the session is stopped with a clear message instead of crashing.

## Android system limitations (important)

- Recording other apps' audio requires **Android 10+** and the screen-capture permission. This is Android's official API; there is no other way without root.
- Source apps **may refuse** to share their audio (`allowAudioPlaybackCapture=false`). WhatsApp and some DRM players do this. The workaround: export/save the voice note as a file, then use **File → import audio**.
- **Voice calls** cannot be recorded directly by third-party apps. Use **Microphone** mode with the loudspeaker.
- Local transcription runs on-device: speed ±1–3× realtime depending on the phone's CPU. API mode is faster and more accurate for mixed languages.
- API mode sends audio chunks to the chosen provider. Local mode sends no audio; transcript text is only sent to Google Translate if **Google (online)** translation is selected (model/language downloads still use the network). If the optional Gemini cloud engine is selected, Gemini translates inside that same cloud request; with Always translate off, non-Latin text still needs translation to a Latin-script output language, which uses Google Translate when Google (online) is selected.

## Build

Prerequisites: JDK 17, Android SDK 36 (`compileSdk = 36`), NDK 27.3, CMake 3.22.

```bash
./gradlew :app:assembleDebug          # debug APK
./gradlew :app:assembleRelease        # release APK (signed if keystore.properties exists)
./gradlew :app:bundleRelease -Pplay=true   # Play AAB (needs keystore-play.properties)
```

Signing settings are read from an optional local `keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); Play bundle builds use optional `keystore-play.properties` — never commit keystores (`*.jks` is git-ignored). CI release tag signing requires both repository secrets `CI_KEYSTORE_B64` and `CI_KEYSTORE_PASSWORD`. Privacy policy: https://kilvz.github.io/notula/privacy-policy.html

Build output APK: `app/build/outputs/apk/release/app-release.apk` when signed by `keystore.properties`, otherwise `app-release-unsigned.apk`; CI tags rename it to `notula-<tag>-arm64-v8a.apk` after signing (required on release tags).

## Structure

```
app/src/main/
  cpp/                     whisper.cpp + JNI (whisper_jni.cpp)
  jniLibs/                 prebuilt sherpa-onnx / ONNX Runtime native libraries
  assets/                  bundled YAMNet labels and third-party license text
  java/id/notula/app/
    capture/               App detection (Usage Access; no Accessibility Service)
    core/                  models, preferences, state bus, session storage
    overlay/               floating caption overlay service
    service/               recording, transcription & download foreground services
    stt/                   STT engines (local Whisper/Qwen, APIs, VAD, file decoder)
    ui/                    Compose: Live, History, Settings, sheets
    update/                GitHub release/update checker
    util/                  WAV, resampler, time formatting, hash, drawables
  java/com/k2fsa/sherpa/onnx/  vendored sherpa-onnx Kotlin bindings
```

## ⭐ Star this repo

If Notula helps you — following conversations, calls, classes, or videos through live captions — please give the repo a ⭐ [star on GitHub](https://github.com/kilvz/notula/stargazers). It costs nothing, helps other people discover the project, and motivates continued development. Thank you!

## Component licenses

- whisper.cpp — MIT.
- sherpa-onnx — Apache-2.0.
- ONNX Runtime — MIT.
- Google ML Kit — Google Terms of Service.
- TensorFlow Lite / LiteRT (YAMNet sound detection) — Apache-2.0.
- AndroidX / Jetpack Compose, Kotlin, OkHttp, Apache Commons Compress, Google Guava, Material Icons — Apache-2.0.
- AudioSet labels — CC BY 4.0 (dataset) / CC BY-SA 4.0 (ontology and Indonesian translation).
- Downloadable models — Whisper (MIT), Qwen3-ASR, 3D-Speaker CAM++, VoxLock, DPDFNet (Apache-2.0), GTCRN (MIT).
- Google Fonts fonts — SIL Open Font License 1.1.
- Full license texts and attributions: `app/src/main/assets/licenses.txt`.
- This app's code was created specifically for the Notula project.
- Native libraries: whisper.cpp is vendored from source under `app/src/main/cpp/whisper.cpp`; sherpa-onnx and ONNX Runtime ship as prebuilt binaries in `app/src/main/jniLibs/` (see their upstream releases for provenance).
