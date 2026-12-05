package com.carcam.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import android.util.Size
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NewRecording(val name: String, val uri: Uri, val output: FileOutputStream)

/** What is remembered about a finished recording, beside the video itself. */
data class RecordingInfo(val seconds: Long, val drive: DriveSummary)

data class SavedRecording(
    val name: String,
    val uri: Uri,
    val bytes: Long,
    /** Length in seconds, or null while the clip is still being recorded or saved. */
    val seconds: Long?,
    val info: RecordingInfo?,
    /** When this file came to be, which the list is ordered by. */
    val savedAt: Long = 0,
)

/** Recordings live in Movies/CarCam, where the gallery shows them. */
object RecordingFiles {
    private const val FOLDER = "CarCam"
    /** Twice, as the first may have been cut short by the phone switching off. */
    private const val MOST_TRIES = 2

    fun create(context: Context): NewRecording {
        val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER)
            // Deliberately not marked "pending": a half-written file must stay visible if
            // the app is killed, and Android deletes abandoned pending files.
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("the phone would not create a video file")
        val descriptor = resolver.openFileDescriptor(uri, "rw") ?: error("the new file would not open")
        return NewRecording(name, uri, ParcelFileDescriptor.AutoCloseOutputStream(descriptor))
    }

    fun delete(context: Context, uri: Uri) {
        runCatching { context.contentResolver.delete(uri, null, null) }
    }

    fun remember(context: Context, name: String, info: RecordingInfo) {
        val d = info.drive
        context.getSharedPreferences("recordings", Context.MODE_PRIVATE).edit()
            .putString(name, "${info.seconds};${d.meters};${d.topSpeed}")
            .apply()
    }

    private fun recall(context: Context, name: String): RecordingInfo? = runCatching {
        val p = context.getSharedPreferences("recordings", Context.MODE_PRIVATE).getString(name, null)!!.split(";")
        RecordingInfo(p[0].toLong(), DriveSummary(p[1].toDouble(), p[2].toFloat()))
    }.getOrNull()

    /** Latest saved first. Reads from storage; call off the main thread. */
    fun list(context: Context): List<SavedRecording> {
        val found = ArrayList<SavedRecording>()
        val columns = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATE_ADDED,
        )
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, columns,
            MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?", arrayOf("%/$FOLDER/"),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                val name = c.getString(1)
                val info = recall(context, name)
                // The phone knows the length of every finished video, remembered by us or not.
                val millis = c.getLong(3)
                val seconds = if (millis > 0) millis / 1000 else info?.seconds
                found.add(SavedRecording(name, uri, c.getLong(2), seconds, info, Trips.savedAt(name, c.getLong(4) * 1000)))
            }
        }
        return found.sortedByDescending { it.savedAt }
    }

    fun thumbnail(context: Context, uri: Uri): Bitmap? =
        runCatching { context.contentResolver.loadThumbnail(uri, Size(320, 180), null) }.getOrNull()

    /**
     * Recordings that never got finished, because the app or the phone died: still showing no
     * length, and untouched for a minute. Each is tried once. Call off the main thread.
     */
    fun unfinished(context: Context): List<Pair<Uri, String>> {
        val tried = tries(context)
        val idleBefore = System.currentTimeMillis() / 1000 - 60
        val found = ArrayList<Pair<Uri, String>>()
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND " +
                "IFNULL(${MediaStore.Video.Media.DURATION}, 0) = 0 AND " +
                "${MediaStore.Video.Media.DATE_MODIFIED} < ?",
            arrayOf("%/$FOLDER/", idleBefore.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                if (tried.getInt(name, 0) < MOST_TRIES) {
                    found.add(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) to name)
                }
            }
        }
        return found
    }

    private fun tries(context: Context) = context.getSharedPreferences("finishing_tries", Context.MODE_PRIVATE)

    fun noteTry(context: Context, name: String) {
        val tried = tries(context)
        // Written at once: the next thing may be the app dying.
        tried.edit().putInt(name, tried.getInt(name, 0) + 1).commit()
    }

    fun giveUpFinishing(context: Context, name: String) {
        tries(context).edit().putInt(name, MOST_TRIES).apply()
    }

    fun totalBytes(): Long = StatFs(Environment.getExternalStorageDirectory().path).totalBytes

    fun freeBytes(): Long = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
}
