package com.carcam.app

import java.util.Locale

/** The details written into the picture of a recording, besides the clock. */
data class Stamp(
    val speed: String = "--",
    val unit: String = "",
    val place: String = "No GPS lock",
    val position: String = "",
    val percent: Int = -1,
    /** Gaining or holding charge; a phone that is plugged in but losing is not. */
    val charging: Boolean = false,
) {
    companion object {
        /** Rough positions carry no trustworthy speed. */
        fun speed(drive: DriveState, units: Units): String {
            val fix = drive.fix
            return if (fix == null || !drive.live || fix.approximate) "--" else units.speed(fix.speed).toString()
        }

        fun of(drive: DriveState, units: Units, battery: BatteryInfo): Stamp {
            val fix = drive.fix
            val note = when {
                fix == null -> ""
                !drive.live -> "  (last known)"
                fix.approximate -> "  (approximate)"
                else -> ""
            }
            return Stamp(
                speed = speed(drive, units),
                unit = units.speedName,
                place = if (fix == null) "No GPS lock" else drive.place.orEmpty(),
                position = fix?.let { "%.5f, %.5f".format(Locale.US, it.lat, it.lon) + note }.orEmpty(),
                percent = battery.percent,
                charging = battery.powered,
            )
        }
    }
}
