package id.notula.app.util

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

/** Allocatable-space checks that let Android clear disposable cache when needed. */
object StorageSpace {
    fun ensureAllocatable(context: Context, target: File, needBytes: Long): Long {
        if (needBytes <= 0) return Long.MAX_VALUE
        val sm = context.getSystemService(StorageManager::class.java)
            ?: return StatFs(target.absolutePath).availableBytes
        return try {
            val uuid = sm.getUuidForPath(target)
            var available = sm.getAllocatableBytes(uuid)
            if (available < needBytes) {
                try { sm.allocateBytes(uuid, needBytes) } catch (_: Throwable) {}
                available = sm.getAllocatableBytes(uuid)
            }
            available
        } catch (_: Exception) {
            StatFs(target.absolutePath).availableBytes
        }
    }
}
