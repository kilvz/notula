package id.notula.app.stt

import id.notula.app.core.MemoryGuard
import id.notula.app.core.UiText
import id.notula.app.core.UiStrings
import android.content.ContentResolver
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Men-decode file audio apa pun yang didukung Android (wav, m4a, mp3, ogg/opus)
 * menjadi PCM mono 16 kHz.
 *
 * Downmix + resample dilakukan streaming per buffer output codec, jadi
 * puncak memori hanya PCM mono 16 kHz hasil akhir (bukan PCM mentah
 * multi-channel sample-rate asli + salinannya). Durasi dibatasi
 * [MAX_DURATION_MS] agar file sangat panjang tidak OOM.
 */
object AudioFileDecoder {

    /** Batas durasi file impor: 1 jam (≈115 MB PCM mono 16 kHz). */
    private const val MAX_DURATION_MS = 60L * 60L * 1000L
    private const val MAX_SAMPLES = 16000 * 3600
    private const val MAX_DECODE_MS = 10L * 60L * 1000L
    private const val TARGET_RATE = 16000

    /**
     * Resampler linear streaming: posisi output fraksional dan sampel
     * terakhir chunk sebelumnya dibawa antar-buffer, jadi tidak ada
     * lompatan/drift di batas buffer.
     */
    private class StreamingResampler(
        private val fromRate: Int,
        private val emit: (ShortArray, Int) -> Unit
    ) {
        private val ratio = fromRate.toDouble() / TARGET_RATE.toDouble()
        private val avgWindow = if (ratio > 1.0) ratio.toInt().coerceIn(2, 8) else 1
        private val historyLen = if (avgWindow > 1) avgWindow else 0
        private val history = ShortArray(historyLen)
        private var historyPos = 0
        private var historyCount = 0
        private var nextPos = 0.0       // posisi input global output berikutnya
        private var inputStart = 0L     // indeks global sampel pertama chunk ini
        private var prev: Short = 0     // sampel terakhir chunk sebelumnya
        private var hasPrev = false

        fun feed(mono: ShortArray, count: Int) {
            if (count <= 0) return
            if (fromRate == TARGET_RATE) {
                emit(mono, count)
                inputStart += count
                prev = mono[count - 1]
                hasPrev = true
                return
            }
            val lastIdx = inputStart + count - 1
            val out = ShortArray(((count / ratio).toInt() + 2).coerceAtLeast(2))
            var outCount = 0
            // Emit hanya output yang kedua sampel interpolasinya sudah ada;
            // sisanya menunggu chunk berikutnya (atau flush()).
            while (nextPos.toLong() + 1L <= lastIdx) {
                if (outCount == out.size) {
                    emit(out, outCount)
                    outCount = 0
                }
                out[outCount++] = sampleAt(mono, nextPos)
                nextPos += ratio
            }
            if (outCount > 0) emit(out, outCount)
            rememberTail(mono, count)
            prev = mono[count - 1]
            hasPrev = true
            inputStart += count
        }

        private fun rememberTail(mono: ShortArray, count: Int) {
            if (historyLen <= 0) return
            val from = maxOf(0, count - historyLen)
            for (i in from until count) {
                history[historyPos] = mono[i]
                historyPos = (historyPos + 1) % historyLen
                if (historyCount < historyLen) historyCount++
            }
        }

        fun flush() {
            if (fromRate == TARGET_RATE || !hasPrev) return
            val lastIdx = inputStart - 1
            if (lastIdx < 0) return
            val out = ShortArray(4)
            var outCount = 0
            // Di ekor gunakan rata-rata jendela low-pass terakhir, bukan sampel
            // mentah, agar tidak ada lonjakan di sambungan akhir.
            var sum = 0L
            var n = 0
            if (historyCount > 0 && historyLen > 0) {
                for (k in 0 until historyCount) {
                    sum += history[(historyPos - historyCount + k + historyLen * 4) % historyLen]
                    n++
                }
            } else {
                sum = prev.toLong()
                n = 1
            }
            val tail = Math.round(sum.toDouble() / n).toInt()
                .coerceIn(-32768, 32767).toShort()
            while (nextPos <= lastIdx.toDouble()) {
                if (outCount == out.size) {
                    emit(out, outCount)
                    outCount = 0
                }
                out[outCount++] = tail
                nextPos += ratio
            }
            if (outCount > 0) emit(out, outCount)
        }

        private fun averagedAt(mono: ShortArray, globalIdx: Long): Double {
            if (avgWindow <= 1) return valueAt(mono, globalIdx).toDouble()
            var sum = 0.0
            for (k in 0 until avgWindow) {
                sum += valueAt(mono, globalIdx - k)
            }
            return sum / avgWindow
        }

        private fun sampleAt(mono: ShortArray, pos: Double): Short {
            val i0 = pos.toLong()
            val frac = pos - i0.toDouble()
            // Downsample memakai rata-rata bergerak kausal sebagai low-pass
            // sederhana untuk menekan aliasing frekuensi tinggi.
            val a = averagedAt(mono, i0)
            val b = averagedAt(mono, i0 + 1)
            return Math.round(((a * (1.0 - frac)) + (b * frac)))
                .coerceIn(-32768, 32767).toShort()
        }

        private fun valueAt(mono: ShortArray, globalIdx: Long): Int {
            if (globalIdx >= inputStart) {
                val idx = (globalIdx - inputStart).toInt()
                return if (idx in mono.indices) mono[idx].toInt() else prev.toInt()
            }
            val back = inputStart - globalIdx
            if (historyLen > 0 && back in 1..historyCount.toLong()) {
                val idx = ((historyPos - back.toInt()) % historyLen + historyLen) % historyLen
                return history[idx].toInt()
            }
            return 0
        }
    }

    /**
     * API lama: hasilkan satu ShortArray penuh (hanya test/kompatibilitas;
     * produksi memakai [decodeStream]). Mengumpulkan potongan lalu menyatukan
     * sekali agar tidak ada pertumbuhan buffer + salinan ganda.
     */
    @Deprecated("Gunakan decodeStream agar tidak menampung seluruh PCM di heap")
    fun decode(
        context: Context,
        uri: Uri,
        isCancelled: () -> Boolean = { false }
    ): ShortArray {
        val chunks = ArrayList<ShortArray>()
        var total = 0L
        decodeStream(context, uri, isCancelled) { chunk, count ->
            if (count > 0) {
                if (count > MAX_SAMPLES - total) error(UiText.audioTooLong)
                chunks += chunk.copyOf(count)
                total += count
            }
        }
        val out = ShortArray(total.toInt())
        var off = 0
        for (c in chunks) {
            System.arraycopy(c, 0, out, off, c.size)
            off += c.size
        }
        return out
    }

    /**
     * Decode streaming: setiap output PCM 16 kHz dikirim ke [onPcm] segera
     * (tanpa menampung seluruh file di satu ShortArray). Return jumlah sampel
     * total. Callback harus menyalin data bila ingin menyimpannya.
     */
    fun decodeStream(
        context: Context,
        uri: Uri,
        isCancelled: () -> Boolean = { false },
        onPcm: (ShortArray, Int) -> Unit
    ): Int {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false
        try {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT) {
                UiText.audioFileUnsupported
            }
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            require(trackIndex >= 0 && format != null) { UiText.noAudioInFile }
            extractor.selectTrack(trackIndex)

            // Tolak file terlalu panjang di muka bila durasi diketahui;
            // collector tetap menjadi pagar bila metadata berbohong/absen.
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                val durationUs = runCatching { format.getLong(MediaFormat.KEY_DURATION) }
                    .getOrDefault(0L)
                if (durationUs > MAX_DURATION_MS * 1000L) {
                    error(UiText.audioTooLong)
                }
            }

            val mime = format.getString(MediaFormat.KEY_MIME) ?: error(UiText.unknownAudioFormat)
            var sampleRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var encoding = format.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            // Tolak metadata format tak valid SEBELUM codec dibuat/dinyalakan.
            validateFormat(sampleRate, channels, encoding)
            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()
            codecStarted = true

            var totalOut = 0L
            val emit: (ShortArray, Int) -> Unit = { arr, count ->
                if (count > 0) {
                    if (totalOut + count > MAX_SAMPLES.toLong()) error(UiText.audioTooLong)
                    onPcm(arr, count)
                    totalOut += count
                }
            }
            var resampler = StreamingResampler(sampleRate, emit)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0
            val deadline = SystemClock.elapsedRealtime() + MAX_DECODE_MS

            while (!outputDone) {
                if (isCancelled()) error(UiText.cancelled)
                guard++
                if (guard > 2_000_000 || SystemClock.elapsedRealtime() > deadline) {
                    error(UiText.audioDecodeTooSlow)
                }
                if ((guard and 0xFF) == 0 && MemoryGuard.info(context).availMb < 96L) {
                    error(UiText.lowRamStopped)
                }

                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = dec.getInputBuffer(inIdx)
                        if (buf == null) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                        } else {
                            buf.clear()
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(
                                    inIdx, 0, size,
                                    extractor.sampleTime.coerceAtLeast(0L), 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                when (val outIdx = dec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = dec.outputFormat
                        val newRate = f.intOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        val newChannels = f.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        encoding = f.intOr(MediaFormat.KEY_PCM_ENCODING, encoding)
                        validateFormat(newRate, newChannels, encoding)
                        if (newRate != sampleRate) {
                            // Format berubah di tengah stream (jarang): mulai
                            // resampler baru, kontinuitas fraksional direset.
                            resampler.flush()
                            resampler = StreamingResampler(newRate, emit)
                        }
                        sampleRate = newRate
                        channels = newChannels
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outIdx >= 0) {
                        try {
                            val buf = dec.getOutputBuffer(outIdx)
                            val isCodecConfig = (info.flags and
                                MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (!isCodecConfig && buf != null &&
                                info.size > 0 && info.offset >= 0
                            ) {
                                val cap = buf.capacity().toLong()
                                val start = info.offset.toLong()
                                val endLong = minOf(start + info.size.toLong(), cap)
                                if (endLong > start && endLong <= Int.MAX_VALUE.toLong()) {
                                    val end = endLong.toInt()
                                    buf.limit(end)
                                    buf.position(info.offset)
                                    val mono = decodeBufferToMono(buf, encoding, channels)
                                    resampler.feed(mono, mono.size)
                                }
                            }
                        } finally {
                            dec.releaseOutputBuffer(outIdx, false)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            resampler.flush()

            if (totalOut < 1600L) error(UiText.audioTooShort)
            return totalOut.toInt()
        } finally {
            // Codec selalu stop+release (dulu bocor pada setiap exception
            // sampai kuota decoder perangkat habis), lalu extractor.
            if (codecStarted) runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun validateFormat(sampleRate: Int, channels: Int, encoding: Int) {
        require(sampleRate in 8000..192000) { UiText.unknownAudioFormat }
        require(channels in 1..8) { UiText.unknownAudioFormat }
        require(
            encoding == AudioFormat.ENCODING_PCM_16BIT ||
                encoding == AudioFormat.ENCODING_PCM_FLOAT ||
                encoding == AudioFormat.ENCODING_PCM_8BIT ||
                encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED ||
                encoding == AudioFormat.ENCODING_PCM_32BIT
        ) { UiText.unknownAudioFormat }
    }

    /**
     * Satu buffer output codec -> mono 16-bit. Encoding selain 16-bit/float
     * dikonversi eksplisit (8/24/32-bit), bukan diasumsikan 16-bit yang
     * menghasilkan noise. Byte order native sesuai kontrak MediaCodec.
     */
    private fun decodeBufferToMono(buf: ByteBuffer, encoding: Int, channels: Int): ShortArray {
        buf.order(ByteOrder.nativeOrder())
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 4 // FLOAT / 32BIT
        }
        val base = buf.position()
        val totalSamples = buf.remaining() / bytesPerSample
        val frames = totalSamples / channels
        if (frames <= 0) return ShortArray(0)

        // Baca semua sampel interleaved sebagai 16-bit dulu.
        val interleaved = ShortArray(frames * channels)
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val fb = buf.asFloatBuffer()
                for (i in interleaved.indices) {
                    interleaved[i] = (fb.get(i).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
            }
            AudioFormat.ENCODING_PCM_16BIT -> {
                buf.asShortBuffer().get(interleaved, 0, interleaved.size)
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                // PCM 8-bit unsigned, titik tengah 128.
                for (i in interleaved.indices) {
                    interleaved[i] = (((buf.get(base + i).toInt() and 0xFF) - 128) shl 8).toShort()
                }
            }
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                val little = buf.order() == ByteOrder.LITTLE_ENDIAN
                for (i in interleaved.indices) {
                    val o = base + i * 3
                    val b0 = buf.get(o).toInt() and 0xFF
                    val b1 = buf.get(o + 1).toInt() and 0xFF
                    val b2 = buf.get(o + 2).toInt() and 0xFF
                    val v = if (little) {
                        (b0 or (b1 shl 8) or (b2 shl 16)) shl 8 shr 8
                    } else {
                        (b2 or (b1 shl 8) or (b0 shl 16)) shl 8 shr 8
                    }
                    interleaved[i] = (v shr 8).toShort()
                }
            }
            else -> { // ENCODING_PCM_32BIT
                val ib = buf.asIntBuffer()
                for (i in interleaved.indices) {
                    interleaved[i] = (ib.get(i) shr 16).toShort()
                }
            }
        }

        if (channels == 1) return interleaved
        val mono = ShortArray(frames)
        var i = 0
        for (f in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) sum += interleaved[i + c].toInt()
            mono[f] = (sum / channels).toShort()
            i += channels
        }
        return mono
    }

    private fun MediaFormat.intOr(key: String, def: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(def) else def
}
