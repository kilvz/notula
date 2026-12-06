package id.notula.app.core

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.Closeable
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

    /** Folder aplikasi di penyimpanan bersama (tanpa izin khusus, bisa dibaca native). */
    fun externalRoot(context: Context): File? = runCatching {
        context.getExternalFilesDir("models")?.apply { mkdirs() }
    }.getOrNull()

    fun storageChoice(): String =
        runCatching { History.prefs.prefs.storageChoice }.getOrDefault("internal")

    fun isExternalActive(context: Context): Boolean =
        BuildConfig.PLAY && storageChoice() == "external" &&
            (externalRoot(context)?.canWrite() == true)

    // ---------------------------------------------------------- SAF (folder pilihan)

    fun safTreeUri(): Uri? = runCatching {
        History.prefs.prefs.storageTreeUri?.let { Uri.parse(it) }
    }.getOrNull()

    fun isSafMode(): Boolean =
        BuildConfig.PLAY && storageChoice() == "saf" && safTreeUri() != null

    fun safRoot(context: Context): DocumentFile? =
        safTreeUri()?.let { uri -> runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull() }

    /** Dokumentasi (berkas) pada path relatif di dalam pohon SAF, atau null. */
    fun safDocument(context: Context, relative: String): DocumentFile? {
        var cur = safRoot(context) ?: return null
        val parts = relative.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        for ((i, part) in parts.withIndex()) {
            val last = i == parts.lastIndex
            val found = cur.listFiles().firstOrNull {
                it.name == part && if (last) !it.isDirectory else it.isDirectory
            } ?: return null
            if (last) return found
            cur = found
        }
        return null
    }

    /** Ukuran berkas di folder SAF, atau -1 bila tidak ada. */
    fun safLength(context: Context, relative: String): Long =
        safDocument(context, relative)?.length()?.takeIf { it > 0 } ?: -1L

    fun deleteSaf(context: Context, relative: String): Boolean = runCatching {
        val doc = safDocument(context, relative) ?: return true
        DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
    }.getOrDefault(false)

    /** Salin berkas hasil unduhan (staging internal) ke folder SAF pilihan. */
    fun copyToSaf(context: Context, relative: String, source: java.io.File): Boolean = runCatching {
        var dir = safRoot(context) ?: return false
        val parts = relative.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return false
        for (part in parts.dropLast(1)) {
            val existing = dir.listFiles().firstOrNull { it.name == part && it.isDirectory }
            dir = existing ?: dir.createDirectory(part) ?: return false
        }
        val name = parts.last()
        dir.listFiles().firstOrNull { it.name == name }?.let {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, it.uri) }
        }
        val doc = dir.createFile("application/octet-stream", name) ?: return false
        val ok = context.contentResolver.openOutputStream(doc.uri, "wt")?.use { out ->
            source.inputStream().use { it.copyTo(out) }
            true
        } ?: false
        ok && doc.length() == source.length()
    }.getOrDefault(false)

    /** Pegangan model untuk engine native: path nyata, atau `/proc/self/fd/N` dari SAF. */
    class NativeHandle(
        val path: String,
        private val pfd: ParcelFileDescriptor? = null
    ) : Closeable {
        override fun close() {
            runCatching { pfd?.close() }
        }
    }

    fun openNativeModel(context: Context, modelId: String): NativeHandle? {
        val file = LocalModels.byId(modelId)?.file ?: return null
        return openNative(context, file)
    }

    /**
     * Salin berkas dari folder SAF ke staging internal (sekali, dipakai ulang
     * selama ukurannya sama). Engine native (whisper/sherpa) hanya bisa
     * membuka path berkas nyata — membuka ulang `/proc/self/fd/N` milik
     * berkas SAF ditolak scoped storage dan membuat sherpa abort.
     */
    fun stagedCopy(context: Context, relative: String): File? {
        val doc = safDocument(context, relative) ?: return null
        val staged = File(internalRoot(context), relative)
        val expected = doc.length()
        if (expected > 0 && staged.length() == expected) return staged
        if (expected <= 0 && staged.exists() && staged.length() > 0) return staged
        staged.parentFile?.mkdirs()
        val tmp = File(staged.absolutePath + ".tmp")
        val ok = runCatching {
            context.contentResolver.openInputStream(doc.uri)?.use { inp ->
                tmp.outputStream().use { inp.copyTo(it) }
            }
            true
        }.getOrDefault(false)
        if (!ok || (expected > 0 && tmp.length() != expected)) {
            runCatching { tmp.delete() }
            return null
        }
        if (staged.exists()) staged.delete()
        if (!tmp.renameTo(staged)) {
            runCatching { tmp.copyTo(staged, overwrite = true); tmp.delete() }
        }
        return staged.takeIf { it.exists() }
    }

    fun openNative(context: Context, relative: String): NativeHandle? {
        if (isSafMode()) {
            val staged = stagedCopy(context, relative) ?: return null
            return NativeHandle(staged.absolutePath)
        }
        val f = find(context, relative) ?: return null
        return NativeHandle(f.absolutePath)
    }

    /** Folder tulis aktif (publik bila diizinkan, jika tidak internal). */
    fun root(context: Context): File {
        if (BuildConfig.PLAY) {
            // Pilihan pengguna di varian Play: internal atau folder aplikasi
            // di kartu SD (Android/data/<pkg>/files) — keduanya tanpa izin
            // MANAGE_EXTERNAL_STORAGE. Model lama di lokasi lain tetap
            // terbaca lewat candidates().
            if (storageChoice() == "external") {
                externalRoot(context)?.let { if (it.canWrite()) return it }
            }
            return internalRoot(context).apply { mkdirs() }
        }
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
            listOfNotNull(root(context), internalRoot(context), externalRoot(context))
                .distinctBy { it.absolutePath }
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
