package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamWatchTest {
    @Test fun theHighestPictureFallsBackTo1080p() {
        val tall = CamMode(1920, 1440, 30, true)
        val full = CamMode(1920, 1080, 30, true)
        assertEquals(
            listOf(Attempt(tall, false), Attempt(tall, true), Attempt(full, true)),
            Attempts.ladder(listOf(full, tall), Resolution.HIGHEST),
        )
    }

    @Test fun aCamThatSendsNothingIsNoticed() {
        val watch = StreamWatch(5_000)
        watch.restart(1_000)
        assertFalse(watch.stalled(5_900, 0))
        assertTrue(watch.stalled(6_000, 0))
    }

    @Test fun framesKeepItQuiet_untilTheyStop() {
        val watch = StreamWatch(5_000)
        watch.restart(0)
        assertFalse(watch.stalled(4_000, 100))
        assertFalse(watch.stalled(8_900, 100))
        assertTrue(watch.stalled(9_000, 100))
    }

    @Test fun triesTheBestModeFirstThenEasierOnes() {
        val full = CamMode(1920, 1080, 30, true)
        val hd = CamMode(1280, 720, 30, true)
        val small = CamMode(640, 480, 30, true)
        assertEquals(
            listOf(Attempt(full, false), Attempt(full, true), Attempt(hd, true), Attempt(small, true)),
            Attempts.ladder(listOf(small, full, hd)),
        )
    }

    @Test fun aCamWithOneModeStillGetsTwoTries() {
        val only = CamMode(640, 480, 30, false)
        assertEquals(listOf(Attempt(only, false), Attempt(only, true)), Attempts.ladder(listOf(only)))
    }
}
