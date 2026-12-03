package com.chapterplayer.domain.playback

import kotlin.test.Test
import kotlin.test.assertEquals

class SoundOptionsTest {
    @Test
    fun `each boost is its decibels in millibels and an unknown name is off`() {
        assertEquals(listOf(0, 300, 600, 900), VolumeBoost.entries.map { it.millibels })
        assertEquals(VolumeBoost.MEDIUM, VolumeBoost.fromName("MEDIUM"))
        assertEquals(VolumeBoost.OFF, VolumeBoost.fromName("loud"))
        assertEquals(VolumeBoost.OFF, VolumeBoost.fromName(null))
    }
}
