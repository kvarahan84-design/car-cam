package com.carcam.app

/** One way of opening a cam: the picture mode, and whether to apply the USB bandwidth workaround. */
data class Attempt(val mode: CamMode, val fixBandwidth: Boolean)

object Attempts {
    /**
     * Ways to get a picture out of any cam, best first: the best mode, the same with the
     * bandwidth workaround, then smaller pictures, which need less of the USB cable.
     */
    fun ladder(modes: List<CamMode>, limit: Resolution = Resolution.FULL_HD): List<Attempt> {
        val best = CamModes.best(modes, limit) ?: return emptyList()
        // 1080p counts too: a taller picture of the same width, such as 1440p, is bigger than it.
        val smaller = listOf(Resolution.FULL_HD, Resolution.HD, Resolution.SD).mapNotNull { step ->
            CamModes.best(modes.filter { it.width <= step.width && it.height <= step.height }, step)
        }.filter { it.width * it.height < best.width * best.height }
        return (listOf(Attempt(best, false), Attempt(best, true)) + smaller.map { Attempt(it, true) }).distinct()
    }
}

/**
 * Notices a cam that is open but sends nothing. Fed with the running count of frames;
 * [stalled] turns true once the count has stood still for too long.
 */
class StreamWatch(private val patienceMs: Long = 5_000) {
    private var frames = 0L
    private var changedAt = 0L

    fun restart(nowMs: Long) {
        frames = 0
        changedAt = nowMs
    }

    fun stalled(nowMs: Long, total: Long): Boolean {
        if (total != frames) {
            frames = total
            changedAt = nowMs
        }
        return nowMs - changedAt >= patienceMs
    }
}
