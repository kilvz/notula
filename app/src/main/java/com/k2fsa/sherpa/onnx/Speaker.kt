package com.k2fsa.sherpa.onnx

import android.content.res.AssetManager

data class SpeakerEmbeddingExtractorConfig(
    val model: String = "",
    var numThreads: Int = 1,
    var debug: Boolean = false,
    var provider: String = "cpu",
)

/**
 * Ekstraktor embedding suara (speaker embedding) dari sherpa-onnx.
 * Dipakai untuk mengenali "suara siapa" secara offline.
 */
class SpeakerEmbeddingExtractor(
    assetManager: AssetManager? = null,
    config: SpeakerEmbeddingExtractorConfig,
) : AutoCloseable {
    @Volatile private var ptr: Long
    private val lock = Any()

    init {
        ptr = if (assetManager != null) {
            newFromAsset(assetManager, config)
        } else {
            newFromFile(config)
        }
        require(ptr != 0L) {
            "Invalid SpeakerEmbeddingExtractorConfig: failed to create native SpeakerEmbeddingExtractor"
        }
    }

    private fun handle(): Long = ptr.also {
        check(it != 0L) { "SpeakerEmbeddingExtractor already released" }
    }

    protected fun finalize() = synchronized(lock) {
        val p = ptr
        if (p != 0L) {
            ptr = 0
            delete(p)
        }
    }

    fun release() = finalize()

    override fun close() = release()

    fun createStream(): OnlineStream = synchronized(lock) {
        OnlineStream(createStream(handle()))
    }

    fun isReady(stream: OnlineStream): Boolean = synchronized(lock) {
        val p = handle()
        stream.withHandle { sp -> isReady(p, sp) }
    }
    fun compute(stream: OnlineStream): FloatArray = synchronized(lock) {
        val p = handle()
        stream.withHandle { sp -> compute(p, sp) }
    }
    fun dim() = synchronized(lock) { dim(handle()) }

    private external fun newFromAsset(
        assetManager: AssetManager,
        config: SpeakerEmbeddingExtractorConfig,
    ): Long

    private external fun newFromFile(
        config: SpeakerEmbeddingExtractorConfig,
    ): Long

    private external fun delete(ptr: Long)
    private external fun createStream(ptr: Long): Long
    private external fun isReady(ptr: Long, streamPtr: Long): Boolean
    private external fun compute(ptr: Long, streamPtr: Long): FloatArray
    private external fun dim(ptr: Long): Int

    companion object {
        init {
            System.loadLibrary("sherpa-onnx-jni")
        }
    }
}
