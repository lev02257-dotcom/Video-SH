package com.videosho.app.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

object MediaUtils {

    data class Probe(
        val durationMs: Long = 0,
        val width: Int = 0,
        val height: Int = 0,
        val title: String? = null,
        val artist: String? = null
    )

    fun attachmentsDir(context: Context): File =
        File(context.applicationContext.filesDir, "attachments").apply { mkdirs() }

    fun rendersDir(context: Context): File =
        File(context.applicationContext.filesDir, "renders").apply { mkdirs() }

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, "media").apply { mkdirs() }

    fun queryFileName(context: Context, uri: Uri): String {
        var name: String? = null
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx)
            }
        }
        return name?.takeIf { it.isNotBlank() } ?: (uri.lastPathSegment ?: "file")
    }

    fun extensionFor(context: Context, uri: Uri, fallback: String): String {
        val mime = context.contentResolver.getType(uri)
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        if (!ext.isNullOrBlank()) return ext.lowercase(Locale.US)
        val name = queryFileName(context, uri)
        val suffix = name.substringAfterLast('.', "")
        return if (suffix.isNotBlank() && suffix.length <= 5) suffix.lowercase(Locale.US) else fallback
    }

    /** Копирует содержимое URI в постоянный файл приложения и возвращает его. */
    fun copyUriToFile(context: Context, uri: Uri, destDir: File, extension: String): File {
        val safeExt = extension.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").ifBlank { "bin" }
        val dest = File(destDir, "${UUID.randomUUID()}.$safeExt")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Не удалось прочитать выбранный файл")
        return dest
    }

    fun probe(file: File): Probe {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val tmp = width; width = height; height = tmp
            }
            Probe(
                durationMs = duration,
                width = width,
                height = height,
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            )
        } catch (_: Exception) {
            Probe()
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    /**
     * Маленький JPEG-превью: для видео — кадр на 10% длительности,
     * для картинки — уменьшенная копия. Возвращает файл или null.
     */
    fun makeThumbnail(context: Context, source: File, isVideo: Boolean): File? {
        val dest = File(cacheDir(context), "thumb_${UUID.randomUUID()}.jpg")
        return try {
            val rawBitmap: Bitmap? = if (isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(source.absolutePath)
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val timeUs = if (durMs > 0) (durMs / 10) * 1000 else 0L
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }
            } else {
                BitmapFactory.decodeFile(source.absolutePath)
            }
            val bitmap: Bitmap = rawBitmap ?: return null
            val scaled = scaleToMax(bitmap, 480)
            FileOutputStream(dest).use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 80, out) }
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            dest
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Кадры видео-примера как data: URL (JPEG, сторона <= 512) —
     * их приложение прикладывает к промпту, чтобы модель повторила стиль.
     */
    fun extractReferenceFrames(file: File, count: Int = 5): List<String> {
        val retriever = MediaMetadataRetriever()
        val result = mutableListOf<String>()
        try {
            retriever.setDataSource(file.absolutePath)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val durationUs = if (durMs > 0) durMs * 1000 else 5_000_000L
            for (i in 0 until count) {
                val fraction = if (count == 1) 0.1 else 0.05 + 0.9 * i / (count - 1)
                val timeUs = (durationUs * fraction).toLong()
                val frame = try {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    val scaled = scaleToMax(frame, 512)
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    result += "data:image/jpeg;base64,$b64"
                    if (scaled !== frame) scaled.recycle()
                } finally {
                    frame.recycle()
                }
            }
        } catch (_: Exception) {
            // Вернём то, что успели.
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        return result
    }

    /** Одна картинка-вложение как data: URL для API. */
    fun imageFileToDataUrl(file: File, maxDim: Int = 768): String? {
        return try {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val scaled = scaleToMax(bitmap, maxDim)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 75, baos)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun scaleToMax(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val maxSide = maxOf(w, h)
        if (maxSide <= maxDim || maxSide == 0) return bitmap
        val scale = maxDim.toFloat() / maxSide.toFloat()
        val matrix = Matrix().apply { postScale(scale, scale) }
        return Bitmap.createBitmap(bitmap, 0, 0, w, h, matrix, true)
    }

    fun formatDurationMs(ms: Long): String {
        if (ms <= 0) return ""
        val totalSec = (ms + 500) / 1000
        val min = totalSec / 60
        val sec = totalSec % 60
        return if (min > 0) String.format(Locale.US, "%d:%02d", min, sec) else String.format(Locale.US, "0:%02d", sec)
    }

    /** Сохраняет готовый MP4 в галерею (Movies/Video-SH), работает без разрешения на запись на Android 10+. */
    fun saveToGallery(context: Context, mp4: File, displayName: String): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Video-SH")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                mp4.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
