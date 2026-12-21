package id.notula.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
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
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    /** Android 12+ dengan recognizer on-device yang benar-benar offline. */
    fun isAndroidOnDeviceAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }.getOrDefault(false)

    fun resolve(context: Context, prefs: Prefs): Choice {
        val localReady = localPath(context, prefs) != null
        // Engine.ANDROID berlabel on-device dan online=false: hanya dianggap
        // siap bila recognizer on-device (offline) benar-benar tersedia.
        val androidReady = isAndroidOnDeviceAvailable(context)
        val micOnly = prefs.mode == CaptureMode.MIC
        val online = hasNetwork(context)

        fun cloudConfigured(e: Engine): Boolean = when (e) {
            Engine.LOCAL, Engine.QWEN, Engine.ANDROID -> true
            Engine.CUSTOM -> id.notula.app.stt.Http.isAllowedBaseUrl(prefs.customBaseUrl) &&
                (prefs.keyOf(e).isNotBlank() ||
                    id.notula.app.stt.Http.isLoopbackBaseUrl(prefs.customBaseUrl))
            else -> prefs.keyOf(e).isNotBlank()
        }

        fun fallback(from: Engine): Choice = when {
            localReady -> Choice(
                Engine.LOCAL,
                UiText.engineNotAvailableLocal(UiText.engineTitle(from))
            )
            // Otomatis ke Android hanya bila recognizer on-device tersedia:
            // fallback dari LOCAL/QWEN tidak boleh diam-diam memakai cloud.
            micOnly && androidReady -> Choice(
                Engine.ANDROID,
                UiText.engineNotAvailableAndroid(UiText.engineTitle(from))
            )
            else -> Choice(
                from,
                when {
                    !cloudConfigured(from) && from != Engine.LOCAL && from != Engine.QWEN && from != Engine.ANDROID ->
                        UiText.cloudEngineNotConfigured(UiText.engineTitle(from))
                    micOnly -> UiText.noEngineReady
                    else -> UiText.appAudioNeedsOnlineOrModel
                }
            )
        }

        return when (prefs.engine) {
            Engine.ANDROID -> if (micOnly && androidReady) Choice(Engine.ANDROID) else fallback(Engine.ANDROID)
            Engine.LOCAL -> if (localReady) Choice(Engine.LOCAL) else fallback(Engine.LOCAL)
            Engine.QWEN -> if (QwenManager.isInstalled(context) &&
                MemoryGuard.canRunQwen(context, prefs)
            ) {
                Choice(Engine.QWEN)
            } else {
                fallback(Engine.QWEN)
            }
            else -> {
                val loopbackCustom = prefs.engine == Engine.CUSTOM &&
                    id.notula.app.stt.Http.isLoopbackBaseUrl(prefs.customBaseUrl)
                if ((online || loopbackCustom) && cloudConfigured(prefs.engine)) {
                    Choice(prefs.engine)
                } else fallback(prefs.engine)
            }
        }
    }

    /** Path model lokal yang siap dipakai (mengikuti autoModel/bestModelId). */
    fun localPath(context: Context, prefs: Prefs): String? {
        // Satu sumber kebenaran dengan pipeline: menghormati corruptModels /
        // rejectedModels, validasi berkas kustom, RAM, dan fallback ke model
        // terpasang lain yang masih muat sebelum menyatakan lokal tidak siap.
        val choice = MemoryGuard.resolveLocalModel(context, prefs) ?: return null
        if (choice.id == "custom") {
            return prefs.customModelPath?.takeIf {
                java.io.File(it).let { f -> f.isFile && f.length() > 0 }
            }
        }
        if (choice.id.isBlank() || choice.id == "custom") return null
        if (!LocalModels.isInstalled(context, choice.id)) return null
        return if (ModelPaths.isSafMode()) "saf://${choice.id}"
        else LocalModels.fileFor(context, choice.id)?.absolutePath
    }
}
