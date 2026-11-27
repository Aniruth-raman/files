package com.aniruth.filemanager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Small shared thumbnail cache backed by the platform decoders. */
object Thumbs {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(64L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun cached(key: String, sizePx: Int): Bitmap? = cache.get("$key@$sizePx")

    suspend fun load(
        context: Context,
        entry: Entry,
        sizePx: Int,
        cancelled: AtomicBoolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${entry.key}@$sizePx"
        cache.get(key)?.let { return@withContext it }
        if (cancelled.get()) return@withContext null
        val bitmap = runCatching {
            when (entry.kind) {
                Format.Kind.VIDEO -> videoFrame(context, entry, sizePx)
                Format.Kind.IMAGE -> picture(context, entry, sizePx)
                else -> null
            }
        }.getOrNull()
        if (bitmap != null && !cancelled.get()) cache.put(key, bitmap)
        bitmap
    }

    private fun picture(context: Context, entry: Entry, sizePx: Int): Bitmap? {
        val file = entry.file
        if (file != null && file.isFile) return decodeFile(file, sizePx)
        val uri = entry.uri ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, sizePx)
        }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun decodeFile(file: File, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, sizePx)
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun videoFrame(context: Context, entry: Entry, sizePx: Int): Bitmap? {
        val file = entry.file
        if (file != null && file.isFile) {
            val size = Size(sizePx, sizePx)
            val direct = runCatching { ThumbnailUtils.createVideoThumbnail(file, size, null) }.getOrNull()
            if (direct != null) return direct
            return runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
        }
        val uri = entry.uri ?: return null
        return runCatching {
            context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
        }.getOrNull()
    }

    private fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= target) {
            longest /= 2
            sample *= 2
        }
        return sample
    }

    fun clear() = cache.evictAll()
}
