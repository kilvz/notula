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
        return info.availMb > (need * 1.15).toLong() && info.totalMb > (need * 1.05).toLong()
    }

    /**
     * Model terpasang terbaik yang muat di memori saat ini.
     * Urutan kualitas: turbo → medium → small → base → tiny.
     */
    fun bestInstalledModel(context: Context, prefs: Prefs): String? {
        val order = listOf("turbo-q5", "turbo", "medium-q5", "small-q5", "small", "base-q5", "base", "tiny")
        for (id in order) {
            val installed = LocalModels.isComplete(LocalModels.fileFor(context, id), id)
            if (!installed) continue
            if (!canLoad(context, id)) continue
            if (prefs.rejectedModels.contains(id)) continue
            return id
        }
        return null
    }

    fun summary(context: Context): String {
        val i = info(context)
        return "RAM tersedia ${i.availMb} MB dari ${i.totalMb} MB"
    }

    fun formatMb(mb: Long): String = String.format(Locale.US, "%d MB", mb)

    @Suppress("unused")
    private fun is64Bit(): Boolean = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
}
