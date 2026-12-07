# Notula — speech to text, instantly

An Android app (Kotlin + Jetpack Compose) that displays speech as text in real time, from the microphone or other apps' audio (video, voice notes, music), using a local transcription engine **or** a premium API.

## Features

- **Three audio sources**
  - Microphone (including calls on speaker).
  - Other apps' audio via `AudioPlaybackCapture` (Android 10+).
  - Microphone + app audio at the same time.
- **Per-app filtering** — only transcribe audio from apps you choose (uses an Accessibility Service to know the foreground app). The list contains **all installed apps** and is searchable.
- **Floating captions (overlay)** — a bubble + caption panel on top of films/videos/other apps.
  - Turning on the overlay **starts recording immediately**.
  - **REC/STOP buttons on the overlay panel** (and long-pressing the bubble) to start/stop without opening Notula.
  - Appears automatically when switching from Notula to another app; hides automatically when Notula is opened.
  - **Panel size is resizable** by dragging the bottom-right corner (◢); the size is saved.
  - **Direct controls on the overlay**: **A− / A+** buttons (font smaller/bigger), **Aa** (next font), and **STOP/REC**.
  - **Text and panel background colors** can be chosen (black, navy, purple, maroon, green, grey, white), plus background opacity, line count, text alignment, and drag position.
- **Transcription engines**
  - Local/offline: Whisper via whisper.cpp (99 languages). Choices: Tiny, Base Q5, Base, Small Q5, Small, Medium Q5, **Turbo Q5 (large-v3-turbo, best)**, Turbo FP16; you can also import your own `.bin`.
  - **Qwen3-ASR 0.6B (experimental)** via sherpa-onnx: 30+ languages including Indonesian, 0.6B int8 decoder (±940 MB, arm64, RAM ≥6 GB). 2026 benchmarks show Indonesian WER ±5.0% vs Whisper large-v3-turbo ±8.8%, but it is slower and heavier. Marked **Experimental** in the UI; manual download, not part of auto-tuning.
  - **Device recommendation**: picks a model from RAM/SoC/performance without a long speed test.
- (Legacy) Automatic best-model detection: the app tests every downloaded model with a sample voice clip, computes WER (accuracy) and speed, then picks the best for that device.
  - Android on-device (`SpeechRecognizer`) — instant, free, microphone only.
  - **Built-in** — the app's **built-in model** (whisper-large-v3-turbo via a Groq endpoint, using an internal key). No API key needed; internet only. The default engine.
  - **Groq** remains available as a **separate provider**: paste your own API key, choose a model, and use your own quota.
  - Other APIs: **Gemini 3 Flash** (limited free tier), OpenAI `gpt-transcribe`, ElevenLabs `scribe_v3`, Deepgram `nova-3`, and any OpenAI-compatible endpoint.
  - **Automatic model picker**: after you paste an API key, the model list is fetched directly from the provider (labelled Free/Recommended) — no manual typing needed.
- **App language (output)** — transcripts can be translated into the display language (Indonesian/English/Malay). Non-Latin text (Chinese, Russian, Arabic, Thai) is automatically converted to Latin script. Translation uses **on-device ML Kit**: free, no API key, and offline after a one-time ±30 MB model download.
- **Audio file import** (wav/mp3/m4a/ogg/opus) for voice notes that cannot be captured directly.
- **Transcript typography**: 14 font choices (Inter, Poppins, Plus Jakarta, Space Grotesk, Lexend, Rubik, Nunito, Quicksand, JetBrains Mono, Lora, Merriweather, Playfair, Caveat + system) with size, weight, letter-spacing, and line-height controls.
- Automatic session history, copy/share, edge-to-edge dark mode, waveform animation, and a foreground-service notification.
- The overlay template can be accessed from the **Overlay** chip on the Transcript screen or the *Floating captions* section in Settings.

## Quick start

1. Open **Settings → Transcription engine**, pick an engine.
   - **Local**: download a model (Base ±142 MB) once, then transcription runs without internet.
   - **API**: paste your API key; the model can be changed.
2. Pick a source mode on the Transcript screen: **Microphone / App audio / Mic + app**.
3. For app audio, Android shows a "record or cast" consent dialog — approve it.
4. To restrict to specific apps: enable **Filter apps** and choose them (requires Accessibility permission; opened via the button in settings).
5. Press the mic button to start/stop. Transcripts are saved automatically in **History**.

## Automatic fallback

While recording, Notula picks an engine that is actually available:

1. **Chosen engine** (e.g. Built-in) if the internet is available.
2. **Local Whisper** if the internet is down/unstable and a local model exists.
3. **Built-in Android** (microphone mode only) if no local model exists yet.

The fallback is shown as a **“Fallback mode”** banner on the Transcript screen and stays visible for the whole session. The default source mode is **Microphone**; for app-audio mode, falling back to Android is not used because Android can only recognize the microphone.

## Recommended engines (as of December 2026)

| Need | Choice |
| --- | --- |
| Free & fast | **Built-in / Groq** `whisper-large-v3-turbo` — 20 req/min, 2,000/day, 8 hours of audio/day |
| Free, context-aware | **Gemini 3 Flash** (`gemini-3-flash-preview`) — free daily quota |
| Highest accuracy | **ElevenLabs Scribe v3** (`scribe_v3`) or **OpenAI** `gpt-transcribe` |
| Best local accuracy | **Qwen3-ASR 0.6B** (experimental, ±940 MB, arm64 + RAM ≥6 GB) — Indonesian WER ±5.0% |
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

- If the user grants **All files access**, models are stored in **`/sdcard/Notula/models`** (public).
  This folder is **not deleted** when the app is updated **or uninstalled**, so you never need to re-download.
- Without that permission, models are stored in the app's internal storage (lost if app data is cleared).
- Previously used locations are still detected; there is an **Allow** button on the Local card and automatic migration to the public folder after permission is granted.

## Background model downloads

- Whisper/Qwen downloads run in a **`dataSync` foreground service** with a **progress notification** (percent, MB, file name, Cancel button). Switching apps or locking the screen does not stop the download.
- Downloads use **HTTP Range** so they can be resumed (`Resume`) after a network drop; `.part` files are kept.
- Every file is verified with **SHA-256** against the official checksum after completion. On mismatch the file is deleted and the status becomes “Checksum mismatch — download again”.
- The **Check model checksums** button re-verifies all installed models (Whisper + Qwen).
- Storage space is checked before downloading.

## Local model protection (anti-hang)

- Before using a local model, the app checks **available RAM** (model weight × 1.6 + 450 MB). Models that do not fit are skipped automatically and the best installed model that fits is chosen.
- Model files are validated against their **official size** (±2%); truncated downloads are rejected before loading (prevents native aborts/app closures).
- Inference uses at most **2–3 threads** with background priority, and 1–2 second chunks are **merged** into 4–12 seconds so the CPU is not invoked repeatedly for 30-second windows.
- If RAM gets low while recording, the session is stopped with a clear message instead of crashing.

## Android system limitations (important)

- Recording other apps' audio requires **Android 10+** and the screen-capture permission. This is Android's official API; there is no other way without root.
- Source apps **may refuse** to share their audio (`allowAudioPlaybackCapture=false`). WhatsApp and some DRM players do this. The workaround: export/save the voice note as a file, then use **File → import audio**.
- **Voice calls** cannot be recorded directly by third-party apps. Use **Microphone** mode with the loudspeaker.
- Local transcription runs on-device: speed ±1–3× realtime depending on the phone's CPU. API mode is faster and more accurate for mixed languages.
- API mode sends audio chunks to the chosen provider. Local mode sends nothing.

## Build

Prerequisites: JDK 17, Android SDK 34, NDK 27.3, CMake 3.22.

```bash
gradle :app:assembleDebug          # debug APK
gradle :app:assembleRelease        # signed release APK
```

Signing configuration lives in `app/build.gradle.kts` and is read from `keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Replace the keystore before public distribution.

Build output APK: `app/build/outputs/apk/release/app-release.apk`.

## Structure

```
app/src/main/
  cpp/                     whisper.cpp + JNI (whisper_jni.cpp)
  java/id/notula/app/
    capture/               Accessibility service + app tracker
    core/                  models, preferences, state bus, session storage
    service/               recording & transcription foreground service
    stt/                   STT engines (local Whisper, APIs, VAD, file decoder)
    ui/                    Compose: Live, History, Settings, sheets
    util/                  WAV, resampler, time formatting
```

## Component licenses

- whisper.cpp — MIT.
- Google Fonts fonts — SIL Open Font License 1.1.
- This app's code was created specifically for the Notula project.
