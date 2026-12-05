package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LongRideTest {
    @Test fun roomMustBeClearlyBackBeforeRecordingAgain() {
        assertTrue(Space.full(false, LOW_SPACE_BYTES - 1))
        assertFalse(Space.full(false, LOW_SPACE_BYTES + 1))
        assertTrue(Space.full(true, LOW_SPACE_BYTES + 1))
        assertFalse(Space.full(true, 2 * LOW_SPACE_BYTES))
    }

    @Test fun recordingIsAlwaysTriedAgainOnlyLessOften() {
        val restarts = Restarts(2, 1000, 3, 60)
        assertEquals(3, restarts.delay(0))
        assertEquals(3, restarts.delay(10))
        repeat(20) { assertEquals(60, restarts.delay(20L + it)) }
        assertEquals(3, restarts.delay(5000))
    }

    @Test fun theRouteOfAVeryLongDriveStaysSmall() {
        val stats = DriveStats()
        // Ten hours at motorway speed, one reading a second.
        for (i in 0..36_000) stats.add(Fix(i * 1000L, i * 0.00027, 0.0, 30f, 0f, 5f))
        assertTrue(stats.route.size <= 4001)
        assertEquals(36_000 * 30.0, stats.summary.meters, 36_000 * 30.0 * 0.01)
        assertEquals(36_000 * 0.00027, stats.route.last().first, 0.02)
    }

    @Test fun anUnchangedRouteIsNotCopiedAgain() {
        val stats = DriveStats()
        stats.add(Fix(0, 0.0, 0.0, 0f, null, 5f))
        val first = stats.route
        stats.add(Fix(1000, 0.0, 0.0, 0f, null, 5f))
        assertSame(first, stats.route)
    }
}
