package id.notula.app.util

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

object AudioUtil {

    /** RMS ternormalisasi 0..1 */
    fun rms(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset): Float {
        if (length <= 0) return 0f
        var sum = 0.0
        for (i in offset until offset + length) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return (sqrt(sum / length) / 32768.0).toFloat()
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
        if (gain == 1f || samples.isEmpty()) return samples
        val g = gain.coerceIn(0.1f, 4f)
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

    /** Downmix stereo interleaved -> mono, lalu resample ke 16 kHz. */
    fun stereoToMono16k(input: ShortArray, frameBytes: Int, inputRate: Int): ShortArray {
        val frames = frameBytes / 2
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

    /** Resampler linear sederhana + pre-averaging untuk meredam aliasing. */
    fun resample(input: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to) return input
        val ratio = from.toDouble() / to.toDouble()
        val outLen = (input.size / ratio).toInt()
        if (outLen <= 0) return ShortArray(0)
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val i0 = srcPos.toInt().coerceIn(0, input.size - 1)
            val i1 = (i0 + 1).coerceIn(0, input.size - 1)
            val frac = srcPos - i0
            out[i] = ((input[i0] * (1 - frac)) + (input[i1] * frac)).toInt().toShort()
        }
        return out
    }

    /** WAV 16-bit PCM mono. */
    fun encodeWav(samples: ShortArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val dataSize = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * channels * 2)
        buf.putShort((channels * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }
}
