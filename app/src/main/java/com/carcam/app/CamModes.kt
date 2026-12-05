package com.carcam.app

data class CamMode(val width: Int, val height: Int, val fps: Int, val mjpeg: Boolean)

object CamModes {
    private const val MIN_SMOOTH_FPS = 24

    /**
     * The best mode up to the chosen resolution: smooth motion first, then the most pixels, then 16:9,
     * then MJPEG (it fits down the USB cable far better than raw), then closest to 30 fps.
     */
    fun best(modes: List<CamMode>, limit: Resolution = Resolution.FULL_HD): CamMode? {
        val fitting = modes.filter { it.width <= limit.width && it.height <= limit.height }
        return fitting.maxWithOrNull(
            compareBy<CamMode> { it.fps >= MIN_SMOOTH_FPS }
                .thenBy { it.width * it.height }
                .thenBy { it.width * 9 == it.height * 16 }
                .thenBy { it.mjpeg }
                .thenBy { -kotlin.math.abs(it.fps - 30) }
        ) ?: modes.minByOrNull { it.width * it.height }
    }

    /** Bits per second, scaled from the 1080p30 figure. */
    fun bitrate(width: Int, height: Int, hevc: Boolean, quality: Quality = Quality.STANDARD): Int {
        val full = if (hevc) 6_000_000L else 9_000_000L
        val standard = (full * width * height / (1920L * 1080L)).coerceAtLeast(1_500_000L)
        return (standard * quality.factor).toInt()
    }
}
