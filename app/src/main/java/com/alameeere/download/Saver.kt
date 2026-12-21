package com.alameeere.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

data class Saved(val uri: Uri, val mime: String, val path: String?, val size: Long)

object Saver {
    const val FOLDER = "AlameereDownload"

    fun mime(ext: String, audio: Boolean) = when (ext.lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "opus", "ogg" -> "audio/ogg"
        "mp4" -> "video/mp4"
        "webm" -> if (audio) "audio/webm" else "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "jpg", "jpeg" -> "image/jpeg"
        else -> if (audio) "audio/*" else "video/mp4"
    }

    fun save(ctx: Context, file: File, name: String, audio: Boolean): Saved {
        val len = file.length()
        val ext = file.extension.ifBlank { if (audio) "mp3" else "mp4" }
        val mime = mime(ext, audio)
        val display = "$name.$ext"
        val cr = ctx.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val coll = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                       else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val dir = (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/" + FOLDER
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, display)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = cr.insert(coll, cv) ?: throw Exception("تعذّر إنشاء الملف في المعرض")
            try {
                cr.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 16) } }
            } catch (e: Exception) {
                cr.delete(uri, null, null); throw e
            }
            cv.clear()
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
            cr.update(uri, cv, null, null)
            return Saved(uri, mime, null, len)
        } else {
            @Suppress("DEPRECATION")
            val base = Environment.getExternalStoragePublicDirectory(if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES)
            val d = File(base, FOLDER).apply { mkdirs() }
            var f = File(d, display)
            var i = 1
            while (f.exists()) { f = File(d, "$name ($i).$ext"); i++ }
            file.copyTo(f)
            MediaScannerConnection.scanFile(ctx, arrayOf(f.path), arrayOf(mime), null)
            return Saved(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f), mime, f.absolutePath, len)
        }
    }
}
