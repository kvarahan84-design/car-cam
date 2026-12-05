package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineTest {
    @Test fun startsAtZeroEvenWhenPictureAndSoundClocksDiffer() {
        val t = Timeline()
        assertNull(t.audio(5_000_000))
        assertEquals(0L, t.video(90_000_000, 5_000_000))
        assertEquals(10_000L, t.audio(5_010_000))
        assertEquals(33_333L, t.video(90_033_333, 5_033_333))
    }

    @Test fun cutsOutTheTimeTheCamWasGone() {
        val t = Timeline()
        t.video(0, 0)
        t.video(500_000, 500_000)
        assertNull("sound from the gap is dropped", t.audio(4_000_000))
        assertEquals(533_333L, t.video(8_000_000, 8_000_000))
        assertEquals(543_333L, t.audio(8_010_000))
    }

    @Test fun timesNeverGoBackwards() {
        val t = Timeline()
        t.video(1_000, 1_000)
        assertEquals(1L, t.video(1_000, 1_000))
        assertEquals(5_000L, t.audio(6_000))
        assertNull(t.audio(5_000))
    }
}
