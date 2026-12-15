package id.notula.app.stt

import id.notula.app.core.UiText
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import id.notula.app.util.AudioUtil

/**
 * Men-decode file audio apa pun yang didukung Android (wav, m4a, mp3, ogg/opus)
 * menjadi PCM mono 16 kHz.
 */
object AudioFileDecoder {

    private class PcmCollector(start: Int = 1 shl 20) {
        var data = ShortArray(start)
        var size = 0
        fun add(src: ShortArray, count: Int) {
            if (size + count > data.size) {
                data = data.copyOf((data.size * 2).coerceAtLeast(size + count))
            }
            System.arraycopy(src, 0, data, size, count)
            size += count
        }
        fun toArray(): ShortArray = data.copyOf(size)
    }

    fun decode(context: Context, uri: Uri): ShortArray {
        val extractor = MediaExtractor()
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
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var encoding = format.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

            val collector = PcmCollector()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0

            while (!outputDone) {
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
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            when (encoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> {
                                    val fb = buf.asFloatBuffer()
                                    val n = fb.remaining()
                                    val tmp = ShortArray(n)
                                    for (i in 0 until n) {
                                        tmp[i] = (fb.get(i).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                    }
                                    collector.add(tmp, n)
                                }
                                else -> {
                                    val sb = buf.asShortBuffer()
                                    val n = sb.remaining()
                                    val tmp = ShortArray(n)
                                    sb.get(tmp, 0, n)
                                    collector.add(tmp, n)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }

            codec.stop()
            codec.release()

            var pcm = collector.toArray()
            if (channels > 1) {
                val mono = ShortArray(pcm.size / channels)
                var i = 0
                var o = 0
                while (i + channels - 1 < pcm.size) {
                    var sum = 0
                    for (c in 0 until channels) sum += pcm[i + c].toInt()
                    mono[o] = (sum / channels).toShort()
                    i += channels
                    o++
                }
                pcm = mono
            }
            if (sampleRate != 16000) pcm = AudioUtil.resample(pcm, sampleRate, 16000)
            if (pcm.size < 1600) error("Audio terlalu pendek")
            return pcm
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun MediaFormat.intOr(key: String, def: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(def) else def
}
