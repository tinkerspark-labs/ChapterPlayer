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

    @Test
    fun `level volume squeezes harder and lifts more when strong and an unknown name is off`() {
        assertEquals(listOf(1f, 2f, 4f), LevelVolume.entries.map { it.ratio })
        assertEquals(listOf(0f, 4f, 10f), LevelVolume.entries.map { it.makeUpDb })
        assertEquals(LevelVolume.STRONG, LevelVolume.fromName("STRONG"))
        assertEquals(LevelVolume.OFF, LevelVolume.fromName("max"))
        assertEquals(LevelVolume.OFF, LevelVolume.fromName(null))
    }

    @Test
    fun `every equaliser preset has one gain for each band and off changes nothing`() {
        Equaliser.entries.forEach { assertEquals(EQUALISER_BANDS_HZ.size, it.gainsDb.size, it.name) }
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), Equaliser.OFF.gainsDb)
        assertEquals(Equaliser.LESS_HISS, Equaliser.fromName("LESS_HISS"))
        assertEquals(Equaliser.OFF, Equaliser.fromName("bass"))
    }
}
