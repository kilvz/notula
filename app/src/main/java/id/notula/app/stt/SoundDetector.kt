package id.notula.app.stt

import android.content.Context
import java.io.Closeable

/**
 * Varian Play Store: deteksi bunyi dinonaktifkan.
 *
 * Library TensorFlow Lite yang tersedia saat ini (`libtensorflowlite_jni.so`)
 * belum 16 KB page-size aligned sehingga tidak memenuhi syarat rilis Play
 * untuk target Android 15+. Daripada mengorbankan kelayakan upload karena
 * fitur eksperimental ini (default mati), implementasi YAMNet diganti stub
 * no-op dengan API yang sama. Fitur tetap utuh di branch `main`.
 */
class SoundDetector(context: Context, private val threshold: Float = 0.35f) : Closeable {

    fun feed(samples: ShortArray, offsetMs: Long): List<Pair<String, Long>> = emptyList()

    override fun close() = Unit
}
