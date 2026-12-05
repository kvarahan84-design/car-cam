package com.carcam.app

import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.hypot

/** Metres between two points, accurate enough over the length of a road segment. */
fun metersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val k = 111_320.0
    return hypot((lat2 - lat1) * k, (lon2 - lon1) * k * cos(Math.toRadians((lat1 + lat2) / 2)))
}

data class Point(val lat: Double, val lon: Double)

/** One manoeuvre, and the road driven after it. */
data class Step(
    val type: String,
    val modifier: String,
    val road: String,
    val exit: Int,
    /** Where the manoeuvre is, in metres from the start of the route. */
    val at: Double,
    val meters: Double,
    val seconds: Double,
) {
    val instruction: String
        get() {
            val onto = if (road.isEmpty()) "" else " onto $road"
            val side = when {
                "left" in modifier -> "left"
                "right" in modifier -> "right"
                else -> ""
            }
            return when (type) {
                "depart" -> if (road.isEmpty()) "Head out" else "Head out on $road"
                "arrive" -> "Arrive at your destination"
                "roundabout", "rotary" ->
                    if (exit > 0) "At the roundabout, take exit $exit$onto" else "Enter the roundabout$onto"
                "merge" -> "Merge $side$onto".replace("  ", " ")
                "on ramp" -> "Take the ramp ${if (side.isEmpty()) "" else "on the $side"}$onto".replace("  ", " ")
                "off ramp" -> "Take the exit ${if (side.isEmpty()) "" else "on the $side"}$onto".replace("  ", " ")
                "fork" -> "Keep ${side.ifEmpty { "straight" }}$onto"
                else -> when {
                    modifier == "uturn" -> "Make a U-turn$onto"
                    modifier == "straight" || modifier.isEmpty() -> "Continue$onto"
                    else -> "Turn $modifier$onto"
                }
            }
        }

    /** Which way an arrow should point, in degrees clockwise from straight ahead. */
    val angle: Float
        get() = when (modifier) {
            "left" -> -90f
            "right" -> 90f
            "slight left" -> -45f
            "slight right" -> 45f
            "sharp left" -> -135f
            "sharp right" -> 135f
            "uturn" -> 180f
            else -> 0f
        }
}

class Route(val points: List<Point>, val steps: List<Step>, val meters: Double, val seconds: Double) {
    /** Distance from the start to each point. */
    val along: DoubleArray = DoubleArray(points.size).also {
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            it[i] = it[i - 1] + metersBetween(a.lat, a.lon, b.lat, b.lon)
        }
    }

    val length get() = along.lastOrNull() ?: 0.0

    companion object {
        /** Reads an answer from an OSRM routing server asked for GeoJSON steps. */
        fun parse(json: String): Route {
            val root = JSONObject(json)
            check(root.optString("code") == "Ok") { "no route found" }
            val route = root.getJSONArray("routes").getJSONObject(0)
            val legs = route.getJSONArray("legs")
            val points = ArrayList<Point>()
            class Raw(val step: JSONObject, val index: Int)
            val raw = ArrayList<Raw>()
            for (l in 0 until legs.length()) {
                val steps = legs.getJSONObject(l).getJSONArray("steps")
                for (s in 0 until steps.length()) {
                    val step = steps.getJSONObject(s)
                    val line = step.getJSONObject("geometry").getJSONArray("coordinates")
                    var first = points.size
                    for (i in 0 until line.length()) {
                        val pair = line.getJSONArray(i)
                        val point = Point(pair.getDouble(1), pair.getDouble(0))
                        // Each step begins where the last one ended.
                        if (point != points.lastOrNull()) points.add(point) else if (i == 0) first = points.size - 1
                    }
                    raw.add(Raw(step, first.coerceIn(0, (points.size - 1).coerceAtLeast(0))))
                }
            }
            check(points.size >= 2) { "the route is empty" }
            val shape = Route(points, emptyList(), 0.0, 0.0)
            val steps = raw.map {
                val manoeuvre = it.step.getJSONObject("maneuver")
                Step(
                    type = manoeuvre.getString("type"),
                    modifier = manoeuvre.optString("modifier"),
                    road = it.step.optString("name").ifEmpty { it.step.optString("ref") },
                    exit = manoeuvre.optInt("exit"),
                    at = shape.along[it.index],
                    meters = it.step.getDouble("distance"),
                    seconds = it.step.getDouble("duration"),
                )
            }
            return Route(points, steps, route.getDouble("distance"), route.getDouble("duration"))
        }
    }
}

/** Which way the second place lies from the first, in degrees from north. */
fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
    val a = Math.toRadians(lat1)
    val b = Math.toRadians(lat2)
    val across = Math.toRadians(lon2 - lon1)
    val east = kotlin.math.sin(across) * kotlin.math.cos(b)
    val north = kotlin.math.cos(a) * kotlin.math.sin(b) - kotlin.math.sin(a) * kotlin.math.cos(b) * kotlin.math.cos(across)
    return ((Math.toDegrees(kotlin.math.atan2(east, north)) + 360) % 360).toFloat()
}
