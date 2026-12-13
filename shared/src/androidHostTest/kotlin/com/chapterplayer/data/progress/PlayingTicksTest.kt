package com.chapterplayer.data.progress

import com.chapterplayer.data.playback.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class PlayingTicksTest {

    @Test
    fun `the timer only runs while a book plays`() = runTest {
        val state = MutableStateFlow(PlaybackState(isPlaying = false))
        var ticks = 0
        state.ticksWhilePlaying(1_000).onEach { ticks++ }.launchIn(backgroundScope)

        advanceTimeBy(60_000)
        assertEquals(0, ticks)

        state.value = PlaybackState(isPlaying = true)
        advanceTimeBy(3_500)
        assertEquals(3, ticks)

        state.value = PlaybackState(isPlaying = false)
        advanceTimeBy(60_000)
        assertEquals(3, ticks)
    }
}
