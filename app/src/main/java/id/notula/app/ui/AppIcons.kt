package id.notula.app.ui

import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Cache ikon aplikasi bersama untuk baris transkrip (Live) dan pemilih
 * aplikasi (Sheets), agar ikon yang sama tidak didekode ulang per layar.
 * Ukuran dekode diseragamkan 96 px.
 */
internal val appIconCache = LruCache<String, ImageBitmap>(128)
