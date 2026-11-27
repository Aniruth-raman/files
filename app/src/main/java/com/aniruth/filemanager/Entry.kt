package com.aniruth.filemanager

import android.net.Uri
import java.io.File
import java.util.Locale

/**
 * One row in a file listing. Directory entries carry a [File]; MediaStore entries carry a
 * content [uri] and usually the absolute [path] as well.
 */
class Entry(
    val name: String,
    val path: String?,
    val uri: Uri? = null,
    val isDir: Boolean,
    val size: Long = 0L,
    val modified: Long = 0L,
    val mime: String? = null,
    val parent: String? = null,
    val id: Long = 0L
) {
    var childCount: Int = -1

    val file: File? get() = path?.let { File(it) }
    val extension: String get() = Format.extension(name)
    val kind: Format.Kind by lazy { Format.kindOf(name, mime, isDir) }
    val key: String get() = path ?: uri?.toString() ?: name
    val lowerName: String by lazy { name.lowercase(Locale.getDefault()) }
    val isArchive: Boolean get() = !isDir && extension in Format.ARCHIVES

    override fun equals(other: Any?): Boolean =
        other is Entry && other.key == key

    override fun hashCode(): Int = key.hashCode()

    override fun toString(): String = name
}
