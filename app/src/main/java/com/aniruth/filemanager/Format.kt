package com.aniruth.filemanager

import android.webkit.MimeTypeMap
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object Format {

    val IMAGES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "dng", "jfif")
    val VIDEOS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "flv", "wmv")
    val AUDIO = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr", "mid", "midi", "wma", "oga")
    val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz")
    val APK = setOf("apk", "apks", "xapk")
    val DOCS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "rtf",
        "odt", "ods", "odp", "epub", "pages", "numbers", "key", "log", "json", "xml", "html", "htm"
    )

    /** Mime types used to filter the MediaStore "Documents" bucket. */
    val DOC_MIMES = arrayOf(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "application/rtf",
        "text/plain",
        "text/csv",
        "text/html",
        "application/json",
        "application/epub+zip"
    )

    fun size(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1000L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble() / 1000.0
        var unit = 0
        while (value >= 1000.0 && unit < units.lastIndex) {
            value /= 1000.0
            unit++
        }
        return when {
            value >= 100 -> String.format(Locale.US, "%.0f %s", value, units[unit])
            value >= 10 -> String.format(Locale.US, "%.1f %s", value, units[unit])
            else -> String.format(Locale.US, "%.2f %s", value, units[unit])
        }
    }

    private val sameYearFormat = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
    private val otherYearFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

    fun date(millis: Long): String {
        if (millis <= 0L) return ""
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = millis }
        val fmt = if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)) sameYearFormat else otherYearFormat
        return fmt.format(Date(millis))
    }

    fun relativeTime(millis: Long): String {
        val diff = System.currentTimeMillis() - millis
        if (diff < 0) return date(millis)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        val days = TimeUnit.MILLISECONDS.toDays(diff)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            hours < 24 -> "$hours h ago"
            days < 7 -> "$days d ago"
            else -> date(millis)
        }
    }

    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase(Locale.US)
    }

    fun baseName(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        return name.substring(0, dot)
    }

    fun mimeFor(name: String, isDir: Boolean = false): String {
        if (isDir) return "inode/directory"
        val ext = extension(name)
        if (ext.isEmpty()) return "application/octet-stream"
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        return when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "mkv" -> "video/x-matroska"
            "flac" -> "audio/flac"
            "opus" -> "audio/opus"
            "7z" -> "application/x-7z-compressed"
            "rar" -> "application/vnd.rar"
            "md" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    /** Coarse kind used for icons and filters. */
    fun kindOf(name: String, mime: String?, isDir: Boolean): Kind {
        if (isDir) return Kind.FOLDER
        val ext = extension(name)
        if (ext in IMAGES) return Kind.IMAGE
        if (ext in VIDEOS) return Kind.VIDEO
        if (ext in AUDIO) return Kind.AUDIO
        if (ext in APK) return Kind.APK
        if (ext in ARCHIVES) return Kind.ARCHIVE
        if (ext in DOCS) return Kind.DOC
        val m = mime ?: ""
        return when {
            m.startsWith("image/") -> Kind.IMAGE
            m.startsWith("video/") -> Kind.VIDEO
            m.startsWith("audio/") -> Kind.AUDIO
            m.startsWith("text/") -> Kind.DOC
            m == "application/pdf" -> Kind.DOC
            m == "application/vnd.android.package-archive" -> Kind.APK
            else -> Kind.OTHER
        }
    }

    enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, DOC, APK, ARCHIVE, OTHER }
}
