package id.notula.app.capture

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import id.notula.app.core.SourceApp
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
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        Tracker.setForeground(this, pkg)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        Tracker.setEnabled(false)
        super.onDestroy()
    }
}

object Tracker {

    private val _foreground = MutableStateFlow<SourceApp?>(null)
    val foreground: StateFlow<SourceApp?> = _foreground.asStateFlow()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Volatile private var currentPkg: String? = null
    @Volatile private var lastResolved: SourceApp? = null

    fun setEnabled(v: Boolean) { _enabled.value = v }

    fun setForeground(context: Context, pkg: String) {
        if (pkg == currentPkg) {
            _foreground.value = lastResolved
            return
        }
        currentPkg = pkg
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        val app = SourceApp(pkg, label)
        lastResolved = app
        _foreground.value = app
    }

    fun current(): SourceApp? = lastResolved

    fun currentPackage(): String? = currentPkg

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
