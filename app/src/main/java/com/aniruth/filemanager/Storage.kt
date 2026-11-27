package com.aniruth.filemanager

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

class Volume(val label: String, val root: File) {
    private val stats: StatFs by lazy { runCatching { StatFs(root.absolutePath) }.getOrNull() ?: StatFs("/") }
    val total: Long by lazy { runCatching { stats.blockCountLong * stats.blockSizeLong }.getOrDefault(0L) }
    val free: Long by lazy { runCatching { stats.availableBlocksLong * stats.blockSizeLong }.getOrDefault(0L) }
    val used: Long get() = (total - free).coerceAtLeast(0L)
    val fraction: Float get() = if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f
}

object Storage {

    /** Internal shared storage first, then any mounted SD card or USB volume. */
    fun volumes(context: Context): List<Volume> {
        val result = ArrayList<Volume>(2)
        val primary = Environment.getExternalStorageDirectory()
        if (primary != null && primary.exists()) {
            result.add(Volume("Internal storage", primary))
        }
        val manager = context.getSystemService(StorageManager::class.java) ?: return result
        runCatching {
            for (volume in manager.storageVolumes) {
                if (!volume.isRemovable) continue
                val dir = volume.directory ?: continue
                if (!dir.exists()) continue
                if (primary != null && dir.absolutePath == primary.absolutePath) continue
                if (result.any { it.root.absolutePath == dir.absolutePath }) continue
                result.add(Volume("SD card", dir))
            }
        }
        return result
    }
}
