package id.notula.app

import android.app.Application
import id.notula.app.core.AppCtx
import id.notula.app.core.History
import id.notula.app.core.PrefsStore
import id.notula.app.core.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NotulaApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        installCrashLogger()
        History.store = SessionStore(this)
        History.prefs = PrefsStore(this)
        History.voices = id.notula.app.stt.VoiceStore(this)
        appScope.launch {
            // Load small encrypted profile data before any large model migration
            // so early edits cannot race an uninitialized store.
            try { History.voices.load() } catch (_: Throwable) {}
            try { id.notula.app.core.ModelPaths.migrateToPublic(applicationContext) } catch (_: Throwable) {}
        }
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { id.notula.app.core.Diagnostics.writeCrash(applicationContext, error) } catch (_: Throwable) {}
            previous?.uncaughtException(thread, error)
        }
    }
}
