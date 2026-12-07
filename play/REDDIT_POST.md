# Reddit post draft — Notula for Deaf / hard-of-hearing users

## Recommended title

I built a free Android app that live-captions spoken conversations — offline, no account, no ads

Alternatives:
- Free offline live captions on Android for conversations, calls on speaker, and other apps' audio
- Notula: real-time speech-to-text captions (mic + other apps' audio) that runs fully on your phone

## Post body (copy-paste)

Hi everyone — I'm the developer of **Notula**, a free Android app that turns speech into live captions in real time. I wanted to share it here because following spoken conversation is exactly what it's built for, and I'd genuinely value feedback from Deaf and hard-of-hearing users on whether it actually helps in real situations.

**What it can caption:**
- **People talking around you** — point the mic at a conversation (family dinner, meetings, appointments, lectures, worship) and read along live
- **Audio from other apps** — videos, voice notes, and music playing on the phone (Android 10+ with the system capture consent)
- **Both at once** — mic + app audio, with each line labelled by source
- **Phone calls on speaker** — put the call on speaker and use mic mode (direct call recording isn't possible on Android, so speaker + mic is the workaround)

**Things designed for real conversations:**
- Speaker labels ("Woman 1", "Man 2", ...) and you can give recurring voices names so you can tell who's speaking in a group
- Non-speech sounds are marked as sounds instead of words — e.g. *(sound: doorbell)*, *(sound: applause)* — so a laugh or a knock doesn't appear as confusing text
- Floating caption overlay that sits on top of other apps/videos, resizable, with adjustable font size and colors
- You can force the spoken language (99 languages supported) so short words aren't mis-detected, and optionally translate captions into your preferred language

**Privacy / offline:**
- Transcription can run **fully on-device** with local Whisper/Qwen models — after a one-time model download (≈60–150 MB) it works offline, with no account, no ads, and no analytics
- Cloud engines are optional and bring-your-own-key only; audio is only sent anywhere if you deliberately choose a cloud engine

**Honest limitations:**
- Android only for now
- Accuracy depends on noise, distance, and language — it's a captioning aid, not a replacement for interpreters or professional CART
- Some apps block their audio from being captured (DRM, some voice notes/calls), and direct phone-call audio can't be captured — speaker + mic mode is the alternative
- It's speech-to-text only — it doesn't translate sign language

**Links:**
- Google Play: [PASTE PLAY STORE LINK WHEN LIVE]
- GitHub (source + APK): https://github.com/kilvz/notula/releases
- Demo: [optional — attach a short screen recording of a real-time conversation]

It's free, and I'm actively improving it, so if you try it I'd love to hear: where did it work well for you, and where did it fall short? Your feedback will directly shape what I build next.

Thanks for reading!

## Short version (for r/Android, r/accessibility, app subs)

**Notula — free live captions on Android (offline, no account/ads)**

Real-time speech-to-text for conversations around you, calls on speaker, and other apps' audio. Floating caption overlay, speaker labels, sound-event markers (doorbell, applause…), 99 languages with forced-language mode + optional translation. Runs fully on-device with local Whisper/Qwen models. Android only, free.

Google Play: [LINK] · GitHub: https://github.com/kilvz/notula
Feedback from Deaf/HOH users especially welcome — what works, what doesn't?

## Posting tips
- Post to r/deaf first, read its self-promo rules, and disclose you're the developer (the draft above already does).
- Attach a 15–30s screen recording of a real two-person conversation being captioned live — that demo sells it better than text.
- Don't cross-post the identical text to many subs on the same day (spam filters); adapt the opening line per subreddit.
- Replace the Google Play placeholder only after the production release is approved/live; until then link the GitHub release APK.
