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
        val unknownThrew = runCatching { DenoiseModel.spec("unknown") }.exceptionOrNull()
        assertTrue(unknownThrew is IllegalArgumentException)
        assertEquals("dpdfnet", DenoiseModel.spec("dpdfnet").id)
        assertEquals("enhance/gtcrn_simple.onnx", DenoiseModel.GTCRN.files.single().rel)
        assertEquals(535_638L, DenoiseModel.GTCRN.totalBytes)
        assertEquals(10_249_356L, DenoiseModel.DPDFNET.totalBytes)
        val hex = Regex("^[0-9a-fA-F]{64}$")
        DenoiseModel.ALL.forEach { sp ->
            sp.files.forEach { f ->
                assertTrue(f.url.startsWith("https://"))
                assertTrue("bad sha ${f.rel}", hex.matches(f.sha256))
            }
            sp.archive?.let { a ->
                assertTrue(a.url.startsWith("https://"))
                assertTrue(hex.matches(a.sha256))
                a.entries.forEach { e -> assertTrue(hex.matches(e.sha256)) }
            }
        }
        // VoxLock diunduh sebagai satu arsip tar.bz2 berisi dua model.
        val vx = DenoiseModel.VOXLOCK
        val archive = requireNotNull(vx.archive)
        assertEquals(2, archive.entries.size)
        assertTrue(archive.url.startsWith("https://"))
        assertEquals(2, DenoiseModel.rels(vx).size)
        assertEquals(72_508_647L, vx.totalBytes)
        assertEquals(12_476_014L, archive.entries[0].size)
        assertEquals(66_608_910L, archive.entries[1].size)
        assertEquals("enhance/dpdfnet2.onnx", DenoiseModel.DPDFNET.files.single().rel)
    }
}
