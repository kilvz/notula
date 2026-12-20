package id.notula.app.stt

/**
 * Log debug yang murah: format pesan hanya dibuat bila log memang aktif, dan
 * aman dipanggil dari unit test JVM (android.util.Log tidak tersedia di sana).
 */
internal inline fun debugLog(tag: String, message: () -> String) {
    val enabled = try {
        android.util.Log.isLoggable(tag, android.util.Log.DEBUG)
    } catch (e: Exception) {
        false
    }
    if (!enabled) return
    val text = message()
    try {
        android.util.Log.d(tag, text)
    } catch (e: Exception) {
        // Log tidak tersedia (unit test JVM) — abaikan.
    }
}
