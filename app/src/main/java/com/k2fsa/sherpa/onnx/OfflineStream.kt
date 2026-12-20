package com.k2fsa.sherpa.onnx

class OfflineStream(@Volatile var ptr: Long) {
    private val lock = Any()
    private fun handle(): Long = ptr.also { check(it != 0L) { "OfflineStream already released" } }
    init {
        require(ptr != 0L) { "Failed to create native OfflineStream" }
    }

    fun acceptWaveform(samples: FloatArray, sampleRate: Int) = synchronized(lock) {
        acceptWaveform(handle(), samples, sampleRate)
    }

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

    fun use(block: (OfflineStream) -> Unit) {
        try {
            block(this)
        } finally {
            release()
        }
    }

    private external fun acceptWaveform(ptr: Long, samples: FloatArray, sampleRate: Int)
    private external fun setOption(ptr: Long, key: String, value: String)
    private external fun getOption(ptr: Long, key: String): String
    private external fun delete(ptr: Long)

    companion object {
        init {
            System.loadLibrary("sherpa-onnx-jni")
        }
    }
}
