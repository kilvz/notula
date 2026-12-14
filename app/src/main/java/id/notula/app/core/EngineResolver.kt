package id.notula.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.SpeechRecognizer
import id.notula.app.stt.QwenManager

/**
 * Menentukan mesin yang benar-benar dipakai.
 *
 * Urutan fallback:
 * 1. Mesin pilihan (mis. API lain) bila internet tersedia.
 * 2. Whisper lokal bila modelnya sudah ada.
 * 3. Android built-in (khusus mikrofon) bila model lokal belum ada.
 */
object EngineResolver {

    data class Choice(
        val engine: Engine,
        val message: String? = null
    )

    fun hasNetwork(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    fun resolve(context: Context, prefs: Prefs): Choice {
        val localReady = localPath(context, prefs) != null
        val androidReady = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }
            .getOrDefault(false)
        val micOnly = prefs.mode == CaptureMode.MIC
        val online = hasNetwork(context)

        fun fallback(from: Engine): Choice = when {
            localReady -> Choice(
                Engine.LOCAL,
                "${from.title} tidak tersedia — beralih ke Whisper lokal."
            )
            micOnly && androidReady -> Choice(
                Engine.ANDROID,
                "${from.title} tidak tersedia — memakai pengenalan suara Android."
            )
            else -> Choice(
                from,
                if (micOnly) {
                    "Tidak ada mesin yang siap. Sambungkan internet atau unduh model lokal."
                } else {
                    "Audio aplikasi butuh internet atau model lokal. Unduh model di Pengaturan."
                }
            )
        }

        return when (prefs.engine) {
            Engine.ANDROID -> Choice(Engine.ANDROID)
            Engine.LOCAL -> if (localReady) Choice(Engine.LOCAL) else fallback(Engine.LOCAL)
            Engine.QWEN -> if (QwenManager.isInstalled(context)) {
                Choice(Engine.QWEN)
            } else {
                fallback(Engine.QWEN)
            }
            else -> if (online) Choice(prefs.engine) else fallback(prefs.engine)
        }
    }

    /** Path model lokal yang siap dipakai (mengikuti autoModel/bestModelId). */
    fun localPath(context: Context, prefs: Prefs): String? {
        if (prefs.localModelId == "custom") {
            prefs.customModelPath?.takeIf { java.io.File(it).exists() }?.let { return it }
        }
        // Pakai resolusi penyimpanan aktif (internal / kartu SD / folder SAF).
        // Tanpa ini, model di folder pilihan dianggap tidak ada dan aplikasi
        // diam-diam jatuh ke engine Android.
        History.prefs.modelPath(Engine.LOCAL)?.let { return it }
        // Cadangan: pembacaan berbasis berkas (lokasi lama).
        if (prefs.autoModel) {
            prefs.bestModelId?.let { id ->
                LocalModels.fileFor(context, id)?.takeIf { it.exists() }?.let { return it.absolutePath }
            }
        }
        return LocalModels.fileFor(context, prefs.localModelId)
            ?.takeIf { it.exists() && it.length() > 5_000_000 }
            ?.absolutePath
    }
}
