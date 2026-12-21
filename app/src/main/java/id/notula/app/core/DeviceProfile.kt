package id.notula.app.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.util.Locale

/**
 * Profil perangkat: RAM, inti CPU, frekuensi, SoC, dan kelas performa.
 * Dipakai untuk menentukan model lokal awal sebelum diuji kecepatannya.
 */
data class DeviceProfile(
    val ramGb: Double,
    val cores: Int,
    val maxFreqMhz: Int,
    val soc: String,
    val abi: String,
    val performanceClass: Int,
    val dotProduct: Boolean,
    val score: Int
) {
    val tierLabel: String
        get() = UiText.tierLabel(score)

    val recommendedModelId: String
        get() = when {
            score >= 75 -> "turbo-q5"
            score >= 55 -> "small-q5"
            score >= 40 -> "base-q5"
            else -> "tiny"
        }

    fun summary(): String = buildString {
        append("RAM ${"%.1f".format(Locale.US, ramGb)} GB")
        append(if (UiStrings.isEnglish) " · ${cores} cores" else " · ${cores} core")
        if (maxFreqMhz > 0) append(" · ${"%.1f".format(Locale.US, maxFreqMhz / 1000f)} GHz")
        append(" · $soc")
        if (performanceClass > 0) {
            append(if (UiStrings.isEnglish) " · class $performanceClass" else " · kelas $performanceClass")
        }
    }

    fun reason(): String = UiText.deviceSummary(
        score, tierLabel, LocalModels.byId(recommendedModelId)?.title ?: recommendedModelId
    )
}

object DeviceDetect {

    @Volatile private var cached: DeviceProfile? = null

    /** Profil perangkat (di-cache: pembacaan /sys tidak diulang tiap recompose). */
    fun profile(context: Context): DeviceProfile {
        cached?.let { return it }
        return compute(context).also { cached = it }
    }

    private fun compute(context: Context): DeviceProfile {
        val ramGb = runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.totalMem / (1024.0 * 1024.0 * 1024.0)
        }.getOrDefault(4.0)

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val maxFreq = readMaxFreqMhz(cores)
        val soc = readSoc()
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: Build.CPU_ABI
        val perfClass = if (Build.VERSION.SDK_INT >= 31) {
            runCatching { Build.VERSION.MEDIA_PERFORMANCE_CLASS }.getOrDefault(0)
        } else 0
        val dotprod = abi.startsWith("arm64") && readCpuFeatures().let {
            it.contains("asimddp") || it.contains("i8mm")
        }

        val score = (
            (ramGb / 12.0).coerceAtMost(1.0) * 45 +
                (cores / 8.0).coerceAtMost(1.0) * 20 +
                (if (maxFreq > 0) (maxFreq / 2800.0).coerceAtMost(1.0) * 25 else 10.0) +
                (when {
                    perfClass >= 33 -> 10.0
                    perfClass >= 31 -> 6.0
                    else -> 0.0
                }) +
                (if (dotprod) 5.0 else 0.0)
            ).toInt().coerceIn(0, 100)

        return DeviceProfile(
            ramGb = ramGb,
            cores = cores,
            maxFreqMhz = maxFreq,
            soc = soc,
            abi = abi,
            performanceClass = perfClass,
            dotProduct = dotprod,
            score = score
        )
    }

    private fun readMaxFreqMhz(cores: Int): Int {
        var maxKhz = 0
        // Pindai semua kemungkinan CPU (big.LITTLE bisa punya core offline
        // atau prime core di indeks > availableProcessors saat startup).
        for (i in 0 until 16) {
            val f = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            val v = runCatching { f.readText().trim().toInt() }.getOrNull() ?: continue
            if (v > maxKhz) maxKhz = v
        }
        if (maxKhz == 0) {
            val f = File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq")
            maxKhz = runCatching { f.readText().trim().toInt() }.getOrDefault(0)
        }
        return if (maxKhz > 0) maxKhz / 1000 else 0
    }

    private fun readCpuFeatures(): String = runCatching {
        File("/proc/cpuinfo").useLines { lines ->
            lines.filter { it.startsWith("Features", true) }.joinToString(" ")
        }
    }.getOrDefault("").lowercase(Locale.ROOT)

    private fun readSoc(): String {
        val manufacturer = if (Build.VERSION.SDK_INT >= 31) {
            runCatching { Build.SOC_MANUFACTURER }.getOrDefault("")
        } else ""
        val model = if (Build.VERSION.SDK_INT >= 31) {
            runCatching { Build.SOC_MODEL }.getOrDefault("")
        } else ""
        val parts = listOf(manufacturer, model)
            .filter { it.isNotBlank() && !it.equals("unknown", true) }
        if (parts.isNotEmpty()) return parts.joinToString(" ")
        val hw = Build.HARDWARE.takeIf { !it.equals("unknown", true) } ?: Build.BOARD
        return hw
    }
}
