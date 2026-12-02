package com.chapterplayer.domain.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SleepExtrasTest {

    @Test
    fun `the volume is full until the fade starts - falls in a straight line and is silent at the end`() {
        assertEquals(1f, sleepFadeGain(null))
        assertEquals(1f, sleepFadeGain(60_000))
        assertEquals(1f, sleepFadeGain(20_000))
        assertEquals(0.5f, sleepFadeGain(10_000))
        assertEquals(0.25f, sleepFadeGain(5_000))
        assertEquals(0f, sleepFadeGain(0))
        assertEquals(0f, sleepFadeGain(-500))
    }

    @Test
    fun `a fade length of zero never fades`() {
        assertEquals(1f, sleepFadeGain(0, fadeMs = 0))
    }

    @Test
    fun `a shake counts in the last minute of the timer and for a minute after it ended`() {
        assertFalse(shakeMayExtend(remainingMs = 600_000, sinceEndedMs = null))
        assertTrue(shakeMayExtend(remainingMs = 60_000, sinceEndedMs = null))
        assertTrue(shakeMayExtend(remainingMs = 5_000, sinceEndedMs = null))
        assertTrue(shakeMayExtend(remainingMs = null, sinceEndedMs = 30_000))
        assertTrue(shakeMayExtend(remainingMs = null, sinceEndedMs = 60_000))
        assertFalse(shakeMayExtend(remainingMs = null, sinceEndedMs = 60_001))
        assertFalse(shakeMayExtend(remainingMs = null, sinceEndedMs = null))
    }

    private fun feed(d: ShakeDetector, vararg jolts: Long): Boolean =
        jolts.any { t -> d.onSample(0f, 0f, 30f, t) }

    @Test
    fun `three hard jolts inside a second and a bit are a shake`() {
        assertTrue(feed(ShakeDetector(), 0, 300, 600))
    }

    @Test
    fun `two jolts - a gentle wobble or jolts too far apart are not a shake`() {
        assertFalse(feed(ShakeDetector(), 0, 300))
        val gentle = ShakeDetector()
        // About 1.4 g: well below the threshold.
        assertFalse((0..50).any { gentle.onSample(0f, 0f, 14f, it * 20L) })
        assertFalse(feed(ShakeDetector(), 0, 700, 1_400))
    }

    @Test
    fun `a phone lying still reads one gravity and never shakes`() {
        val d = ShakeDetector()
        assertFalse((0..500).any { d.onSample(0f, 0f, 9.81f, it * 20L) })
    }

    @Test
    fun `jolts closer together than the minimum gap are one jolt`() {
        assertFalse(feed(ShakeDetector(), 0, 20, 40, 60, 80))
    }

    @Test
    fun `one shake is one event - and the next comes after the cooldown`() {
        val d = ShakeDetector()
        assertTrue(feed(d, 0, 300, 600))
        // Still shaking: ignored for the cooldown.
        assertFalse(feed(d, 900, 1_200, 1_500))
        assertTrue(feed(d, 3_000, 3_300, 3_600))
    }

    @Test
    fun `reset forgets the cooldown`() {
        val d = ShakeDetector()
        assertTrue(feed(d, 0, 300, 600))
        d.reset()
        assertTrue(feed(d, 700, 1_000, 1_300))
    }

    @Test
    fun `extending a timer that counts minutes adds the time and a chapter timer becomes a counted one`() {
        val engine = SleepTimerEngine()
        engine.set(SleepTimer.After(30), 0, emptyList())
        engine.addPlayed(29 * 60_000L)
        engine.extend(10 * 60_000L)
        assertEquals(SleepTimer.After(40), engine.timer)
        assertEquals(11 * 60_000L, engine.remainingMs(0, emptyList(), 1f))

        val chapters = listOf(
            com.chapterplayer.data.model.Chapter(id = 1, title = "One", startMs = 0, endMs = 600_000),
            com.chapterplayer.data.model.Chapter(id = 2, title = "Two", startMs = 600_000, endMs = 1_200_000),
        )
        engine.set(SleepTimer.EndOfChapter, 100_000, chapters)
        engine.extend(10 * 60_000L)
        assertEquals(SleepTimer.After(10), engine.timer)
        assertEquals(10 * 60_000L, engine.remainingMs(100_000, chapters, 1f))
    }

    @Test
    fun `extending with no timer does nothing`() {
        val engine = SleepTimerEngine()
        engine.extend(600_000)
        assertEquals(SleepTimer.Off, engine.timer)
    }

    @Test
    fun `a carried timer with an odd length keeps its exact time and rounds the label up`() {
        val engine = SleepTimerEngine()
        engine.set(SleepTimer.After(minutes = 5, durationMs = 4 * 60_000L + 30_000L), 0, emptyList())
        engine.extend(600_000)
        assertEquals(SleepTimer.After(minutes = 15, durationMs = 14 * 60_000L + 30_000L), engine.timer)
    }
}
