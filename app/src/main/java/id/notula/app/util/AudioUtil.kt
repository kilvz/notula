package id.notula.app.util

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

object AudioUtil {

    /** Batas alokasi hasil resample (60 MB PCM) untuk mencegah OOM. */
    private const val MAX_RESAMPLE_OUT = 30_000_000L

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
        if (samples.isEmpty()) return samples
        val safeGain = if (gain.isFinite()) gain else 1f
        val g = safeGain.coerceIn(0.1f, 4f)
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = samples[i] * g
            out[i] = when {
                v > 32767f -> 32767
                v < -32768f -> -32768
                else -> Math.round(v).toInt().toShort()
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
        if (inputRate <= 0) return ShortArray(0)
        val frames = minOf(sampleCount, input.size).coerceAtLeast(0) / 2
        val mono = ShortArray(frames)
        var i = 0
        var f = 0
        while (f < frames) {
            val l = input[i].toInt()
            val r = input[i + 1].toInt()
            mono[f] = Math.round((l + r) / 2.0).toInt()
                .coerceIn(-32768, 32767).toShort()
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
        if (outLenLong <= 0L || outLenLong > MAX_RESAMPLE_OUT) return ShortArray(0)
        val outLen = outLenLong.toInt()
        val out = ShortArray(outLen)
        if (ratio > 1.0) {
            // Downsample: rata-rata berbobot (box filter) atas [i*ratio, (i+1)*ratio).
            for (i in 0 until outLen) {
                val a = i * ratio
                val b = (i + 1) * ratio
                var sum = 0.0
                var weight = 0.0
                var pos = kotlin.math.floor(a)
                while (pos < b && pos < input.size) {
                    val w = minOf(b, pos + 1.0) - maxOf(a, pos)
                    if (w > 0.0) {
                        sum += input[pos.toInt()] * w
                        weight += w
                    }
                    pos += 1.0
                }
                out[i] = Math.round(if (weight > 0.0) sum / weight else 0.0)
                    .coerceIn(-32768, 32767).toShort()
            }
        } else {
            for (i in 0 until outLen) {
                val srcPos = i * ratio
                val i0 = srcPos.toInt().coerceIn(0, input.size - 1)
                val i1 = (i0 + 1).coerceIn(0, input.size - 1)
                val frac = srcPos - i0
                out[i] = Math.round((input[i0] * (1 - frac)) + (input[i1] * frac))
                    .coerceIn(-32768, 32767).toShort()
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
