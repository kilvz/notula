package com.k2fsa.sherpa.onnx

import android.content.res.AssetManager

data class OnlineSpeechDenoiserConfig(
    var model: OfflineSpeechDenoiserModelConfig = OfflineSpeechDenoiserModelConfig(),
)

class OnlineSpeechDenoiser(
    assetManager: AssetManager? = null,
    config: OnlineSpeechDenoiserConfig,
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
            "Invalid OnlineSpeechDenoiserConfig: failed to create native OnlineSpeechDenoiser"
        }
    }

    private fun handle(): Long = ptr.also {
        check(it != 0L) { "OnlineSpeechDenoiser already released" }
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

    fun run(samples: FloatArray, sampleRate: Int) = synchronized(lock) {
        require(sampleRate > 0) { "sampleRate harus > 0" }
        run(handle(), samples, sampleRate)
    }

    fun flush() = synchronized(lock) { flush(handle()) }

    fun reset() = synchronized(lock) { reset(handle()) }

    val sampleRate
      get() = synchronized(lock) { getSampleRate(handle()) }

    val frameShiftInSamples
      get() = synchronized(lock) { getFrameShiftInSamples(handle()) }

    private external fun newFromAsset(
        assetManager: AssetManager,
        config: OnlineSpeechDenoiserConfig,
    ): Long

    private external fun newFromFile(
        config: OnlineSpeechDenoiserConfig,
    ): Long

    private external fun delete(ptr: Long)

    private external fun run(ptr: Long, samples: FloatArray, sampleRate: Int): DenoisedAudio

    private external fun flush(ptr: Long): DenoisedAudio

    private external fun reset(ptr: Long)

    private external fun getSampleRate(ptr: Long): Int

    private external fun getFrameShiftInSamples(ptr: Long): Int

    companion object {
        init {
            System.loadLibrary("sherpa-onnx-jni")
        }
    }
}
