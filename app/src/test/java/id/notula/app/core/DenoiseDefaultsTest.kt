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
    fun denoiseModelsMetadata() {
        assertEquals(listOf("gtcrn", "dpdfnet", "voxlock"), DenoiseModel.ALL.map { it.id })
        assertEquals("gtcrn", DenoiseModel.spec(null).id)
        assertEquals("gtcrn", DenoiseModel.spec("unknown").id)
        assertEquals("dpdfnet", DenoiseModel.spec("dpdfnet").id)
        assertEquals("enhance/gtcrn_simple.onnx", DenoiseModel.GTCRN.files.single().rel)
        assertEquals(535_638L, DenoiseModel.GTCRN.totalBytes)
        assertEquals(10_249_356L, DenoiseModel.DPDFNET.totalBytes)
        assertTrue(DenoiseModel.ALL.all { sp -> sp.files.all { it.sha256.length == 64 && it.url.startsWith("https://") } })
        // VoxLock diunduh sebagai satu arsip tar.bz2 berisi dua model.
        val vx = DenoiseModel.VOXLOCK
        val archive = vx.archive ?: error("VoxLock archive metadata missing")
        assertEquals(2, archive.entries.size)
        assertEquals(64, archive.sha256.length)
        assertEquals(2, DenoiseModel.rels(vx).size)
    }
}
