package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceLineTest {
    @Test fun theHomeCountryIsLeftOffAndAnotherKept() {
        assertEquals("Example Road, Springfield", Places.withoutCountry("Example Road, Springfield, United States", "US"))
        assertEquals("Springfield 12345", Places.withoutCountry("Springfield 12345, USA", "US"))
        assertEquals("Example Road, Canada", Places.withoutCountry("Example Road, Canada", "US"))
        assertEquals("", Places.withoutCountry("USA", "US"))
    }

    @Test fun theWayToAPlace() {
        assertEquals("North", DriveStats.compass(bearing(10.0, 10.0, 11.0, 10.0)))
        assertEquals("East", DriveStats.compass(bearing(0.0, 10.0, 0.0, 11.0)))
        assertEquals("South-west", DriveStats.compass(bearing(0.0, 0.0, -1.0, -1.0)))
    }
}
