package id.notula.app.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

fun Drawable.toImageBitmap(size: Int = 128): ImageBitmap {
    val target = size.coerceIn(1, 2048)
    if (this is BitmapDrawable) {
        val bmp = bitmap
            ?: throw IllegalStateException("BitmapDrawable has null bitmap")
        if (bmp.isRecycled) throw IllegalStateException("BitmapDrawable has recycled bitmap")
        // Hormati ukuran yang diminta: bitmap raksasa diskalakan turun
        // agar tidak membebani memori UI.
        if (bmp.width <= target && bmp.height <= target) {
            // Salin agar cache ImageBitmap tidak ikut rusak bila drawable
            // asli me-recycle/mengubah bitmap-nya. Bitmap HARDWARE tidak
            // bisa disalin; fallback ke jalur Canvas software di bawah.
            val cfg = bmp.config?.takeIf { it != Bitmap.Config.HARDWARE }
                ?: Bitmap.Config.ARGB_8888
            val copied = runCatching { bmp.copy(cfg, false) }.getOrNull()
            if (copied != null) return copied.asImageBitmap()
        }
        val scale = target.toFloat() / maxOf(bmp.width, bmp.height)
        val w = (bmp.width * scale).toInt().coerceAtLeast(1)
        val h = (bmp.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, w, h, true).asImageBitmap()
    }
    val iw = intrinsicWidth
    val ih = intrinsicHeight
    val (width, height) = if (iw > 0 && ih > 0) {
        val scale = target.toFloat() / maxOf(iw, ih)
        (iw * scale).toInt().coerceAtLeast(1) to (ih * scale).toInt().coerceAtLeast(1)
    } else target to target
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val oldBounds = Rect(bounds)
    try {
        setBounds(0, 0, width, height)
        draw(canvas)
    } finally {
        bounds = oldBounds
    }
    return bmp.asImageBitmap()
}
