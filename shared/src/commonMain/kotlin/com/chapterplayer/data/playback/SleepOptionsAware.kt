package com.chapterplayer.data.playback

import com.chapterplayer.domain.playback.SleepOptions
import kotlinx.coroutines.flow.Flow

/** A player that follows the sleep timer extras (Settings, Playback: shake to extend, fade out), delivered now and whenever they change. */
interface SleepOptionsAware {
    fun followSleepOptions(options: Flow<SleepOptions>)
}
