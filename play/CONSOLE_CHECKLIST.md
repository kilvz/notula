# Play Console Checklist — Notula

> **Status snapshot 2026-12-22 (source v1.60).** Check Play Console for the
> live listing/review state. No upload to Google Play is performed automatically
> by this repository; older notes referenced a v1.40/bundle 41 submission
> (2026-12-07), so re-verify every Console form against the current v1.60
> behavior before publishing.

## 1. Reviewer access (no account needed)

1. Open the app → grant microphone permission if prompted.
2. Settings → Transcription engine → Local → download a model (Base Q5
   ≈60 MB or Base ≈142 MB) once.
3. Back on the main screen → microphone button → speak → STOP: transcript
   appears. All builds (Play and direct APK) can also import audio files via
   the File button in the chip row.
4. Optional floating captions: from the transcript screen tap Overlay, grant
   "display over other apps" and screen-capture consent if prompted; recording
   starts automatically, show captions over another app, stop from the overlay.
5. Optional per-app audio filtering: enable Restrict to specific apps, pick apps, and grant
   Usage Access in system Settings; without it filtered app-audio capture
   fails closed. The Play build never requests `MANAGE_EXTERNAL_STORAGE`.
6. Optional speaker recognition: Settings → Speakers → Voice profiles → download
   the speaker model, record a sample, name the speaker. Embeddings stay
   encrypted on-device.
7. Cloud engines are optional BYOK: OpenAI, Groq, Gemini, ElevenLabs, Deepgram,
   or a custom HTTPS server configured in Settings → Transcription engine →
   engine configuration. No demo key is embedded.

## 2. Data Safety (verify against the live form and `PLAY_STORE.md`)

- Data collected/shared depends on the user's own choices:
  - **Audio / voice recordings**: collected/shared only when a cloud STT engine
    is selected; audio chunks go to the user-chosen cloud STT provider (or their
    own custom server). Local engines and Android on-device STT process on-device.
  - **Transcript text** (including imported audio transcripts): processed
    on-device by default (ML Kit when Local model is selected). If Google (online)
    translation is selected, transcript text—never audio—is sent to Google
    Translate even when speech recognition is local. If Gemini cloud engine is
    selected, Gemini may translate inside that same Gemini request. When Always
    translate is off, non-Latin text is still translated to a Latin-script output
    language, which uses Google Translate when Google (online) is selected.
  - **User API keys**: user-entered, stored encrypted with Android Keystore;
    transmitted only as authentication headers to the provider the user chooses.
    Pasting a key also triggers a model-list request directly to that provider.
  - **Voice profiles (optional)**: on-device only, encrypted with Android Keystore;
    not collected or shared.
  - **Foreground app package (optional Usage Access)**: on-device only; no screen
    content; not collected or shared.
  - **Imported audio files**: same handling as audio above (local or chosen cloud
    provider); supported in both Play and direct-APK builds.
  - **Other files / device IDs / location / contacts / messages**: no.
  - **Analytics/crash SDKs**: none. Local crash diagnostics are never uploaded
    automatically.
- Data encrypted in transit: **Yes** (HTTPS; cleartext only localhost).
- Users can request deletion: **Yes** — delete sessions/history, voice profiles,
  models, or API keys in the app, or uninstall; contact
  zeth@kilv.my.id for deletion requests. Data already sent to third-party
  providers is subject to their retention/deletion policies.
- Data safety CSV export in repo: `play/data-safety.csv` (regenerated from the
  Console form; do not treat old CSV rows as automatic approval of current
  wording).

## 3. Content rating & target audience

- IARC questionnaire: every content category **No** (violence/sexual/gambling/
  drugs/profanity/etc.), user-to-user interaction **No**, location sharing **No**,
  digital purchases **No**.
- Target audience: **13–17 and 18+** (Teens and up). Not designed for children
  under 13. Families program: leave default.

## 4. Other declarations

- Ads: **No**. App access: **no login**; reviewer instructions above suffice.
- Government app: **No**.
- FGS declarations: microphone (recording), mediaProjection (app-audio capture
  with per-session system consent), dataSync (model downloads), specialUse
  (optional floating caption overlay with declared subtype
  `Floating caption overlay shown over other apps while transcribing`).
- Demo videos/graphics: generate locally with `scripts/make_play_graphics.py`
  and upload in Console; generated media is not committed to the source tree.

## 5. Pricing & countries

- Price: **Free**. Countries: all countries (default) unless deliberately restricted.
- New personal Play accounts may require closed testing before production —
  follow the current requirements shown in Play Console.
