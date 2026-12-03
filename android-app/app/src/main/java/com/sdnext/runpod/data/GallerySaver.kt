package com.sdnext.runpod.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

object GallerySaver {

    suspend fun saveBase64DataUrl(
        context: Context,
        dataUrlOrRawBase64: String,
        suggestedName: String,
        mimeTypeHint: String? = null
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val (mime, payload) = if (dataUrlOrRawBase64.startsWith("data:", ignoreCase = true)) {
                val commaIdx = dataUrlOrRawBase64.indexOf(',')
                require(commaIdx > 0) { "Malformed data URL" }
                val header = dataUrlOrRawBase64.substring(5, commaIdx)
                val detectedMime = header.substringBefore(';').ifBlank { mimeTypeHint ?: "image/png" }
                detectedMime to dataUrlOrRawBase64.substring(commaIdx + 1)
            } else {
                (mimeTypeHint ?: guessMime(suggestedName)) to dataUrlOrRawBase64
            }
            val bytes = Base64.decode(payload, Base64.DEFAULT)
            saveBytes(context, bytes, suggestedName, mime).getOrThrow()
        }
    }

    suspend fun saveStream(
        context: Context,
        inputStream: InputStream,
        fileName: String,
        mimeType: String = guessMime(fileName)
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = sanitizeFileName(fileName, mimeType)
            val isVideo = mimeType.startsWith("video/")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = if (isVideo) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val relativePath = if (isVideo) {
                    "${Environment.DIRECTORY_MOVIES}/SDNext"
                } else {
                    "${Environment.DIRECTORY_PICTURES}/SDNext"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(collection, values)
                    ?: error("MediaStore insert failed for $safeName")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        inputStream.copyTo(out)
                    } ?: error("Cannot open MediaStore output stream")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Throwable) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                uri
            } else {
                @Suppress("DEPRECATION")
                val baseDir = Environment.getExternalStoragePublicDirectory(
                    if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                )
                val outDir = File(baseDir, "SDNext").apply { mkdirs() }
                val dest = File(outDir, safeName)
                dest.outputStream().use { out -> inputStream.copyTo(out) }
                Uri.fromFile(dest)
            }
        }
    }

    suspend fun saveBytes(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String = guessMime(fileName)
    ): Result<Uri> = saveStream(context, bytes.inputStream(), fileName, mimeType)

    fun guessMime(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".webm") -> "video/webm"
            else -> "image/png"
        }
    }

    private fun sanitizeFileName(raw: String, mimeType: String): String {
        val cleaned = raw.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (cleaned.isNotBlank() && cleaned.contains('.')) return cleaned
        val ext = when (mimeType) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            else -> "png"
        }
        val base = cleaned.ifBlank { "sdnext_${System.currentTimeMillis()}" }
        return "$base.$ext"
    }
}
