package id.notula.app.capture

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import id.notula.app.core.SourceApp
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Melacak aplikasi yang sedang tampil di layar. Dipakai untuk membatasi transkripsi
 * ke aplikasi yang dipilih pengguna (AudioPlaybackCapture sendiri menangkap
 * campuran seluruh perangkat, jadi penyaringan dilakukan di sisi kami).
 */
class AppDetectService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        Tracker.setEnabled(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        // Panel notifikasi / keyboard bukan aplikasi sumber suara.
        if (pkg == "com.android.systemui" || pkg.endsWith(".inputmethod") ||
            pkg.contains("inputmethod")
        ) return
        Tracker.setForeground(this, pkg)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        Tracker.setEnabled(false)
        Tracker.clear()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        Tracker.setEnabled(false)
        Tracker.clear()
        super.onDestroy()
    }
}

object Tracker {

    private val _foreground = MutableStateFlow<SourceApp?>(null)
    val foreground: StateFlow<SourceApp?> = _foreground.asStateFlow()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Satu referensi atomik: pkg+label selalu sepasang, tanpa race dua field. */
    private val resolved = AtomicReference<SourceApp?>(null)

    fun setEnabled(v: Boolean) { _enabled.value = v }

    fun clear() {
        resolved.set(null)
        _foreground.value = null
    }

    fun setForeground(context: Context, pkg: String) {
        resolved.get()?.let {
            if (it.pkg == pkg) {
                _foreground.value = it
                return
            }
        }
        // Label dari cache paket bila ada; lookup PackageManager hanya sekali
        // per paket (hasilnya tersimpan di referensi atomik di atas).
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        val app = SourceApp(pkg, label)
        resolved.set(app)
        _foreground.value = app
    }

    fun current(): SourceApp? = resolved.get()

    fun currentPackage(): String? = resolved.get()?.pkg

    fun isServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, AppDetectService::class.java)
        val flat = expected.flattenToString()
        val short = expected.flattenToShortString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(flat, true) || it.equals(short, true) }
    }
}
