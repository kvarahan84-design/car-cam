package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BatteryInfoTest {
    @Test fun tellsPluggedInFromCharging() {
        val weak = BatteryInfo(percent = 30, plugged = true)
        assertEquals("Plugged, not charging", weak.note)
        assertFalse(weak.powered)
        assertEquals("On battery", BatteryInfo(percent = 30).note)
        assertEquals("Full in 1 h 20 min", BatteryInfo(plugged = true, charging = true, minutesToFull = 80).note)
    }

    @Test fun showsHeatInEitherScale() {
        val warm = BatteryInfo(celsius = 41f)
        assertEquals("41 °C", warm.temperature(false))
        assertEquals("106 °F", warm.temperature(true))
        assertEquals(BatteryInfo.Heat.WARM, warm.heat)
        assertEquals("—", BatteryInfo().temperature(true))
    }
}
