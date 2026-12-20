package com.k2fsa.sherpa.onnx

/**
 * Stream untuk model online (mis. speaker embedding extractor).
 * Berbeda dengan [OfflineStream]: pointer native-nya bukan OfflineStream,
 * jadi jangan pernah memakai OfflineStream untuk hasil createStream()
 * milik SpeakerEmbeddingExtractor.
 */
class OnlineStream(@Volatile var ptr: Long = 0) {
    private val lock = Any()
    private fun handle(): Long = ptr.also { check(it != 0L) { "OnlineStream already released" } }
    init {
        require(ptr != 0L) { "Failed to create native OnlineStream" }
    }

    fun acceptWaveform(samples: FloatArray, sampleRate: Int) = synchronized(lock) {
        acceptWaveform(handle(), samples, sampleRate)
    }

    fun inputFinished() = synchronized(lock) { inputFinished(handle()) }

    fun setOption(key: String, value: String) = synchronized(lock) { setOption(handle(), key, value) }

    fun getOption(key: String): String = synchronized(lock) { getOption(handle(), key) }

    @Synchronized
    protected fun finalize() {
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
