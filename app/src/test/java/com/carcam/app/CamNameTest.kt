package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CamNameTest {
    @Test fun makerAndProductAreJoinedOnce() {
        assertEquals("Acme HD Cam (0001:0002)", CamName.of("Acme", "HD Cam", 1, 2))
        assertEquals("Acme HD Cam (0001:0002)", CamName.of("Acme", "Acme HD Cam", 1, 2))
    }

    @Test fun blankNamesStillSaySomething() {
        assertEquals("USB camera (2aad:6353)", CamName.of(null, " ", 0x2aad, 0x6353))
        assertEquals("Acme camera (0001:0002)", CamName.of("Acme", null, 1, 2))
        assertEquals("USB Video (0001:0002)", CamName.of("Generic", "USB Video", 1, 2))
    }
}
