package com.k2fsa.sherpa.onnx

/**
 * Stream untuk model online (mis. speaker embedding extractor).
 * Berbeda dengan [OfflineStream]: pointer native-nya bukan OfflineStream,
 * jadi jangan pernah memakai OfflineStream untuk hasil createStream()
 * milik SpeakerEmbeddingExtractor.
 */
class OnlineStream(ptr: Long = 0) {
    @Volatile private var ptr: Long = ptr
    private val lock = Any()

    init {
        require(ptr != 0L) { "Failed to create native OnlineStream" }
    }

    private fun handle(): Long = ptr.also {
        check(it != 0L) { "OnlineStream already released" }
    }

    internal fun <T> withHandle(block: (Long) -> T): T =
        synchronized(lock) { block(handle()) }

    fun acceptWaveform(samples: FloatArray, sampleRate: Int) =
        withHandle { p -> acceptWaveform(p, samples, sampleRate) }

    fun inputFinished() = withHandle { p -> inputFinished(p) }

    fun setOption(key: String, value: String) =
        withHandle { p -> setOption(p, key, value) }

    fun getOption(key: String): String =
        withHandle { p -> getOption(p, key) }

    protected fun finalize() = synchronized(lock) {
        val p = ptr
        if (p != 0L) {
            ptr = 0
            delete(p)
        }
    }

    fun release() = finalize()

    fun use(block: (OnlineStream) -> Unit) {
        try {
            block(this)
        } finally {
            release()
        }
    }

    private external fun acceptWaveform(ptr: Long, samples: FloatArray, sampleRate: Int)
    private external fun inputFinished(ptr: Long)
    private external fun setOption(ptr: Long, key: String, value: String)
    private external fun getOption(ptr: Long, key: String): String
    private external fun delete(ptr: Long)

    companion object {
        init {
            System.loadLibrary("sherpa-onnx-jni")
        }
    }
}
