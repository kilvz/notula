package id.notula.app

import android.app.Application
import android.content.Context
import id.notula.app.core.AppCtx
import id.notula.app.core.History
import id.notula.app.core.ModelPaths
import id.notula.app.core.PrefsStore
import id.notula.app.core.SessionStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

class NotulaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        installCrashLogger()
        History.store = SessionStore(this)
        History.prefs = PrefsStore(this)
        History.voices = id.notula.app.stt.VoiceStore(this)
        // Scope aplikasi terkelola (bukan GlobalScope). Migrasi model dan muat
        // profil suara berurutan dalam satu Deferred, jadi tidak balapan;
        // pemanggil lain bisa menunggu initJob bila perlu.
        initJob = appScope.async {
            runCatching { History.voices.load() }
            migrateToPublicOnce(applicationContext)
        }
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { id.notula.app.core.Diagnostics.writeCrash(applicationContext, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        /** Scope seumur proses aplikasi; SupervisorJob agar satu kegagalan
         *  tidak membatalkan pekerjaan latar lain. */
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        var initJob: Deferred<Unit>? = null
            private set

        private val migrateStarted = AtomicBoolean(false)

        /**
         * Migrasi model ke folder publik, sekali saja per sesi proses.
         * Guard bersama ini dipakai startup (NotulaApp) dan ON_RESUME
         * (AppRoot), jadi keduanya tidak pernah menyalin paralel. Bila folder
         * publik belum aktif, guard tidak dikonsumsi — resume berikutnya
         * setelah izin diberikan masih bisa menjalankannya.
         */
        suspend fun migrateToPublicOnce(context: Context) {
            val appCtx = context.applicationContext
            val active = withContext(Dispatchers.IO) { ModelPaths.isPublicActive() }
            if (!active) return
            if (!migrateStarted.compareAndSet(false, true)) return
            try {
                val done = withContext(Dispatchers.IO) { ModelPaths.migrateToPublic(appCtx) }
                if (!done) migrateStarted.set(false)
            } catch (e: CancellationException) {
                migrateStarted.set(false)
                throw e
            } catch (e: Exception) {
                // Gagal: izinkan percobaan lagi pada resume berikutnya.
                migrateStarted.set(false)
            }
        }
    }
}
