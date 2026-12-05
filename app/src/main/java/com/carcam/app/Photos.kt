package com.carcam.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Still pictures, kept in the gallery under Pictures/CarCam. */
object Photos {
    const val SAVED = "Photo saved to Pictures/CarCam"
    const val FAILED = "The photo could not be saved"

    /** A snapshot is named by its moment, to the thousandth, so that quick ones stay apart. */
    fun snapshotName(atMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd_HH-mm-ss_SSS", Locale.US).format(Date(atMs)) + ".jpg"

    /** A frame out of a video is named after the video and how far into it it was. */
    fun frameName(video: String, atMs: Long): String {
        val tenths = atMs.coerceAtLeast(0) / 100
        val minutes = tenths / 600
        val seconds = tenths / 10 % 60
        return "%s_at_%d-%02d-%d.jpg".format(Locale.US, video.removeSuffix(".mp4"), minutes, seconds, tenths % 10)
    }

    /** Blocks while writing; call off the main thread. */
    fun save(context: Context, picture: Bitmap, name: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CarCam")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        var made: android.net.Uri? = null
        return try {
            val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            made = target
            resolver.openOutputStream(target)!!.use { check(picture.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
            resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            true
        } catch (e: Exception) {
            Journal.note(context, "saving a photo", e)
            made?.let { runCatching { resolver.delete(it, null, null) } }
            false
        }
    }
}
