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

    @Volatile private var lastRegisterAt = 0L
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

    fun hasAccess(context: Context): Boolean {
        val allowed = appOpsAllowed(context)
        // Satu-satunya cara aplikasi muncul di halaman "App usage data"
        // sistem adalah dengan pernah memanggil queryUsageStats/queryEvents.
        // Lakukan hanya bila izin BELUM diberikan (workaround chicken-and-egg).
        if (!allowed) {
            val now = System.currentTimeMillis()
            if (now - lastRegisterAt > 30_000L) {
                lastRegisterAt = now
                runCatching {
                    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE)
                        as? UsageStatsManager
                    usm?.queryUsageStats(
                        UsageStatsManager.INTERVAL_DAILY,
                        now - 24 * 60 * 60 * 1000L,
                        now
                    )
                    usm?.queryEvents(now - 60_000L, now)
                }
            }
        }
        return allowed
    }

    fun currentPackage(context: Context): String? {
        if (!hasAccess(context)) {
            // Izin dicabut: jangan biarkan sumber aplikasi lama tertinggal di UI.
            lastSeenPkg.set(null)
            cached.set(null)
            lastPollElapsed = 0L
            Tracker.clear()
            return null
        }
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        if (pm != null && !pm.isInteractive) {
            // Layar mati: jangan pertahankan paket foreground terakhir.
            lastSeenPkg.set(null)
            cached.set(null)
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
            as? UsageStatsManager ?: return lastSeenPkg.get()
        val from = if (lastQueryAt in 1L..now) (lastQueryAt - 2_000L).coerceAtLeast(0L)
            else now - 2 * 60 * 60 * 1000L
        lastPollElapsed = elapsed
        lastQueryAt = now
        val events = runCatching { usm.queryEvents(from, now) }
            .getOrNull() ?: return lastSeenPkg.get()
        val ev = UsageEvents.Event()
        var pkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED &&
                ev.packageName != null &&
                ev.packageName != context.packageName &&
                ev.packageName != "com.android.systemui"
            ) {
                pkg = ev.packageName
            }
        }
        if (pkg != null) lastSeenPkg.set(pkg)
        return pkg ?: lastSeenPkg.get()
    }

    fun currentSource(context: Context): SourceApp? {
        val pkg = currentPackage(context) ?: return null
        cached.get()?.let { if (it.pkg == pkg) return it }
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
