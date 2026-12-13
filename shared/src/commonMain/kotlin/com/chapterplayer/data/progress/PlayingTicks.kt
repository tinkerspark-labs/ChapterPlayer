package com.chapterplayer.data.progress

import com.chapterplayer.data.playback.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/**
 * A tick every [pollMs] while a book plays and none otherwise: a timer that runs while nothing plays costs processor time
 * all day, and Android ends an idle app for that.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<PlaybackState>.ticksWhilePlaying(pollMs: Long): Flow<Unit> =
    map { it.isPlaying }.distinctUntilChanged().transformLatest { playing ->
        while (playing) {
            delay(pollMs)
            emit(Unit)
        }
    }
