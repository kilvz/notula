package id.notula.app.ui

import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Cache ikon aplikasi bersama untuk baris transkrip (Live) dan pemilih
 * aplikasi (Sheets). Ukuran dibatasi berdasarkan byte bitmap (bukan jumlah
 * entri) dan didekode 96 px agar hemat memori.
 */
private const val ICON_CACHE_MAX_BYTES = 6 * 1024 * 1024

internal val appIconCache = object : LruCache<String, ImageBitmap>(ICON_CACHE_MAX_BYTES) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width.coerceAtLeast(1) * value.height.coerceAtLeast(1) * 4)
            .coerceAtLeast(1)
}

internal fun trimIconCache() {
    appIconCache.trimToSize(ICON_CACHE_MAX_BYTES / 2)
}
