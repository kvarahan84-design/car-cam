package com.carcam.app

/** Recording stops below this much free space; nothing is ever deleted to make room. */
const val LOW_SPACE_BYTES = 500L * 1024 * 1024
/** Freeing a little more than that is needed before recording again, so it does not flicker. */
private const val ROOM_AGAIN_BYTES = LOW_SPACE_BYTES + 200L * 1024 * 1024

const val NO_SPACE = "No space left. Delete some videos to record again."

object Space {
    fun full(wasFull: Boolean, free: Long) = free < if (wasFull) ROOM_AGAIN_BYTES else LOW_SPACE_BYTES
}

/**
 * How long to wait before recording again after it broke off. It is always tried again; a fault
 * that keeps coming back is only tried less often, so that it does not fill the phone with scraps.
 */
class Restarts(
    private val quickTries: Int = 3, private val windowMs: Long = 10 * 60_000L,
    private val quickMs: Long = 3_000, private val slowMs: Long = 60_000,
) {
    private val recent = ArrayDeque<Long>()

    fun delay(nowMs: Long): Long {
        while (recent.isNotEmpty() && nowMs - recent.first() > windowMs) recent.removeFirst()
        recent.addLast(nowMs)
        return if (recent.size <= quickTries) quickMs else slowMs
    }
}
