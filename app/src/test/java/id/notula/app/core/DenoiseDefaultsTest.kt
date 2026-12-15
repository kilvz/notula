package id.notula.app.core

import id.notula.app.stt.DenoiseModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DenoiseDefaultsTest {
    @Test
    fun noiseReductionIsExperimentalAndOffByDefault() {
        val p = Prefs()
        assertFalse(p.denoise)
        assertEquals("gtcrn", p.denoiseModel)
    }

    @Test
    fun denoiseModelMetadata() {
        assertEquals("enhance/gtcrn_simple.onnx", DenoiseModel.REL)
        assertEquals(535_638L, DenoiseModel.EXPECTED_SIZE)
        assertEquals(64, DenoiseModel.EXPECTED_SHA256.length)
        assertTrue(DenoiseModel.URL.startsWith("https://github.com/k2-fsa/sherpa-onnx/"))
    }
}
