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
        val orig = bitmap
            ?: throw IllegalStateException("BitmapDrawable has null bitmap")
        if (orig.isRecycled) throw IllegalStateException("BitmapDrawable has recycled bitmap")
        // Hormati ukuran yang diminta: bitmap raksasa diskalakan turun
        // agar tidak membebani memori UI.
        // Bitmap HARDWARE tidak bisa digambar ke Canvas software / di-scale
        // langsung; salin dulu ke ARGB_8888 sebelum operasi apa pun.
        val isHardware = orig.config == Bitmap.Config.HARDWARE
        val src = if (isHardware) {
            orig.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Cannot convert HARDWARE bitmap")
        } else orig
        try {
            if (src.width <= target && src.height <= target) {
                if (isHardware) return src.asImageBitmap()
                // Salin agar cache ImageBitmap tidak ikut rusak bila drawable
                // asli me-recycle/mengubah bitmap-nya. Bila salinan gagal
                // (OOM), pakai src apa adanya; jangan pernah upscale.
                val cfg = src.config ?: Bitmap.Config.ARGB_8888
                val copied = runCatching { src.copy(cfg, false) }.getOrNull()
                return (copied ?: src).asImageBitmap()
            }
            val scale = target.toFloat() / maxOf(src.width, src.height)
            val w = (src.width * scale).toInt().coerceAtLeast(1)
            val h = (src.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(src, w, h, true)
            if (isHardware) {
                if (scaled === src) return src.asImageBitmap()
                // scaled adalah salinan software baru; src hasil konversi
                // sudah tidak dipakai.
                src.recycle()
                return scaled.asImageBitmap()
            }
            if (scaled === src) {
                val copied = runCatching {
                    src.copy(src.config ?: Bitmap.Config.ARGB_8888, false)
                }.getOrNull()
                return (copied ?: scaled).asImageBitmap()
            }
            return scaled.asImageBitmap()
        } catch (t: Throwable) {
            if (isHardware) runCatching { src.recycle() }
            throw t
        }
    }
    val iw = intrinsicWidth
    val ih = intrinsicHeight
    val (width, height) = if (iw > 0 && ih > 0) {
        val maxDim = maxOf(iw, ih)
        val scale = if (maxDim > target) target.toFloat() / maxDim else 1f
        (iw * scale).toInt().coerceAtLeast(1) to (ih * scale).toInt().coerceAtLeast(1)
    } else target to target
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    // Jangan ubah bounds drawable bersama/cache: gambar salinan mutate bila bisa.
    val d = constantState?.newDrawable()?.mutate() ?: this
    val oldBounds = Rect(d.bounds)
    try {
        d.setBounds(0, 0, width, height)
        d.draw(canvas)
    } finally {
        d.bounds = oldBounds
    }
    return bmp.asImageBitmap()
}
