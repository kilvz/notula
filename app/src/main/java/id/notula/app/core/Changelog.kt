package id.notula.app.core

/** Change history shown on the About screen. */
object Changelog {
    data class Entry(val version: String, val notes: List<String>)

    val entries = listOf(
        Entry(
            "1.60", listOf(
                "Output language translation now offers Local model (ML Kit, on-device) and Google (online); non-Latin transcript text is converted to the Latin-script output language, and Gemini cloud translation is handled inside the Gemini request without double translation",
                "Android on-device speech recognition honors the selected language/locale and offline language-pack handling",
                "Voice profiles are encrypted at rest with Android Keystore; session history and API keys remain encrypted with atomic local backups excluded from cloud backup",
                "Play build uses SAF/internal storage without all-files access; direct-APK build keeps optional /sdcard/Notula/models access; model verification, download cancellation/abort, overlays, diagnostics, updates, and foreground-service types hardened",
                "Noise-reduction and speaker-model downloads run through the foreground download service; voice segmenting keeps a short pre-roll and smooth level meter",
                "Further audit hardening: custom-server API keys bound to their origin, atomic history trimming/backups, safer foreground-service downloads, improved VAD/scene handling, accessibility/localization fixes, and updated LiteRT/Guava dependencies",
                "Bug fixes and stability improvements"
            )
        ),
        Entry(
            "1.59", listOf(
                "Internal hardening, test coverage and documentation alignment leading up to 1.60; no separate public build was published for this version"
            )
        ),
        Entry(
            "1.58", listOf(
                "API keys are only stored encrypted; session history is encrypted, written atomically with a backup, and protected by a lock",
                "Downloads can be cancelled/resumed safely with SHA-256 verification, HTTP 416 handling, and space checks",
                "Safer custom server URL validation (HTTPS), Gemini API keys via header, and update links restricted to official GitHub hosts",
                "Capture/overlay foreground services, crash logging, local model ordering, API error handling, and many crash/leak fixes across the app"
            )
        ),
        Entry(
            "1.57", listOf(
                "Filtered common speech-recognition hallucinations such as \"system\" appearing as a transcript line on noisy or silent audio"
            )
        ),
        Entry(
            "1.56", listOf(
                "New setting: Microphone sensitivity (50–300%) — boosts or cuts the mic input before sound detection and transcription; useful for quiet voices or clipping audio",
                "Noise reduction model downloads can be cancelled and resumed properly, show an extracting status for VoxLock, and refresh to 'model ready' immediately when done"
            )
        ),
        Entry(
            "1.55", listOf(
                "Noise reduction phase 2 (experimental, optional models): pick between GTCRN (0.5 MB), DPDFNet (10 MB, higher quality) and VoxLock voice isolation (74 MB, keeps the main speaker and removes other voices; heavy on CPU/battery)"
            )
        ),
        Entry(
            "1.54", listOf(
                "New (experimental): Noise reduction — on-device GTCRN model (0.5 MB, downloaded separately) cleans speech before speaker recognition and transcription, for noisy places; toggle in Settings"
            )
        ),
        Entry(
            "1.53", listOf(
                "Local model now starts loading in the background when recording starts, with a clear 'Loading local model…' notice — the first spoken words no longer look like the app is unresponsive"
            )
        ),
        Entry(
            "1.52", listOf(
                "Waveform now follows the actual audio in real time (fast response, smooth movement) and keeps animating gently while recording even when there is no sound"
            )
        ),
        Entry(
            "1.51", listOf(
                "Sound detection labels now follow the Output language setting instead of the app language"
            )
        ),
        Entry(
            "1.50", listOf(
                "New: separate App language setting (System / English / Indonesia) in Settings and the first-run wizard"
            )
        ),
        Entry(
            "1.49", listOf(
                "Speaker separation is faster to compare and no longer creates endless new speaker labels in long sessions",
                "Fixed: stopping a session no longer gets stuck — the speech engine is closed on the right thread, a model in use is released only after the running transcription finishes, and the Stop button shows progress immediately",
                "Fixed: recording no longer stops by itself a few seconds after it starts",
                "The app language now follows the spoken (audio) language setting, and the remaining untranslated texts are localized"
            )
        ),
        Entry(
            "1.48", listOf(
                "Much lighter live screen: waveform and timer no longer recompose the whole transcript, amplitude updates are throttled, and animations stop while idle",
                "Model/storage checks are cached instead of being re-queried on every redraw",
                "Interface text no longer re-reads the device locale hundreds of times per frame"
            )
        ),
        Entry(
            "1.47", listOf(
                "Android on-device engine now uses the offline recognizer when available, with the right language format",
                "Permission loss or an unsupported language now ends the session cleanly instead of retrying forever"
            )
        ),
        Entry(
            "1.46", listOf(
                "Importing an audio file while live recording is now blocked with a message instead of running two engines at once",
                "Qwen and speaker-model downloads are also blocked during a session",
                "Remaining English translations completed (progress and dialog texts)"
            )
        ),
        Entry(
            "1.45", listOf(
                "English/Indonesian localization extended to wizard subtitles and step counter, mode labels and the live banner"
            )
        ),
        Entry(
            "1.44", listOf(
                "Main interface available in English and Indonesian (automatic by device language)",
                "Unit tests and stricter CI: releases can no longer ship unsigned by accident",
                "Bug-report and feature-request links in Settings > About"
            )
        ),
        Entry(
            "1.43", listOf(
                "Fixed: a model stored in the chosen folder is now actually used for transcription instead of silently falling back to Android speech recognition",
                "Storage switching while a session is running no longer risks a crash"
            )
        ),
        Entry(
            "1.42", listOf(
                "Fixed crashes when changing/downloading models while transcription is running — the app now asks you to stop first",
                "Device profile is cached so tapping around during a session no longer stalls the UI",
                "Overlay service hardened: no crash if the overlay permission is revoked or the app is in the background"
            )
        ),
        Entry(
            "1.41", listOf(
                "Fixed: models that already exist in the chosen folder (including a models/ subfolder) are detected instead of downloaded again",
                "Choosing the model folder now scans it and stops a download that is already running",
                "Clearer warning when the folder permission was lost (e.g. after uninstall), with a rescan button",
                "SD card option now says the files are removed on uninstall"
            )
        ),
        Entry(
            "1.40", listOf(
                "Google Play variant: targets Android 16 with 16 KB page-size device support",
                "No all-files-access permission; app list & audio-source detection comply with Play policy",
                "User API keys are now encrypted on-device",
                "Components license menu in Settings > About",
                "Model storage choice: internal, SD card, or a folder you pick (SAF)",
                "Sound detection is back on Google Play via LiteRT (16 KB aligned)",
                "Updates through Google Play (not GitHub)",
                "Onboarding wizard on first launch (starting with language choice)"
            )
        ),
        Entry(
            "1.39", listOf(
                "Overlay: captions automatically follow the newest line while transcribing (scroll up to read earlier lines)",
                "Fixed the stray overlay resize handle: the grip now always stays attached to the panel's bottom-right corner",
                "Resetting overlay size (double-tap the handle) no longer jumps back to the top line",
                "Speaker recognition is more tolerant for short segments; male profiles don't match female voices",
                "Silent/too-quiet sample recordings are rejected so they don't pollute voice profiles",
                "Fixed duplicate profiles when renaming speakers in transcripts + crash protection for embedding dimensions",
                "Mic+app mode: audio chunks from different sources are no longer mixed into one batch"
            )
        ),
        Entry(
            "1.38", listOf(
                "Diarization: one person no longer splits into Man 1 / Man 2 / Man 3 easily",
                "Diarization threshold lowered to 42% and is adjustable (Settings > Speakers > Grouping sensitivity)",
                "Clusters are compared against all samples of a voice, not just the average",
                "Clearly different male and female voices are no longer merged into one label"
            )
        ),
        Entry(
            "1.37", listOf(
                "Major fix: crash (SIGSEGV) in speaker recognition — wrong native stream type",
                "Speaker labels & voice profiles now actually work",
                "Diagnostics: see why the app last closed (native crash, out of memory, etc.)",
                "Size + checksum verification for the speaker-recognition model"
            )
        ),
        Entry(
            "1.36", listOf(
                "Crash fix when recording a voice sample while transcription is still running",
                "Voice profile recording now asks you to stop transcription first",
                "Safer speaker-engine shutdown when a session stops",
                "Overlay: more reliable resizing, panel can't leave the screen",
                "Double-tap the resize grip to restore the overlay size"
            )
        ),
        Entry(
            "1.35", listOf(
                "Light diarization: unknown speakers are automatically split into Man 1, Woman 2, Person 1, …",
                "Name one line and all lines from the same speaker get named too",
                "Can be turned off: Settings > Speakers > Group unknown speakers"
            )
        ),
        Entry(
            "1.34", listOf(
                "Recognize speakers: automatic Male/Female voice labels from pitch",
                "Voice profiles: name a speaker in the transcript and the app learns from that sample",
                "Other lines with a similar voice get named too; labels appear in transcript & overlay"
            )
        ),
        Entry(
            "1.33", listOf("Overlay circle transparency is adjustable")
        ),
        Entry(
            "1.32", listOf(
                "New overlay: a small transparent circle stays on screen above other apps",
                "Text panel expands from the circle with a smooth animation"
            )
        ),
        Entry(
            "1.31", listOf("Fixed sound-label terms (child speech = child's voice, etc.)")
        ),
        Entry(
            "1.30", listOf(
                "On-device ML Kit translation is the default, with Google Translate still selectable",
                "Automatic sound labels in Indonesian (521 labels)",
                "Incompatible-Kotlin build warning removed"
            )
        ),
        Entry(
            "1.29", listOf(
                "Translation always on by default so transcripts are fully Indonesian",
                "More complete sound labels in Indonesian"
            )
        ),
        Entry(
            "1.28", listOf(
                "Short Chinese/Russian text is still translated (script-based detection)",
                "Translation takes time to download its model the first time"
            )
        ),
        Entry(
            "1.27", listOf(
                "Model choice is no longer auto-escalated (only downgraded)",
                "Clear fallback from Qwen to Whisper with a visible note",
                "RAM monitoring & safe stop before crashing"
            )
        ),
        Entry(
            "1.26", listOf(
                "Automatic permission checks when the app opens/resumes",
                "App permissions card + request-permission buttons"
            )
        ),
        Entry(
            "1.25", listOf("Five source chips in one full-width row (equal width)")
        ),
        Entry(
            "1.24", listOf(
                "On-device sound detection (YAMNet): rain, knocks, applause, etc.",
                "Sounds appear in small text with timing, can be turned off"
            )
        ),
        Entry(
            "1.23", listOf(
                "Public build without an embedded API key",
                "Update checker from GitHub Releases",
                "Changelog on the About screen"
            )
        ),
        Entry(
            "1.22", listOf(
                "App (output) language + on-device ML Kit translation",
                "Chinese/Russian/Arabic non-Latin text is automatically translated into the Latin-script output language"
            )
        ),
        Entry(
            "1.21", listOf(
                "Delete button in the chip row",
                "Clearing history also clears the transcript screen",
                "File-import section removed from Settings"
            )
        ),
        Entry(
            "1.20", listOf(
                "Fixed the wrong Qwen banner",
                "Fixed an arrow character that displayed incorrectly"
            )
        ),
        Entry(
            "1.19", listOf(
                "Models stored in /Notula/models (survives updates & uninstall)",
                "Removed the automatic speed test"
            )
        ),
        Entry(
            "1.18", listOf(
                "One combined model list (Whisper + Qwen)",
                "Clearer Qwen download status"
            )
        ),
        Entry(
            "1.17", listOf(
                "Background downloads + progress notification",
                "HTTP Range resume + SHA-256 verification"
            )
        ),
        Entry(
            "1.16", listOf("Checksums, resumable downloads, correct ACTIVE badge")
        )
    )
}
