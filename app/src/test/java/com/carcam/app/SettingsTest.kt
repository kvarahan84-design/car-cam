package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private val modes = listOf(CamMode(1920, 1440, 30, true), CamMode(1920, 1080, 30, true),
        CamMode(1280, 720, 30, true), CamMode(640, 480, 30, true))

    @Test fun defaultsRecordOnTheirOwnAt1080p() {
        assertTrue(Settings().autoRecord)
        assertEquals(Resolution.FULL_HD, Settings().resolution)
    }

    @Test fun theChosenResolutionIsTheLimit() {
        assertEquals(1440, CamModes.best(modes, Resolution.HIGHEST)!!.height)
        assertEquals(720, CamModes.best(modes, Resolution.HD)!!.height)
        assertTrue(Attempts.ladder(modes, Resolution.SD).all { it.mode.height <= 480 })
    }

    @Test fun qualityChangesTheFileSize() {
        val standard = CamModes.bitrate(1920, 1080, true)
        assertEquals(6_000_000, standard)
        assertEquals(3_600_000, CamModes.bitrate(1920, 1080, true, Quality.SMALL))
        assertEquals(10_200_000, CamModes.bitrate(1920, 1080, true, Quality.HIGH))
    }
}
