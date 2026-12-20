package id.notula.app.capture

import id.notula.app.core.SourceApp
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Status aplikasi sumber audio untuk UI. Deteksi foreground memakai
 * [UsageTracker] (Usage Access) di semua varian build.
 */
object Tracker {

    private val _foreground = MutableStateFlow<SourceApp?>(null)
    val foreground: StateFlow<SourceApp?> = _foreground.asStateFlow()

    private val resolved = AtomicReference<SourceApp?>(null)

    fun clear() {
        resolved.set(null)
        _foreground.value = null
    }

    fun setForeground(app: SourceApp) {
        resolved.set(app)
        _foreground.value = app
    }

    fun current(): SourceApp? = resolved.get()

    fun currentPackage(): String? = resolved.get()?.pkg
}
