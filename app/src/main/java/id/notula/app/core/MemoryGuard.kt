package id.notula.app.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.util.Locale

/**
 * Penjaga memori: mencegah aplikasi dibunuh sistem saat memuat model Whisper
 * yang terlalu besar untuk RAM yang tersedia.
 */
object MemoryGuard {

    data class Info(val totalMb: Long, val availMb: Long, val lowMemory: Boolean)

    fun info(context: Context): Info = runCatching {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        Info(
            totalMb = mi.totalMem / (1024 * 1024),
            availMb = mi.availMem / (1024 * 1024),
            lowMemory = mi.lowMemory
        )
    }.getOrDefault(Info(4096, 512, false))

    /** Perkiraan puncak RAM saat model dimuat + inferensi (MB). */
    fun requiredMb(modelId: String): Long {
        val modelMb = LocalModels.byId(modelId)?.sizeMb?.toLong() ?: 300
        return requiredMbForModelMb(modelMb)
    }

    private fun requiredMbForModelMb(modelMb: Long): Long =
        (modelMb.coerceAtLeast(1L) * 1.6).toLong() + 450

    fun canLoad(context: Context, modelId: String): Boolean =
        canLoadNeed(context, requiredMb(modelId))

    /** Cek RAM untuk model kustom berdasarkan ukuran berkas aktual. */
    fun canLoadFile(context: Context, bytes: Long): Boolean {
        val modelMb = (bytes.coerceAtLeast(1L) / (1024L * 1024L)).coerceAtLeast(1L)
        return canLoadNeed(context, requiredMbForModelMb(modelMb))
    }

    private fun canLoadNeed(context: Context, need: Long): Boolean {
        val info = info(context)
        if (info.lowMemory) return false
        return info.availMb > (need * 1.25).toLong() && info.totalMb > (need * 1.1).toLong()
    }

    data class LocalChoice(val id: String, val note: String?)

    // Urutan dari model terbesar/paling lambat ke terkecil/tercepat, supaya
    // downgrade selalu turun ke model yang LEBIH KECIL (termasuk varian Q5
    // sebelum versi penuh dari ukuran yang sama).
    private val ORDER = listOf(
        "turbo", "turbo-q5", "medium-q5", "small", "small-q5", "base", "base-q5", "tiny"
    )

    /**
     * Pilih model lokal untuk sesi ini.
     *
     * Aturan penting: **tidak boleh menaikkan** model dari yang dipilih pengguna.
     * Kalau pilihan tidak muat, turun ke model yang LEBIH KECIL saja.
     */
    fun resolveLocalModel(context: Context, prefs: Prefs): LocalChoice? {
        fun ok(id: String): Boolean {
            if (prefs.rejectedModels.contains(id)) return false
            if (prefs.corruptModels.contains(id)) return false
            if (!LocalModels.isInstalled(context, id)) return false
            return canLoad(context, id)
        }

        val preferred = if (prefs.autoModel) prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
            else prefs.localModelId
        if (preferred == "custom") {
            val f = prefs.customModelPath?.let { java.io.File(it) }
            if (f == null || !f.isFile || f.length() <= 0L) return null
            if (!canLoadFile(context, f.length())) return null
            return LocalChoice("custom", null)
        }
        val preferredIndex = ORDER.indexOf(preferred)

        if (preferredIndex >= 0) {
            if (ok(preferred)) return LocalChoice(preferred, null)
            val ramLimited = !prefs.rejectedModels.contains(preferred) &&
                !prefs.corruptModels.contains(preferred) &&
                LocalModels.isInstalled(context, preferred) &&
                !canLoad(context, preferred)
            // hanya boleh turun
            for (i in (preferredIndex + 1) until ORDER.size) {
                val id = ORDER[i]
                if (ok(id)) {
                    val name = LocalModels.byId(id)?.title ?: id
                    val old = LocalModels.byId(preferred)?.title ?: preferred
                    return LocalChoice(
                        id,
                        if (ramLimited) UiText.ramLimitedChoice(name, old)
                        else UiText.modelUnavailableUsing(name)
                    )
                }
            }
            return null
        }

        // Model pilihan tidak dikenal (mis. terhapus): pakai yang terpasang & muat.
        val any = ORDER.firstOrNull { ok(it) } ?: return null
        val name = LocalModels.byId(any)?.title ?: any
        return LocalChoice(any, UiText.modelUnavailableUsing(name))
    }

    /** Dipertahankan untuk kompatibilitas. */
    fun bestInstalledModel(context: Context, prefs: Prefs): String? =
        resolveLocalModel(context, prefs)?.id

    /** Qwen (±940 MB + buffer) muat hanya bila RAM cukup termasuk fitur aktif. */
    fun canRunQwen(context: Context, prefs: Prefs): Boolean {
        val info = info(context)
        if (info.lowMemory) return false
        // Fitur tambahan ikut memakan RAM saat sesi berjalan.
        val extra = (if (prefs.speakerId) 300L else 0L) +
            (if (prefs.soundDetection) 150L else 0L) +
            (if (prefs.denoise) 300L else 0L)
        return info.availMb >= (2200L + extra) && info.totalMb >= (5500L + extra / 2)
    }

    fun summary(context: Context): String {
        val i = info(context)
        return UiText.ramSummary(i.availMb, i.totalMb)
    }

    fun formatMb(mb: Long): String = String.format(Locale.US, "%d MB", mb)

    @Suppress("unused")
    private fun is64Bit(): Boolean = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
}
