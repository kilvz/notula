package id.notula.app.stt

import id.notula.app.core.UiText
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import id.notula.app.util.AudioUtil
import kotlinx.coroutines.ensureActive

/**
 * Men-decode file audio apa pun yang didukung Android (wav, m4a, mp3, ogg/opus)
 * menjadi PCM mono 16 kHz.
 */
object AudioFileDecoder {

    /** Decode one buffer at a time; the consumer applies backpressure. */
    suspend fun decode(
        context: Context, uri: Uri, consume: suspend (ShortArray, Long) -> Unit
    ) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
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

            val mime = format.getString(MediaFormat.KEY_MIME) ?: error(UiText.unknownAudioFormat)
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var encoding = format.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0
            var streamResampler: AudioUtil.StreamingResampler? = null
            var streamRate = -1
            var lastEndMs = 0L

            while (!outputDone) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                guard++
                if (guard > 2_000_000) error("Decode audio terlalu lama")

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        buf.clear()
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outIdx = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        sampleRate = f.intOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        channels = f.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        encoding = f.intOr(MediaFormat.KEY_PCM_ENCODING, encoding)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outIdx >= 0) {
                        val buf = codec.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0) {
                            buf.order(java.nio.ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val pcm = when (encoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> {
                                    val fb = buf.asFloatBuffer()
                                    val n = fb.remaining()
                                    val tmp = ShortArray(n)
                                    for (i in 0 until n) {
                                        tmp[i] = (fb.get(i).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                    }
                                    tmp
                                }
                                else -> {
                                    val sb = buf.asShortBuffer()
                                    val n = sb.remaining()
                                    val tmp = ShortArray(n)
                                    sb.get(tmp, 0, n)
                                    tmp
                                }
                            }
                            val mono = downmix(pcm, channels)
                            val normalized = if (sampleRate == 16000 || mono.isEmpty()) mono else {
                                val r = streamResampler?.takeIf { streamRate == sampleRate }
                                    ?: AudioUtil.StreamingResampler(sampleRate, 16000).also {
                                        streamResampler = it
                                        streamRate = sampleRate
                                    }
                                r.process(mono)
                            }
                            val offset = (info.presentationTimeUs / 1000).coerceAtLeast(0L)
                            codec.releaseOutputBuffer(outIdx, false)
                            if (normalized.isNotEmpty()) {
                                lastEndMs = offset + normalized.size / 16L
                                consume(normalized, offset)
                            }
                        } else codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            streamResampler?.flush()?.takeIf { it.isNotEmpty() }?.let { tail ->
                consume(tail, lastEndMs)
            }
        } finally {
            decoder?.let { codec ->
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            runCatching { extractor.release() }
        }
    }

    internal fun downmix(pcm: ShortArray, channels: Int): ShortArray {
        require(channels > 0)
        if (channels == 1) return pcm
        val frames = pcm.size / channels
        return ShortArray(frames) { frame ->
            var sum = 0L
            for (c in 0 until channels) sum += pcm[frame * channels + c]
            (sum / channels).toShort()
        }
    }

    internal fun normalize(pcm: ShortArray, channels: Int, sampleRate: Int): ShortArray {
        require(channels > 0 && sampleRate > 0)
        val mono = downmix(pcm, channels)
        return if (sampleRate == 16000 || mono.isEmpty()) mono else AudioUtil.resample(mono, sampleRate, 16000)
    }

    private fun MediaFormat.intOr(key: String, def: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(def) else def
}
