@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.carcam.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Recordings are written as fragmented MP4 so that they survive anything, but phones show such a
 * file as zero seconds long and cannot skip through it. [Mp4Sealer] makes it an ordinary video
 * in place, as soon as it is over: closed, or left behind by whatever cut it off.
 */
object Finisher {
    /** False if the file could not be finished; it is then left playable as it was. Blocks. */
    @Synchronized
    fun finish(context: Context, uri: Uri, name: String): Boolean = try {
        // Closing the file is what makes the phone look at it again and learn its length.
        context.contentResolver.openFileDescriptor(uri, "rw")!!.use { file ->
            val result = Mp4Sealer.seal(
                FileInputStream(file.fileDescriptor).channel, FileOutputStream(file.fileDescriptor).channel,
            )
            if (result == Mp4Sealer.Result.SEALED) Journal.note(context, "finished $name")
            result != Mp4Sealer.Result.NOTHING_RECORDED
        }
    } catch (e: Throwable) { // running out of memory must not take the app down
        Journal.note(context, "finishing $name", e)
        false
    }

    /**
     * Saves the part of a video from [fromMs] to [toMs] as a video of its own, without
     * compressing again. It begins at the full picture at or just before [fromMs].
     * Returns the new file, or null if it could not be made. Blocks.
     */
    fun trim(context: Context, uri: Uri, name: String, fromMs: Long, toMs: Long): Uri? {
        val resolver = context.contentResolver
        var made: Uri? = null
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CarCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val target = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            made = target
            resolver.openFileDescriptor(target, "rw")!!.use { file ->
                FileOutputStream(file.fileDescriptor).use { copySamples(context, uri, it, fromMs * 1000, toMs * 1000) }
            }
            resolver.update(target, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            target
        } catch (e: Throwable) {
            Journal.note(context, "trimming to $name", e)
            made?.let { RecordingFiles.delete(context, it) }
            null
        }
    }

    /** Copies the compressed samples between two times; returns the length copied in seconds. */
    private fun copySamples(
        context: Context, uri: Uri, output: FileOutputStream, fromUs: Long = 0, toUs: Long = Long.MAX_VALUE,
    ): Double {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val muxer = Mp4Muxer.Builder(output).build()
            val tracks = IntArray(extractor.trackCount) { index ->
                extractor.selectTrack(index)
                muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(extractor.getTrackFormat(index)))
            }
            var buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024)
            if (fromUs > 0) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            // A whole video keeps its times; a piece starts again from nothing.
            val base = if (fromUs > 0) extractor.sampleTime.coerceAtLeast(0) else 0L
            var first = Long.MAX_VALUE
            var last = 0L
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val needed = extractor.sampleSize
                if (needed > buffer.capacity()) buffer = ByteBuffer.allocateDirect(needed.toInt())
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) break
                buffer.position(0)
                buffer.limit(read)
                val at = extractor.sampleTime
                // Sound and picture lie a little apart in the file, so look a second past the end.
                if (at > toUs && at - toUs > 1_000_000) break
                if (at < base || at > toUs) {
                    extractor.advance()
                    continue
                }
                val time = at - base
                val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                muxer.writeSampleData(tracks[track], buffer, BufferInfo(time, read, if (key) 1 else 0))
                first = minOf(first, time)
                last = maxOf(last, time)
                extractor.advance()
            }
            check(last > first) { "nothing to copy" }
            muxer.close()
            return (last - first) / 1e6
        } finally {
            extractor.release()
        }
    }

    fun lengthMs(context: Context, uri: Uri): Long {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, uri)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            reader.release()
        }
    }
}
