# Play Store Release Notes — Notula

This document supports filling out Play Console (App access, Data Safety,
foreground service declaration) and reviewer testing. This variant is built
with:

```
./gradlew :app:bundleRelease -Pplay=true
```

The result is an AAB signed with the upload keystore in
`keystore-play.properties` (local file, not committed). ABIs in the bundle:
`arm64-v8a` + `x86_64`.

## Reviewer access instructions (no account needed)

The app **has no login**. Core functionality can be tested without any API key:

1. Open the app → grant microphone permission if prompted.
2. Download a local model (internet required once): **Settings → Transcription
   engine → Local**, download **Base Q5 (≈60 MB)** or **Base (≈142 MB)**, wait
   for completion.
3. Back on the main screen → big microphone button → speak → tap STOP.
   The transcript appears on screen. Audio file import is also available via
   the **File** button in the chip row (both Play and direct APK).
4. Floating captions: from the transcript screen tap **Overlay**, grant
   "display over other apps" (and screen-capture consent if prompted).
   Recording starts automatically and the overlay appears; drag the circle to
   move it and drag the grip at the panel's bottom-right corner to resize it.
5. Per-app restriction (optional): enable "Restrict to specific apps" in
   Settings → Audio source, pick apps from the list, then grant **Usage
   access** if prompted (system settings). Without that permission filtered
   app-audio capture fails closed (it asks for Usage Access and records no
   app audio rather than transcribing unfiltered audio).
6. Speaker recognition (optional): download the voice-recognition model in
   **Settings → Speakers → Voice profiles** (±30 MB, once). Recordings get
   automatic "Male/Female Voice" labels; tap a label on a transcript line to
   name the person, and that name is recognized in later sessions.

### Cloud engines (optional, BYOK)

The OpenAI/Groq/Gemini/ElevenLabs/Deepgram/own-server engines are
*bring-your-own-key*: they work only after the tester enters their own key in
**Settings → Transcription engine → engine configuration**. A custom server
must use HTTPS (localhost / 127.0.0.1 / ::1 may use HTTP for on-device servers). No demo key is
embedded in the app. Steps to create a free key: Groq (console.groq.com/keys) or
Google AI Studio (aistudio.google.com/apikey). Reviewers can skip all cloud
engines; the local path above covers all core functionality. Android built-in
on-device speech recognition (microphone only, where the device supports it) is
another free no-key option.

### Foreground services (for the demo video)

- **microphone**: mic recording sessions show a "Recording & transcription"
  notification while running.
- **mediaProjection**: "App audio" mode asks for the system screen-capture
  consent every session before the service notification appears.
- **dataSync**: model-download notification while models download.
- **specialUse**: the optional floating-caption overlay (`OverlayService`) is a
  caption bubble/panel displayed over other apps while the user records;
  declare `FOREGROUND_SERVICE_SPECIAL_USE` with subtype
  `Floating caption overlay shown over other apps while transcribing`.
  Demo video: from the transcript screen tap **Overlay**, grant "display over
  other apps" (recording starts automatically), switch to another app to show
  captions floating above it, and stop from the overlay STOP button.

## Data Safety form summary

| Data type | Collected | Shared | Processed on-device | For ads | User-deletable |
|---|---|---|---|---|---|
| Audio (voice recordings) | Yes (only when a cloud STT engine is selected) | Audio chunks are sent only to the user-chosen cloud STT provider (or their custom server) | Yes (default for local engines and Android on-device STT) | No | Yes (delete session / uninstall) |
| Transcript text | Yes (when cloud STT is selected, or Google online translation sends it) | Cloud STT replies stay between the app and the user's chosen provider; if Google (online) translation is selected, transcript text (never audio) is sent to Google Translate even when speech recognition is local; Gemini may translate inside the same Gemini request | Yes (default on-device ML Kit translation; Google/Gemini online only when selected) | No | Yes (local text; provider copies follow their policies) |
| Imported audio files | Yes (only when a cloud STT engine is selected) | Only to the cloud STT provider the user themselves chooses | Yes (default for local engines) | No | Yes |
| User API keys (BYOK) | Yes (entered by user, stored encrypted on-device; used to contact the user-chosen provider for model list and transcription requests) | Only to the provider the user selects (auth header; also requests that provider's model list) | Stored encrypted on-device; used only for the chosen provider | No | Yes (clear the key in settings) |
| Device/ad IDs | No | — | — | — | — |
| Voice-profile embeddings (optional) | No (on-device only, stored encrypted with Android Keystore) | No | Yes | No | Yes (delete profile / uninstall) |
| Foreground app package (Usage Access, optional) | No (on-device only; no screen content) | No | Yes | No | Yes (revoke Usage Access / uninstall) |
| Analytics/crash SDKs | None | — | — | — | — |

- Imported audio files are declared under **Audio (voice or sound recordings)** in the Data Safety form; no separate Files and docs category is declared because only audio content is processed.
- Data encrypted in transit: **Yes** (HTTPS; cleartext only for localhost).
- Privacy policy: https://kilvz.github.io/notula/privacy-policy.html

## Play variant vs GitHub build differences

- No GitHub update checking/downloading (updates via Google Play).
- No `MANAGE_EXTERNAL_STORAGE`; the non-Play/GitHub APK declares it only for
  the optional public `/sdcard/Notula/models` folder (other storage choices
  remain internal, app-specific, or user-picked SAF).
- Model locations are user-chosen: app internal storage (default), the app
  folder on the SD card (`Android/data`), or a folder picked via the system
  SAF folder picker (persistent per-folder grant, no
  `MANAGE_EXTERNAL_STORAGE`). Downloads are staged internally first, then
  copied to the chosen location; when used, models load from the staged
  internal copy (copied once, then reused).
- No accessibility service and no `QUERY_ALL_PACKAGES` permission.
  The app list for audio-source filtering uses `<queries>` for launchable apps
  (ACTION_MAIN/LAUNCHER), speech-recognition services, and PROCESS_TEXT
  handlers; the direct-APK build additionally queries installed apps where
  Android package visibility permits.
  Foreground-app detection uses **Usage Access** granted by the user in
  system Settings (without reading screen content); without that permission
  filtered app-audio capture fails closed and does not record app audio
  (unfiltered microphone/app-audio capture is unaffected).
- Sound detection (YAMNet) runs via LiteRT, the successor of TensorFlow
  Lite. The LiteRT native libraries used here already support 16 KB page
  size, so the feature remains available without blocking Play release
  requirements.
- Targets Android 16 (API 36); all native libraries verified 16 KB aligned
  in the bundle.
