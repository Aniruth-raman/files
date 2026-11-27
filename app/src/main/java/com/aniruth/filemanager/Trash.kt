package com.aniruth.filemanager

import android.content.Context
import android.util.Base64
import java.io.File

/**
 * Files deleted through the app are moved here so they can be restored. Kept on the same
 * volume as user files so a delete is usually a cheap rename rather than a full copy.
 */
object Trash {

    private const val KEEP_MS = 30L * 24 * 60 * 60 * 1000

    class Item(val dir: File, val original: String, val time: Long) {
        val payload: File get() = File(dir, "payload")
        val name: String get() = File(original).name.ifEmpty { original }
        val isDir: Boolean get() = payload.isDirectory
        val size: Long by lazy { Fs.size(payload) }
    }

    fun root(context: Context): File {
        val external = context.getExternalFilesDir(null)
        val dir = File(external ?: context.filesDir, ".trash")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun put(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        val id = System.currentTimeMillis().toString() + "-" + (1000..9999).random()
        val dir = File(root(context), id)
        if (!dir.mkdirs()) return false
        val payload = File(dir, "payload")
        val moved = if (file.renameTo(payload)) true else runCatching {
            Fs.copy(file, dir).also { it.renameTo(payload) }
            Fs.deletePermanently(file)
            true
        }.getOrDefault(false)
        if (!moved) {
            Fs.deletePermanently(dir)
            return false
        }
        writeMeta(dir, file.absolutePath, System.currentTimeMillis())
        return true
    }

    fun list(context: Context): List<Item> {
        val dirs = root(context).listFiles() ?: return emptyList()
        val items = ArrayList<Item>(dirs.size)
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            val meta = readMeta(dir) ?: continue
            if (!File(dir, "payload").exists()) continue
            items.add(Item(dir, meta.first, meta.second))
        }
        return items.sortedByDescending { it.time }
    }

    fun restore(context: Context, item: Item): File? {
        val target = File(item.original)
        target.parentFile?.mkdirs()
        val destination = if (target.exists()) Fs.uniqueTarget(target.parentFile!!, target.name) else target
        val ok = if (item.payload.renameTo(destination)) true else runCatching {
            Fs.copy(item.payload, destination.parentFile).also { Fs.deletePermanently(item.payload) }
            true
        }.getOrDefault(false)
        if (ok) Fs.deletePermanently(item.dir)
        return if (ok) destination else null
    }

    fun delete(item: Item) = Fs.deletePermanently(item.dir)

    fun empty(context: Context) {
        root(context).listFiles()?.forEach { Fs.deletePermanently(it) }
    }

    fun purgeOld(context: Context) {
        val cutoff = System.currentTimeMillis() - KEEP_MS
        for (item in list(context)) {
            if (item.time < cutoff) Fs.deletePermanently(item.dir)
        }
    }

    private fun writeMeta(dir: File, original: String, time: Long) {
        val encoded = Base64.encodeToString(original.toByteArray(), Base64.NO_WRAP)
        runCatching { File(dir, "meta").writeText("$encoded\n$time") }
    }

    private fun readMeta(dir: File): Pair<String, Long>? = runCatching {
        val lines = File(dir, "meta").readText().lineSequence().toList()
        val original = String(Base64.decode(lines[0], Base64.NO_WRAP))
        original to (lines.getOrNull(1)?.toLongOrNull() ?: 0L)
    }.getOrNull()
}
