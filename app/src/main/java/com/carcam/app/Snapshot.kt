package com.carcam.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.view.Surface
import java.nio.ByteBuffer
import java.util.Date

/**
 * Takes one picture from the cam, at the cam's own size. The cam draws on [surface] as it does on
 * the screen, so it works the same whether or not a video is being recorded.
 */
@SuppressLint("WrongConstant") // RGBA pictures are what the graphics hand over
class Snapshot(width: Int, height: Int, handler: Handler, taken: (Bitmap) -> Unit) {
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    private var done = false
    val surface: Surface get() = reader.surface

    init {
        reader.setOnImageAvailableListener({
            if (done) return@setOnImageAvailableListener
            val image = it.acquireLatestImage() ?: return@setOnImageAvailableListener
            done = true
            val picture = image.use { frame ->
                val plane = frame.planes[0]
                // Rows may be longer than the picture, and the last one cut short.
                val whole = ByteBuffer.allocate(plane.rowStride * height)
                whole.put(plane.buffer)
                whole.rewind()
                val wide = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
                wide.copyPixelsFromBuffer(whole)
                if (wide.width == width) wide else Bitmap.createBitmap(wide, 0, 0, width, height)
            }
            taken(picture)
        }, handler)
    }

    /** Call a moment after the cam has been told to stop drawing here. */
    fun close() {
        done = true
        reader.close()
    }

    companion object {
        /** Writes the same details on a photo as on a video. */
        fun write(picture: Bitmap, stamp: Stamp, color: Int) {
            val margin = picture.height / 45f
            val label = StampPainter(picture.width, picture.height).paint(stamp, Date(), color)
            Canvas(picture).drawBitmap(label, margin, margin, null)
        }
    }
}
