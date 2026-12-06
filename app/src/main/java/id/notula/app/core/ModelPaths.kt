package id.notula.app.core

import android.content.Context
import android.os.Environment
import id.notula.app.BuildConfig
import java.io.File

/**
 * Lokasi penyimpanan model.
 *
 * Prioritas:
 * 1. Folder publik `/sdcard/Notula/models` bila aplikasi punya izin "All files access".
 *    Folder ini TIDAK ikut terhapus saat aplikasi di-update atau di-uninstall.
 * 2. Cadangan: penyimpanan internal aplikasi (`files/models`), untuk perangkat
 *    yang menolak izin atau pengguna yang tidak memberikannya.
 *
 * Berkas lama di lokasi internal tetap dideteksi lewat [candidates].
 */
object ModelPaths {

    private const val PUBLIC_DIR = "Notula/models"

    fun publicRoot(): File = File(Environment.getExternalStorageDirectory(), PUBLIC_DIR)

    fun internalRoot(context: Context): File = File(context.filesDir, "models")

    fun hasPublicAccess(): Boolean {
        // Varian Play Store: model selalu internal (tidak ada izin all-files).
        if (BuildConfig.PLAY) return false
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
                Environment.isExternalStorageManager()
            else true
        }.getOrDefault(false)
    }

    /** Folder tulis aktif (publik bila diizinkan, jika tidak internal). */
    fun root(context: Context): File {
        if (hasPublicAccess()) {
            val pub = publicRoot()
            runCatching { pub.mkdirs() }
            if (pub.canWrite()) return pub
        }
        return internalRoot(context).apply { mkdirs() }
    }

    /** Semua lokasi yang mungkin menyimpan model (untuk pembacaan). */
    fun candidates(context: Context): List<File> =
        if (BuildConfig.PLAY) {
            listOf(root(context), internalRoot(context)).distinctBy { it.absolutePath }
        } else {
            listOf(
                root(context),
                internalRoot(context),
                publicRoot()
            ).distinctBy { it.absolutePath }
        }

    fun find(context: Context, relative: String): File? =
        candidates(context).asSequence()
            .map { File(it, relative) }
            .firstOrNull { it.exists() }

    fun target(context: Context, relative: String): File = File(root(context), relative)

    fun isPublicActive(): Boolean = hasPublicAccess() && publicRoot().canWrite()

    /**
     * Salin model dari penyimpanan internal ke folder publik (satu kali, saat
     * pengguna memberi izin). Berjalan di IO; berkas yang sudah ada dilewati.
     */
    fun migrateToPublic(context: Context) {
        if (!isPublicActive()) return
        val src = internalRoot(context)
        if (!src.exists()) return
        val dst = publicRoot()
        runCatching {
            src.walkTopDown().forEach { file ->
                if (file.isFile) {
                    val rel = file.relativeTo(src).path
                    val out = File(dst, rel)
                    if (!out.exists() || out.length() != file.length()) {
                        out.parentFile?.mkdirs()
                        file.copyTo(out, overwrite = true)
                    }
                }
            }
        }
    }
}
