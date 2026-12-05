package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CamModesTest {
    @Test fun prefersSmooth1080pMjpegAndStopsAt1080p() {
        val best = CamMode(1920, 1080, 30, true)
        val modes = listOf(
            CamMode(3840, 2160, 30, true), CamMode(1920, 1080, 5, false),
            CamMode(1280, 720, 30, true), best, CamMode(640, 480, 30, false),
        )
        assertEquals(best, CamModes.best(modes))
    }

    @Test fun takesSmooth720pOverJerky1080p() {
        val smooth = CamMode(1280, 720, 30, true)
        assertEquals(smooth, CamModes.best(listOf(CamMode(1920, 1080, 5, false), smooth)))
    }

    @Test fun copesWithOddCams() {
        assertNull(CamModes.best(emptyList()))
        val only = CamMode(2560, 1440, 30, true)
        assertEquals(only, CamModes.best(listOf(only)))
    }
}
