package id.notula.app.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

fun Drawable.toImageBitmap(size: Int = 128): ImageBitmap {
    val target = size.coerceAtLeast(1)
    if (this is BitmapDrawable) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            // Hormati ukuran yang diminta: bitmap raksasa diskalakan turun
            // agar tidak membebani memori UI.
            if (bmp.width <= target && bmp.height <= target) return bmp.asImageBitmap()
            val scale = target.toFloat() / maxOf(bmp.width, bmp.height)
            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
            val h = (bmp.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bmp, w, h, true).asImageBitmap()
        }
        // Bitmap sudah di-recycle: jatuh ke jalur gambar ulang di bawah.
    }
    val bmp = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    // Jangan mutasi bounds asli Drawable yang mungkin dipakai ulang.
    val oldBounds = Rect(bounds)
    try {
        setBounds(0, 0, target, target)
        draw(canvas)
    } finally {
        bounds = oldBounds
    }
    return bmp.asImageBitmap()
}
