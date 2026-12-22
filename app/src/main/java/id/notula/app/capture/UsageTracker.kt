package id.notula.app.capture

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import id.notula.app.core.SourceApp
import java.util.concurrent.atomic.AtomicReference

/**
 * Alternatif patuh Play Store untuk deteksi aplikasi foreground.
 *
 * Versi GitHub memakai AccessibilityService; varian Play tidak memakai
 * layanan aksesibilitas sama sekali. Sebagai gantinya, aplikasi meminta
 * **Usage Access** (izin khusus yang diberikan pengguna di
 * Pengaturan → Aplikasi → Akses khusus → Penggunaan) lalu membaca event
 * `ACTIVITY_RESUMED` terakhir dari [UsageStatsManager]. Hanya nama paket
 * aplikasi terdepan yang dipakai — tidak ada konten layar dan tidak ada
 * daftar semua aplikasi.
 */
object UsageTracker {

    /** Cache atomik satu objek: pasangan pkg+label tidak pernah tercampur. */
    private val cached = AtomicReference<SourceApp?>(null)

    /** Paket foreground terakhir yang teramati (fallback sesi panjang). */
    private val lastSeenPkg = AtomicReference<String?>(null)
    /** Activity terakhir pada paket tersebut, untuk membuang STOPPED terlambat. */
    private val lastSeenClass = AtomicReference<String?>(null)

    @Volatile private var lastRegisterAt = -1L
    @Volatile private var lastPollElapsed = 0L
    @Volatile private var lastQueryAt = 0L

    private fun appOpsAllowed(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private val nudgeLock = Any()

    fun hasAccess(context: Context, allowNudge: Boolean = true): Boolean {
        val allowed = appOpsAllowed(context)
        // Cek izin tetap murah (AppOps). Nudge agar aplikasi muncul di halaman
        // "App usage data" dilakukan di luar main thread (binder IPC berat).
        if (!allowed && allowNudge) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val start = synchronized(nudgeLock) {
                if (lastRegisterAt < 0L || nowElapsed - lastRegisterAt > 30_000L) {
                    lastRegisterAt = nowElapsed
                    true
                } else false
            }
            val now = System.currentTimeMillis()
            if (start) {
                val appCtx = context.applicationContext
                runCatching {
                    Thread({
                        runCatching {
                            val usm = appCtx.getSystemService(Context.USAGE_STATS_SERVICE)
                                as? UsageStatsManager
                            usm?.queryUsageStats(
                                UsageStatsManager.INTERVAL_DAILY,
                                now - 24 * 60 * 60 * 1000L,
                                now
                            )
                            usm?.queryEvents(now - 60_000L, now)
                        }
                    }, "notula-usage-nudge").apply { isDaemon = true }.start()
                }
            }
        }
        return allowed
    }

    @Synchronized
    fun currentPackage(context: Context): String? {
        if (!hasAccess(context)) {
            // Izin dicabut: jangan biarkan sumber aplikasi lama tertinggal di UI.
            lastSeenPkg.set(null)
            lastSeenClass.set(null)
            cached.set(null)
            lastPollElapsed = 0L
            lastQueryAt = 0L
            Tracker.clear()
            return null
        }
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
        if (runCatching { km?.isKeyguardLocked == true }.getOrDefault(false)) {
            // Layar kunci: tanpa ACTIVITY_RESUMED baru, jangan pakai riwayat lama.
            lastSeenPkg.set(null)
            lastSeenClass.set(null)
            cached.set(null)
            lastPollElapsed = 0L
            lastQueryAt = 0L
            Tracker.clear()
            return null
        }
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        if (pm != null && !pm.isInteractive) {
            // Layar mati: jangan pertahankan paket foreground terakhir.
            lastSeenPkg.set(null)
            lastSeenClass.set(null)
            cached.set(null)
            lastPollElapsed = 0L
            lastQueryAt = 0L
            Tracker.clear()
            return null
        }
        // Throttle pakai jam monoton; perubahan jam dinding mundur tidak
        // boleh membekukan deteksi.
        val elapsed = SystemClock.elapsedRealtime()
        val prevElapsed = lastPollElapsed
        if (prevElapsed > 0L && elapsed - prevElapsed < 750L) return lastSeenPkg.get()
        val now = System.currentTimeMillis()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE)
            as? UsageStatsManager
        if (usm == null) {
            // Fail-closed: tanpa layanan usage, paket foreground tidak terverifikasi.
            lastSeenPkg.set(null)
            lastSeenClass.set(null)
            cached.set(null)
            lastPollElapsed = 0L
            lastQueryAt = 0L
            Tracker.clear()
            return null
        }
        val prevQueryAt = lastQueryAt
        val from = if (prevQueryAt in 1L..now) (prevQueryAt - 2_000L).coerceAtLeast(0L)
            else now - 2 * 60 * 60 * 1000L
        val events = runCatching { usm.queryEvents(from, now) }.getOrNull()
        if (events == null) {
            // Jangan majukan penanda waktu saat query gagal: event dalam
            // rentang ini harus ikut terbaca pada percobaan berikutnya.
            lastSeenPkg.set(null)
            lastSeenClass.set(null)
            cached.set(null)
            Tracker.clear()
            return null
        }
        lastPollElapsed = elapsed
        lastQueryAt = now
        val ev = UsageEvents.Event()
        var activePkg: String? = null
        var activeClass: String? = null
        var explicitClear = false
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            val name = ev.packageName
            val cls = ev.className
            when (ev.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> if (name != null) {
                    // Termasuk Notula/SystemUI: jangan pertahankan paket allowlist
                    // lama saat pengguna beralih ke aplikasi lain.
                    activePkg = name
                    activeClass = cls
                    explicitClear = false
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val staleSameAppActivity = if (activePkg != null) {
                        activeClass != null && cls != null && cls != activeClass
                    } else if (name != null && name == lastSeenPkg.get()) {
                        val lastCls = lastSeenClass.get()
                        lastCls != null && cls != null && cls != lastCls
                    } else false
                    if (!staleSameAppActivity && name != null &&
                        (name == activePkg || (activePkg == null && name == lastSeenPkg.get()))
                    ) {
                        activePkg = null
                        activeClass = null
                        explicitClear = true
                    }
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    activePkg = null
                    activeClass = null
                    explicitClear = true
                }
            }
        }
        if (activePkg != null) {
            lastSeenPkg.set(activePkg)
            lastSeenClass.set(activeClass)
            return activePkg
        }
        if (explicitClear) {
            lastSeenPkg.set(null)
            lastSeenClass.set(null)
            cached.set(null)
            Tracker.clear()
            return null
        }
        return lastSeenPkg.get()
    }

    @Synchronized
    fun currentSource(context: Context): SourceApp? {
        val pkg = currentPackage(context) ?: return null
        cached.get()?.let { cachedApp ->
            if (cachedApp.pkg == pkg) {
                Tracker.setForeground(cachedApp)
                return cachedApp
            }
        }
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        val app = SourceApp(pkg, label)
        cached.set(app)
        Tracker.setForeground(app)
        return app
    }
}
