package dev.yoinks.android.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Persists completed media files into Android's public MediaStore collections:
 * - Images  -> Pictures/Yoinks (shows up immediately in Gallery / Google Photos)
 * - Video & Audio -> Downloads/Yoinks (shows up in Files / Downloads / Gallery)
 */
class MediaStorage(private val context: Context) {

    fun saveFile(sourceFile: File, desiredName: String, isImage: Boolean): SavedMedia {
        val ext = sourceFile.extension.lowercase().ifBlank { if (isImage) "jpg" else "mp4" }
        val mimeType = guessMimeType(ext, isImage)
        val safeBase = sanitizeFileName(desiredName.substringBeforeLast('.'))
        val fileName = "$safeBase.$ext"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(sourceFile, fileName, mimeType, isImage)
        } else {
            saveLegacyPublic(sourceFile, fileName, mimeType, isImage)
        }
    }

    private fun saveViaMediaStore(
        sourceFile: File,
        fileName: String,
        mimeType: String,
        isImage: Boolean,
    ): SavedMedia {
        val resolver = context.contentResolver
        val relativeDir = if (isImage) {
            "${Environment.DIRECTORY_PICTURES}/Yoinks"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/Yoinks"
        }

        val collection: Uri = if (isImage) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Could not create MediaStore entry for $fileName")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out)
                }
            } ?: throw IllegalStateException("Could not open MediaStore stream for $fileName")

            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        return SavedMedia(
            displayPath = "$relativeDir/$fileName",
            contentUri = uri,
            mimeType = mimeType,
            count = 1,
        )
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyPublic(
        sourceFile: File,
        fileName: String,
        mimeType: String,
        isImage: Boolean,
    ): SavedMedia {
        val rootDir = Environment.getExternalStoragePublicDirectory(
            if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS,
        )
        val outDir = File(rootDir, "Yoinks").apply { mkdirs() }
        val target = uniqueFile(outDir, fileName)

        FileInputStream(sourceFile).use { input ->
            FileOutputStream(target).use { out ->
                input.copyTo(out)
            }
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(target.absolutePath),
            arrayOf(mimeType),
            null,
        )

        val uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        } catch (_: Exception) {
            Uri.fromFile(target)
        }

        val folderName = if (isImage) "Pictures/Yoinks" else "Downloads/Yoinks"
        return SavedMedia(
            displayPath = "$folderName/${target.name}",
            contentUri = uri,
            mimeType = mimeType,
            count = 1,
        )
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val base = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        var n = 2
        while (candidate.exists()) {
            val nextName = if (ext.isNotEmpty()) "${base}_$n.$ext" else "${base}_$n"
            candidate = File(dir, nextName)
            n++
        }
        return candidate
    }

    companion object {
        fun guessMimeType(ext: String, isImage: Boolean): String {
            val clean = ext.lowercase().trimStart('.')
            return when (clean) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "avif" -> "image/avif"
                "mp4" -> "video/mp4"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "opus" -> "audio/opus"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(clean)
                    ?: if (isImage) "image/jpeg" else "application/octet-stream"
            }
        }
    }
}
