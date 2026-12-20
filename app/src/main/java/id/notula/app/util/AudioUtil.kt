package id.notula.app.util

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

object AudioUtil {

    /** RMS ternormalisasi 0..1 */
    fun rms(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset): Float {
        val start = offset.coerceIn(0, samples.size)
        val count = length.coerceIn(0, samples.size - start)
        if (count <= 0) return 0f
        var sum = 0.0
        for (i in start until start + count) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return (sqrt(sum / count) / 32768.0).toFloat()
    }

    fun peak(samples: ShortArray): Float {
        var m = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > m) m = a
        }
        return m / 32768f
    }

    /** Perkuat/lemahkan PCM 16-bit dengan batas aman (clamp) agar tidak pecah. */
    fun applyGain(samples: ShortArray, gain: Float): ShortArray {
        val safeGain = if (gain.isFinite()) gain else 1f
        if (safeGain == 1f || samples.isEmpty()) return samples
        val g = safeGain.coerceIn(0.1f, 4f)
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = samples[i] * g
            out[i] = when {
                v > 32767f -> 32767
                v < -32768f -> -32768
                else -> v.toInt().toShort()
            }
        }
        return out
    }

    fun toFloat(samples: ShortArray): FloatArray {
        val out = FloatArray(samples.size)
        for (i in samples.indices) out[i] = samples[i] / 32768f
        return out
    }

    /**
     * Downmix stereo interleaved -> mono, lalu resample ke 16 kHz.
     * [sampleCount] adalah jumlah sampel Short yang valid di [input]
     * (2 sampel per frame stereo), BUKAN jumlah byte.
     */
    fun stereoToMono16k(input: ShortArray, sampleCount: Int, inputRate: Int): ShortArray {
        val frames = minOf(sampleCount, input.size).coerceAtLeast(0) / 2
        val mono = ShortArray(frames)
        var i = 0
        var f = 0
        while (f < frames) {
            val l = input[i].toInt()
            val r = input[i + 1].toInt()
            mono[f] = ((l + r) / 2).toShort()
            i += 2
            f++
        }
        return resample(mono, inputRate, 16000)
    }

    fun monoTo16k(input: ShortArray, inputRate: Int): ShortArray = resample(input, inputRate, 16000)

    /**
     * Resampler sederhana. Saat downsample, tiap sampel keluaran adalah
     * rata-rata blok sampel masukan yang dicakupnya (pre-averaging/low-pass
     * kasar) untuk meredam aliasing; saat upsample dipakai interpolasi linear.
     */
    fun resample(input: ShortArray, from: Int, to: Int): ShortArray {
        if (from <= 0 || to <= 0 || input.isEmpty()) return ShortArray(0)
        if (from == to) return input
        val ratio = from.toDouble() / to.toDouble()
        val outLenLong = (input.size / ratio).toLong()
        if (outLenLong <= 0L || outLenLong > 100_000_000L) return ShortArray(0)
        val outLen = outLenLong.toInt()
        val out = ShortArray(outLen)
        if (ratio > 1.0) {
            // Downsample: rata-ratakan blok [i*ratio, (i+1)*ratio).
            for (i in 0 until outLen) {
                val start = (i * ratio).toInt().coerceIn(0, input.size - 1)
                val end = ((i + 1) * ratio).toInt().coerceIn(start + 1, input.size)
                var sum = 0L
                for (j in start until end) sum += input[j]
                out[i] = (sum / (end - start)).toShort()
            }
        } else {
            for (i in 0 until outLen) {
                val srcPos = i * ratio
                val i0 = srcPos.toInt().coerceIn(0, input.size - 1)
                val i1 = (i0 + 1).coerceIn(0, input.size - 1)
                val frac = srcPos - i0
                out[i] = ((input[i0] * (1 - frac)) + (input[i1] * frac)).toInt().toShort()
            }
        }
        return out
    }

    /** WAV 16-bit PCM. */
    fun encodeWav(samples: ShortArray, sampleRate: Int, channels: Int = 1): ByteArray {
        require(sampleRate > 0) { "sampleRate must be > 0" }
        require(channels in 1..16) { "unsupported channels: $channels" }
        require(samples.size % channels == 0) { "sample count not aligned to channels" }
        val dataSizeLong = samples.size.toLong() * 2L
        val totalSizeLong = 44L + dataSizeLong
        require(totalSizeLong <= Int.MAX_VALUE) { "WAV buffer too large" }
        val byteRateLong = sampleRate.toLong() * channels.toLong() * 2L
        require(byteRateLong <= Int.MAX_VALUE) { "byteRate overflow" }
        val dataSize = dataSizeLong.toInt()
        val buf = ByteBuffer.allocate(totalSizeLong.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRateLong.toInt())
        buf.putShort((channels * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }
}
