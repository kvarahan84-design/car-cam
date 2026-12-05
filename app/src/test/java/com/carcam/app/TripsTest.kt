package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TripsTest {
    @Test fun trackLinesSurviveARoundTripAndAHalfWrittenOne() {
        val point = TrackPoint(1500, 12.345678, -98.765432, 13.4f)
        assertEquals(listOf(point), Trips.parse(listOf(Trips.line(point), "2500,12.3", "")))
    }

    @Test fun aMarkOffersTheTimeAroundItWithinTheVideo() {
        assertEquals(30_000L..75_000L, Trips.around(60_000, 600_000))
        assertEquals(0L..20_000L, Trips.around(5_000, 20_000))
    }

    @Test fun aCutPieceCarriesItsOwnRoadAndMarks() {
        val points = (0..10).map { TrackPoint(it * 1000L, it.toDouble(), 0.0, 0f) }
        assertEquals(listOf(0L, 1000L, 2000L), Trips.cut(points, 3000, 5000).map { it.ms })
        assertEquals(listOf(1000L), Trips.cutMarks(listOf(500, 4000, 9000), 3000, 5000))
    }

    @Test fun aTakenNameIsNumberedWithoutSpaces() {
        assertEquals("a.mp4", Trips.unused("a.mp4", emptySet()))
        assertEquals("a_3.mp4", Trips.unused("a.mp4", setOf("a.mp4", "a_2.mp4")))
    }

    @Test fun aPieceSavedLaterComesAboveNewerRecordings() {
        val earlier = Trips.savedAt("2026-01-02_10-00-00.mp4", 999)
        val later = Trips.savedAt("2026-01-02_11-00-00.mp4", 5)
        val cut = Trips.savedAt("2026-01-02_10-00-00_cut_0-00_1-00.mp4", later + 60_000)
        assertEquals(listOf(cut, later, earlier), listOf(earlier, cut, later).sortedDescending())
    }

    @Test fun theListShowsANameOnLinesThatFit() {
        assertEquals("2026-01-02_03-04-05" to null, Trips.shown("2026-01-02_03-04-05.mp4"))
        assertEquals("2026-01-02_03-04-05" to "Piece 1:15 to 2:00", Trips.shown("2026-01-02_03-04-05_cut_1-15_2-00.mp4"))
        assertEquals("2026-01-02_03-04-05" to "Piece 0:00 to 1:02:03 (2)", Trips.shown("2026-01-02_03-04-05_cut_0-00_1-02-03_2.mp4"))
    }

    @Test fun namesHaveNoSpaces() {
        assertEquals("1:02:03", Trips.clock(3_723_000))
        assertEquals("2026-01-02_03-04-05_cut_1-15_2-00.mp4", Trips.cutName("2026-01-02_03-04-05.mp4", 75_000, 120_000))
    }
}
