package id.notula.app.capture

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import id.notula.app.core.SourceApp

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

    @Volatile private var cachedPkg: String? = null
    @Volatile private var cachedLabel: String? = null

    @Volatile private var lastRegisterAt = 0L

    fun hasAccess(context: Context): Boolean {
        // Satu-satunya cara aplikasi bisa muncul di halaman "App usage data"
        // sistem adalah dengan pernah memanggil queryUsageStats/queryEvents.
        // Tanpa panggilan itu pengguna tidak bisa menemukan Notula untuk
        // memberikan izin (bug chicken-and-egg). Panggil ringan berkala.
        val now = System.currentTimeMillis()
        if (now - lastRegisterAt > 30_000L) {
            lastRegisterAt = now
            runCatching {
                val usm = context.getSystemService(Context.USAGE_STATS_SERVICE)
                    as? UsageStatsManager
                val stats = usm?.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    now - 24 * 60 * 60 * 1000L,
                    now
                )
                val evCount = runCatching {
                    var c = 0
                    val evs = usm?.queryEvents(now - 60 * 60 * 1000L, now)
                    val e = UsageEvents.Event()
                    while (evs != null && evs.hasNextEvent()) {
                        evs.getNextEvent(e); c++
                    }
                    c
                }.getOrElse { -1 }
                android.util.Log.d(
                    "UsageTracker",
                    "register query stats=${stats?.size} events=$evCount"
                )
            }.onFailure {
                android.util.Log.d("UsageTracker", "register query failed: $it")
            }
        }
        return runCatching {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            ) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun currentPackage(context: Context): String? {
        // Jangan return awal hanya karena !hasAccess: queryEvents di bawah
        // tetap dipanggil (registrasi ke daftar izin sistem) dan akan kosong
        // bila izin belum diberikan.
        hasAccess(context)
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE)
            as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(now - 10 * 60 * 1000L, now) }
            .getOrNull() ?: return null
        val ev = UsageEvents.Event()
        var pkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED &&
                ev.packageName != context.packageName
            ) {
                pkg = ev.packageName
            }
        }
        android.util.Log.d("UsageTracker", "currentPackage=$pkg")
        return pkg
    }

    fun currentSource(context: Context): SourceApp? {
        val pkg = currentPackage(context) ?: return null
        val cached = cachedLabel
        if (pkg == cachedPkg && cached != null) return SourceApp(pkg, cached)
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        cachedPkg = pkg
        cachedLabel = label
        return SourceApp(pkg, label)
    }
}
