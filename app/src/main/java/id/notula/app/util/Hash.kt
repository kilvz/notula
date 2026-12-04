package id.notula.app.util

import java.io.File
import java.security.MessageDigest
import java.util.Locale

object Hash {
    /** SHA-256 heksadesimal, atau null bila gagal membaca berkas. */
    fun sha256(file: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            var read: Int
            while (input.read(buf).also { read = it } > 0) {
                md.update(buf, 0, read)
            }
        }
        md.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }.getOrNull()
}
