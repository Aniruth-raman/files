package com.aniruth.filemanager

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File

/** A named bucket of files shown on the home screen. */
enum class Cat(val title: String, val key: String) {
    DOWNLOADS("Downloads", "downloads"),
    DOCS("Documents", "docs"),
    IMAGES("Images", "images"),
    AUDIO("Audio", "audio"),
    VIDEOS("Videos", "videos"),
    APK("Install files", "apk");

    companion object {
        fun from(key: String?): Cat? = entries.firstOrNull { it.key == key }
    }
}

interface Source {
    val title: String
    /** True when entries are real files on disk and can be modified in place. */
    val writable: Boolean
    fun load(): List<Entry>
}

class DirSource(val dir: File, private val showHidden: Boolean) : Source {
    override val title: String = dir.name.ifEmpty { "Internal storage" }
    override val writable: Boolean = true

    override fun load(): List<Entry> {
        val files = dir.listFiles() ?: return emptyList()
        val entries = ArrayList<Entry>(files.size)
        for (f in files) {
            val name = f.name
            if (!showHidden && name.startsWith(".")) continue
            val isDir = f.isDirectory
            entries.add(
                Entry(
                    name = name,
                    path = f.absolutePath,
                    isDir = isDir,
                    size = if (isDir) 0L else f.length(),
                    modified = f.lastModified(),
                    mime = if (isDir) null else Format.mimeFor(name),
                    parent = dir.absolutePath
                )
            )
        }
        fillCounts(entries)
        return entries
    }

    private fun fillCounts(entries: List<Entry>) {
        val deadline = SystemClock.elapsedRealtime() + 250
        for (e in entries) {
            if (!e.isDir) continue
            if (SystemClock.elapsedRealtime() > deadline) return
            e.childCount = runCatching { e.file?.list()?.size ?: -1 }.getOrDefault(-1)
        }
    }
}

class MediaSource(private val context: Context, private val cat: Cat) : Source {
    override val title: String = cat.title
    override val writable: Boolean = true

    override fun load(): List<Entry> = query(context, cat)

    companion object {

        private val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.RELATIVE_PATH
        )

        private fun collectionFor(cat: Cat): Uri = when (cat) {
            Cat.IMAGES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            Cat.VIDEOS -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            Cat.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            Cat.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            Cat.DOCS -> MediaStore.Files.getContentUri("external")
            Cat.APK -> MediaStore.Files.getContentUri("external")
        }

        private fun selectionFor(cat: Cat): Pair<String, Array<String>>? = when (cat) {
            Cat.DOCS -> {
                val placeholders = Format.DOC_MIMES.joinToString(",") { "?" }
                "${MediaStore.MediaColumns.MIME_TYPE} IN ($placeholders)" to Format.DOC_MIMES
            }
            Cat.APK -> "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" to arrayOf("%.apk")
            else -> null
        }

        fun query(context: Context, cat: Cat): List<Entry> {
            val out = ArrayList<Entry>()
            val (selection, args) = selectionFor(cat) ?: (null to emptyArray())
            runCatching {
                context.contentResolver.query(
                    collectionFor(cat),
                    columns,
                    selection,
                    args,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor -> read(cursor, collectionFor(cat), context, out) }
            }
            return out
        }

        private fun read(cursor: Cursor, collection: Uri, context: Context, out: MutableList<Entry>) {
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
            val relCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameCol) ?: continue
                val id = cursor.getLong(idCol)
                val path = if (dataCol >= 0) cursor.getString(dataCol) else null
                val folder = if (relCol >= 0) cursor.getString(relCol)?.trim('/') else null
                out.add(
                    Entry(
                        name = name,
                        path = path,
                        uri = ContentUris.withAppendedId(collection, id),
                        isDir = false,
                        size = cursor.getLong(sizeCol),
                        modified = cursor.getLong(dateCol) * 1000L,
                        mime = cursor.getString(mimeCol),
                        parent = folder,
                        id = id
                    )
                )
            }
        }

        /** Total bytes per category, for the home tiles. Cheap: one indexed aggregate query. */
        fun totalBytes(context: Context, cat: Cat): Long {
            var total = 0L
            val (selection, args) = selectionFor(cat) ?: (null to emptyArray())
            runCatching {
                context.contentResolver.query(
                    collectionFor(cat),
                    arrayOf("SUM(${MediaStore.MediaColumns.SIZE})"),
                    selection,
                    args,
                    null
                )?.use { c -> if (c.moveToFirst()) total = c.getLong(0) }
            }
            return total
        }
    }
}

class SearchSource(private val context: Context, private val query: String) : Source {
    override val title: String = "Search"
    override val writable: Boolean = true

    override fun load(): List<Entry> {
        val out = ArrayList<Entry>()
        val needle = query.trim()
        if (needle.isEmpty()) return out
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATA
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                columns,
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("%$needle%"),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val dataCol = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                val uri = MediaStore.Files.getContentUri("external")
                while (c.moveToNext()) {
                    val name = c.getString(nameCol) ?: continue
                    out.add(
                        Entry(
                            name = name,
                            path = if (dataCol >= 0) c.getString(dataCol) else null,
                            uri = ContentUris.withAppendedId(uri, c.getLong(idCol)),
                            isDir = false,
                            size = c.getLong(sizeCol),
                            modified = c.getLong(dateCol) * 1000L,
                            mime = c.getString(mimeCol)
                        )
                    )
                }
            }
        }
        return out
    }
}

class RecentSource(private val context: Context) : Source {
    override val title: String = "Recent files"
    override val writable: Boolean = true
    override fun load(): List<Entry> = Recents.load(context, 300)
}

/** Recently changed files, for the home screen strip. */
object Recents {
    fun load(context: Context, limit: Int = 20): List<Entry> {
        val out = ArrayList<Entry>(limit)
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATA
        )
        val uri = MediaStore.Files.getContentUri("external")
        val selection = "${MediaStore.MediaColumns.MIME_TYPE} LIKE ? OR " +
            "${MediaStore.MediaColumns.MIME_TYPE} LIKE ?"
        runCatching {
            context.contentResolver.query(
                uri,
                columns,
                selection,
                arrayOf("image/%", "video/%"),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val dataCol = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                while (c.moveToNext() && out.size < limit) {
                    val name = c.getString(nameCol) ?: continue
                    out.add(
                        Entry(
                            name = name,
                            path = if (dataCol >= 0) c.getString(dataCol) else null,
                            uri = ContentUris.withAppendedId(uri, c.getLong(idCol)),
                            isDir = false,
                            size = c.getLong(sizeCol),
                            modified = c.getLong(dateCol) * 1000L,
                            mime = c.getString(mimeCol)
                        )
                    )
                }
            }
        }
        return out
    }
}
