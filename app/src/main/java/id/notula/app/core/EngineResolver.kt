package id.notula.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.SpeechRecognizer
import android.os.Build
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
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    fun resolve(context: Context, prefs: Prefs): Choice {
        val localReady = localPath(context, prefs) != null
        val androidReady = isOfflineAndroidAvailable(context)
        val micOnly = prefs.mode == CaptureMode.MIC
        val online = hasNetwork(context)

        fun fallback(from: Engine): Choice = when {
            localReady -> Choice(
                Engine.LOCAL,
                UiText.engineNotAvailableLocal(UiText.engineTitle(from))
            )
            micOnly && androidReady -> Choice(
                Engine.ANDROID,
                UiText.engineNotAvailableAndroid(UiText.engineTitle(from))
            )
            else -> Choice(
                from,
                if (micOnly) {
                    UiText.noEngineReady
                } else {
                    UiText.appAudioNeedsOnlineOrModel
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

    fun isOfflineAndroidAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)

    /** Path model lokal yang siap dipakai (mengikuti autoModel/bestModelId). */
    fun localPath(context: Context, prefs: Prefs): String? {
        if (prefs.localModelId == "custom") {
            prefs.customModelPath?.takeIf { java.io.File(it).exists() }?.let { return it }
        }
        if (prefs.autoModel) {
            prefs.bestModelId?.let { id ->
                LocalModels.fileFor(context, id)?.takeIf { LocalModels.isComplete(it, id) }?.let { return it.absolutePath }
            }
        }
        return LocalModels.fileFor(context, prefs.localModelId)
            ?.takeIf { LocalModels.isComplete(it, prefs.localModelId) }
            ?.absolutePath
    }
}
