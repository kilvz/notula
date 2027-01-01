package id.notula.app.util

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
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

    /** Downmix interleaved stereo samples ([frames] frames = 2*frames shorts). */
    fun stereoToMono(input: ShortArray, frames: Int): ShortArray {
        val count = min(frames, input.size / 2)
        val mono = ShortArray(count)
        var i = 0
        for (f in 0 until count) {
            mono[f] = ((input[i].toInt() + input[i + 1].toInt()) / 2).toShort()
            i += 2
        }
        return mono
    }

    /** Downmix stereo interleaved -> mono, lalu resample ke 16 kHz. */
    fun stereoToMono16k(input: ShortArray, frameBytes: Int, inputRate: Int): ShortArray {
        val mono = stereoToMono(input, frameBytes / 2)
        return resample(mono, inputRate, 16000)
    }

    fun monoTo16k(input: ShortArray, inputRate: Int): ShortArray = resample(input, inputRate, 16000)

    /**
     * Stateful windowed-sinc low-pass + fractional resampler.
     *
     * Phase (next output position) and recent input samples carry across
     * [process] calls, so chunking does not change the output. Call [flush]
     * once at the end of the stream to emit the remaining tail. Reset it on a
     * real discontinuity (format change / new recording).
     */
    class StreamingResampler(private val from: Int, private val to: Int) {
        private val step = from.toDouble() / to.toDouble()
        private val taps: FloatArray
        private val half: Int
        private var buffer = FloatArray(2048)
        private var bufferSize = 0
        private var bufferStart = 0L
        private var totalIn = 0L
        private var emitted = 0L
        private var flushed = false

        init {
            require(from > 0 && to > 0) { "Invalid sample rate" }
            if (from == to) {
                taps = FloatArray(0)
                half = 0
            } else {
                // 63-tap Blackman-windowed sinc with 10% transition margin.
                val n = 63
                half = (n - 1) / 2
                val fc = 0.5 * min(1.0, to.toDouble() / from.toDouble()) * 0.90
                val h = DoubleArray(n)
                var sum = 0.0
                for (k in 0 until n) {
                    val x = (k - half).toDouble()
                    val u = 2.0 * fc * x
                    val sinc = if (abs(u) < 1e-9) 1.0 else sin(Math.PI * u) / (Math.PI * u)
                    val w = if (n == 1) 1.0 else
                        0.42 - 0.5 * cos(2.0 * Math.PI * k / (n - 1)) +
                            0.08 * cos(4.0 * Math.PI * k / (n - 1))
                    h[k] = 2.0 * fc * sinc * w
                    sum += h[k]
                }
                taps = FloatArray(n) { (h[it] / sum).toFloat() }
            }
        }

        fun reset() {
            bufferSize = 0
            bufferStart = 0L
            totalIn = 0L
            emitted = 0L
            flushed = false
        }

        fun process(input: ShortArray): ShortArray {
            if (from == to) return input.copyOf()
            check(!flushed) { "Resampler already flushed" }
            if (input.isEmpty()) return ShortArray(0)
            val needed = bufferSize + input.size
            if (needed > buffer.size) {
                var newSize = buffer.size
                while (newSize < needed) newSize *= 2
                buffer = buffer.copyOf(newSize)
            }
            for (s in input) buffer[bufferSize++] = s / 32768f
            totalIn += input.size
            val target = totalIn * to / from
            val out = ShortList((input.size * to / from) + 4)
            while (emitted < target) {
                val pos = emitted * step
                // Need one right-hand sample for fractional interpolation.
                if (floor(pos + half).toLong() + 2 > totalIn) break
                out.add(outputAt(pos))
                emitted++
            }
            trim()
            return out.toArray()
        }

        fun flush(): ShortArray {
            if (from == to) return ShortArray(0)
            if (flushed) return ShortArray(0)
            val target = totalIn * to / from
            val out = ShortList(64)
            while (emitted < target) {
                out.add(outputAt(emitted * step))
                emitted++
            }
            flushed = true
            return out.toArray()
        }

        private fun outputAt(pos: Double): Short {
            var sum = 0.0
            for (k in taps.indices) {
                sum += taps[k] * sampleAt(pos - half + k)
            }
            return (sum * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort()
        }

        private fun sampleAt(position: Double): Float {
            val i0 = floor(position).toLong()
            val frac = (position - i0).toFloat()
            val a = sample(i0)
            if (frac == 0f) return a
            return a + (sample(i0 + 1) - a) * frac
        }

        private fun sample(index: Long): Float {
            if (index < 0 || index >= totalIn) return 0f
            val offset = index - bufferStart
            if (offset < 0 || offset >= bufferSize) return 0f
            return buffer[offset.toInt()]
        }

        private fun trim() {
            val keepFrom = floor(emitted * step - half).toLong()
            val drop = (keepFrom - bufferStart).coerceIn(0L, bufferSize.toLong()).toInt()
            if (drop > 0) {
                System.arraycopy(buffer, drop, buffer, 0, bufferSize - drop)
                bufferSize -= drop
                bufferStart += drop
            }
        }

        private class ShortList(initial: Int) {
            private var data = ShortArray(initial.coerceAtLeast(1))
            private var size = 0
            fun add(value: Short) {
                if (size == data.size) data = data.copyOf(data.size * 2)
                data[size++] = value
            }
            fun toArray(): ShortArray = data.copyOf(size)
        }
    }

    /** One-shot low-pass resampling. Use [StreamingResampler] for live chunks. */
    fun resample(input: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to) return input
        if (input.isEmpty()) return ShortArray(0)
        val r = StreamingResampler(from, to)
        val head = r.process(input)
        val tail = r.flush()
        if (tail.isEmpty()) return head
        val out = ShortArray(head.size + tail.size)
        System.arraycopy(head, 0, out, 0, head.size)
        System.arraycopy(tail, 0, out, head.size, tail.size)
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
