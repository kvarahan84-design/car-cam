package com.carcam.app

/**
 * How far a picture is magnified and moved. Offsets are in pixels from the middle, and the picture
 * is never moved so far that its edge comes into the frame.
 */
data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    /**
     * Pinches by [by] around the point ([atX], [atY]), measured from the middle of a frame
     * [width] by [height], and drags by ([dx], [dy]). What was under the fingers stays there.
     */
    fun moved(by: Float, atX: Float, atY: Float, dx: Float, dy: Float, width: Float, height: Float): Zoom {
        val next = (scale * by).coerceIn(1f, MOST)
        val grown = next / scale
        val roomX = (next - 1f) * width / 2f
        val roomY = (next - 1f) * height / 2f
        return Zoom(
            next,
            (atX - (atX - x) * grown + dx).coerceIn(-roomX, roomX),
            (atY - (atY - y) * grown + dy).coerceIn(-roomY, roomY),
        )
    }

    companion object {
        const val MOST = 6f
    }
}
