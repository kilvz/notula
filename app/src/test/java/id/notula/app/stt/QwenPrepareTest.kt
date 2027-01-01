package id.notula.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class QwenPrepareTest {
    private fun shortHash64(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { String.format("%02x", it) }

    @Test fun partialsAreCreditedAndInvalidTargetsReclaimed() {
        val root = Files.createTempDirectory("qwen-test").toFile()
        try {
            val a = ByteArray(100) { 1 }
            val bContent = ByteArray(200) { 2 }
            val bPrefix = bContent.copyOf(80)
            val c = ByteArray(500) { 3 }
            val files = listOf(
                QwenManager.Remote("a.bin", a.size.toLong(), shortHash64(a)),
                QwenManager.Remote("b.bin", bContent.size.toLong(), shortHash64(bContent)),
                QwenManager.Remote("c.bin", c.size.toLong(), shortHash64(c))
            )
            File(root, "a.bin").writeBytes(a)
            File(root, "b.bin.part").writeBytes(bPrefix)
            // Invalid old target with wrong bytes/length occupies disk before preflight.
            File(root, "c.bin").writeBytes(ByteArray(10))
            val prepared = QwenManager.prepareFiles(root, files)
            assertEquals(listOf(true, false, false), prepared.map { it.complete })
            assertEquals(0L, prepared[0].resumeFrom)
            assertEquals(80L, prepared[1].resumeFrom)
            assertEquals(0L, prepared[2].resumeFrom)
            assertEquals(120L + 500L, QwenManager.requiredBytes(prepared))
            assertFalse(File(root, "c.bin").exists())
            assertTrue(File(root, "b.bin.part").isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun completeSizedPartialIsFinalizedLocallyAndAvoidsRange416() {
        val root = Files.createTempDirectory("qwen-test").toFile()
        try {
            val full = ByteArray(321) { (it % 251).toByte() }
            val f = QwenManager.Remote("model.bin", full.size.toLong(), shortHash64(full))
            File(root, "model.bin.part").writeBytes(full)
            val prepared = QwenManager.prepareFiles(root, listOf(f))
            assertTrue(prepared.single().complete)
            assertEquals(0L, QwenManager.requiredBytes(prepared))
            assertTrue(File(root, "model.bin").isFile)
            assertFalse(File(root, "model.bin.part").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun invalidCompletePartialAndInvalidTargetAreRemoved() {
        val root = Files.createTempDirectory("qwen-test").toFile()
        try {
            val full = ByteArray(64) { 9 }
            val bad = ByteArray(64) { 7 }
            val f = QwenManager.Remote("bad.bin", full.size.toLong(), shortHash64(full))
            File(root, "bad.bin.part").writeBytes(bad)
            val prepared = QwenManager.prepareFiles(root, listOf(f))
            assertFalse(prepared.single().complete)
            assertEquals(0L, prepared.single().resumeFrom)
            assertFalse(File(root, "bad.bin.part").exists())
            assertEquals(64L, QwenManager.requiredBytes(prepared))

            File(root, "bad.bin").writeBytes(bad)
            val prepared2 = QwenManager.prepareFiles(root, listOf(f))
            assertFalse(prepared2.single().complete)
            assertFalse(File(root, "bad.bin").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun pinnedRevisionMatchesManifest() {
        assertTrue(QwenManager.REPO.endsWith("/resolve/${QwenManager.REVISION}"))
        assertEquals(6, QwenManager.FILES.size)
        assertEquals(QwenManager.FILES.sumOf { it.bytes }, QwenManager.totalBytes)
    }

    @Test fun contentRangeValidationRequiresExactOffsetAndTotal() {
        assertTrue(DownloadFiles.validContentRange("bytes 100-199/200", 100, 200))
        assertTrue(QwenManager.validContentRange("bytes 0-199/200", 0, 200))
        assertFalse(DownloadFiles.validContentRange("bytes 99-199/200", 100, 200))
        assertFalse(DownloadFiles.validContentRange("bytes 100-198/200", 100, 200))
        assertFalse(DownloadFiles.validContentRange("bytes 100-199/201", 100, 200))
        assertFalse(DownloadFiles.validContentRange(null, 100, 200))
        assertFalse(DownloadFiles.validContentRange("bytes */200", 100, 200))
    }
}
