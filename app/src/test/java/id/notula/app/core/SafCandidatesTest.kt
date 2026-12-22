package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafCandidatesTest {
    @Test fun exactPathFirst() {
        val paths = ModelPaths.safCandidatePaths("ggml-base.bin")
        assertEquals(listOf("ggml-base.bin"), paths.first())
    }
    @Test fun includesModelsSubfolder() {
        val paths = ModelPaths.safCandidatePaths("ggml-base.bin")
        assertTrue(paths.contains(listOf("models", "ggml-base.bin")))
        assertTrue(paths.contains(listOf("Notula", "models", "ggml-base.bin")))
        assertTrue(paths.contains(listOf("notula", "models", "ggml-base.bin")))
    }
    @Test fun nestedRelativeKept() {
        val paths = ModelPaths.safCandidatePaths("qwen3-asr/model.onnx")
        assertEquals(listOf("qwen3-asr", "model.onnx"), paths.first())
        assertTrue(paths.contains(listOf("models", "qwen3-asr", "model.onnx")))
    }
    @Test fun emptyIsEmpty() {
        assertTrue(ModelPaths.safCandidatePaths("").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("///").isEmpty())
    }
    @Test fun rejectsTraversalAndInvalidPaths() {
        assertTrue(ModelPaths.safCandidatePaths("../secret").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("a/../b").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("a/./b").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("..\\secret").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("\\abs").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("a\u0000b").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("/abs/path").isEmpty())
        assertTrue(ModelPaths.safCandidatePaths("C:/windows").isEmpty())
    }
    @Test fun includesNotulaWithoutModelsSubfolder() {
        val paths = ModelPaths.safCandidatePaths("ggml-base.bin")
        assertTrue(paths.contains(listOf("Notula", "ggml-base.bin")))
        assertTrue(paths.contains(listOf("notula", "ggml-base.bin")))
    }
    @Test fun noDuplicates() {
        val paths = ModelPaths.safCandidatePaths("ggml-base.bin")
        assertEquals(paths.size, paths.distinct().size)
    }
    @Test fun normalizesBackslashes() {
        val paths = ModelPaths.safCandidatePaths("a\\b")
        assertEquals(listOf("a", "b"), paths.first())
    }
}
