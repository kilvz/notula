package id.notula.app.capture

import id.notula.app.core.SourceApp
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

    fun clear() {
        _foreground.value = null
    }

    fun setForeground(app: SourceApp) {
        _foreground.value = app
    }

    fun current(): SourceApp? = _foreground.value

    fun currentPackage(): String? = _foreground.value?.pkg
}
