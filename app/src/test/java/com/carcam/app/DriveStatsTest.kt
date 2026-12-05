package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DriveStatsTest {
    private fun fix(second: Int, lat: Double, speed: Float, bearing: Float = 0f, accuracy: Float = 5f) =
        Fix(second * 1000L, lat, 0.0, speed, bearing, accuracy)

    @Test fun addsUpDistanceOnlyWhileMoving() {
        val s = DriveStats()
        s.add(fix(0, 0.0, 0f))
        s.add(fix(1, 0.00005, 0.2f)) // wander while parked
        s.add(fix(2, 0.001, 20f))
        assertEquals(111.2, s.summary.meters, 0.5)
        assertEquals(20f, s.summary.topSpeed)
    }

    @Test fun ignoresPoorReadings() {
        val s = DriveStats()
        s.add(fix(0, 0.0, 10f))
        s.add(fix(1, 1.0, 90f, accuracy = 200f))
        assertEquals(0.0, s.summary.meters, 0.0)
        assertEquals(10f, s.summary.topSpeed)
    }

    @Test fun usesRoughPositionsOnlyWhileSatellitesAreQuiet() {
        val chooser = FixChooser()
        val rough = { second: Int -> fix(second, 0.0, 0f).copy(approximate = true) }
        assertEquals(true, chooser.accept(rough(0)))
        assertEquals(true, chooser.accept(fix(1, 0.0, 0f)))
        assertEquals(false, chooser.accept(rough(3)))
        assertEquals(true, chooser.accept(rough(7)))
    }

    @Test fun namesDirectionsAndUnits() {
        assertEquals("North", DriveStats.compass(350f))
        assertEquals("East", DriveStats.compass(90f))
        assertEquals(36, Units.forCountry("IN").speed(10f))
        assertEquals(22, Units.forCountry("US").speed(10f))
    }
}
