package id.notula.app.core

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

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
    private val migrationLock = Mutex()

    fun publicRoot(): File = File(Environment.getExternalStorageDirectory(), PUBLIC_DIR)

    fun internalRoot(context: Context): File = File(context.filesDir, "models")

    fun hasPublicAccess(): Boolean = !id.notula.app.BuildConfig.PLAY_BUILD && runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
            Environment.isExternalStorageManager()
        else true
    }.getOrDefault(false)

    /** Folder tulis aktif (publik bila diizinkan, jika tidak internal). */
    fun root(context: Context): File {
        if (hasPublicAccess()) {
            val pub = publicRoot()
            try { pub.mkdirs() } catch (_: Throwable) {}
            if (pub.canWrite()) return pub
        }
        return internalRoot(context).apply { mkdirs() }
    }

    /** Semua lokasi yang mungkin menyimpan model (untuk pembacaan). */
    fun candidates(context: Context): List<File> = listOf(
        root(context),
        internalRoot(context),
        if (hasPublicAccess()) publicRoot() else internalRoot(context)
    ).distinctBy { it.absolutePath }

    fun find(context: Context, relative: String): File? =
        candidates(context).asSequence()
            .map { File(it, relative) }
            .firstOrNull { it.exists() }

    fun target(context: Context, relative: String): File = File(root(context), relative)

    fun isPublicActive(): Boolean = hasPublicAccess() && publicRoot().canWrite()

    /**
     * Salin model dari penyimpanan internal ke folder publik (satu kali, saat
     * pengguna memberi izin). Skips live `.part`/temp files, copies each file to
     * a temporary sibling, verifies length, then atomically renames. Aborts if
     * a transcription session starts during the copy.
     */
    suspend fun migrateToPublic(context: Context) = migrationLock.withLock {
        if (!isPublicActive() || SessionGuard.isBusy()) return@withLock
        val src = internalRoot(context)
        if (!src.exists()) return@withLock
        val dst = publicRoot()
        withContext(Dispatchers.IO) {
            val files = src.walkTopDown().filter { it.isFile }.toList()
            val verifiedMarker = File(src, ".verified")
            for (file in files) {
                if (SessionGuard.isBusy()) return@withContext
                val rel = file.relativeTo(src).path
                val name = file.name
                if (name == ".verified" || name.startsWith("custom-") ||
                    name.endsWith(".part") || name.endsWith(".tmp") ||
                    name.contains(".migrating")
                ) continue
                val out = File(dst, rel)
                if (out.isFile && out.length() == file.length()) continue
                out.parentFile?.mkdirs()
                val tmp = File(out.absolutePath + ".migrating-${System.nanoTime()}")
                try {
                    file.inputStream().use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (tmp.length() != file.length()) {
                        tmp.delete()
                        continue
                    }
                    tmp.setLastModified(file.lastModified())
                    if (SessionGuard.isBusy()) {
                        tmp.delete()
                        return@withContext
                    }
                    atomicMove(tmp, out)
                } catch (_: Throwable) {
                    tmp.delete()
                }
            }
            if (!SessionGuard.isBusy() && verifiedMarker.isFile) {
                val out = File(dst, ".verified")
                val tmp = File(out.absolutePath + ".migrating-${System.nanoTime()}")
                runCatching {
                    verifiedMarker.inputStream().use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    }
                    atomicMove(tmp, out)
                }.onFailure { tmp.delete() }
            }
        }
    }

    private fun atomicMove(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
