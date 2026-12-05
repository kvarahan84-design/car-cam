package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PhotoNameTest {
    @Test fun aFrameIsNamedAfterItsVideoAndMoment() {
        assertEquals("2026-12-04_23-36-54_at_1-23-4.jpg", Photos.frameName("2026-12-04_23-36-54.mp4", 83_450))
        assertEquals("2026-12-04_23-36-54_at_0-00-0.jpg", Photos.frameName("2026-12-04_23-36-54.mp4", -5))
    }

    @Test fun namesHaveNoSpaces() {
        assertFalse(' ' in Photos.snapshotName(0))
    }
}
