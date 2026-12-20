package id.notula.app.capture

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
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
                // Panggilan ringan saja untuk registrasi; jangan iterasi
                // seluruh event (mahal, dan hasilnya hanya untuk log).
                usm?.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    now - 24 * 60 * 60 * 1000L,
                    now
                )
                usm?.queryEvents(now - 60_000L, now)
            }
        }
        return runCatching {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            // checkOpNoThrow deprecated sejak API 29.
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
    }

    fun currentPackage(context: Context): String? {
        // hasAccess() sekaligus memicu query registrasi berkala. Bila izin
        // belum diberikan, queryEvents memang kosong: jangan pura-pura tahu
        // paket foreground (pemanggil memperlakukan null sebagai "tidak tahu").
        if (!hasAccess(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE)
            as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        // Jendela 2 jam: sesi rapat/video panjang tanpa pindah activity
        // tidak lagi kehilangan deteksi setelah 10 menit.
        val events = runCatching { usm.queryEvents(now - 2 * 60 * 60 * 1000L, now) }
            .getOrNull() ?: return lastSeenPkg.get()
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
        return app
    }
}
