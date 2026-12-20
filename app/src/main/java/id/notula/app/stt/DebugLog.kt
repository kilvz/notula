package id.notula.app.stt

/**
 * Log debug yang murah: format pesan hanya dibuat bila log memang aktif, dan
 * aman dipanggil dari unit test JVM (android.util.Log tidak tersedia di sana).
 * Hanya [Exception] yang ditelan (stub JVM melempar RuntimeException);
 * [Error] seperti OutOfMemoryError harus tetap naik.
 */
internal inline fun debugLog(tag: String, message: () -> String) {
    try {
        if (android.util.Log.isLoggable(tag, android.util.Log.DEBUG)) {
            android.util.Log.d(tag, message())
        }
    } catch (e: Exception) {
        // Log tidak tersedia (unit test JVM) — abaikan.
    }
}
