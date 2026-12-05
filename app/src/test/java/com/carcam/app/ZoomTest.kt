package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    @Test fun whatIsUnderTheFingersStaysThere() {
        val z = Zoom().moved(2f, 100f, 50f, 0f, 0f, 1000f, 600f)
        assertEquals(Zoom(2f, -100f, -50f), z)
    }

    @Test fun theEdgeNeverComesIntoTheFrame() {
        val z = Zoom(2f).moved(1f, 0f, 0f, 9000f, -9000f, 1000f, 600f)
        assertEquals(Zoom(2f, 500f, -300f), z)
    }

    @Test fun zoomingOutCentresAgain() {
        assertEquals(Zoom(), Zoom(3f, 700f, 200f).moved(0.01f, 40f, 40f, 0f, 0f, 1000f, 600f))
        assertEquals(Zoom.MOST, Zoom().moved(50f, 0f, 0f, 0f, 0f, 1000f, 600f).scale)
    }
}
