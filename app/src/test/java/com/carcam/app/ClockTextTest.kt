package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class ClockTextTest {
    private fun at(hour: Int, minute: Int) = Calendar.getInstance().apply { set(2026, 0, 2, hour, minute, 5) }.time

    @Test fun twelveHourTimesWithSmallLetters() {
        assertEquals("10:49 pm", clockFormat(TIME).format(at(22, 49)))
        assertEquals("12:05 am", clockFormat(TIME).format(at(0, 5)))
        assertEquals("12:00 pm", clockFormat(TIME).format(at(12, 0)))
    }
}
