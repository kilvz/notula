package id.notula.app.util

import java.io.File
import java.security.MessageDigest
import java.util.Locale

object Hash {
    /** SHA-256 heksadesimal, atau null bila gagal membaca berkas. */
    fun sha256(file: File): String? = try {
        file.inputStream().use { sha256(it) }
    } catch (e: Exception) {
        null
    }

    fun sha256(input: java.io.InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var read: Int
        // Stream non-standar (mis. SAF) bisa mengembalikan 0 sebelum EOF;
        // hanya -1 yang berarti selesai.
        while (input.read(buf).also { read = it } != -1) {
            if (read > 0) md.update(buf, 0, read)
        }
        return md.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }
}
