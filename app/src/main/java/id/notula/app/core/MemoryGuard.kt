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
        // puncak = bobot model + buffer komputasi + ruang untuk UI
        return (modelMb * 1.6).toLong() + 450
    }

    fun canLoad(context: Context, modelId: String): Boolean {
        val info = info(context)
        val need = requiredMb(modelId)
        if (info.lowMemory) return false
        // "reservasi" lunak: sisakan headroom 25% di atas perkiraan puncak
        return info.availMb > (need * 1.25).toLong() && info.totalMb > (need * 1.1).toLong()
    }

    data class LocalChoice(val id: String, val note: String?)

    private val ORDER = listOf(
        "turbo", "turbo-q5", "medium-q5", "small", "small-q5", "base", "tiny", "base-q5"
    )

    /**
     * Pilih model lokal untuk sesi ini.
     *
     * Aturan penting: **tidak boleh menaikkan** model dari yang dipilih pengguna.
     * Kalau pilihan tidak muat, turun ke model yang LEBIH KECIL saja.
     */
    fun resolveLocalModel(context: Context, prefs: Prefs): LocalChoice? {
        fun ok(id: String): Boolean {
            if (prefs.rejectedModels.contains(id) || prefs.corruptModels.contains(id)) return false
            if (!LocalModels.isComplete(LocalModels.fileFor(context, id), id)) return false
            return canLoad(context, id)
        }

        val preferred = if (prefs.autoModel) prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
            else prefs.localModelId
        val preferredIndex = ORDER.indexOf(preferred)

        if (preferredIndex >= 0) {
            if (ok(preferred)) return LocalChoice(preferred, null)
            // hanya boleh turun
            for (i in (preferredIndex + 1) until ORDER.size) {
                val id = ORDER[i]
                if (ok(id)) {
                    val name = LocalModels.byId(id)?.title ?: id
                    val old = LocalModels.byId(preferred)?.title ?: preferred
                    return LocalChoice(id, UiText.ramLimitedChoice(name, old))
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

    fun summary(context: Context): String {
        val i = info(context)
        return UiText.ramSummary(i.availMb, i.totalMb)
    }

    fun formatMb(mb: Long): String = String.format(Locale.US, "%d MB", mb)

    @Suppress("unused")
    private fun is64Bit(): Boolean = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
}
