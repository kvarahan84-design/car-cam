package com.carcam.app

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One GPS reading. [speed] is in metres per second, [bearing] in degrees from north. */
data class Fix(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val speed: Float,
    val bearing: Float?,
    val accuracy: Float,
    /** True for a position from Wi-Fi and cell towers, used while satellites are silent. */
    val approximate: Boolean = false,
)

private const val GPS_QUIET_MS = 5_000L

/** Satellite readings always win; rougher ones only fill in when satellites go quiet. */
class FixChooser {
    private var lastGps: Long? = null
    fun accept(fix: Fix): Boolean {
        if (!fix.approximate) {
            lastGps = fix.timeMs
            return true
        }
        val gps = lastGps
        return gps == null || fix.timeMs - gps > GPS_QUIET_MS
    }
}

data class DriveSummary(
    val meters: Double = 0.0,
    val topSpeed: Float = 0f,
)

private const val GOOD_ACCURACY_M = 30f
private const val MOVING_MPS = 0.8f
/** The drawn route starts with a point this often, and is thinned each time it fills up. */
private const val ROUTE_STEP_M = 15.0
private const val ROUTE_LIMIT = 4000
/** Distance, top speed and the route, worked out from GPS readings alone. */
class DriveStats {
    var summary = DriveSummary()
        private set

    private val points = ArrayList<Pair<Double, Double>>()
    private var step = ROUTE_STEP_M
    private var copy: List<Pair<Double, Double>>? = null
    /** The same list until the route grows, so that nothing is copied or redrawn for no reason. */
    val route: List<Pair<Double, Double>> get() = copy ?: points.toList().also { copy = it }

    private var anchor: Fix? = null
    fun add(fix: Fix) {
        if (fix.approximate || fix.accuracy > GOOD_ACCURACY_M) return
        val moving = fix.speed >= MOVING_MPS
        val from = anchor
        if (from == null) {
            anchor = fix
            mark(fix)
        } else if (moving) {
            // Standing still, GPS wanders; only movement counts.
            summary = summary.copy(meters = summary.meters + meters(from.lat, from.lon, fix.lat, fix.lon))
            anchor = fix
            val last = points.last()
            if (meters(last.first, last.second, fix.lat, fix.lon) >= step) mark(fix)
        }
        if (fix.speed > summary.topSpeed) summary = summary.copy(topSpeed = fix.speed)
    }

    private fun mark(fix: Fix) {
        points.add(fix.lat to fix.lon)
        if (points.size > ROUTE_LIMIT) {
            // Every other point is dropped, and new ones are spaced twice as far apart.
            val kept = points.filterIndexed { i, _ -> i % 2 == 0 }
            points.clear()
            points.addAll(kept)
            step *= 2
        }
        copy = null
    }

    companion object {
        fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val h = sin(dLat / 2).let { it * it } +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
            return 2 * 6_371_000.0 * asin(sqrt(h))
        }

        fun compass(bearing: Float): String {
            val names = listOf("North", "North-east", "East", "South-east", "South", "South-west", "West", "North-west")
            return names[(((bearing % 360f + 360f) % 360f + 22.5f) / 45f).toInt() % 8]
        }
    }
}

/** Miles where roads are signed in miles, kilometres elsewhere. */
class Units(val miles: Boolean) {
    val speedName = if (miles) "mph" else "km/h"
    fun speed(mps: Float) = Math.round(mps * if (miles) 2.236936f else 3.6f)
    /** The distance to a turn, as shown. */
    fun short(meters: Double): String =
        if (miles) {
            if (meters >= 160) "%.1f mi".format(meters / 1609.344) else "${rounded(meters * 3.28084)} ft"
        } else {
            if (meters >= 1000) "%.1f km".format(meters / 1000) else "${rounded(meters)} m"
        }

    /** The distance to a turn, as said aloud. */
    fun spoken(meters: Double): String =
        if (miles) {
            if (meters >= 160) "%.1f miles".format(meters / 1609.344) else "${rounded(meters * 3.28084)} feet"
        } else {
            if (meters >= 1000) "%.1f kilometres".format(meters / 1000) else "${rounded(meters)} metres"
        }

    private fun rounded(value: Double) =
        if (value >= 100) Math.round(value / 50) * 50 else Math.round(value / 10) * 10

    fun distance(meters: Double) =
        if (miles) "%.1f mi".format(meters / 1609.344) else "%.1f km".format(meters / 1000)

    companion object {
        fun forCountry(country: String) = Units(country in setOf("US", "GB", "LR", "MM"))
    }
}
