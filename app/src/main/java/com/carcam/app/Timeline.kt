package com.carcam.app

/**
 * Places video and audio on one file timeline that starts at zero.
 *
 * One rule covers every interruption (cam dropped, hub renegotiating power, cam stalled):
 * when no picture arrives for longer than [gapUs], that stretch is cut out of the file,
 * and sound from that stretch is dropped.
 */
class Timeline(private val gapUs: Long = 1_000_000, private val frameUs: Long = 33_333) {
    private var videoStart = -1L
    private var clockStart = 0L
    private var skipped = 0L
    private var lastVideoIn = 0L
    private var lastVideoClock = 0L
    private var lastVideoOut = -1L
    private var lastAudioOut = -1L

    val started get() = videoStart >= 0

    /** Length of the recorded picture so far. */
    val durationUs get() = if (lastVideoOut < 0) 0L else lastVideoOut

    /** [ptsUs] is the encoder's time stamp, [clockUs] the same moment on the audio clock. */
    fun video(ptsUs: Long, clockUs: Long): Long {
        if (!started) {
            videoStart = ptsUs
            clockStart = clockUs
        } else if (ptsUs - lastVideoIn > gapUs) {
            skipped += ptsUs - lastVideoIn - frameUs
        }
        lastVideoIn = ptsUs
        lastVideoClock = clockUs
        val out = maxOf(ptsUs - videoStart - skipped, lastVideoOut + 1)
        lastVideoOut = out
        return out
    }

    /** Returns null for sound that does not belong in the file. */
    fun audio(clockUs: Long): Long? {
        if (!started || clockUs - lastVideoClock > gapUs) return null
        val out = clockUs - clockStart - skipped
        if (out < 0 || out <= lastAudioOut) return null
        lastAudioOut = out
        return out
    }
}
