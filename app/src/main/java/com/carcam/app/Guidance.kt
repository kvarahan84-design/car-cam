package com.carcam.app

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/** Where the car is on its route. */
data class Progress(
    /** The coming manoeuvre. */
    val step: Int,
    val toStep: Double,
    val metersLeft: Double,
    val secondsLeft: Double,
    /** How far the car is from the route's line. */
    val offBy: Double,
)

/** Follows a car along a route, one position at a time. */
class Follower(private val route: Route) {
    private var segment = 0

    fun at(lat: Double, lon: Double): Progress {
        // Look around where the car last was, so that a road driven twice is not confused;
        // only when that is far off, look along the whole route.
        var best = nearest(lat, lon, segment - 5, segment + 200)
        if (best.offBy > 60) {
            val anywhere = nearest(lat, lon, 0, route.points.size)
            if (anywhere.offBy < best.offBy - 20) best = anywhere
        }
        segment = best.segment
        val travelled = best.travelled
        val next = route.steps.indexOfFirst { it.at > travelled + 5 }.let { if (it < 0) route.steps.lastIndex else it }
        val current = route.steps.getOrNull(next - 1)
        val partLeft = if (current == null || current.meters <= 0) 0.0
        else ((route.steps[next].at - travelled) / current.meters).coerceIn(0.0, 1.0)
        val seconds = (current?.seconds ?: 0.0) * partLeft + route.steps.drop(next).sumOf { it.seconds }
        return Progress(
            step = next,
            toStep = (route.steps[next].at - travelled).coerceAtLeast(0.0),
            metersLeft = (route.length - travelled).coerceAtLeast(0.0),
            secondsLeft = seconds,
            offBy = best.offBy,
        )
    }

    private class Near(val segment: Int, val travelled: Double, val offBy: Double)

    private fun nearest(lat: Double, lon: Double, from: Int, to: Int): Near {
        val east = 111_320.0 * cos(Math.toRadians(lat))
        val north = 111_320.0
        var found = Near(0, 0.0, Double.MAX_VALUE)
        for (i in max(0, from) until minOf(to, route.points.size - 1)) {
            val a = route.points[i]
            val b = route.points[i + 1]
            val ax = (a.lon - lon) * east
            val ay = (a.lat - lat) * north
            val dx = (b.lon - a.lon) * east
            val dy = (b.lat - a.lat) * north
            val square = dx * dx + dy * dy
            val t = if (square == 0.0) 0.0 else (-(ax * dx + ay * dy) / square).coerceIn(0.0, 1.0)
            val off = hypot(ax + t * dx, ay + t * dy)
            if (off < found.offBy) {
                found = Near(i, route.along[i] + t * (route.along[i + 1] - route.along[i]), off)
            }
        }
        return found
    }
}

/** Says each manoeuvre twice at most: once ahead of time, if wanted, and once when it is due. */
class Announcer(private val units: () -> Units) {
    private var step = -1
    private var ahead = false
    private var due = false

    fun say(route: Route, progress: Progress, speed: Float, early: Boolean = true): String? {
        if (progress.step != step) {
            step = progress.step
            ahead = false
            due = false
        }
        val next = route.steps[progress.step]
        // Faster driving needs earlier warnings.
        val near = max(45.0, speed * 6.0)
        val far = max(350.0, speed * 25.0)
        return when {
            !due && progress.toStep <= near -> {
                due = true
                ahead = true
                if (next.type == "arrive") "You are arriving" else next.instruction
            }
            early && !ahead && progress.toStep <= far -> {
                ahead = true
                "In ${units().spoken(progress.toStep)}, ${next.instruction.replaceFirstChar { it.lowercase() }}"
            }
            else -> null
        }
    }
}
