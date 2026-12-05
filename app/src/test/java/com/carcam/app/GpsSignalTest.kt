package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class GpsSignalTest {
    private fun heard(vararg figures: Float) = GpsSignal.of(GpsSignal.strength(figures.toList()))

    @Test fun listedButUnheardSatellitesAreNoSignal() {
        assertEquals(GpsSignal.NONE, heard(0f, 0f, 0f, 0f, 0f))
        assertEquals(GpsSignal.NONE, heard())
    }

    @Test fun fourClearOnesAreNeeded() {
        assertEquals(GpsSignal.WEAK, heard(40f, 18f))
        assertEquals(GpsSignal.GOOD, heard(38f, 35f, 33f, 31f, 0f))
    }
}
