package id.notula.app.util

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

object Hash {
    /** SHA-256 heksadesimal, atau null bila gagal membaca berkas. */
    fun sha256(file: File): String? = try {
        file.inputStream().use { sha256(it) }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    fun sha256(input: java.io.InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var read: Int
        var zeroReads = 0
        // Stream non-standar (mis. SAF) bisa mengembalikan 0 sebelum EOF;
        // hanya -1 yang berarti selesai, tapi 0 beruntun dibatasi agar
        // tidak busy-loop selamanya.
        while (input.read(buf).also { read = it } != -1) {
            if (read > 0) {
                zeroReads = 0
                md.update(buf, 0, read)
            } else if (++zeroReads >= 100) {
                throw IOException("InputStream returned 0 bytes repeatedly")
            }
        }
        return md.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }
}
