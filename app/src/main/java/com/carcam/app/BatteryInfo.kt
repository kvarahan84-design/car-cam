package com.carcam.app

import android.content.Context
import android.content.Intent
import android.os.BatteryManager

data class BatteryInfo(
    val percent: Int = -1,
    val plugged: Boolean = false,
    val charging: Boolean = false,
    val full: Boolean = false,
    /** Degrees Celsius, or null if the phone does not say. */
    val celsius: Float? = null,
    val minutesToFull: Long? = null,
) {
    /** Plugged in is not the same as gaining charge: a weak hub or charger can still lose. */
    val note: String
        get() = when {
            full -> "Full"
            charging && minutesToFull != null -> "Full in " +
                if (minutesToFull >= 60) "${minutesToFull / 60} h ${minutesToFull % 60} min" else "$minutesToFull min"
            charging -> "Charging"
            plugged -> "Plugged, not charging"
            else -> "On battery"
        }

    /** Whether the drive can go on like this without the battery running down. */
    val powered get() = full || charging

    fun temperature(fahrenheit: Boolean): String {
        val c = celsius ?: return "—"
        return if (fahrenheit) "${Math.round(c * 9 / 5 + 32)} °F" else "${Math.round(c)} °C"
    }

    val heat: Heat
        get() = when {
            celsius == null || celsius < 40f -> Heat.NORMAL
            celsius < 45f -> Heat.WARM
            else -> Heat.HOT
        }

    enum class Heat(val note: String) { NORMAL("Normal"), WARM("Warm"), HOT("Too hot") }

    companion object {
        fun read(context: Context, intent: Intent): BatteryInfo {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
            val left = if (charging) context.getSystemService(BatteryManager::class.java).computeChargeTimeRemaining() else -1L
            return BatteryInfo(
                percent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
                plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                charging = charging,
                full = status == BatteryManager.BATTERY_STATUS_FULL,
                celsius = if (tenths > 0) tenths / 10f else null,
                minutesToFull = if (left > 0) (left + 59_999) / 60_000 else null,
            )
        }
    }
}
