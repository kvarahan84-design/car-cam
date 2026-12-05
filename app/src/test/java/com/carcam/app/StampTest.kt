package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StampTest {
    private val miles = Units.forCountry("US")

    @Test fun withoutAFixNothingIsMadeUp() {
        val stamp = Stamp.of(DriveState(), miles, BatteryInfo(percent = 40))
        assertEquals("--", stamp.speed)
        assertEquals("No GPS lock", stamp.place)
        assertEquals("", stamp.position)
        assertFalse(stamp.charging)
    }

    @Test fun aRoughPositionIsMarkedAndHasNoSpeed() {
        val fix = Fix(timeMs = 0, lat = 1.5, lon = -2.25, speed = 9f, bearing = null, accuracy = 80f, approximate = true)
        val stamp = Stamp.of(DriveState(fix = fix, live = true), miles, BatteryInfo(percent = 80, charging = true))
        assertEquals("--", stamp.speed)
        assertEquals("1.50000, -2.25000  (approximate)", stamp.position)
        assertTrue(stamp.charging)
    }
}
