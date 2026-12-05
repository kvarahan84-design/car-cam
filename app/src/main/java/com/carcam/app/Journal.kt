package com.carcam.app

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val LIMIT_BYTES = 200_000L

/**
 * What happened with the cam, kept in a small file in the app's own folder, because the
 * phone's log is long gone by the time a drive is over. Holds no positions.
 */
object Journal {
    fun note(context: Context, text: String, problem: Throwable? = null) {
        Log.i("CarCam", text, problem)
        runCatching {
            val file = File(context.getExternalFilesDir(null), "journal.txt")
            if (file.length() > LIMIT_BYTES) file.renameTo(File(file.parentFile, "journal-old.txt"))
            val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            file.appendText("$time $text" + (problem?.let { " ($it)" } ?: "") + "\n")
        }
    }
}
