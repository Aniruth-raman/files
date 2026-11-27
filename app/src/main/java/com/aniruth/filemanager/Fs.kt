package com.aniruth.filemanager

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object Fs {

    private const val COPY_BUFFER = 128 * 1024

    /** A free name inside [dir], appending " (2)", " (3)" … when the name is taken. */
    fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val isDir = candidate.isDirectory
        val base = if (isDir) name else Format.baseName(name)
        val ext = if (isDir) "" else name.substring(base.length)
        var i = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base ($i)$ext")
            i++
        }
        return candidate
    }

    fun copy(src: File, destDir: File, onBytes: (Long) -> Unit = {}): File {
        val target = uniqueTarget(destDir, src.name)
        copyInto(src, target, onBytes)
        return target
    }

    private fun copyInto(src: File, target: File, onBytes: (Long) -> Unit) {
        if (src.isDirectory) {
            if (!target.exists() && !target.mkdirs()) throw java.io.IOException("Cannot create ${target.name}")
            val children = src.listFiles() ?: return
            for (child in children) {
                copyInto(child, File(target, child.name), onBytes)
            }
        } else {
            val part = File(target.parentFile, target.name + ".part")
            var written = 0L
            try {
                BufferedInputStream(FileInputStream(src), COPY_BUFFER).use { input ->
                    BufferedOutputStream(FileOutputStream(part), COPY_BUFFER).use { output ->
                        val buffer = ByteArray(COPY_BUFFER)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
                            onBytes(written)
                        }
                    }
                }
                if (!part.renameTo(target)) throw java.io.IOException("Cannot finish ${target.name}")
                target.setLastModified(src.lastModified())
            } catch (t: Throwable) {
                part.delete()
                throw t
            }
        }
    }

    /** Move by rename when possible, otherwise copy then delete the source. */
    fun move(src: File, destDir: File, onBytes: (Long) -> Unit = {}): File {
        val target = uniqueTarget(destDir, src.name)
        if (src.renameTo(target)) return target
        copyInto(src, target, onBytes)
        deletePermanently(src)
        return target
    }

    fun rename(file: File, newName: String): File {
        val cleaned = sanitize(newName)
        require(cleaned.isNotEmpty()) { "Name required" }
        val target = File(file.parentFile, cleaned)
        require(!target.exists()) { "A file with that name already exists" }
        if (!file.renameTo(target)) throw java.io.IOException("Rename failed")
        return target
    }

    fun createFolder(parent: File, name: String): File {
        val cleaned = sanitize(name)
        require(cleaned.isNotEmpty()) { "Name required" }
        val target = File(parent, cleaned)
        require(!target.exists()) { "A folder with that name already exists" }
        if (!target.mkdirs()) throw java.io.IOException("Cannot create folder")
        return target
    }

    fun sanitize(name: String): String =
        name.trim().replace('/', '_').replace('\u0000', '_')

    fun deletePermanently(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) file.listFiles()?.forEach { deletePermanently(it) }
        if (!file.delete() && file.exists()) {
            throw java.io.IOException("Cannot delete ${file.name}")
        }
    }

    fun size(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(file)
        var guard = 0
        while (stack.isNotEmpty() && guard < 200_000) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                guard++
                if (child.isDirectory) stack.add(child) else total += child.length()
            }
        }
        return total
    }

    fun itemCount(file: File): Int {
        if (!file.isDirectory) return 1
        var total = 0
        val stack = ArrayDeque<File>()
        stack.add(file)
        var guard = 0
        while (stack.isNotEmpty() && guard < 200_000) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                guard++
                if (child.isDirectory) stack.add(child) else total++
            }
        }
        return total
    }

    // ---- Zip ----

    fun zip(sources: List<File>, outFile: File, onProgress: (String) -> Unit = {}) {
        val buffer = ByteArray(COPY_BUFFER)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), COPY_BUFFER)).use { zos ->
            for (source in sources) {
                if (source.isDirectory) {
                    addDirectory(zos, source, source.name, buffer, onProgress)
                } else {
                    onProgress(source.name)
                    zos.putNextEntry(ZipEntry(source.name))
                    BufferedInputStream(FileInputStream(source), COPY_BUFFER).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            zos.write(buffer, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
        }
    }

    private fun addDirectory(
        zos: ZipOutputStream,
        dir: File,
        prefix: String,
        buffer: ByteArray,
        onProgress: (String) -> Unit
    ) {
        val children = dir.listFiles() ?: return
        if (children.isEmpty()) {
            zos.putNextEntry(ZipEntry("$prefix/"))
            zos.closeEntry()
            return
        }
        for (child in children) {
            if (child.isDirectory) {
                addDirectory(zos, child, "$prefix/${child.name}", buffer, onProgress)
            } else {
                onProgress(child.name)
                zos.putNextEntry(ZipEntry("$prefix/${child.name}"))
                BufferedInputStream(FileInputStream(child), COPY_BUFFER).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        zos.write(buffer, 0, read)
                    }
                }
                zos.closeEntry()
            }
        }
    }

    fun unzip(zipFile: File, destDir: File, onProgress: (String) -> Unit = {}) {
        val root = destDir.canonicalFile
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val target = File(root, entry.name)
                // Reject entries that escape the destination directory.
                if (!target.canonicalPath.startsWith(root.path + File.separator)) continue
                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                onProgress(entry.name)
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    BufferedOutputStream(FileOutputStream(target), COPY_BUFFER).use { output ->
                        input.copyTo(output, COPY_BUFFER)
                    }
                }
                if (entry.time > 0) target.setLastModified(entry.time)
            }
        }
    }
}
