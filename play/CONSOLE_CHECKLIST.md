# Play Console Checklist — Notula (agent-side work done; this part is manual)

> **Status snapshot 2026-12-07 (v1.40) — submitted for review.** Check Play
> Console for the latest release/review state. All forms were filled via the
> user's real Firefox browser (Marionette): Privacy policy, Ads, Sign-in
> details, Content rating, Target audience (13+), Advertising ID,
> Government, Financial, Health, Trader, FGS (4 types + videos). Price: Free;
> category: Productivity; contact: zeth@kilv.my.id. The production release was
> created from bundle 41 (1.40) with EN/ID release notes and 178 countries
> (177 + rest of world), then **Submit 13 changes for review** from Publishing
> overview — status: "Your changes are now in review". Internal testing stays
> Active with the Interns tester list (18).
> Next: monitor the review outcome in Console/email; if approved, the
> production release (full rollout) publishes following the review decision.


Already done by the agent (no need to repeat):
- AAB v1.40 (41) uploaded to the **Internal testing** track via API, status completed.
- Listing text en-US + id applied. 512 icon, 1024×500 feature graphic, and 6 screenshots (1080×2160) uploaded to the listing.
- Privacy Policy live: https://kilvz.github.io/notula/privacy-policy.html
- Data Safety table & reviewer instructions: `PLAY_STORE.md`.

## 1. Internal testing → Testers (so it can be installed)
Release management → Testing → Internal testing → **Testers** → add your/tester
emails → save. Share the opt-in link with testers.

## 2. Data Safety — DONE via API (2026-12-07)
Submitted using `applications.dataSafety` with the CSV `play/data-safety.csv`:
only Voice or sound recordings + Other user-generated content (transcripts),
both collected+shared only when the user chooses a cloud speech engine
  (Local model uses on-device ML Kit; if Google (online) translation is
  selected, transcript text—not audio—is sent to Google Translate; if the
  optional Gemini cloud engine is chosen, Gemini translates inside the same
  cloud request),
optional (fully offline possible), purpose App functionality,
encrypted in transit = Yes, deletion mechanism = Yes, account creation = None.
There is no API endpoint for Content rating, Target audience, FGS
declaration, pricing/countries, and the tester list — those parts stay
manual in Console.
- Data encrypted in transit: **Yes** (all HTTPS; cleartext only localhost).
- Data can be deleted by users: **Yes** — delete sessions/history & clear keys
  in the app, or uninstall. Provide a contact email for deletion requests.
- Independent security review: **No**.

| Data type | Collected | Shared | Processed on-device | Purpose | Deletable |
|---|---|---|---|---|---|
| Audio (voice recordings) | Yes | Only if the user picks their own cloud engine (BYOK) — sent to that provider | Yes (local default) | App functionality | Yes |
| Transcript text | Yes (when cloud STT or Google translation is chosen) | Only to the user-chosen cloud STT provider (Gemini may translate in that same request); if Google (online) translation is selected, text (not audio) goes to Google Translate | Yes (on-device ML Kit when Local model is selected; Google/Gemini online only when selected) | App functionality | Yes |
| Imported audio files | Yes | Same as audio above | Yes | App functionality | Yes |
| User API keys | Yes (stored encrypted on-device) | No (only as a credential to the user's chosen provider) | — | App functionality | Yes |
| Device/ad IDs, location, messages, contacts/files | No | — | — | — | — |
| Analytics/crash SDKs | None | — | — | — | — |

## 3. Content rating & target audience
- IARC questionnaire: every content category **No** (violence/sexual/
  gambling/drugs/profanity/etc.), user-to-user interaction **No**, location
  sharing **No**, digital purchases **No**.
- Target audience: **13–17 and 18+** (Teens and up). Not designed for children
  under 13. Families program: leave the default (no need to enroll).

## 4. Other declarations
- Ads declaration: **No**, this app contains no ads.
- Government app: **No**.
- App access: the app **has no login** — follow the reviewer instructions in
  `PLAY_STORE.md` (the local path without an API key covers core features).

## 5. Foreground service (FGS) declaration + videos
For each type, write the following reason and attach the matching video
(files in `play/graphics/` in the repo, or from the `play-v1.40` pre-release):

- **microphone** — "User-initiated real-time speech-to-text. The microphone
  foreground service runs only while the user is recording a transcription
  session, with a persistent notification shown for the whole session."
  Video: `fgs-microphone.mp4` (start recording → Recording status → stop).
- **mediaProjection** — "Captures audio from other apps (video, voice notes,
  music) for transcription. Android's system consent dialog is shown on
  every session before capture starts; the service stops when the user
  stops the session."
  Video: `fgs-appaudio.mp4` (pick App audio mode → system Share-entire-screen
  dialog → recording runs → stop).
- **dataSync** — "Downloads speech-recognition models chosen by the user,
  with a progress notification while downloading."
  (No dedicated clip; the model download is visible from the app's download
  notification. If asked for an example, screen-record downloading the
  Base Q5 model from Settings → Transcription engine.)
- **specialUse** — "Optional floating-caption overlay (`OverlayService`)
  shown over other apps while the user records; subtype:
  `Floating caption overlay shown over other apps while transcribing`."
  Declare `FOREGROUND_SERVICE_SPECIAL_USE` in the Console FGS form.
  Demo video: tap **Overlay**, grant "display over other apps", start a
  caption session, show captions floating above another app, then stop from
  the overlay STOP button.

Extra evidence if a reviewer asks: `fgs-notification-shade.png`
(the "Notula is listening" FGS notification in the notification shade).

## 6. Pricing & countries
- Price: **Free**. Countries: all countries (default) unless you want to limit them.

## 7. After all forms are complete
Internal testing can be shared with testers right away. For **production**
on a new personal account, Google requires closed testing with 20 testers
for 14 days first — run that via the Closed testing track after internal
testing is done.
