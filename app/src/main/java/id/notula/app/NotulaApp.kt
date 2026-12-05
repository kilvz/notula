package id.notula.app

import android.app.Application
import id.notula.app.core.AppCtx
import id.notula.app.core.History
import id.notula.app.core.PrefsStore
import id.notula.app.core.SessionStore
import kotlinx.coroutines.launch

class NotulaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        installCrashLogger()
        History.store = SessionStore(this)
        History.prefs = PrefsStore(this)
        History.voices = id.notula.app.stt.VoiceStore(this)
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { id.notula.app.core.ModelPaths.migrateToPublic(applicationContext) }
            runCatching { History.voices.load() }
        }
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { id.notula.app.core.Diagnostics.writeCrash(applicationContext, error) }
            previous?.uncaughtException(thread, error)
        }
    }
}
