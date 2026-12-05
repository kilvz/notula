package id.notula.app.core

/** Holder singleton agar service dan UI memakai store yang sama. */
object History {
    lateinit var store: SessionStore
    lateinit var prefs: PrefsStore
    lateinit var voices: id.notula.app.stt.VoiceStore
}
