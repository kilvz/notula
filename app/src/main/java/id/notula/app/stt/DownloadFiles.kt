package id.notula.app.stt

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Shared byte-range and atomic-file helpers for model downloads. */
internal object DownloadFiles {
    fun validContentRange(header: String?, have: Long, total: Long): Boolean {
        if (header.isNullOrBlank()) return false
        val match = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+)$")
            .matchEntire(header.trim()) ?: return false
        val start = match.groupValues[1].toLongOrNull() ?: return false
        val end = match.groupValues[2].toLongOrNull() ?: return false
        val size = match.groupValues[3].toLongOrNull() ?: return false
        return start == have && end == total - 1 && size == total
    }

    fun atomicFinalize(part: File, target: File): Boolean {
        return try {
            Files.move(part.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: AtomicMoveNotSupportedException) {
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}
