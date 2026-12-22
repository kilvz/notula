package id.notula.app.core

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import id.notula.app.BuildConfig
import id.notula.app.util.Hash
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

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
 *
 * Integritas: model resmi diverifikasi SHA-256 sebelum ditandai terverifikasi
 * dan sebelum diserahkan ke engine native (termasuk salinan staging dari SAF
 * dan berkas di folder publik yang bisa diubah aplikasi lain), sejauh hash
 * resminya dikenal di sini atau diteruskan pemanggil.
 */
object ModelPaths {

    private const val PUBLIC_DIR = "Notula/models"

    // Harus sama dengan SpeakerModel.REL / EXPECTED_SHA256. Diduplikasi di
    // sini agar openNative() bisa memverifikasi model pembicara tanpa
    // bergantung pada pemanggil (SpeakerIdentifier) meneruskan hash-nya.
    private const val SPEAKER_REL = "speaker/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
    private const val SPEAKER_SHA256 =
        "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"
    private const val SPEAKER_SIZE = 29_596_979L

    /** Kunci per path relatif: salinan SAF/staging untuk berkas yang sama tidak boleh balapan. */
    private val pathLocks = ConcurrentHashMap<String, Any>()
    private val adoptLock = Any()
    private val migrateLock = Any()

    internal fun lockFor(relative: String): Any {
        val key = safeParts(relative)?.joinToString("/")?.lowercase(Locale.US)
            ?: relative.replace('\\', '/').trim('/').lowercase(Locale.US)
        val fresh = Any()
        return pathLocks.putIfAbsent(key, fresh) ?: fresh
    }

    /** Hash berkas yang sudah terverifikasi proses ini: "path|ukuran|mtime" -> sha256. */
    private val verifiedHashes = ConcurrentHashMap<String, String>()

    fun publicRoot(): File = File(Environment.getExternalStorageDirectory(), PUBLIC_DIR)

    fun internalRoot(context: Context): File = File(context.filesDir, "models")

    fun hasPublicAccess(): Boolean {
        // Varian Play Store: model selalu internal (tidak ada izin all-files).
        if (BuildConfig.PLAY) return false
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        return runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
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

    // ---------------------------------------------------------- integritas

    private val extraHashes: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        id.notula.app.stt.QwenManager.FILES.forEach { m["qwen3-asr/${it.path}"] = it.sha256 }
        id.notula.app.stt.DenoiseModel.ALL.forEach { sp ->
            sp.files.forEach { m[it.rel] = it.sha256 }
            sp.archive?.entries?.forEach { m[it.rel] = it.sha256 }
        }
        m
    }

    private val extraSizes: Map<String, Long> by lazy {
        val m = HashMap<String, Long>()
        id.notula.app.stt.QwenManager.FILES.forEach { m["qwen3-asr/${it.path}"] = it.bytes }
        id.notula.app.stt.DenoiseModel.ALL.forEach { sp ->
            sp.files.forEach { m[it.rel] = it.size }
            sp.archive?.entries?.forEach { m[it.rel] = it.size }
        }
        m
    }

    /** SHA-256 resmi untuk path relatif yang dikenal, atau null. */
    internal fun knownSha256(relative: String): String? {
        val rel = relative.replace('\\', '/')
        LocalModels.ALL.firstOrNull { it.file == rel }?.let {
            return it.sha256.takeIf { s -> s.isNotBlank() }
        }
        if (rel == SPEAKER_REL) return SPEAKER_SHA256
        extraHashes[rel]?.let { return it.takeIf { h -> h.isNotBlank() } }
        return null
    }

    internal fun knownSize(relative: String): Long {
        val rel = relative.replace('\\', '/')
        LocalModels.ALL.firstOrNull { it.file == rel }?.let { return it.bytes }
        if (rel == SPEAKER_REL) return SPEAKER_SIZE
        return extraSizes[rel] ?: -1L
    }

    /** true bila isi [file] cocok dengan [sha256]; hasil di-cache per (path, ukuran, mtime). */
    internal fun fileMatchesSha(file: File, sha256: String, useCache: Boolean = true): Boolean {
        if (!file.isFile) return false
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}"
        if (useCache) {
            verifiedHashes[key]?.let { return it.equals(sha256, ignoreCase = true) }
        }
        val hash = Hash.sha256(file) ?: return false
        if (hash.equals(sha256, ignoreCase = true) && useCache) {
            if (verifiedHashes.size > 256) verifiedHashes.clear()
            verifiedHashes[key] = hash
        }
        return hash.equals(sha256, ignoreCase = true)
    }

    internal fun rememberVerified(file: File, sha256: String) {
        if (file.isFile) {
            if (verifiedHashes.size > 256) verifiedHashes.clear()
            verifiedHashes["${file.absolutePath}|${file.length()}|${file.lastModified()}"] = sha256
        }
    }

    /**
     * SHA-256 dokumen SAF, atau null bila gagal dibaca (stream null / error I/O).
     * Null berarti "tidak tahu", BUKAN "rusak" — pemanggil tidak boleh menandai
     * model korup hanya karena ini.
     */
    internal fun safSha256(context: Context, doc: DocumentFile): String? = runCatching {
        val input = context.contentResolver.openInputStream(doc.uri) ?: return null
        input.use { Hash.sha256(it) }
    }.getOrNull()

    /** Salin stream sambil menghitung SHA-256; kembalikan (byte tersalin, hash). */
    private fun copyWithDigest(input: InputStream, out: OutputStream): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        var total = 0L
        var read: Int
        var zeroReads = 0
        while (input.read(buf).also { read = it } != -1) {
            if (read > 0) {
                zeroReads = 0
                out.write(buf, 0, read)
                md.update(buf, 0, read)
                total += read
            } else if (++zeroReads >= 100) {
                throw IOException("InputStream returned 0 bytes repeatedly")
            }
        }
        out.flush()
        val hash = md.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
        return total to hash
    }

    // ---------------------------------------------------------- SAF (folder pilihan)

    fun safTreeUri(): Uri? = runCatching {
        History.prefs.prefs.storageTreeUri?.let { Uri.parse(it) }
    }.getOrNull()

    fun isSafMode(): Boolean =
        BuildConfig.PLAY && storageChoice() == "saf" && safTreeUri() != null

    fun safRoot(context: Context): DocumentFile? =
        safTreeUri()?.let { uri -> runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull() }

    /** Apakah izin folder SAF masih berlaku (hilang setelah uninstall/reset). */
    fun safAccessValid(context: Context): Boolean {
        val uri = safTreeUri() ?: return false
        // Unduhan model menulis ke folder ini; izin baca saja tidak cukup —
        // tanpa cek tulis, status terlihat valid padahal simpan/hapus gagal.
        val granted = runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
        }.getOrDefault(false)
        if (!granted) return false
        // listFiles() null berarti pohon tidak bisa dibaca lagi.
        return runCatching { safRoot(context)?.listFiles() != null }.getOrDefault(false)
    }

    /**
     * Semua dokumen yang cocok dengan [parts] mulai dari [root] (multi-match
     * pada tiap segmen, termasuk duplikat nama/case). Null = error baca
     * provider (izin dicabut/IO), bukan "tidak ada".
     */
    private fun walkPaths(root: DocumentFile, parts: List<String>): List<DocumentFile>? {
        var cur = listOf(root)
        for ((i, part) in parts.withIndex()) {
            val last = i == parts.lastIndex
            val next = ArrayList<DocumentFile>()
            for (dir in cur) {
                val children = runCatching { dir.listFiles() }.getOrNull() ?: return null
                children.filter {
                    it.name.equals(part, ignoreCase = true) &&
                        if (last) !it.isDirectory else it.isDirectory
                }.forEach { next += it }
            }
            cur = next
            if (cur.isEmpty()) return emptyList()
        }
        return cur
    }

    private fun collectSafDocuments(
        root: DocumentFile,
        relative: String
    ): List<DocumentFile>? {
        val parts = safeParts(relative) ?: return emptyList()
        val found = LinkedHashMap<String, DocumentFile>()
        for (candidate in safCandidatePaths(relative)) {
            val docs = walkPaths(root, candidate) ?: return null
            for (doc in docs) found[doc.uri.toString()] = doc
        }
        return found.values.toList()
    }

    /**
     * Dokumen pada path relatif di dalam pohon SAF, atau null.
     *
     * Selain path persis, dicari juga di subfolder standar (`models/`,
     * `Notula/models/`, `notula/models/`) yang sama dengan jalur yang boleh
     * dihapus deleteSaf(), agar penemuan dan penghapusan selalu konsisten.
     */
    /** Pecah path relatif dengan aman; tolak traversal (`..`) dan NUL. */
    private fun safeParts(relative: String): List<String>? {
        val norm = relative.replace('\\', '/')
        if (norm.isEmpty() || norm.indexOf('\u0000') >= 0) return null
        if (norm.startsWith("/") || norm.contains(":")) return null
        val parts = norm.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        if (parts.any { it == "." || it == ".." }) return null
        return parts
    }

    private fun normalizedRel(relative: String): String? =
        safeParts(relative)?.joinToString("/")

    /** Urutan kandidat path relatif di pohon SAF (murni, bisa diuji unit test). */
    fun safCandidatePaths(relative: String): List<List<String>> {
        val parts = safeParts(relative) ?: return emptyList()
        val prefixes = listOf(
            emptyList(),
            listOf("models"),
            listOf("Notula", "models"),
            listOf("notula", "models"),
            listOf("Notula"),
            listOf("notula")
        )
        return prefixes.map { it + parts }.distinct()
    }

    /** Semua dokumen yang cocok dengan [relative] (termasuk duplikat di subfolder). */
    fun safDocuments(context: Context, relative: String): List<DocumentFile> {
        val root = safRoot(context) ?: return emptyList()
        return collectSafDocuments(root, relative) ?: emptyList()
    }

    fun safDocument(context: Context, relative: String): DocumentFile? {
        val docs = safDocuments(context, relative)
        if (docs.size <= 1) return docs.firstOrNull()
        // Utamakan duplikat berukuran valid (ukuran provider kadang 0).
        return docs.firstOrNull { documentSize(context, it) > 0 } ?: docs.firstOrNull()
    }

    /** Dokumen SAF pertama yang cocok ukuran dan (bila diketahui) SHA-256. */
    fun safValidDocument(
        context: Context,
        relative: String,
        expectedSize: Long = -1L,
        expectedSha256: String? = null
    ): DocumentFile? = safDocuments(context, relative).firstOrNull { doc ->
        val size = documentSize(context, doc)
        val shaKnown = !expectedSha256.isNullOrBlank()
        // Provider kadang melaporkan ukuran 0; bila SHA diketahui, hash tetap
        // membuktikan isi valid.
        (expectedSize <= 0L || size == expectedSize || (size == 0L && shaKnown)) &&
            (!shaKnown ||
                safSha256(context, doc)?.equals(expectedSha256, ignoreCase = true) == true)
    }

    private data class SafValidCacheEntry(val atElapsed: Long, val valid: Boolean)
    private val safValidCache = java.util.concurrent.ConcurrentHashMap<String, SafValidCacheEntry>()
    /** Naik saat berkas SAF diubah/dihapus agar adopsi yang berjalan tahu hasilnya basi. */
    private val safMutationEpoch = java.util.concurrent.atomic.AtomicLong(0)

    private enum class SafValidity { VALID, INVALID, IO_ERROR }

    /** Status validitas dokumen SAF; IO_ERROR dibedakan dari tidak valid. */
    private fun safValidity(
        context: Context,
        relative: String,
        expectedSize: Long,
        expectedSha256: String
    ): SafValidity {
        val tree = safTreeUri() ?: return SafValidity.INVALID
        val root = runCatching { DocumentFile.fromTreeUri(context, tree) }.getOrNull()
            ?: return SafValidity.IO_ERROR
        val parts = safeParts(relative) ?: return SafValidity.INVALID
        val docs = LinkedHashMap<String, DocumentFile>()
        var sawIoError = false
        for (candidate in safCandidatePaths(relative)) {
            val found = walkPaths(root, candidate)
            if (found == null) {
                // Prefiks lain tidak terbaca: jangan batalkan dokumen yang
                // sudah ditemukan di kandidat sebelumnya.
                sawIoError = true
                continue
            }
            for (doc in found) docs[doc.uri.toString()] = doc
        }
        if (docs.isEmpty()) {
            return if (sawIoError) SafValidity.IO_ERROR else SafValidity.INVALID
        }
        val shaKnown = expectedSha256.isNotBlank()
        var ioError = false
        for (doc in docs.values) {
            val size = documentSize(context, doc)
            val sizeOk = expectedSize <= 0L || size == expectedSize ||
                (size == 0L && shaKnown)
            if (!sizeOk) continue
            if (!shaKnown) return SafValidity.VALID
            val hash = safSha256(context, doc)
            if (hash == null) {
                ioError = true
                continue
            }
            if (hash.equals(expectedSha256, ignoreCase = true)) {
                return SafValidity.VALID
            }
        }
        return if (ioError || sawIoError) SafValidity.IO_ERROR else SafValidity.INVALID
    }

    /**
     * Versi cache singkat (15 dtk) untuk pemeriksaan UI/isInstalled saat
     * provider melaporkan ukuran 0: hindari hash ulang file hingga ~1,6 GB.
     * Error I/O sementara tidak di-cache agar tidak memblokir 15 dtk.
     */
    fun safValidDocumentCached(
        context: Context,
        relative: String,
        expectedSize: Long,
        expectedSha256: String
    ): Boolean {
        val tree = safTreeUri()?.toString().orEmpty()
        val key = "$tree|$relative|$expectedSize|$expectedSha256"
        val now = android.os.SystemClock.elapsedRealtime()
        safValidCache[key]?.let { if (now - it.atElapsed <= 15_000L) return it.valid }
        val state = safValidity(context, relative, expectedSize, expectedSha256)
        val valid = state == SafValidity.VALID
        if (state != SafValidity.IO_ERROR) {
            if (safValidCache.size > 64) safValidCache.clear()
            safValidCache[key] = SafValidCacheEntry(now, valid)
        }
        return valid
    }

    fun clearSafValidCache() = safValidCache.clear()

    /** Ukuran dokumen SAF yang andal (provider kadang melaporkan 0). */
    fun documentSize(context: Context, doc: DocumentFile): Long {
        runCatching { doc.length() }.getOrDefault(0L).let { if (it > 0) return it }
        val queried = runCatching {
            context.contentResolver.query(
                doc.uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null
            )?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L }
        }.getOrNull() ?: 0L
        if (queried > 0) return queried
        return runCatching {
            context.contentResolver.openFileDescriptor(doc.uri, "r")?.use { it.statSize }
        }.getOrNull() ?: 0L
    }

    /**
     * Tandai model yang sudah ada di folder pilihan sebagai terpasang, supaya
     * setelah memilih folder (atau setelah reinstall) aplikasi tidak
     * mengunduh ulang berkas yang sudah ada.
     *
     * Hanya model yang ukuran persis DAN SHA-256-nya cocok yang ditandai
     * terverifikasi. Fungsi ini TIDAK menghapus berkas apa pun (salinan
     * staging, .part, model lain) dan tidak berjalan saat sesi aktif.
     * Kembalikan jumlah model yang terverifikasi.
     */
    fun adoptExistingSafModels(context: Context): Int {
        if (!isSafMode() || !safAccessValid(context)) return 0
        if (SessionGuard.isBusy()) return 0
        synchronized(adoptLock) {
            // Hashing bisa memakan waktu lama (hingga ~1,6 GB); jangan pegang
            // SessionGuard.gate selama streaming agar sesi baru tidak tertahan.
            if (SessionGuard.isBusy()) return 0
            val startTree = safTreeUri()
            val startEpoch = safMutationEpoch.get()
            val verified = mutableListOf<String>()
            val corrupt = mutableListOf<String>()
            for (model in LocalModels.ALL) {
                // Folder berubah / berkas diubah selama hashing: buang hasil.
                if (safTreeUri() != startTree ||
                    safMutationEpoch.get() != startEpoch
                ) return 0
                val docs = safDocuments(context, model.file)
                if (docs.isEmpty()) continue
                var verifiedOne = false
                var corruptOne = false
                var ambiguous = false
                for (doc in docs) {
                    val len = documentSize(context, doc)
                    if (len > 0 && model.bytes > 0 && len != model.bytes) {
                        corruptOne = true
                        continue
                    }
                    if (model.sha256.isBlank()) {
                        if (len <= 0) {
                            ambiguous = true
                            continue
                        }
                        verifiedOne = true
                        break
                    }
                    val hash = safSha256(context, doc)
                    when {
                        hash == null -> ambiguous = true
                        hash.equals(model.sha256, ignoreCase = true) -> {
                            verifiedOne = true
                            break
                        }
                        else -> corruptOne = true
                    }
                }
                when {
                    verifiedOne -> verified += model.id
                    corruptOne && !ambiguous -> corrupt += model.id
                }
            }
            if (!isSafMode() || safTreeUri() != startTree ||
                safMutationEpoch.get() != startEpoch
            ) return 0
            synchronized(SessionGuard.gate) {
                if (SessionGuard.isBusy() || !isSafMode() ||
                    safTreeUri() != startTree ||
                    safMutationEpoch.get() != startEpoch
                ) return 0
                if (verified.isNotEmpty() || corrupt.isNotEmpty()) {
                    History.prefs.update {
                        it.copy(
                            verifiedModels = (it.verifiedModels + verified) - corrupt.toSet(),
                            corruptModels = (it.corruptModels + corrupt) - verified.toSet()
                        )
                    }
                }
            }
            return verified.size
        }
    }

    /** Ukuran berkas di folder SAF, atau -1 bila tidak ada. */
    fun safLength(context: Context, relative: String, expectedSize: Long = -1L): Long {
        val docs = safDocuments(context, relative)
        if (docs.isEmpty()) return -1L
        val sizes = docs.map { documentSize(context, it) }
        if (expectedSize > 0L && sizes.any { it == expectedSize }) return expectedSize
        return sizes.firstOrNull { it > 0L } ?: -1L
    }

    /**
     * Hapus hanya dokumen pada path kandidat SAF standar milik Notula; jangan
     * menyentuh berkas bernama sama di subfolder asing (mis. Download/other/).
     */
    fun deleteSaf(context: Context, relative: String): Boolean {
        val rel = normalizedRel(relative) ?: return false
        synchronized(lockFor(rel)) {
            val root = safRoot(context) ?: return false
            // Null = error baca provider/izin dicabut: JANGAN anggap kosong.
            val docs = collectSafDocuments(root, rel) ?: return false
            if (docs.isEmpty()) return true
            safMutationEpoch.incrementAndGet()
            var allGone = true
            var anyDeleted = false
            for (doc in docs) {
                val gone = runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
                }.getOrDefault(false)
                if (gone) anyDeleted = true else allGone = false
            }
            if (anyDeleted) clearSafValidCache()
            return allGone
        }
    }

    /**
     * Salin berkas hasil unduhan (staging internal) ke folder SAF pilihan.
     *
     * Aman terhadap kegagalan: salinan baru ditulis ke dokumen sementara,
     * divalidasi (ukuran + hash baca-ulang bila provider melaporkan ukuran
     * tidak andal), baru ditukar dengan berkas lama lewat rename. Berkas
     * lama tidak pernah dihapus sebelum salinan baru terbukti utuh; bila
     * pertukaran gagal, berkas lama dikembalikan dan false dikembalikan.
     */
    fun copyToSaf(context: Context, relative: String, source: File): Boolean {
        if (!source.isFile) return false
        val rel = normalizedRel(relative) ?: return false
        synchronized(lockFor(rel)) {
            return runCatching { copyToSafLocked(context, rel, source) }
                .getOrDefault(false)
        }
    }

    private fun copyToSafLocked(context: Context, relative: String, source: File): Boolean {
        var dir = safRoot(context) ?: return false
        val parts = safeParts(relative) ?: return false
        for (part in parts.dropLast(1)) {
            val listing = runCatching { dir.listFiles() }.getOrNull() ?: return false
            val existing = listing
                .firstOrNull { it.name.equals(part, ignoreCase = true) && it.isDirectory }
            dir = existing ?: run {
                val created = dir.createDirectory(part) ?: return false
                // Provider bisa mengganti nama (mis. "models (1)") bila ada
                // bentrok; folder seperti itu tidak akan ditemukan lagi oleh
                // safDocument(), jadi anggap gagal dan bersihkan.
                if (!created.name.equals(part, ignoreCase = true)) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, created.uri) }
                    return false
                }
                created
            }
        }
        val name = parts.last()
        val stamp = System.nanoTime()
        val sourceLen = source.length()
        val tmpName = "$name.tmp-$stamp"
        val tmp = dir.createFile("application/octet-stream", tmpName) ?: return false
        fun deleteTmp() {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, tmp.uri) }
        }
        // Tulis salinan baru ke dokumen sementara dulu.
        val written = runCatching {
            val out = context.contentResolver.openOutputStream(tmp.uri, "wt")
                ?: return@runCatching null
            out.use { o -> source.inputStream().use { copyWithDigest(it, o) } }
        }.getOrNull()
        if (written == null || written.first != sourceLen) {
            deleteTmp()
            return false
        }
        // Validasi selalu baca-ulang SHA-256: ukuran provider bisa sama
        // meski isi korup/terpotong saat penulisan.
        val readBack = safSha256(context, tmp)
        if (readBack == null || !readBack.equals(written.second, ignoreCase = true)) {
            deleteTmp()
            return false
        }
        // Mulai mengubah berkas target: naikkan epoch sebelum swap agar
        // adopsi SAF yang sedang berjalan tidak menulis hasil basi.
        safMutationEpoch.incrementAndGet()
        // Tukar dengan berkas lama (semua duplikat bernama sama).
        val dirListing = runCatching { dir.listFiles() }.getOrNull()
        if (dirListing == null) {
            deleteTmp()
            clearSafValidCache()
            return false
        }
        val existing = try {
            dirListing.filter { it.isFile && it.name.equals(name, ignoreCase = true) }
        } catch (t: Throwable) {
            deleteTmp()
            clearSafValidCache()
            return false
        }
        if (existing.isEmpty()) {
            val renamed = runCatching { tmp.renameTo(name) }.getOrDefault(false) &&
                runCatching { tmp.name.equals(name, ignoreCase = true) }.getOrDefault(false)
            if (!renamed) {
                deleteTmp()
                return false
            }
            clearSafValidCache()
            return true
        }
        val backups = mutableListOf<Pair<DocumentFile, String>>()
        var swapOk = true
        for ((index, old) in existing.withIndex()) {
            val origName = runCatching { old.name }.getOrNull() ?: name
            val backupName = "$name.bak-$stamp-$index"
            if (runCatching { old.renameTo(backupName) }.getOrDefault(false) &&
                runCatching { old.name.equals(backupName, ignoreCase = true) }
                    .getOrDefault(false)
            ) {
                backups += old to origName
            } else {
                // Provider bisa saja sudah mengganti nama sebelum gagal
                // verifikasi; catat untuk rollback dan hentikan loop.
                backups += old to origName
                swapOk = false
                break
            }
        }
        if (swapOk) {
            swapOk = runCatching { tmp.renameTo(name) }.getOrDefault(false) &&
                runCatching { tmp.name.equals(name, ignoreCase = true) }.getOrDefault(false)
        }
        if (!swapOk) {
            // Kembalikan berkas lama; salinan baru dibuang.
            var restoreOk = true
            backups.forEach { (old, origName) ->
                val renamed = runCatching { old.renameTo(origName) }.getOrDefault(false) &&
                    runCatching { old.name.equals(origName, ignoreCase = true) }
                        .getOrDefault(false)
                if (!renamed) restoreOk = false
            }
            deleteTmp()
            if (!restoreOk && backups.isNotEmpty()) clearSafValidCache()
            return false
        }
        backups.forEach { (old, _) ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, old.uri) }
        }
        clearSafValidCache()
        return true
    }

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
        val model = LocalModels.byId(modelId) ?: return null
        return openNative(
            context, model.file,
            expectedSha256 = model.sha256.takeIf { it.isNotBlank() },
            expectedSize = model.bytes
        )
    }

    /**
     * Hapus salinan staging lama di internal yang tidak lagi dipakai.
     * Dibatasi ketat: hanya berkas model resmi yang dikenal (Whisper +
     * pembicara) di luar [keepRelatives], dan berkas `.tmp` yatim berumur
     * lebih dari sehari. Model lain (qwen3-asr/, kustom), berkas `.part`
     * unduhan, dan berkas tak dikenal TIDAK pernah disentuh. Tidak berjalan
     * saat sesi transkripsi aktif.
     */
    fun pruneStagedCopies(context: Context, keepRelatives: Set<String>) {
        if (SessionGuard.isBusy()) return
        val root = internalRoot(context)
        if (!root.exists()) return
        val known = (LocalModels.ALL.map { it.file } + SPEAKER_REL)
            .map { it.replace('\\', '/') }
            .toSet()
        val knownNamesByDir = known.groupBy(
            { it.substringBeforeLast('/', "") },
            { it.substringAfterLast('/') }
        )
        val keep = keepRelatives.map { it.replace('\\', '/') }.toSet()
        val tmpCutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        // Pegang gate SessionGuard selama pemindaian/penghapusan agar sesi baru
        // tidak bisa mulai di tengah pembersihan (TOCTOU).
        synchronized(SessionGuard.gate) {
            if (SessionGuard.isBusy()) return
            runCatching {
                root.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(root).path.replace('\\', '/')
                    val dir = rel.substringBeforeLast('/', "")
                    val names = knownNamesByDir[dir].orEmpty()
                    // Hanya berkas sementara milik nama model resmi yang dikenal
                    // (bukan berkas bertanda ".tmp" milik model kustom).
                    val staleTmp = f.lastModified() < tmpCutoff && names.any { kn ->
                        f.name.startsWith("$kn.tmp") ||
                            f.name.startsWith("$kn.new-") ||
                            f.name.startsWith("$kn.bak-")
                    }
                    val knownStale = rel in known && rel !in keep
                    if (staleTmp || knownStale) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    /**
     * Salin berkas dari folder SAF ke staging internal (sekali, dipakai ulang
     * selama ukurannya sama). Engine native (whisper/sherpa) hanya bisa
     * membuka path berkas nyata — membuka ulang `/proc/self/fd/N` milik
     * berkas SAF ditolak scoped storage dan membuat sherpa abort.
     *
     * Bila SHA-256 resmi dikenal ([expectedSha256] atau registri internal),
     * salinan staging lama maupun salinan baru wajib cocok hash-nya sebelum
     * dikembalikan; berkas SAF yang diubah aplikasi lain ditolak.
     */
    fun stagedCopy(
        context: Context,
        relative: String,
        expectedSha256: String? = null,
        expectedSize: Long = -1L
    ): File? {
        val rel = normalizedRel(relative) ?: return null
        synchronized(lockFor(rel)) {
            return stagedCopyLocked(context, rel, expectedSha256, expectedSize)
        }
    }

    private fun stagedCopyLocked(
        context: Context,
        relative: String,
        expectedSha256: String?,
        expectedSize: Long
    ): File? {
        val staged = File(internalRoot(context), relative)
        val sha = expectedSha256 ?: knownSha256(relative) ?: return null
        val wantSize = if (expectedSize > 0) expectedSize else knownSize(relative)
        // Coba semua kandidat SAF: duplikat korup di satu lokasi tidak boleh
        // menutupi salinan utuh di lokasi lain.
        data class Cand(val doc: DocumentFile, val size: Long, val expected: Long)

        val cands = safDocuments(context, relative).mapNotNull { doc ->
            val docSize = documentSize(context, doc)
            if (wantSize > 0 && docSize > 0 && docSize != wantSize) return@mapNotNull null
            val expected = when {
                docSize > 0 -> docSize
                wantSize > 0 -> wantSize
                else -> -1L
            }
            Cand(doc, docSize, expected)
        }
        if (cands.isEmpty()) return null
        // Salinan staging lama hanya dipakai ulang bila ukuran persis dan
        // (bila dikenal) hash-nya cocok.
        if (staged.isFile && staged.length() > 0) {
            val anyExpected = cands.map { it.expected }.firstOrNull { it > 0 } ?: -1L
            if ((anyExpected <= 0 || staged.length() == anyExpected) &&
                fileMatchesSha(staged, sha)
            ) {
                return staged
            }
        }
        staged.parentFile?.mkdirs()
        for (cand in cands) {
            val expected = cand.expected
            if (expected > 0) {
                val free = (staged.parentFile ?: internalRoot(context)).usableSpace
                if (free < expected) continue
            }
            val tmp = File(staged.absolutePath + ".tmp-" + System.nanoTime())
            val copied = runCatching {
                val input = context.contentResolver.openInputStream(cand.doc.uri)
                    ?: return@runCatching null
                input.use { inp ->
                    FileOutputStream(tmp).use { out ->
                        val result = copyWithDigest(inp, out)
                        out.fd.sync()
                        result
                    }
                }
            }.getOrNull()
            val ok = copied != null && copied.first > 0 &&
                (expected <= 0 || copied.first == expected) &&
                copied.second.equals(sha, ignoreCase = true)
            if (!ok) {
                runCatching { tmp.delete() }
                continue
            }
            if (!replaceModelFile(tmp, staged)) {
                runCatching { tmp.delete() }
                continue
            }
            rememberVerified(staged, sha)
            return staged.takeIf { it.isFile && it.length() > 0 }
        }
        return null
    }

    /**
     * Salin berkas dari lokasi bersama (publik/kartu SD) yang sudah terverifikasi
     * ke staging internal, menghitung ulang SHA-256 selama penyalinan. Path
     * internal yang dikembalikan tidak bisa diubah aplikasi lain (menutup TOCTOU
     * antara verifikasi hash dan pembacaan native).
     */
    private fun verifiedPrivateCopy(
        context: Context,
        relative: String,
        source: File,
        sha256: String,
        wantSize: Long
    ): File? {
        val staged = File(internalRoot(context), relative)
        synchronized(lockFor(relative)) {
            val sizeOk = wantSize <= 0L ||
                (source.length() == wantSize && staged.length() == wantSize)
            if (staged.isFile && staged.length() > 0L && sizeOk &&
                fileMatchesSha(staged, sha256, useCache = true)
            ) {
                return staged
            }
            if (wantSize > 0L && source.length() != wantSize) return null
            val dir = staged.parentFile ?: internalRoot(context)
            dir.mkdirs()
            if (wantSize > 0L && dir.exists() && dir.usableSpace < wantSize) {
                val needMb = (wantSize + 1048575L) / 1048576L
                throw IOException(UiText.stagingSpaceShort(needMb))
            }
            val tmp = File(staged.absolutePath + ".tmp-" + System.nanoTime())
            val copied = runCatching {
                source.inputStream().use { inp ->
                    FileOutputStream(tmp).use { out ->
                        val result = copyWithDigest(inp, out)
                        out.fd.sync()
                        result
                    }
                }
            }.getOrNull()
            val ok = copied != null && copied.first > 0L &&
                (wantSize <= 0L || copied.first == wantSize) &&
                copied.second.equals(sha256, ignoreCase = true)
            if (!ok || !replaceModelFile(tmp, staged)) {
                runCatching { tmp.delete() }
                return null
            }
            rememberVerified(staged, sha256)
            return staged.takeIf { it.isFile && it.length() > 0L }
        }
    }

    fun openNative(
        context: Context,
        relative: String,
        expectedSha256: String? = null,
        expectedSize: Long = -1L
    ): NativeHandle? {
        val rel = normalizedRel(relative) ?: return null
        // Jangan pernah menyerahkan berkas tanpa SHA-256 resmi ke parser native.
        val sha = (expectedSha256 ?: knownSha256(rel)) ?: return null
        if (isSafMode()) {
            val staged = stagedCopy(context, rel, sha, expectedSize) ?: return null
            return NativeHandle(staged.absolutePath)
        }
        val wantSize = if (expectedSize > 0) expectedSize else knownSize(rel)
        // Coba semua lokasi kandidat: salinan basi/rusak di satu lokasi
        // (mis. folder publik /sdcard yang diubah aplikasi lain) tidak
        // boleh menutupi salinan utuh di lokasi lain. Hash wajib cocok
        // sebelum berkas diserahkan ke parser native. Penyimpanan bersama
        // disalin dulu ke staging internal agar tidak ada jendela TOCTOU.
        val internalBase = internalRoot(context).absolutePath + File.separator
        // Coba salinan internal lebih dulu: bila staging terverifikasi sudah
        // ada, tidak perlu membaca/menghitung hash ulang file di penyimpanan
        // bersama (bisa >1 GB) pada setiap sesi.
        val ordered = candidates(context).asSequence()
            .map { File(it, rel) }
            .filter { it.isFile && it.canRead() }
            .sortedBy { if (it.absolutePath.startsWith(internalBase)) 0 else 1 }
        for (candidate in ordered) {
            if (wantSize > 0 && candidate.length() != wantSize) continue
            val trustedInternal = candidate.absolutePath.startsWith(internalBase)
            if (trustedInternal) {
                if (fileMatchesSha(candidate, sha, useCache = true)) {
                    return NativeHandle(candidate.absolutePath)
                }
                continue
            }
            // verifiedPrivateCopy menyalin + menghitung SHA-256 sekali jalan;
            // salinan private itulah yang diserahkan ke native (anti-TOCTOU).
            val staged = verifiedPrivateCopy(context, rel, candidate, sha, wantSize)
                ?: continue
            return NativeHandle(staged.absolutePath)
        }
        return null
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

    fun find(context: Context, relative: String): File? {
        if (safeParts(relative) == null) return null
        return candidates(context).asSequence()
            .map { File(it, relative) }
            .firstOrNull { it.isFile && it.canRead() }
    }

    /** Cari berkas yang ada, terbaca, DAN berukuran persis [expectedSize] di semua lokasi kandidat. */
    fun findExact(context: Context, relative: String, expectedSize: Long): File? {
        if (safeParts(relative) == null) return null
        return candidates(context).asSequence()
            .map { File(it, relative) }
            .firstOrNull {
                it.isFile && it.canRead() &&
                    (expectedSize <= 0L || it.length() == expectedSize)
            }
    }

    fun target(context: Context, relative: String): File {
        val rel = normalizedRel(relative) ?: throw IllegalArgumentException("invalid relative path")
        return File(root(context), rel)
    }

    fun isPublicActive(): Boolean {
        if (!hasPublicAccess()) return false
        val pub = publicRoot()
        if (!pub.exists()) runCatching { pub.mkdirs() }
        return pub.isDirectory && pub.canWrite()
    }

    /**
     * Salin model dari penyimpanan internal ke folder publik (satu kali, saat
     * pengguna memberi izin). Berjalan di IO; berkas yang sudah ada dilewati.
     *
     * Aman dipanggil berulang/paralel (dikunci), tidak menyalin `.part`/`.tmp`
     * unduhan yang belum selesai, menulis lewat berkas sementara + rename
     * atomik, memeriksa ruang volume tujuan, dan menolak menyalin model
     * resmi yang hash-nya tidak cocok.
     */
    fun migrateToPublic(context: Context): Boolean {
        if (!isPublicActive()) return true
        if (SessionGuard.isBusy()) return false
        synchronized(migrateLock) {
            if (SessionGuard.isBusy()) return false
            val src = internalRoot(context)
            if (!src.exists()) return true
            val dst = publicRoot()
            runCatching { dst.mkdirs() }
            if (!dst.canWrite()) return false
            val files = runCatching {
                src.walkTopDown().filter { it.isFile }.toList()
            }.getOrDefault(emptyList())
            var complete = true
            val failedDirs = mutableSetOf<String>()
            fun copyOne(file: File, rel: String): Boolean {
                synchronized(lockFor(rel)) {
                    if (SessionGuard.isBusy()) return false
                    val out = File(dst, rel)
                    val sha = knownSha256(rel)
                    if (out.isFile && out.length() == file.length() &&
                        (sha == null || fileMatchesSha(out, sha, useCache = false))
                    ) {
                        return true
                    }
                    out.parentFile?.mkdirs()
                    val free = (out.parentFile ?: dst).usableSpace
                    if (free < file.length()) return false
                    val tmp = File(out.absolutePath + ".tmp-" + System.nanoTime())
                    val copied = runCatching {
                        file.inputStream().use { inp ->
                            FileOutputStream(tmp).use { o ->
                                val result = copyWithDigest(inp, o)
                                o.fd.sync()
                                result
                            }
                        }
                    }.getOrNull()
                    val ok = copied != null && copied.first == file.length() &&
                        (sha == null || copied.second.equals(sha, ignoreCase = true))
                    if (!ok || !replaceModelFile(tmp, out)) {
                        runCatching { tmp.delete() }
                        return false
                    }
                    if (sha != null) rememberVerified(out, sha)
                    return true
                }
            }
            val markers = mutableListOf<Pair<File, String>>()
            for (file in files) {
                val rel = file.relativeTo(src).path.replace('\\', '/')
                if (safeParts(rel) == null) continue
                if (rel.endsWith(".part") || file.name.contains(".tmp") ||
                    file.name.contains(".new-") || file.name.contains(".bak-")
                ) continue
                if (file.name == ".verified") {
                    markers += file to rel
                    continue
                }
                if (!copyOne(file, rel)) {
                    complete = false
                    var dir = rel.substringBeforeLast('/', "")
                    while (true) {
                        failedDirs += dir
                        if (dir.isEmpty()) break
                        dir = dir.substringBeforeLast('/', "")
                    }
                }
            }
            // Salin penanda .verified setelah semua bobot di direktorinya sukses.
            for ((file, rel) in markers) {
                val dir = rel.substringBeforeLast('/', "")
                if (dir in failedDirs) {
                    complete = false
                    continue
                }
                if (!copyOne(file, rel)) complete = false
            }
            return complete
        }
    }
}

/**
 * Pindahkan [src] ke [dst] tanpa pernah menghapus [dst] lama sebelum
 * penggantinya terbukti bisa dipasang. rename(2) di Android menimpa berkas
 * tujuan secara atomik di filesystem yang sama; bila rename gagal (beda
 * mount), salin ke berkas sementara di folder tujuan lalu tukar lewat
 * berkas cadangan, dengan rollback bila pertukaran gagal.
 * Kembalikan true hanya bila [dst] kini berisi isi [src].
 */
internal fun replaceModelFile(src: File, dst: File): Boolean {
    val same = runCatching { src.canonicalPath == dst.canonicalPath }
        .getOrDefault(src.absolutePath == dst.absolutePath)
    if (same) return dst.isFile
    if (!src.isFile) return false
    dst.parentFile?.mkdirs()
    if (runCatching { src.renameTo(dst) }.getOrDefault(false)) return dst.isFile
    // Beda mount / rename ditolak: salin ke staging di folder tujuan.
    val staging = File(dst.absolutePath + ".new-" + System.nanoTime())
    val copied = runCatching {
        src.inputStream().use { inp ->
            FileOutputStream(staging).use { out ->
                inp.copyTo(out, 256 * 1024)
                out.flush()
                out.fd.sync()
            }
        }
        staging.length() == src.length()
    }.getOrDefault(false)
    if (!copied) {
        runCatching { staging.delete() }
        return false
    }
    if (runCatching { staging.renameTo(dst) }.getOrDefault(false)) {
        runCatching { src.delete() }
        return dst.isFile
    }
    // Tujuan lama menghalangi rename: pindahkan dulu ke cadangan.
    val backup = File(dst.absolutePath + ".bak-" + System.nanoTime())
    if (dst.exists() && !runCatching { dst.renameTo(backup) }.getOrDefault(false)) {
        runCatching { staging.delete() }
        return false
    }
    if (runCatching { staging.renameTo(dst) }.getOrDefault(false)) {
        runCatching { backup.delete() }
        runCatching { src.delete() }
        return dst.isFile
    }
    // Rollback: berkas lama kembali ke tempatnya.
    if (backup.exists()) runCatching { backup.renameTo(dst) }
    runCatching { staging.delete() }
    return false
}

/** Kegagalan HTTP saat mengunduh model; [code] adalah status HTTP server. */
internal class ModelHttpException(val code: Int) : Exception("HTTP $code")

/**
 * Unduh [url] ke berkas [part] dengan resume yang aman. Dipakai bersama
 * semua pengunduh model agar perilakunya seragam:
 *  - `.part` yang sudah persis sebesar [expected] tidak diunduh ulang
 *    (pemanggil lanjut ke verifikasi SHA-256); yang lebih besar dibuang.
 *  - HTTP 416 / Content-Range tidak cocok: `.part` dibuang dan permintaan
 *    diulang sekali tanpa header Range (tidak gagal permanen).
 *  - Header Content-Range dan Content-Length divalidasi terhadap [expected].
 *  - [activeCall] diisi Call yang sedang berjalan agar cancel() bisa
 *    memutus koneksi; pembatalan juga dicek di loop baca.
 *  - Loop baca berhenti hanya pada -1; menulis melebihi [expected] byte
 *    dianggap korup dan `.part` dibuang.
 *  - [onProgress] di-throttle (±150 ms) agar StateFlow tidak dibanjiri.
 *
 * Melempar [CancellationException] bila dibatalkan, [ModelHttpException]
 * untuk status HTTP gagal, dan [IOException] untuk kegagalan jaringan lain.
 * Ukuran/hash akhir tetap wajib diperiksa pemanggil.
 */
internal fun downloadModelPart(
    client: OkHttpClient,
    url: String,
    part: File,
    expected: Long,
    isCancelled: () -> Boolean,
    activeCall: AtomicReference<Call?>,
    onProgress: (downloadedInFile: Long) -> Unit
) {
    var retriedFresh = false
    while (true) {
        if (isCancelled()) throw CancellationException("cancelled")
        part.parentFile?.mkdirs()
        var have = if (part.isFile) part.length() else 0L
        if (expected > 0 && have > expected) {
            runCatching { part.delete() }
            have = 0L
        }
        if (expected > 0 && have == expected) {
            onProgress(have)
            return
        }
        val builder = Request.Builder().url(url)
        if (have > 0) builder.header("Range", "bytes=$have-")
        val call = client.newCall(builder.build())
        activeCall.set(call)
        if (isCancelled()) {
            call.cancel()
            activeCall.compareAndSet(call, null)
            throw CancellationException("cancelled")
        }
        var retryFresh = false
        try {
            call.execute().use { res ->
                if (isCancelled()) throw CancellationException("cancelled")
                if (res.code == 416 && have > 0 && !retriedFresh) {
                    // Range tidak bisa dipenuhi: buang .part, ulangi dari awal.
                    runCatching { part.delete() }
                    retryFresh = true
                    return@use
                }
                if (!res.isSuccessful) throw ModelHttpException(res.code)
                val body = res.body ?: throw IOException(UiText.emptyResponse)
                val contentLength = body.contentLength()
                val contentType = res.header("Content-Type")?.lowercase(Locale.ROOT).orEmpty()
                val isPartial = res.code == 206
                val append = have > 0 && isPartial
                if (contentType.startsWith("text/html") ||
                    contentType.startsWith("application/xhtml")
                ) {
                    // Captive portal / halaman error HTML tidak boleh menjadi .part.
                    runCatching { part.delete() }
                    throw IOException(UiText.downloadFailed)
                }
                if (!append && expected > 0 && res.code == 200 &&
                    contentLength >= 0 && contentLength != expected
                ) {
                    // Respons 200 dengan panjang berbeda (halaman portal/proxy) tidak
                    // boleh disimpan untuk di-resume sebagai awalan model.
                    runCatching { part.delete() }
                    throw IOException(UiText.modelFileIncomplete)
                }
                if (isPartial) {
                    // Validasi Content-Range: "bytes <start>-<end>/<total>" (utuh,
                    // tidak boleh ada byte sesudahnya/awalan bebas).
                    val range = res.header("Content-Range")?.trim()
                    val match = range?.let {
                        Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""").matchEntire(it)
                    }
                    val rangeStart = match?.groupValues?.get(1)?.toLongOrNull()
                    val rangeEnd = match?.groupValues?.get(2)?.toLongOrNull()
                    val totalToken = match?.groupValues?.get(3)
                    val rangeTotal = totalToken?.takeIf { it != "*" }?.toLongOrNull()
                    val totalInvalid = totalToken != null && totalToken != "*" && rangeTotal == null
                    val rangeBad = rangeStart == null || rangeEnd == null ||
                        totalToken == null || totalInvalid ||
                        rangeStart != have ||
                        rangeEnd < rangeStart ||
                        (rangeTotal != null && rangeEnd >= rangeTotal) ||
                        (expected > 0 && rangeEnd >= expected) ||
                        (expected > 0 && rangeTotal != null && rangeTotal != expected) ||
                        (contentLength >= 0 && rangeEnd - rangeStart + 1 != contentLength)
                    if (rangeBad) {
                        if (have > 0 && !retriedFresh) {
                            runCatching { part.delete() }
                            retryFresh = true
                            return@use
                        }
                        throw IOException(UiText.modelFileIncomplete)
                    }
                }
                val start = if (append) have else 0L
                var oversize = false
                FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(256 * 1024)
                        var read: Int
                        var sum = 0L
                        var lastEmit = 0L
                        var zeroReads = 0
                        while (input.read(buf).also { read = it } != -1) {
                            if (isCancelled()) throw CancellationException("cancelled")
                            if (read <= 0) {
                                if (++zeroReads >= 100) {
                                    throw IOException("InputStream returned 0 bytes repeatedly")
                                }
                                continue
                            }
                            zeroReads = 0
                            if (expected > 0 && start + sum + read > expected) {
                                oversize = true
                                break
                            }
                            out.write(buf, 0, read)
                            sum += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 150) {
                                lastEmit = now
                                onProgress(start + sum)
                            }
                        }
                        if (!oversize) {
                            out.flush()
                            runCatching { out.fd.sync() }
                            onProgress(start + sum)
                        }
                    }
                }
                if (oversize) {
                    runCatching { part.delete() }
                    throw IOException(UiText.modelFileIncomplete)
                }
            }
        } catch (e: IOException) {
            if (isCancelled()) throw CancellationException("cancelled")
            throw e
        } finally {
            activeCall.compareAndSet(call, null)
        }
        if (!retryFresh) return
        retriedFresh = true
    }
}
